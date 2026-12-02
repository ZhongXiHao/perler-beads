package com.cshlands.perler_beads.api.upload;

/**
 * 上传结果。
 *
 * @param url 访问地址（相对路径，带 /api），前端直接放进 img 的 src，发帖时原样放进 images
 */
record UploadedImageVO(
        String url
) {
}
