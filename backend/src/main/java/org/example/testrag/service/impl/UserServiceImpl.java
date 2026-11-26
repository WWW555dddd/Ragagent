package org.example.testrag.service.impl;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import cn.hutool.core.util.StrUtil;
import lombok.RequiredArgsConstructor;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.common.context.LoginUser;
import org.example.testrag.common.context.UserContext;
import org.example.testrag.controller.request.ChangePasswordRequest;
import org.example.testrag.controller.request.UserCreateRequest;
import org.example.testrag.controller.request.UserPageRequest;
import org.example.testrag.controller.request.UserResetPasswordRequest;
import org.example.testrag.controller.request.UserUpdateRequest;
import org.example.testrag.controller.vo.UserVO;
import org.example.testrag.dao.entity.UserDO;
import org.example.testrag.dao.mapper.UserMapper;
import org.example.testrag.service.UserService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 用户服务实现
 */
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    private final UserMapper userMapper;

    /** BCrypt 编码器（加密新密码 / 校验旧密码） */
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Override
    public void changePassword(ChangePasswordRequest request) {
        if (request == null || StrUtil.isBlank(request.getOldPassword()) || StrUtil.isBlank(request.getNewPassword())) {
            throw new ClientException("原密码和新密码不能为空");
        }

        // 从上下文取当前登录用户（UserContextInterceptor 已注入）
        LoginUser user = UserContext.requireUser();

        UserDO userDO = userMapper.selectById(user.getUserId());
        if (userDO == null) {
            throw new ClientException("用户不存在");
        }

        // 校验原密码
        if (!passwordEncoder.matches(request.getOldPassword(), userDO.getPassword())) {
            throw new ClientException("原密码错误");
        }

        // BCrypt 加密新密码并更新（updateTime 由 MetaObjectHandler 自动填充）
        userDO.setPassword(passwordEncoder.encode(request.getNewPassword()));
        userMapper.updateById(userDO);

        // 强制下线：改密后当前 token 立即失效，前端引导重新登录
        StpUtil.logout();
    }

    @Override
    public IPage<UserVO> page(UserPageRequest request) {
        requireAdmin();
        UserPageRequest query = request == null ? new UserPageRequest() : request;
        long current = Math.max(1, query.getCurrent());
        long size = Math.min(Math.max(1, query.getSize()), 100);
        LambdaQueryWrapper<UserDO> wrapper = new LambdaQueryWrapper<UserDO>()
                .like(StrUtil.isNotBlank(query.getKeyword()), UserDO::getUsername,
                        StrUtil.trim(query.getKeyword()))
                .eq(StrUtil.isNotBlank(query.getRole()), UserDO::getRole,
                        StrUtil.trim(query.getRole()))
                .orderByDesc(UserDO::getCreateTime);
        return userMapper.selectPage(new Page<>(current, size), wrapper)
                .convert(this::toVO);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String create(UserCreateRequest request) {
        requireAdmin();
        if (request == null) {
            throw new ClientException("用户信息不能为空");
        }
        String username = normalizeUsername(request.getUsername());
        String password = validatePassword(request.getPassword());
        String role = normalizeRole(request.getRole());
        ensureUsernameAvailable(username, null);
        UserDO user = UserDO.builder()
                .username(username)
                .password(passwordEncoder.encode(password))
                .role(role)
                .avatar(trimToNull(request.getAvatar()))
                .build();
        userMapper.insert(user);
        return user.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(String id, UserUpdateRequest request) {
        requireAdmin();
        if (request == null) {
            throw new ClientException("用户信息不能为空");
        }
        UserDO target = requireUser(id);
        String username = normalizeUsername(request.getUsername());
        String role = normalizeRole(request.getRole());
        String currentId = UserContext.getUserId();
        if (id.equals(currentId) && !username.equals(target.getUsername())) {
            throw new ClientException("不能修改当前登录账号的用户名");
        }
        ensureUsernameAvailable(username, id);
        if (isAdmin(target) && !"admin".equals(role) && countActiveAdmins() <= 1) {
            throw new ClientException("系统至少需要保留一个管理员");
        }
        target.setUsername(username);
        target.setRole(role);
        target.setAvatar(trimToNull(request.getAvatar()));
        userMapper.updateById(target);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void resetPassword(String id, UserResetPasswordRequest request) {
        requireAdmin();
        if (request == null) {
            throw new ClientException("新密码不能为空");
        }
        UserDO target = requireUser(id);
        target.setPassword(passwordEncoder.encode(validatePassword(request.getNewPassword())));
        userMapper.updateById(target);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String id) {
        requireAdmin();
        UserDO target = requireUser(id);
        if (id.equals(UserContext.getUserId())) {
            throw new ClientException("不能删除当前登录账号");
        }
        if (isAdmin(target) && countActiveAdmins() <= 1) {
            throw new ClientException("系统至少需要保留一个管理员");
        }
        target.setDeleted(1);
        userMapper.deleteById(target);
    }

    private void requireAdmin() {
        LoginUser operator = UserContext.requireUser();
        if (!"admin".equalsIgnoreCase(operator.getRole())) {
            throw new ClientException("仅管理员可以管理用户");
        }
    }

    private UserDO requireUser(String id) {
        if (StrUtil.isBlank(id)) {
            throw new ClientException("用户 ID 不能为空");
        }
        UserDO user = userMapper.selectById(id);
        if (user == null) {
            throw new ClientException("用户不存在");
        }
        return user;
    }

    private void ensureUsernameAvailable(String username, String excludeId) {
        LambdaQueryWrapper<UserDO> wrapper = new LambdaQueryWrapper<UserDO>()
                .eq(UserDO::getUsername, username)
                .ne(StrUtil.isNotBlank(excludeId), UserDO::getId, excludeId);
        if (userMapper.selectCount(wrapper) > 0) {
            throw new ClientException("用户名已存在");
        }
    }

    private long countActiveAdmins() {
        return userMapper.selectCount(new LambdaQueryWrapper<UserDO>()
                .eq(UserDO::getRole, "admin"));
    }

    private boolean isAdmin(UserDO user) {
        return "admin".equalsIgnoreCase(user.getRole());
    }

    private String normalizeUsername(String value) {
        String username = StrUtil.trim(value);
        if (StrUtil.isBlank(username)) {
            throw new ClientException("用户名不能为空");
        }
        if (username.length() < 3 || username.length() > 64) {
            throw new ClientException("用户名长度需要在 3 到 64 个字符之间");
        }
        if (!username.matches("^[A-Za-z0-9_.@-]+$")) {
            throw new ClientException("用户名只能包含字母、数字、点、下划线、@ 和短横线");
        }
        return username;
    }

    private String normalizeRole(String value) {
        String role = StrUtil.trim(value);
        if (StrUtil.isBlank(role)) {
            role = "viewer";
        }
        if (!role.matches("^[A-Za-z0-9_-]{2,32}$")) {
            throw new ClientException("角色格式不正确");
        }
        return role.toLowerCase();
    }

    private String validatePassword(String value) {
        if (StrUtil.isBlank(value) || value.length() < 6 || value.length() > 72) {
            throw new ClientException("密码长度需要在 6 到 72 个字符之间");
        }
        return value;
    }

    private String trimToNull(String value) {
        String trimmed = StrUtil.trim(value);
        return StrUtil.isBlank(trimmed) ? null : trimmed;
    }

    private UserVO toVO(UserDO user) {
        return UserVO.builder()
                .id(user.getId())
                .username(user.getUsername())
                .role(user.getRole())
                .avatar(user.getAvatar())
                .createTime(user.getCreateTime())
                .updateTime(user.getUpdateTime())
                .build();
    }
}
