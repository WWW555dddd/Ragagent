package org.example.testrag.common.context;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 当前登录用户信息（轻量级，存 Sa-Token Session → Redis，避免每次请求查 DB）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LoginUser {

    private String userId;

    private String username;

    private String role;

    private String avatar;
}
