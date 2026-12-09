package com.cshlands.perler_beads.api.user;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;

/** FollowService.sortAndLimit：Redis 里的 id 是字符串，要按数字排序再截断。不连数据库。 */
class FollowServiceSortTest {

    @Test
    void sortsNumericallyNotLexically() {
        // 按字符串排是 10、100、9
        assertThat(FollowService.sortAndLimit(Set.of("9", "100", "10"))).containsExactly(9L, 10L, 100L);
    }

    @Test
    void keepsTheSmallestLimitIds() {
        Set<String> ids = LongStream.rangeClosed(1, 150).mapToObj(String::valueOf).collect(Collectors.toCollection(HashSet::new));

        List<Long> result = FollowService.sortAndLimit(ids);

        assertThat(result).hasSize(FollowService.COMMON_FOLLOWS_LIMIT);
        assertThat(result.get(0)).isEqualTo(1L);
        assertThat(result.get(FollowService.COMMON_FOLLOWS_LIMIT - 1)).isEqualTo((long) FollowService.COMMON_FOLLOWS_LIMIT);
    }

    @Test
    void emptyIsEmpty() {
        assertThat(FollowService.sortAndLimit(Set.of())).isEmpty();
    }
}
