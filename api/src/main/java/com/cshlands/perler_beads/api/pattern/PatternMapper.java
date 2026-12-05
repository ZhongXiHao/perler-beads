package com.cshlands.perler_beads.api.pattern;

import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
interface PatternMapper {
    @Insert("INSERT INTO pattern (user_id, title, width, height, bead_size, brand, style, bead_count, color_count) " +
            "VALUES (#{userId}, #{title}, #{width}, #{height}, #{beadSize}, #{brand}, #{style}, #{beadCount}, #{colorCount})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(NewPattern pattern);


    int insertColors(@Param("patternId") Long patternId, @Param("colors") List<PatternColor> colors);

    int insertData(@Param("patternId") Long patternId,
                   @Param("palette") String paletteJson,
                   @Param("grid") byte[] grid);

    /** 不过滤 deleted，由 Service 判断。SQL 在 XML 里，和 selectRefsByIds 共用列名。 */
    PatternRow selectPatternById(@Param("id") Long id);

    @Select("SELECT id, user_id, title, width, height, bead_size, brand, style, bead_count, color_count, status, " +
            "publish_time, version, thumbnail_url, create_time, update_time " +
            "FROM pattern WHERE id = #{id} AND deleted = 0")
    PatternMetaRow selectPatternMetaById(@Param("id") Long id);

    @Select("SELECT favorites, ref_count FROM pattern WHERE id = #{id} AND deleted = 0")
    PatternStatRow selectPatternStatById(@Param("id") Long id);

    /** 写明列名，顺序和 PatternDataRow 一致：MyBatis 按列的位置（不是列名）传给 record 的构造器。 */
    @Select("SELECT pattern_id, palette, grid, grid_format, create_time, update_time " +
            "FROM pattern_data WHERE pattern_id = #{id}")
    PatternDataRow selectPatternDataById(@Param("id") Long id);

    /** 写明列名，顺序和 PatternColorRow 一致；color_id 和 cnt 都是整数，顺序错了不报错，只会读错值。 */
    @Select("SELECT pattern_id, color_id, cnt, create_time, update_time FROM pattern_color WHERE pattern_id = #{id}")
    List<PatternColorRow> selectPatternColorsById(@Param("id") Long id);

    /**
     * 乐观锁更新图纸元数据，不改 status。
     * <p>
     * WHERE 带上请求里的旧版本号，SET 把版本号加 1：版本号已被别人改过时匹配不到行，返回 0。
     * version + 1 也保证每次保存都一定改动这一行，内容完全没变时 update_time 照样刷新。
     * <p>
     * 最后一个条件守住「已发布的图纸不能是空图纸」：新内容为空时，只有图纸当前不是 published 状态才能保存。
     * 写在 SQL 里而不只是 Java 里，是为了挡住「检查时还是草稿、更新前刚好被发布」的并发情况。
     */
    @Update("UPDATE pattern SET title = #{pattern.title}, width = #{pattern.width}, height = #{pattern.height}, " +
            "bead_size = #{pattern.beadSize}, brand = #{pattern.brand}, style = #{pattern.style}, " +
            "bead_count = #{pattern.beadCount}, color_count = #{pattern.colorCount}, version = version + 1 " +
            "WHERE id = #{id} AND user_id = #{pattern.userId} AND version = #{pattern.version} AND deleted = 0 " +
            "AND (#{pattern.beadCount} > 0 OR status <> #{published})")
    int updatePattern(@Param("id") Long id, @Param("pattern") UpdatePattern pattern,
                      @Param("published") PatternStatus published);

    @Update("UPDATE pattern_data SET palette = #{palette}, grid = #{grid} WHERE pattern_id = #{id}")
    int updatePatternData(@Param("id") Long id,
                          @Param("palette") String paletteJson,
                          @Param("grid") byte[] grid);

    @Delete("DELETE FROM pattern_color WHERE pattern_id = #{patternId}")
    int deletePatternColors(@Param("patternId") Long patternId);

    /**
     * 状态流转：只有当前状态等于 from 时才改成 to。
     * <p>
     * 条件写「从哪个状态来」而不是「不等于目标状态」：后者对 OFF_SHELF 也成立，
     * 并发时会把刚被平台下架的图纸重新发布出去。不改 version，版本号只保护内容。
     * <p>
     * requireNonEmpty 为 true 时（发布）额外要求 bead_count > 0，挡住「检查时不为空、更新前刚被保存成空图纸」的并发情况。
     * to 是 PUBLISHED 时顺带写入首次发布时间（已有就不改），见 XML。
     */
    int updateStatus(@Param("id") Long id, @Param("userId") Long userId,
                     @Param("from") PatternStatus from, @Param("to") PatternStatus to,
                     @Param("requireNonEmpty") boolean requireNonEmpty);

    /**
     * 软删除：只把 pattern.deleted 置 1，pattern_data、pattern_color 保留。
     * 带上 deleted = 0：并发的第二个删除请求影响 0 行，图纸已是删除状态，结果不变。
     */
    @Update("UPDATE pattern SET deleted = 1 WHERE id = #{id} AND user_id = #{userId} AND deleted = 0")
    int softDelete(@Param("id") Long id, @Param("userId") Long userId);

    /** 我的图纸：某用户未删除的图纸，status 为 null 时不筛选；按 update_time、id 倒序。SQL 在 XML 里。 */
    List<PatternSummaryRow> selectMine(@Param("userId") Long userId, @Param("status") PatternStatus status,
                                       @Param("offset") int offset, @Param("limit") int limit);

    /** 和 selectMine 同一套条件的总数。 */
    long countMine(@Param("userId") Long userId, @Param("status") PatternStatus status);

    /**
     * 所有人的、指定状态且未删除的图纸，按 publish_time、id 倒序。
     * 只表达「怎么查」；「公开列表只看已发布」这条业务规则在 PatternService.listPublished 里。
     */
    List<PatternSummaryRow> selectByStatus(@Param("status") PatternStatus status,
                                           @Param("offset") int offset, @Param("limit") int limit);

    /** 和 selectByStatus 同一套条件的总数。 */
    long countByStatus(@Param("status") PatternStatus status);

    /** 按 id 批量查图纸，不过滤 deleted（帖子要区分「已删除」和「暂不可见」）。ids 不能为空。 */
    List<PatternRow> selectRefsByIds(@Param("ids") List<Long> ids);

    // ---- 计数：incrementRefCount、decrementRefCount、incrementFavorites、decrementFavorites ----
    // 四条 UPDATE 都写 update_time = update_time：update_time 是 ON UPDATE CURRENT_TIMESTAMP，任何一列的值变了
    // MySQL 都会自动刷新它。计数不是图纸的内容，update_time 只表示内容或状态最近一次修改：
    // 否则被收藏、被引用的图纸会被顶到「我的图纸」（按 update_time 排序）最前面，元数据缓存里的 updateTime 也会和库里不一致。

    /** 帖子引用图纸：图纸必须是 status 状态（帖子传 PUBLISHED）、未删除；requiredAuthorId 不为 null 时还要求是该作者的图纸。SQL 在 XML 里。 */
    int incrementRefCount(@Param("patternId") long patternId, @Param("status") PatternStatus status,
                          @Param("requiredAuthorId") Long requiredAuthorId);

    /** 帖子删除时释放引用：不看图纸状态（撤回、删除后也要减），减到 0 为止。 */
    @Update("UPDATE pattern SET ref_count = ref_count - 1, update_time = update_time WHERE id = #{patternId} AND ref_count > 0")
    int decrementRefCount(@Param("patternId") long patternId);

    /** 收藏：只能收藏已发布的图纸，草稿和平台下架的图纸不允许收藏。 */
    @Update("UPDATE pattern SET favorites = favorites + 1, update_time = update_time WHERE id = #{patternId} AND status = #{status} AND deleted = 0")
    int incrementFavorites(@Param("patternId") long patternId, @Param("status") PatternStatus status);

    /** 取消收藏：不看图纸状态，撤回、下架、删除后的图纸也能取消收藏。 */
    @Update("UPDATE pattern SET favorites = favorites - 1, update_time = update_time WHERE id = #{patternId} AND favorites > 0")
    int decrementFavorites(@Param("patternId") long patternId);

    /** 按 id 批量查这个状态、未删除的图纸（热门榜一页），顺序不保证。ids 不能为空。 */
    List<PatternSummaryRow> selectPatternsByIds(@Param("ids") List<Long> ids, @Param("status") PatternStatus status);

    /** 重建热门榜：按 id 分批扫描这个状态、未删除的图纸，只查算分要用的列。afterId 传上一批最后一个 id，第一批传 0。 */
    @Select("SELECT id, favorites, ref_count, publish_time, create_time FROM pattern "
            + "WHERE status = #{status} AND deleted = 0 AND id > #{afterId} ORDER BY id LIMIT #{limit}")
    List<PatternScoreRow> selectScoreRowsAfter(@Param("status") PatternStatus status, @Param("afterId") long afterId,
                                               @Param("limit") int limit);
}
