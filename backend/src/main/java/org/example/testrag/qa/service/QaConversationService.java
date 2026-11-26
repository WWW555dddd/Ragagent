package org.example.testrag.qa.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.example.testrag.qa.controller.vo.QaConversationDetailVO;
import org.example.testrag.qa.controller.vo.QaConversationVO;
import org.example.testrag.qa.controller.vo.QaReferenceVO;
import org.example.testrag.qa.controller.vo.QaTraceVO;

import java.util.List;

/**
 * 持久化问答会话管理。
 */
public interface QaConversationService {

    void recordTurn(String conversationKey,
                    String question,
                    String answer,
                    List<QaReferenceVO> references,
                    QaTraceVO trace);

    IPage<QaConversationVO> page(long current, long size, String keyword);

    QaConversationDetailVO detail(String id);

    QaConversationDetailVO detailByConversationKey(String conversationKey);

    void rename(String id, String title);

    void delete(String id);
}
