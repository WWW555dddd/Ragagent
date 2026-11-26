package org.example.testrag.common.interceptor;

import cn.dev33.satoken.stp.StpUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.example.testrag.common.context.LoginUser;
import org.example.testrag.common.context.UserContext;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 用户上下文拦截器：请求通过 Sa-Token 登录校验后，从 Session（Redis）中取出完整 {@link LoginUser}，
 * 注入到 {@link UserContext}（TransmittableThreadLocal），业务层可随时取到 userId / username / role / avatar，
 * 且在 @Async / 线程池场景下也能跨线程传递；请求结束后自动清理，防止线程复用串号。
 */
public class UserContextInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // OPTIONS 预检请求直接放行，避免跨域握手被拦截
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        // SaInterceptor 已校验过 token，这里从 Session 取完整用户信息（Sa-Token Session 已存 Redis）
        try {
            Object obj = StpUtil.getSession().get("loginUser");
            if (obj instanceof LoginUser loginUser) {
                UserContext.set(loginUser);
            }
        } catch (Exception ignored) {
            // 未登录 / Session 已过期：UserContext 保持空，业务层通过 UserContext.requireUser() 自行抛异常
        }

        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        // 请求结束必须清理 ThreadLocal，否则 Tomcat 线程池复用会串号
        UserContext.clear();
    }
}
