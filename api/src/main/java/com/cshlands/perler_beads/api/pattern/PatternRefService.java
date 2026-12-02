package com.cshlands.perler_beads.api.pattern;

import com.cshlands.perler_beads.api.common.transaction.AfterCommit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 图纸模块对其他模块的入口（目前是帖子引用图纸）。图纸模块的其他类都是 package-private，其他模块只能通过这里访问。
 */
@Service
@RequiredArgsConstructor
public class PatternRefService {
    private final PatternMapper patternMapper;
    private final PatternHotRank patternHotRank;

    /**
     * 按 id 批量查帖子里的图纸卡片，用一次 IN 查询避免 N+1。可见性规则同图纸详情，按传入的访问者计算：
     * <ul>
     *     <li>{@link PatternRefState#VISIBLE}：访问者能看到这张图纸，卡片字段都有值</li>
     *     <li>{@link PatternRefState#HIDDEN}：图纸未删除，但访问者看不到（被作者撤回成草稿、平台下架），只有 id</li>
     *     <li>{@link PatternRefState#DELETED}：图纸已软删除，只有 id</li>
     * </ul>
     * 图纸只做软删除，所以库里存在的 id 一定有结果；<b>库里不存在的 id 不在返回结果里</b>，
     * 说明引用方存了一个从来不存在的图纸 id（数据坏了），由调用方决定怎么处理。
     * 传入空集合或 null 时直接返回空 Map，也避免生成非法的 IN ()。
     *
     * @param ids      图纸 id，可以有重复
     * @param viewerId 访问者 id，null 表示匿名访问
     * @return 图纸 id → 图纸卡片
     */
    public Map<Long, PatternRefVO> getRefsByIds(Collection<Long> ids, Long viewerId) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        List<PatternRow> rows = patternMapper.selectRefsByIds(List.copyOf(new LinkedHashSet<>(ids)));
        return rows.stream().collect(Collectors.toMap(PatternRow::id, row -> toRef(row, viewerId)));
    }

    private static PatternRefVO toRef(PatternRow row, Long viewerId) {
        if (PatternVisibility.canView(row, viewerId)) {
            return PatternRefVO.visible(row);
        }
        // 先确认看不到，再区分原因：已删除的图纸 canView 也是 false，只看 canView 会把它当成 HIDDEN
        return PatternRefVO.unavailable(row.id(), row.deleted() != 0 ? PatternRefState.DELETED : PatternRefState.HIDDEN);
    }

    /**
     * 帖子引用图纸：被引用数加 1。只能引用已发布、未删除的图纸。
     * <p>
     * 条件写在 UPDATE 里而不是先查后改：发帖前的检查和这次更新之间，图纸可能刚被撤回或删除，真正决定结果的是 UPDATE 的条件。
     * 计数由 MySQL 按当前值加 1，并发引用不会丢失更新。
     * <p>
     * <b>必须在调用方的事务里调用</b>（这里不开事务，也不能改成 REQUIRES_NEW）：插入帖子失败时，计数要一起回滚。
     * 更新会锁住这一行图纸直到调用方的事务提交，并发的撤回、删除会等发帖提交后再执行。
     * 引用成功时注册「事务提交后重新计算热门分数」，回滚时不算；不在事务里调用会抛 IllegalStateException。
     *
     * @param patternId        被引用的图纸 id
     * @param requiredAuthorId 不为 null 时还要求图纸是这个用户的（「发布图纸」类型只能引用自己的图纸）；null 表示不限作者
     * @return true 表示引用成功；false 表示图纸不存在、未发布（草稿或平台下架）、已删除，或不是 requiredAuthorId 的图纸，
     * 计数没有变化，调用方应拒绝这次引用
     */
    public boolean addReference(long patternId, Long requiredAuthorId) {
        // 「只能引用已发布的图纸」这条业务规则放在这里，SQL 不写死状态编码
        boolean added = patternMapper.incrementRefCount(patternId, PatternStatus.PUBLISHED, requiredAuthorId) == 1;
        // 在 post 调用增加 ref 后，pattern 要自行更新热度
        if (added) {
            AfterCommit.run("更新图纸 " + patternId + " 的热门分数",
                    () -> patternHotRank.addOrUpdatePatternScore(patternId));
        }
        return added;
    }

    /**
     * 帖子删除时释放引用：被引用数减 1。
     * <p>
     * 不看图纸状态：图纸被撤回、平台下架或删除后，删除引用它的帖子也要减，否则计数会永久偏大。减到 0 为止，不会变成负数。
     * <p>
     * <b>必须在调用方的事务里调用</b>，并且只在帖子确实从未删除变成已删除时调用一次（删帖的 UPDATE 影响 1 行时），
     * 否则并发的重复删除会把计数减两次。
     * 计数确实减了 1 时注册「事务提交后重新计算热门分数」；图纸已不是已发布时，算分会把它从榜单移除而不是写入。
     *
     * @param patternId 帖子引用的图纸 id
     */
    public void removeReference(long patternId) {
        // 在 post 调用删除 ref 后，pattern 要自行更新热度
        boolean removed = patternMapper.decrementRefCount(patternId) == 1;
        if (removed) {
            AfterCommit.run("更新图纸 " + patternId + " 的热门分数",
                    () -> patternHotRank.addOrUpdatePatternScore(patternId));
        }
    }
}
