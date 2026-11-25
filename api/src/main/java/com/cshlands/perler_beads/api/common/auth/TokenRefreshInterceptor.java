package com.cshlands.perler_beads.api.common.auth;

import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 第一层拦截器，拦截所有请求：有有效 token 就把用户放进 {@link UserHolder} 并续期，没有也放行。
 * <p>
 * 和 {@link LoginInterceptor} 分开的原因：公开接口（如图纸列表）也要续期、也要知道当前是谁
 * （比如显示「我是否已收藏」），但不能要求必须登录。
 */
class TokenRefreshInterceptor implements HandlerInterceptor {

    private final LoginSessions sessions;

    TokenRefreshInterceptor(LoginSessions sessions) {
        this.sessions = sessions;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String token = BearerToken.resolve(request);
        if (token != null) {
            LoginUser user = sessions.touch(token);
            if (user != null) {
                UserHolder.set(user);
            }
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception ex) {
        UserHolder.remove();
    }
}
