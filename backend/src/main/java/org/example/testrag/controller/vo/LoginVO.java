package org.example.testrag.controller.vo;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 登录出参
 */
@Data
@Accessors(chain = true)
public class LoginVO {

    private String userId;

    private String role;

    private String token;

    private String avatar;
}
