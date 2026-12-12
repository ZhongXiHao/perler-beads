package com.cshlands.perler_beads.api.user;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/** 给其他模块用的关注关系查询。单独一个 public 类，不把 FollowService 整个公开（和图纸模块的 PatternRefService 同一个思路）。 */
@Component
@RequiredArgsConstructor
public class FollowQuery {
    private final FollowMapper followMapper;

    /** userId 的所有粉丝 id，不分页、不保证顺序；没有粉丝返回空列表。 */
    public List<Long> getFanIds(long userId) {
        return followMapper.selectAllFanIds(userId);
    }

    /**
     * candidateIds 中 userId 关注了的那些人，一次 IN 查询。传入空集合直接返回空集合，避免生成非法的 IN ()。
     * <p>
     * 关注列表、粉丝列表用它算 followed，读 Feed 时用它过滤已取关的作者。
     */
    public Set<Long> filterFollowed(long userId, Collection<Long> candidateIds) {
        if (candidateIds == null || candidateIds.isEmpty()) {
            return Set.of();
        }
        return followMapper.selectFollowedIn(userId, candidateIds);
    }
}
