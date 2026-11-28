package com.cshlands.perler_beads.api.pattern;

import jakarta.validation.constraints.*;

import java.util.List;

record UpdatePatternRequest(
        @NotBlank(message = "标题不能为空")
        @Size(max = 64, message = "标题不能超过 64 个字")
        String title,

        @NotNull(message = "宽度不能为空")
        @Min(value = 1, message = "宽度必须在 1 到 256 之间")
        @Max(value = 256, message = "宽度必须在 1 到 256 之间")
        Integer width,

        @NotNull(message = "高度不能为空")
        @Min(value = 1, message = "高度必须在 1 到 256 之间")
        @Max(value = 256, message = "高度必须在 1 到 256 之间")
        Integer height,

        @NotNull(message = "豆子规格不能为空")
        BeadSize beadSize,

        @NotBlank(message = "品牌不能为空")
        @Size(max = 32, message = "品牌不能超过 32 个字")
        String brand,

        @NotNull(message = "风格不能为空")
        PatternStyle style,

        @NotNull(message = "版本号不能为空")
        @Min(value = 0, message = "版本号必须是非负整数")
        Integer version,

        @NotNull(message = "调色板不能为空")
        @Size(min = 1, max = 255, message = "调色板必须有 1 到 255 种颜色")
        List<@NotNull(message = "调色板中的颜色不能为空")
        @Positive(message = "调色板中的色号 id 必须是正整数") Integer> palette,

        @NotNull(message = "网格不能为空")
        @Size(min = 1, max = 65536, message = "网格最多 65536 格")
        byte[] grid
) implements PatternRequest {
    UpdatePatternRequest {
        beadSize = beadSize == null ? BeadSize.STANDARD : beadSize;
        style = style == null ? PatternStyle.UNCATEGORIZED : style;
    }
}
