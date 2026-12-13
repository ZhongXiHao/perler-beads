package com.cshlands.perler_beads.api.upload;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 检查请求里的图片地址。只返回结果不抛异常：调用方各自用自己模块的错误码。
 */
public final class ImageValidation {
    private static final Pattern IMAGE_URL =
            Pattern.compile("^/api/uploads/\\d{4}/\\d{2}/[0-9a-f]{32}\\.(jpg|png|webp)$");

    private ImageValidation() {
    }

    /** 检查图片地址列表是否合法且唯一 */
    public static ImageValidationResult checkImageUrls(List<String> images) {
        Set<String> uniqueUrls = new HashSet<>(images.size());
        for (String url : images) {
            // 验前缀和格式（/api/uploads/yyyy/MM/32 位十六进制.扩展名），不检查文件是否真的存在
            if (!IMAGE_URL.matcher(url).matches()) {
                return new ImageValidationResult(false, "图片地址不合法：" + url);
            }
            // 验证图片地址的唯一性
            if (!uniqueUrls.add(url)) {
                return new ImageValidationResult(false, "图片地址重复：" + url);
            }
        }
        return new ImageValidationResult(true, null);
    }
}
