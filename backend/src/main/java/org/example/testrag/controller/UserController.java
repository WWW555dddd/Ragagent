package org.example.testrag.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.result.Result;
import org.example.testrag.common.convention.result.Results;
import org.example.testrag.controller.request.ChangePasswordRequest;
import org.example.testrag.controller.request.UserCreateRequest;
import org.example.testrag.controller.request.UserPageRequest;
import org.example.testrag.controller.request.UserResetPasswordRequest;
import org.example.testrag.controller.request.UserUpdateRequest;
import org.example.testrag.controller.vo.UserVO;
import org.example.testrag.service.UserService;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户接口（/user/** 不在 Sa-Token 白名单，天然要求登录）
 */
@RestController
@RequestMapping("/user")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    /**
     * 修改当前登录用户密码，成功后注销当前登录态，前端引导重新登录
     */
    @PutMapping("/password")
    public Result<Void> changePassword(@RequestBody ChangePasswordRequest request) {
        userService.changePassword(request);
        return Results.success(null);
    }

    @GetMapping("/page")
    public Result<IPage<UserVO>> page(UserPageRequest request) {
        return Results.success(userService.page(request));
    }

    @PostMapping
    public Result<String> create(@RequestBody UserCreateRequest request) {
        return Results.success(userService.create(request));
    }

    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable String id,
                               @RequestBody UserUpdateRequest request) {
        userService.update(id, request);
        return Results.success();
    }

    @PutMapping("/{id}/password")
    public Result<Void> resetPassword(@PathVariable String id,
                                      @RequestBody UserResetPasswordRequest request) {
        userService.resetPassword(id, request);
        return Results.success();
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable String id) {
        userService.delete(id);
        return Results.success();
    }
}
