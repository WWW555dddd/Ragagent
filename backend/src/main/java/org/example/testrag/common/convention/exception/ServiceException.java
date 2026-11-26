package org.example.testrag.common.convention.exception;

import lombok.Getter;

/**
 * 服务端异常：服务内部执行失败、资源冲突等由服务侧导致的问题
 */
@Getter
public class ServiceException extends RuntimeException {

    private final String code;

    public ServiceException(String message) {
        super(message);
        this.code = "B000001";
    }

    public ServiceException(String code, String message) {
        super(message);
        this.code = code;
    }
}
