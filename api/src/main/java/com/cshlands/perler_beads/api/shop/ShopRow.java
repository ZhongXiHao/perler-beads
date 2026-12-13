package com.cshlands.perler_beads.api.shop;

import com.cshlands.perler_beads.api.common.auth.LoginUser;

import java.util.List;
import java.util.Objects;

record ShopRow (
        Long id,
        Long ownerId,
        String name,
        String images,
        String area,
        String address,
        double x,
        double y,
        long avgPrice,
        int score,
        String openHours
){
    /** 这个用户能不能管理这家店：是商家，而且是店主。匿名（null）和未认领的店（ownerId 为 null）都是 false。 */
    boolean isManagedBy(LoginUser user) {
        return user != null && user.isMerchant() && Objects.equals(user.id(), ownerId);
    }

    /** 图片 URL 列表，没有图片时是空列表（"".split(",") 得到的是一个空字符串）。 */
    List<String> imageList() {
        return images.isBlank() ? List.of() : List.of(images.split(","));
    }
}
