package org.example.testrag.common.convention.exception;

import lombok.Getter;

/**
 * 客户端异常：参数错误、业务校验不通过等由调用方导致的问题
 */
@Getter
public class ClientException extends RuntimeException {

    private final String code;

    public ClientException(String message) {
        super(message);
        this.code = "A000001";
    }

    public ClientException(String code, String message) {
        super(message);
        this.code = code;
    }
}
