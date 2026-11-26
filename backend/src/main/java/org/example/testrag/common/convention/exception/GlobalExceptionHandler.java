package org.example.testrag.common.convention.exception;

import cn.dev33.satoken.exception.NotLoginException;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 全局异常处理器：把异常统一转换为 {@link Result} 返回
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 业务/客户端异常 */
    @ExceptionHandler(ClientException.class)
    public Result<?> handleClientException(ClientException e) {
        log.warn("客户端异常: code={}, message={}", e.getCode(), e.getMessage());
        return Results.failure(e.getCode(), e.getMessage());
    }

    /** 服务端异常 */
    @ExceptionHandler(ServiceException.class)
    public Result<?> handleServiceException(ServiceException e) {
        log.warn("服务端异常: code={}, message={}", e.getCode(), e.getMessage());
        return Results.failure(e.getCode(), e.getMessage());
    }

    /** Sa-Token 未登录异常 */
    @ExceptionHandler(NotLoginException.class)
    public Result<?> handleNotLoginException(NotLoginException e) {
        log.warn("未登录或登录已过期: {}", e.getMessage());
        return Results.failure("A000002", "未登录或登录已过期");
    }

    /** 兜底异常 */
    @ExceptionHandler(Exception.class)
    public Result<?> handleException(Exception e) {
        log.error("系统异常", e);
        return Results.failure("S000001", "系统繁忙，请稍后再试");
    }
}
