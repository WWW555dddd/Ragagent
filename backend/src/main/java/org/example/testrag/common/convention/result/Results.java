package org.example.testrag.common.convention.result;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * {@link Result} 静态工厂
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class Results {

    public static <T> Result<T> success() {
        return success(null);
    }

    public static <T> Result<T> success(T data) {
        return new Result<T>()
                .setCode(Result.SUCCESS_CODE)
                .setMessage("success")
                .setData(data);
    }

    public static <T> Result<T> failure() {
        return failure(null, null);
    }

    public static <T> Result<T> failure(String code, String message) {
        return new Result<T>()
                .setCode(code)
                .setMessage(message);
    }
}
