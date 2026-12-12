package com.cshlands.perler_beads.api.user;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** 给其他模块用的关注关系查询。单独一个 public 类，不把 FollowService 整个公开（和图纸模块的 PatternRefService 同一个思路）。 */
@Component
@RequiredArgsConstructor
public class FollowQuery {
    private final FollowMapper followMapper;

    /** userId 的所有粉丝 id，不分页、不保证顺序；没有粉丝返回空列表。 */
    public List<Long> getFanIds(long userId) {
        return followMapper.selectAllFanIds(userId);
    }
}
