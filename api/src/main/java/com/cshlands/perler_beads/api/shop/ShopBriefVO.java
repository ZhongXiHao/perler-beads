package com.cshlands.perler_beads.api.shop;

/**
 * 店铺卡片：其他模块（如帖子的探店打卡）引用店铺时展示的最少信息。
 *
 * @param area 商圈，如「五角场」
 */
public record ShopBriefVO(
        Long id,
        String name,
        String area
) {
}
