package org.example.testrag.service;

import org.example.testrag.controller.request.LoginRequest;
import org.example.testrag.controller.vo.LoginVO;

/**
 * 认证服务：登录 / 退出登录 / 会话管理
 */
public interface AuthService {

    /**
     * 账号密码登录
     *
     * @param request 登录入参
     * @return 登录成功后的用户信息与 token
     */
    LoginVO login(LoginRequest request);

    /**
     * 退出登录：注销当前 token（Redis 会话同步删除）
     */
    void logout();

    /**
     * 获取当前登录用户信息（从 Sa-Token Session 读取登录时存入的快照，不查 DB）
     *
     * @return 用户信息（token 字段为 null）
     */
    LoginVO getCurrentUserInfo();
}
