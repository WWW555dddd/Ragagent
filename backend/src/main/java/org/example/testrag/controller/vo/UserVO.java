package org.example.testrag.controller.vo;

import lombok.Builder;
import lombok.Data;

import java.util.Date;

/**
 * 用户管理视图，不暴露密码。
 */
@Data
@Builder
public class UserVO {
    private String id;
    private String username;
    private String role;
    private String avatar;
    private Date createTime;
    private Date updateTime;
}
