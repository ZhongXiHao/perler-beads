package com.cshlands.perler_beads.api.common.auth;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 注册登录相关的两层拦截器。路径都不含 context-path（/api）。
 */
@Configuration
class AuthWebConfig implements WebMvcConfigurer {

    /**
     * 不需要登录的路径。默认所有接口都要登录，公开接口要在这里显式加上，
     * 这样新接口忘了配置时是「多拦了」而不是「漏拦了」。
     */
    static final String[] PUBLIC_PATHS = {
            "/user/code",
            "/user/login",
            "/error",
    };

    private final LoginSessions sessions;

    AuthWebConfig(LoginSessions sessions) {
        this.sessions = sessions;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new TokenRefreshInterceptor(sessions))
                .addPathPatterns("/**")
                .order(0);
        registry.addInterceptor(new LoginInterceptor())
                .addPathPatterns("/**")
                .excludePathPatterns(PUBLIC_PATHS)
                .order(1);
    }
}
