package com.cshlands.perler_beads.api.common.page;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PageQueryTest {

    @Test
    void defaultsWhenMissing() {
        assertThat(PageQuery.of(null, null)).isEqualTo(new PageQuery(1, PageQuery.DEFAULT_SIZE));
    }

    @Test
    void pageBelowOneBecomesOne() {
        assertThat(PageQuery.of(0, 10).page()).isEqualTo(1);
        assertThat(PageQuery.of(-5, 10).page()).isEqualTo(1);
    }

    @Test
    void sizeBelowOneUsesDefault() {
        assertThat(PageQuery.of(1, 0).size()).isEqualTo(PageQuery.DEFAULT_SIZE);
    }

    @Test
    void sizeAboveMaxIsCapped() {
        assertThat(PageQuery.of(1, 100_000).size()).isEqualTo(PageQuery.MAX_SIZE);
        assertThat(PageQuery.of(1, PageQuery.MAX_SIZE).size()).isEqualTo(PageQuery.MAX_SIZE);
    }

    @Test
    void offsetIsZeroBased() {
        assertThat(PageQuery.of(1, 20).offset()).isZero();
        assertThat(PageQuery.of(3, 20).offset()).isEqualTo(40);
    }

    @Test
    void hugePageDoesNotOverflow() {
        // 不加上限时 (85899345 - 1) * 50 溢出成 -96
        for (int page : new int[] {85_899_345, Integer.MAX_VALUE}) {
            PageQuery query = PageQuery.of(page, PageQuery.MAX_SIZE);
            assertThat(query.offset()).isPositive();
            assertThat(query.offset() + query.size() - 1).isPositive();
        }
    }
}
