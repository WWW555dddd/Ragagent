package org.example.testrag.qa.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.context.LoginUser;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.qa.controller.vo.QaConversationDetailVO;
import org.example.testrag.qa.controller.vo.QaConversationVO;
import org.example.testrag.qa.controller.vo.QaMessageVO;
import org.example.testrag.qa.controller.vo.QaReferenceVO;
import org.example.testrag.qa.controller.vo.QaTraceVO;
import org.example.testrag.qa.dao.entity.QaConversationDO;
import org.example.testrag.qa.dao.entity.QaMessageDO;
import org.example.testrag.qa.dao.mapper.QaConversationMapper;
import org.example.testrag.qa.dao.mapper.QaMessageMapper;
import org.example.testrag.qa.service.QaConversationService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * PostgreSQL 对话持久化与管理。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QaConversationServiceImpl implements QaConversationService {

    private final QaConversationMapper conversationMapper;
    private final QaMessageMapper messageMapper;
    private final ObjectMapper objectMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recordTurn(String conversationKey,
                           String question,
                           String answer,
                           List<QaReferenceVO> references,
                           QaTraceVO trace) {
        LoginUser user = UserContext.requireUser();
        String ownerId = StrUtil.blankToDefault(user.getUserId(), user.getUsername());
        if (StrUtil.isBlank(ownerId)) {
            throw new ClientException("无法确定当前对话所属用户");
        }
        String normalizedKey = StrUtil.blankToDefault(conversationKey, newConversationKey());
        if (normalizedKey.length() > 128) {
            throw new ClientException("conversationId 长度不能超过 128");
        }

        QaConversationDO conversation = conversationMapper.selectOne(
                Wrappers.lambdaQuery(QaConversationDO.class)
                        .eq(QaConversationDO::getUserId, ownerId)
                        .eq(QaConversationDO::getConversationKey, normalizedKey));
        if (conversation == null) {
            conversation = createConversation(ownerId, user.getUsername(), normalizedKey, question);
        }

        insertMessage(conversation.getId(), "USER", question, "[]", null);
        insertMessage(
                conversation.getId(),
                "ASSISTANT",
                answer,
                toJson(references == null ? List.of() : references, "[]"),
                toJson(trace, null));

        conversation.setMessageCount((conversation.getMessageCount() == null
                ? 0 : conversation.getMessageCount()) + 2);
        conversation.setLastMessageAt(new Date());
        conversation.setUpdateTime(new Date());
        conversationMapper.updateById(conversation);
    }

    @Override
    public IPage<QaConversationVO> page(long current, long size, String keyword) {
        LoginUser user = UserContext.requireUser();
        String ownerId = StrUtil.blankToDefault(user.getUserId(), user.getUsername());
        long safeCurrent = Math.max(1, current);
        long safeSize = Math.min(Math.max(1, size), 100);
        String text = StrUtil.trimToNull(keyword);
        Page<QaConversationDO> page = new Page<>(safeCurrent, safeSize);
        IPage<QaConversationDO> result = conversationMapper.selectPage(
                page,
                Wrappers.lambdaQuery(QaConversationDO.class)
                        .eq(QaConversationDO::getUserId, ownerId)
                        .like(text != null, QaConversationDO::getTitle, text)
                        .orderByDesc(QaConversationDO::getLastMessageAt)
                        .orderByDesc(QaConversationDO::getUpdateTime));
        return result.convert(this::toConversationVO);
    }

    @Override
    public QaConversationDetailVO detail(String id) {
        QaConversationDO conversation = loadOwned(id);
        return toDetail(conversation);
    }

    @Override
    public QaConversationDetailVO detailByConversationKey(String conversationKey) {
        LoginUser user = UserContext.requireUser();
        String ownerId = StrUtil.blankToDefault(user.getUserId(), user.getUsername());
        QaConversationDO conversation = conversationMapper.selectOne(
                Wrappers.lambdaQuery(QaConversationDO.class)
                        .eq(QaConversationDO::getUserId, ownerId)
                        .eq(QaConversationDO::getConversationKey, conversationKey));
        if (conversation == null) {
            throw new ClientException("对话不存在或无权访问");
        }
        return toDetail(conversation);
    }

    private QaConversationDetailVO toDetail(QaConversationDO conversation) {
        List<QaMessageVO> messages = messageMapper.selectList(
                        new LambdaQueryWrapper<QaMessageDO>()
                                .eq(QaMessageDO::getConversationId, conversation.getId())
                                .orderByAsc(QaMessageDO::getCreateTime, QaMessageDO::getId))
                .stream()
                .map(this::toMessageVO)
                .toList();
        return QaConversationDetailVO.builder()
                .id(conversation.getId())
                .conversationKey(conversation.getConversationKey())
                .title(conversation.getTitle())
                .messageCount(conversation.getMessageCount())
                .summary(conversation.getSummary())
                .lastMessageAt(conversation.getLastMessageAt())
                .createTime(conversation.getCreateTime())
                .updateTime(conversation.getUpdateTime())
                .messages(messages)
                .build();
    }

    @Override
    public void rename(String id, String title) {
        QaConversationDO conversation = loadOwned(id);
        String normalized = StrUtil.trimToNull(title);
        if (normalized == null) {
            throw new ClientException("对话标题不能为空");
        }
        if (normalized.length() > 128) {
            throw new ClientException("对话标题长度不能超过 128");
        }
        conversation.setTitle(normalized);
        conversation.setUpdateTime(new Date());
        conversationMapper.updateById(conversation);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String id) {
        loadOwned(id);
        messageMapper.delete(Wrappers.lambdaQuery(QaMessageDO.class)
                .eq(QaMessageDO::getConversationId, id));
        conversationMapper.deleteById(id);
    }

    private QaConversationDO createConversation(String ownerId,
                                                String username,
                                                String conversationKey,
                                                String question) {
        QaConversationDO conversation = QaConversationDO.builder()
                .conversationKey(conversationKey)
                .userId(ownerId)
                .username(username)
                .title(deriveTitle(question))
                .messageCount(0)
                .summaryMessageCount(0)
                .lastMessageAt(new Date())
                .createTime(new Date())
                .updateTime(new Date())
                .deleted(0)
                .build();
        try {
            conversationMapper.insert(conversation);
            return conversation;
        } catch (DuplicateKeyException e) {
            QaConversationDO existing = conversationMapper.selectOne(
                    Wrappers.lambdaQuery(QaConversationDO.class)
                            .eq(QaConversationDO::getUserId, ownerId)
                            .eq(QaConversationDO::getConversationKey, conversationKey));
            if (existing == null) {
                throw e;
            }
            return existing;
        }
    }

    private void insertMessage(String conversationId,
                               String role,
                               String content,
                               String referencesJson,
                               String traceJson) {
        QaMessageDO message = QaMessageDO.builder()
                .conversationId(conversationId)
                .role(role)
                .content(StrUtil.nullToEmpty(content))
                .referencesJson(referencesJson)
                .traceJson(traceJson)
                .createTime(new Date())
                .deleted(0)
                .build();
        messageMapper.insert(message);
    }

    private QaConversationDO loadOwned(String id) {
        LoginUser user = UserContext.requireUser();
        String ownerId = StrUtil.blankToDefault(user.getUserId(), user.getUsername());
        QaConversationDO conversation = conversationMapper.selectOne(
                Wrappers.lambdaQuery(QaConversationDO.class)
                        .eq(QaConversationDO::getId, id)
                        .eq(QaConversationDO::getUserId, ownerId));
        if (conversation == null) {
            throw new ClientException("对话不存在或无权访问");
        }
        return conversation;
    }

    private QaConversationVO toConversationVO(QaConversationDO conversation) {
        return QaConversationVO.builder()
                .id(conversation.getId())
                .conversationKey(conversation.getConversationKey())
                .title(conversation.getTitle())
                .messageCount(conversation.getMessageCount())
                .lastMessageAt(conversation.getLastMessageAt())
                .createTime(conversation.getCreateTime())
                .updateTime(conversation.getUpdateTime())
                .build();
    }

    private QaMessageVO toMessageVO(QaMessageDO message) {
        return QaMessageVO.builder()
                .id(message.getId())
                .role(message.getRole())
                .content(message.getContent())
                .references(parseReferences(message.getReferencesJson()))
                .trace(parseTrace(message.getTraceJson()))
                .createTime(message.getCreateTime())
                .build();
    }

    private List<QaReferenceVO> parseReferences(String json) {
        if (StrUtil.isBlank(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<QaReferenceVO>>() {});
        } catch (Exception e) {
            log.warn("解析对话引用失败", e);
            return List.of();
        }
    }

    private QaTraceVO parseTrace(String json) {
        if (StrUtil.isBlank(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, QaTraceVO.class);
        } catch (Exception e) {
            log.warn("解析对话 trace 失败", e);
            return null;
        }
    }

    private String toJson(Object value, String fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("对话字段序列化失败", e);
            return fallback;
        }
    }

    private String deriveTitle(String question) {
        String text = StrUtil.blankToDefault(StrUtil.trim(question), "新对话")
                .replaceAll("\\s+", " ");
        return text.length() > 60 ? text.substring(0, 60) : text;
    }

    private String newConversationKey() {
        return UUID.randomUUID().toString();
    }
}
