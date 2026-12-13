package com.cshlands.perler_beads.api.shop;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 修改店铺资料的请求，整体覆盖。
 */
record UpdateShopRequest(
        @NotBlank(message = "名字不能为空")
        @Size(max = 64, message = "名字不能超过 64 个字")
        String name,

        @Size(max = 9, message = "最多 9 张图片")
        List<@NotBlank(message = "图片地址不能为空") String> images,

        @Size(max = 64, message = "商圈不能超过 64 个字")
        String area, // 不传为空字符串

        @Size(max = 255, message = "地址不能超过 255 个字")
        String address, // 不传为空字符串

        @NotNull(message = "经度不能为空")
        Double x,

        @NotNull(message = "纬度不能为空")
        Double y,

        @NotNull(message = "人均价格不能为空")
        @PositiveOrZero(message = "人均价格不能为负数")
        Integer avgPrice,

        // 只检查格式，不要求结束晚于开始：18:00-02:00 表示营业到第二天
        @Pattern(regexp = "^$|^([01]\\d|2[0-3]):[0-5]\\d-([01]\\d|2[0-3]):[0-5]\\d$",
                message = "营业时间格式应为 10:00-22:00")
        String openHours // 不传为空字符串
) {
    UpdateShopRequest {
        // 用 strip 不用 trim：trim 去不掉全角空格
        name = name == null ? null : name.strip();
        // 不用 List.copyOf：它遇到 null 元素直接抛 NPE，保留 null 让上面的 @NotBlank 给出字段级的错误
        images = images == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(images));
        area = area == null ? "" : area.strip();
        address = address == null ? "" : address.strip();
        openHours = openHours == null ? "" : openHours.strip();
    }
}
