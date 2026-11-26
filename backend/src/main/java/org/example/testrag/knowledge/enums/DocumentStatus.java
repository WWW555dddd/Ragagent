package org.example.testrag.knowledge.enums;

/**
 * 文档向量化状态
 */
public enum DocumentStatus {

    /** 待向量化 */
    PENDING("pending"),

    /** 向量化中 */
    RUNNING("running"),

    /** 向量化失败 */
    FAILED("failed"),

    /** 向量化完成 */
    SUCCESS("success");

    private final String code;

    DocumentStatus(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
