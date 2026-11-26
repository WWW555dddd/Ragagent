package org.example.testrag.common.convention.result;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 统一响应结果包装
 */
@Data
@Accessors(chain = true)
public class Result<T> {

    public static final String SUCCESS_CODE = "0";

    /** 响应码，"0"=成功 */
    private String code;

    /** 响应消息 */
    private String message;

    /** 响应数据 */
    private T data;
}
