package org.example.testrag.qa.service;

import org.example.testrag.qa.controller.request.QaAskRequest;
import org.example.testrag.qa.controller.vo.QaAnswerVO;

/**
 * 基础知识库问答服务。
 */
public interface QaService {

    QaAnswerVO ask(QaAskRequest request);
}
