package org.example.testrag.controller.request;

import lombok.Data;

/**
 * 用户分页查询。
 */
@Data
public class UserPageRequest {
    private long current = 1;
    private long size = 20;
    private String keyword;
    private String role;
}
