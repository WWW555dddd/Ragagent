package org.example.testrag.knowledge.enums;

import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 文档来源类型
 */
public enum SourceType {

    /** 文件上传 */
    FILE("file"),

    /** URL 拉取 */
    URL("url");

    private final String code;

    SourceType(String code) {
        this.code = code;
    }

    public String getValue() {
        return code;
    }

    /**
     * 宽松解析：空值或无法识别的取值直接报错，不静默兜底
     */
    public static SourceType normalize(String code) {
        if (!StringUtils.hasText(code)) {
            throw new IllegalArgumentException("来源类型不能为空");
        }
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        for (SourceType type : values()) {
            if (type.code.equals(normalized)) {
                return type;
            }
        }
        throw new IllegalArgumentException("未知来源类型：" + code);
    }
}
