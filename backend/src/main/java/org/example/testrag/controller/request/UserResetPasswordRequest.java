package org.example.testrag.controller.request;

import lombok.Data;

/**
 * 管理员重置用户密码。
 */
@Data
public class UserResetPasswordRequest {
    private String newPassword;
}
