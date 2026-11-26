package org.example.testrag.controller.request;

import lombok.Data;

/**
 * 登录入参
 */
@Data
public class LoginRequest {

    private String username;

    private String password;
}
