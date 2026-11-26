package org.example.testrag.controller;

import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.controller.request.LoginRequest;
import org.example.testrag.controller.vo.LoginVO;
import org.example.testrag.service.AuthService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证接口
 */
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    /**
     * 账号密码登录
     */
    @PostMapping("/login")
    public Result<LoginVO> login(@RequestBody LoginRequest request) {
        return Results.success(authService.login(request));
    }

    /**
     * 退出登录：请求头携带 Authorization token，注销后该 token 立即失效
     */
    @PostMapping("/logout")
    public Result<Void> logout() {
        authService.logout();
        return Results.success(null);
    }

    /**
     * 获取当前登录用户信息：前端用于校验 token 有效性与回显用户资料。
     * 未登录时 NotLoginException 由 GlobalExceptionHandler 兜成 A000002。
     */
    @GetMapping("/me")
    public Result<LoginVO> me() {
        return Results.success(authService.getCurrentUserInfo());
    }
}
