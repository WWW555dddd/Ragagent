package org.example.testrag.service.impl;

import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.testrag.common.convention.exception.ClientException;
import org.example.testrag.common.context.LoginUser;
import org.example.testrag.controller.request.LoginRequest;
import org.example.testrag.controller.vo.LoginVO;
import org.example.testrag.dao.entity.UserDO;
import org.example.testrag.dao.mapper.UserMapper;
import org.example.testrag.service.AuthService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * 认证服务实现
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private final UserMapper userMapper;

    /** BCrypt 密码比对器（仅用于 matches 校验，无需注册为 Bean） */
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Override
    public LoginVO login(LoginRequest request) {
        // 1. 参数非空校验
        if (request == null || StrUtil.isBlank(request.getUsername()) || StrUtil.isBlank(request.getPassword())) {
            throw new ClientException("用户名或密码不能为空");
        }

        // 2. 按 username + deleted=0 查用户
        UserDO user = userMapper.selectOne(new QueryWrapper<UserDO>()
                .eq("username", request.getUsername())
                .eq("deleted", 0));

        // 3. 用户不存在
        if (user == null) {
            throw new ClientException("用户名或密码错误");
        }

        // 4. BCrypt 密码比对
        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new ClientException("用户名或密码错误");
        }

        // 5. Sa-Token 登录：token 自动写入 Redis（sa-token-redis-template 插件接管）
        StpUtil.login(user.getId());

        // 5.1 把完整用户信息写入 Sa-Token Session（Redis 存储），
        //     后续 UserContextInterceptor 从 Session 取，避免每次请求查 DB
        LoginUser loginUser = LoginUser.builder()
                .userId(user.getId())
                .username(user.getUsername())
                .role(user.getRole())
                .avatar(user.getAvatar())
                .build();
        StpUtil.getSession().set("loginUser", loginUser);

        // 6. 获取 token
        String token = StpUtil.getTokenValue();

        // 7. 组装出参
        return new LoginVO()
                .setUserId(user.getId())
                .setRole(user.getRole())
                .setToken(token)
                .setAvatar(user.getAvatar());
    }

    @Override
    public void logout() {
        // 幂等处理：未携带 token / token 已过期时无需注销，直接返回
        if (StpUtil.isLogin()) {
            String token = StpUtil.getTokenValue();
            StpUtil.logout();
            log.info("用户退出登录成功, loginId={}, token={}", StpUtil.getLoginIdDefaultNull(), token);
        } else {
            log.info("退出登录请求但当前无有效登录态（token 缺失或已过期），幂等返回");
        }
    }

    @Override
    public LoginVO getCurrentUserInfo() {
        // 未登录时 StpUtil.getSession() 抛 NotLoginException，由 GlobalExceptionHandler 统一兜底
        Object obj = StpUtil.getSession().get("loginUser");
        if (!(obj instanceof LoginUser loginUser)) {
            throw new ClientException("未登录或登录状态异常，请重新登录");
        }
        return new LoginVO()
                .setUserId(loginUser.getUserId())
                .setRole(loginUser.getRole())
                .setAvatar(loginUser.getAvatar());
    }
}
