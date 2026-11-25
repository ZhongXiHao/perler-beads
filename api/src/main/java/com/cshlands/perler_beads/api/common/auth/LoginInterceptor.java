package com.cshlands.perler_beads.api.common.auth;

import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 第二层拦截器：要求必须登录，未登录抛 401（由全局异常处理转成 ProblemDetail）。
 * 公开路径在 {@link AuthWebConfig} 里排除。
 */
class LoginInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        UserHolder.require();
        return true;
    }
}
