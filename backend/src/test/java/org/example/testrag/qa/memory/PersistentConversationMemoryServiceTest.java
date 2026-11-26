package org.example.testrag.qa.memory;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.example.testrag.common.context.LoginUser;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.common.convention.ChatMessage;
import org.example.testrag.common.convention.ChatRequest;
import org.example.testrag.config.RagMemoryProperties;
import org.example.testrag.core.prompt.AgentPromptResolver;
import org.example.testrag.qa.dao.entity.QaConversationDO;
import org.example.testrag.qa.dao.entity.QaMessageDO;
import org.example.testrag.qa.dao.mapper.QaConversationMapper;
import org.example.testrag.qa.dao.mapper.QaMessageMapper;
import org.example.testrag.rag.infra.chat.LLMService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PersistentConversationMemoryServiceTest {

    @BeforeEach
    void setUser() {
        UserContext.set(LoginUser.builder().userId("u1").username("tester").build());
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    @Test
    void shouldLoadSummaryAndRecentMessages() {
        QaConversationMapper conversationMapper = mock(QaConversationMapper.class);
        QaMessageMapper messageMapper = mock(QaMessageMapper.class);
        QaConversationDO conversation = QaConversationDO.builder()
                .id("c1")
                .conversationKey("key")
                .messageCount(10)
                .summary("用户正在咨询预算")
                .summaryMessageCount(6)
                .build();
        when(conversationMapper.selectOne(any(Wrapper.class))).thenReturn(conversation);
        when(messageMapper.selectList(any(Wrapper.class))).thenReturn(messages(10));

        PersistentConversationMemoryService service = new PersistentConversationMemoryService(
                conversationMapper, messageMapper,
                mock(AgentPromptResolver.class), mock(LLMService.class),
                new RagMemoryProperties());

        var history = service.load("key", 3);

        assertThat(history).hasSize(4);
        assertThat(history.get(0).getRole()).isEqualTo(ChatMessage.Role.SYSTEM);
        assertThat(history.get(0).getContent()).contains("预算");
        assertThat(history.subList(1, 4))
                .extracting(ChatMessage::getContent)
                .containsExactly("消息7", "消息8", "消息9");
    }

    @Test
    void shouldSummarizeOldMessagesUsingConversationSummarySlot() {
        QaConversationMapper conversationMapper = mock(QaConversationMapper.class);
        QaMessageMapper messageMapper = mock(QaMessageMapper.class);
        AgentPromptResolver promptResolver = mock(AgentPromptResolver.class);
        LLMService llm = mock(LLMService.class);
        QaConversationDO conversation = QaConversationDO.builder()
                .id("c1")
                .conversationKey("key")
                .messageCount(16)
                .summaryMessageCount(0)
                .build();
        when(conversationMapper.selectOne(any(Wrapper.class))).thenReturn(conversation);
        when(messageMapper.selectList(any(Wrapper.class))).thenReturn(messages(16));
        when(promptResolver.resolveAll()).thenReturn(Map.of(
                "CONVERSATION_SUMMARY",
                "压缩为不超过 {summary_max_chars} 字的摘要"));
        when(llm.chat(any(ChatRequest.class))).thenReturn("新的历史摘要");

        PersistentConversationMemoryService service = new PersistentConversationMemoryService(
                conversationMapper, messageMapper, promptResolver, llm,
                new RagMemoryProperties());
        service.append("key", "问题", "回答");

        ArgumentCaptor<QaConversationDO> captor = ArgumentCaptor.forClass(QaConversationDO.class);
        verify(conversationMapper).updateById(captor.capture());
        assertThat(captor.getValue().getSummary()).isEqualTo("新的历史摘要");
        assertThat(captor.getValue().getSummaryMessageCount()).isEqualTo(8);
    }

    private ArrayList<QaMessageDO> messages(int count) {
        ArrayList<QaMessageDO> messages = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            messages.add(QaMessageDO.builder()
                    .id(String.valueOf(i))
                    .conversationId("c1")
                    .role(i % 2 == 0 ? "USER" : "ASSISTANT")
                    .content("消息" + i)
                    .build());
        }
        return messages;
    }
}
