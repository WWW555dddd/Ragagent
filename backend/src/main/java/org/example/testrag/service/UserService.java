package org.example.testrag.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.example.testrag.controller.request.ChangePasswordRequest;
import org.example.testrag.controller.request.UserCreateRequest;
import org.example.testrag.controller.request.UserPageRequest;
import org.example.testrag.controller.request.UserResetPasswordRequest;
import org.example.testrag.controller.request.UserUpdateRequest;
import org.example.testrag.controller.vo.UserVO;

/**
 * 用户服务：用户档案 / 账号管理（登录认证逻辑已迁移至 {@link AuthService}）
 */
public interface UserService {

    /**
     * 修改当前登录用户密码，成功后注销当前登录态
     *
     * @param request 修改密码入参
     */
    void changePassword(ChangePasswordRequest request);

    IPage<UserVO> page(UserPageRequest request);

    String create(UserCreateRequest request);

    void update(String id, UserUpdateRequest request);

    void resetPassword(String id, UserResetPasswordRequest request);

    void delete(String id);
}
