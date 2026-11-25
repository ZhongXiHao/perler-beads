package com.cshlands.perler_beads.api.common.auth;

import com.cshlands.perler_beads.api.common.exception.BizException;
import com.cshlands.perler_beads.api.common.exception.CommonErrorCode;

/**
 * 当前请求的登录用户，放在 ThreadLocal 里。
 * <p>
 * 由 {@link TokenRefreshInterceptor} 在请求开始时写入、请求结束时清除。
 * 一定要清除：Tomcat 线程会被复用，不清的话下一个请求会读到上一个用户。
 */
public final class UserHolder {

    private static final ThreadLocal<LoginUser> HOLDER = new ThreadLocal<>();

    private UserHolder() {
    }

    /** 当前用户，未登录时为 null。用于登录可选的接口。 */
    public static LoginUser get() {
        return HOLDER.get();
    }

    /** 当前用户，未登录时抛 401。用于必须登录的接口。 */
    public static LoginUser require() {
        LoginUser user = HOLDER.get();
        if (user == null) {
            throw new BizException(CommonErrorCode.UNAUTHORIZED);
        }
        return user;
    }

    static void set(LoginUser user) {
        HOLDER.set(user);
    }

    static void remove() {
        HOLDER.remove();
    }
}
