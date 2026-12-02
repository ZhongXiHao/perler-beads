package com.cshlands.perler_beads.api.upload;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/uploads")
@RequiredArgsConstructor
class UploadController {
    private final UploadService uploadService;

    /**
     * 上传一张图片（multipart/form-data，字段名 file），返回 201 和访问地址。需要登录。
     * 不是 JPEG / PNG / WebP 或没有文件时 400 UPLOAD_FILE_INVALID；超过 5MB 时框架返回 413。
     */
    @PostMapping("/images")
    @ResponseStatus(HttpStatus.CREATED)
    UploadedImageVO uploadImage(@RequestParam(required = false) MultipartFile file) {
        return uploadService.uploadImage(file);
    }
}
