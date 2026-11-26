package org.example.testrag.controller.request;

import lombok.Data;

/**
 * 创建用户。
 */
@Data
public class UserCreateRequest {
    private String username;
    private String password;
    private String role;
    private String avatar;
}
