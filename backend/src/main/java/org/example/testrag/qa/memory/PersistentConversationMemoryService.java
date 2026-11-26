package org.example.testrag.qa.memory;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.context.LoginUser;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.common.convention.ChatMessage;
import org.example.testrag.common.convention.ChatRequest;
import org.example.testrag.config.RagMemoryProperties;
import org.example.testrag.core.prompt.AgentPromptResolver;
import org.example.testrag.core.prompt.AgentPromptSlot;
import org.example.testrag.core.prompt.PromptTemplateUtils;
import org.example.testrag.qa.dao.entity.QaConversationDO;
import org.example.testrag.qa.dao.entity.QaMessageDO;
import org.example.testrag.qa.dao.mapper.QaConversationMapper;
import org.example.testrag.qa.dao.mapper.QaMessageMapper;
import org.example.testrag.rag.infra.chat.LLMService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * PostgreSQL 会话记忆：最近消息 + 历史摘要。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PersistentConversationMemoryService implements ConversationMemoryService {

    private final QaConversationMapper conversationMapper;
    private final QaMessageMapper messageMapper;
    private final AgentPromptResolver agentPromptResolver;
    private final LLMService llmService;
    private final RagMemoryProperties properties;

    @Override
    public List<ChatMessage> load(String conversationId, int maxMessages) {
        QaConversationDO conversation = findConversation(conversationId);
        if (conversation == null) {
            return List.of();
        }
        List<QaMessageDO> messages = loadMessages(conversation.getId());
        int start = Math.max(0, conversation.getSummaryMessageCount() == null
                ? 0 : conversation.getSummaryMessageCount());
        int limit = Math.max(1, maxMessages);
        List<ChatMessage> result = new ArrayList<>();
        if (StrUtil.isNotBlank(conversation.getSummary())) {
            result.add(ChatMessage.system("历史对话摘要：\n" + conversation.getSummary()));
        }
        List<QaMessageDO> recent = messages.subList(
                Math.min(start, messages.size()), messages.size());
        int from = Math.max(0, recent.size() - limit);
        for (QaMessageDO message : recent.subList(from, recent.size())) {
            result.add(toChatMessage(message));
        }
        return List.copyOf(result);
    }

    @Override
    public void append(String conversationId, String question, String answer) {
        try {
            QaConversationDO conversation = findConversation(conversationId);
            if (conversation == null) {
                return;
            }
            int messageCount = conversation.getMessageCount() == null
                    ? 0 : conversation.getMessageCount();
            int summarized = conversation.getSummaryMessageCount() == null
                    ? 0 : conversation.getSummaryMessageCount();
            if (messageCount - summarized < Math.max(2, properties.getSummaryTriggerMessages())) {
                return;
            }
            int cutoff = messageCount - Math.max(1, properties.getSummaryKeepRecentMessages());
            if (cutoff <= summarized) {
                return;
            }
            List<QaMessageDO> messages = loadMessages(conversation.getId());
            if (messages.size() < cutoff) {
                cutoff = messages.size();
            }
            List<QaMessageDO> toSummarize = messages.subList(summarized, cutoff);
            if (toSummarize.isEmpty()) {
                return;
            }
            String summary = summarize(conversation.getSummary(), toSummarize);
            if (StrUtil.isNotBlank(summary)) {
                conversation.setSummary(summary.strip());
                conversation.setSummaryMessageCount(cutoff);
                conversationMapper.updateById(conversation);
                log.info("会话摘要已更新，conversationId={}, summarizedMessages={}",
                        conversationId, cutoff);
            }
        } catch (Exception e) {
            log.warn("会话摘要生成失败，保留原始最近消息", e);
        }
    }

    private String summarize(String previousSummary, List<QaMessageDO> messages) {
        String template = resolveSummaryPrompt();
        StringBuilder input = new StringBuilder();
        if (StrUtil.isNotBlank(previousSummary)) {
            input.append("已有摘要：\n").append(previousSummary).append("\n\n");
        }
        input.append("待压缩历史消息：\n");
        for (QaMessageDO message : messages) {
            input.append("USER".equals(message.getRole()) ? "用户：" : "助手：")
                    .append(message.getContent()).append('\n');
        }
        String prompt = PromptTemplateUtils.fillSlots(template, Map.of(
                "summary_max_chars", String.valueOf(properties.getSummaryMaxChars())));
        return llmService.chat(ChatRequest.builder()
                .messages(List.of(
                        ChatMessage.system(prompt),
                        ChatMessage.user(input.toString())))
                .temperature(0.1)
                .maxTokens(Math.max(256, properties.getSummaryMaxChars() * 2))
                .build());
    }

    private String resolveSummaryPrompt() {
        String configured = "";
        try {
            configured = agentPromptResolver.resolveAll()
                    .getOrDefault(AgentPromptSlot.CONVERSATION_SUMMARY.name(), "");
        } catch (Exception e) {
            log.warn("读取会话摘要提示词失败", e);
        }
        return StrUtil.blankToDefault(configured,
                "将历史对话压缩为不超过 {summary_max_chars} 字的事实摘要，"
                        + "保留用户目标、关键结论、意图、工具结果和未解决问题，不要编造。");
    }

    private QaConversationDO findConversation(String conversationKey) {
        if (!UserContext.hasUser() || StrUtil.isBlank(conversationKey)) {
            return null;
        }
        LoginUser user = UserContext.requireUser();
        String ownerId = StrUtil.blankToDefault(user.getUserId(), user.getUsername());
        return conversationMapper.selectOne(
                Wrappers.lambdaQuery(QaConversationDO.class)
                        .eq(QaConversationDO::getUserId, ownerId)
                        .eq(QaConversationDO::getConversationKey, conversationKey));
    }

    private List<QaMessageDO> loadMessages(String conversationId) {
        return messageMapper.selectList(
                Wrappers.lambdaQuery(QaMessageDO.class)
                        .eq(QaMessageDO::getConversationId, conversationId)
                        .orderByAsc(QaMessageDO::getCreateTime, QaMessageDO::getId));
    }

    private ChatMessage toChatMessage(QaMessageDO message) {
        return "USER".equals(message.getRole())
                ? ChatMessage.user(message.getContent())
                : ChatMessage.assistant(message.getContent());
    }
}
