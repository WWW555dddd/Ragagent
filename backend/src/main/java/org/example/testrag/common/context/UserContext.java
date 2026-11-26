package org.example.testrag.common.context;

import com.alibaba.ttl.TransmittableThreadLocal;
import lombok.experimental.UtilityClass;
import org.example.testrag.common.convention.exception.ClientException;

/**
 * 用户上下文容器（基于 TransmittableThreadLocal，@Async / 线程池场景下也能传递登录用户）
 *
 * <p>
 * 使用方式：
 * <pre>
 *   LoginUser user = UserContext.requireUser();     // 未登录直接抛异常
 *   String userId = UserContext.getUserId();        // 未登录返回 null
 *   String role  = UserContext.getRole();           // 未登录返回 null
 * </pre>
 * </p>
 */
@UtilityClass
public final class UserContext {

    private static final TransmittableThreadLocal<LoginUser> CONTEXT = new TransmittableThreadLocal<>();

    /** 设置当前线程的用户上下文 */
    public static void set(LoginUser user) {
        CONTEXT.set(user);
    }

    /** 获取当前线程的用户上下文（未登录返回 null） */
    public static LoginUser get() {
        return CONTEXT.get();
    }

    /** 获取当前线程用户，若未登录则抛 ClientException */
    public static LoginUser requireUser() {
        LoginUser user = CONTEXT.get();
        if (user == null) {
            throw new ClientException("未获取到当前登录用户");
        }
        return user;
    }

    /** 获取当前用户 ID（未登录返回 null） */
    public static String getUserId() {
        LoginUser user = CONTEXT.get();
        return user == null ? null : user.getUserId();
    }

    /** 获取当前用户名（未登录返回 null） */
    public static String getUsername() {
        LoginUser user = CONTEXT.get();
        return user == null ? null : user.getUsername();
    }

    /** 获取当前角色（未登录返回 null） */
    public static String getRole() {
        LoginUser user = CONTEXT.get();
        return user == null ? null : user.getRole();
    }

    /** 获取当前头像（未登录返回 null） */
    public static String getAvatar() {
        LoginUser user = CONTEXT.get();
        return user == null ? null : user.getAvatar();
    }

    /** 清理当前线程的用户上下文（请求结束时必须调用，防止线程复用串号） */
    public static void clear() {
        CONTEXT.remove();
    }

    /** 判断当前线程是否已有用户上下文 */
    public static boolean hasUser() {
        return CONTEXT.get() != null;
    }
}
