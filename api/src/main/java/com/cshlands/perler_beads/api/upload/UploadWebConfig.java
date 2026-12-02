package com.cshlands.perler_beads.api.upload;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Path;

/**
 * 把 /uploads/** 映射到上传目录，作为静态资源公开访问（LoginInterceptor 只拦 Controller 方法，静态资源直接放行）。
 * 路径穿越（../、%2e%2e）由 Spring 的资源处理器挡住，访问目录也是 404，不会列出文件。
 */
@Configuration
class UploadWebConfig implements WebMvcConfigurer {
    private final Path root;

    UploadWebConfig(@Value("${perler.upload.dir}") String dir) {
        this.root = resolveRoot(dir);
    }

    /**
     * 配置的目录转成绝对路径。相对路径按启动时的工作目录算：用 mvn spring-boot:run 启动是 api/uploads，
     * 用 jar 启动是执行命令的目录，部署时用 UPLOAD_DIR 指定绝对路径。
     */
    static Path resolveRoot(String dir) {
        return Path.of(dir).toAbsolutePath().normalize();
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // 目录地址必须以 / 结尾，否则最后一级会被当成文件名
        registry.addResourceHandler("/uploads/**").addResourceLocations(root.toUri() + "/");
    }
}
