package org.example.testrag.controller.request;

import lombok.Data;

/**
 * 修改密码入参
 */
@Data
public class ChangePasswordRequest {

    private String oldPassword;

    private String newPassword;
}
