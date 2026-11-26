package org.example.testrag.controller.request;

import lombok.Data;

/**
 * 更新用户基本资料。
 */
@Data
public class UserUpdateRequest {
    private String username;
    private String role;
    private String avatar;
}
