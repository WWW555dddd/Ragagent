package org.example.testrag.knowledge.enums;

import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 文档处理模式
 * <p>与解析档位（ParseProfile）是两个正交维度：处理模式决定走哪条链路，解析档位决定那条链路里付多少成本
 */
public enum ProcessMode {

    /**
     * 分块策略直接分块
     */
    CHUNK("chunk"),

    /**
     * 数据通道清洗处理
     */
    PIPELINE("pipeline");

    private final String value;

    ProcessMode(String value) {
        this.value = value;
    }

    public String getValue() {
        return value;
    }

    /**
     * 宽松解析：空值或无法识别的取值直接报错，不静默兜底
     */
    public static ProcessMode normalize(String code) {
        if (!StringUtils.hasText(code)) {
            throw new IllegalArgumentException("处理模式不能为空");
        }
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        for (ProcessMode mode : values()) {
            if (mode.value.equals(normalized)) {
                return mode;
            }
        }
        throw new IllegalArgumentException("未知处理模式：" + code);
    }
}
