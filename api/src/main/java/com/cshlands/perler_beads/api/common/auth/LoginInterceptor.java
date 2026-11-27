package com.cshlands.perler_beads.api.common.auth;

import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 第二层拦截器：要求必须登录，未登录抛 401（由全局异常处理转成 ProblemDetail）。
 * 公开路径使用 {@link PublicApi} 注解标注，无法自行配置的 Spring Boot 默认路径在 {@link AuthWebConfig#PUBLIC_PATHS} 中配置。
 */
class LoginInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod hm)) {
            return true;   // 静态资源、404 等，不是业务接口
        }
        if (hm.hasMethodAnnotation(PublicApi.class) || hm.getBeanType().isAnnotationPresent(PublicApi.class)) {
            return true;
        }
        UserHolder.require();
        return true;
    }
}
