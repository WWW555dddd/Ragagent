package org.example.testrag.qa.controller.vo;

import lombok.Builder;
import lombok.Data;

import java.util.Date;
import java.util.List;

/**
 * 持久化问答消息。
 */
@Data
@Builder
public class QaMessageVO {

    private String id;

    private String role;

    private String content;

    private List<QaReferenceVO> references;

    private QaTraceVO trace;

    private Date createTime;
}
