package com.cshlands.perler_beads.api.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * ShopService.getBriefByIds，用种子数据里的店铺 1~5，只读不写。
 */
@SpringBootTest
class ShopServiceIntegrationTest {

    @Autowired
    private ShopService shopService;

    @Test
    void returnsBriefsOfExistingShops() {
        Map<Long, ShopBriefVO> shops = shopService.getBriefByIds(List.of(1L, 3L));

        assertThat(shops).containsOnlyKeys(1L, 3L);
        assertThat(shops.get(1L)).isEqualTo(new ShopBriefVO(1L, "豆趣拼豆体验馆（五角场店）", "五角场"));
        assertThat(shops.get(3L).name()).isEqualTo("方格子拼豆工坊");
    }

    @Test
    void missingIdsAreLeftOut() {
        assertThat(shopService.getBriefByIds(List.of(2L, 999_999L))).containsOnlyKeys(2L);
    }

    @Test
    void duplicateIdsAreQueriedOnce() {
        assertThat(shopService.getBriefByIds(List.of(4L, 4L, 4L))).containsOnlyKeys(4L);
    }

    @Test
    void emptyInputReturnsEmptyMap() {
        assertThat(shopService.getBriefByIds(List.of())).isEmpty();
        assertThat(shopService.getBriefByIds(null)).isEmpty();
    }
}
