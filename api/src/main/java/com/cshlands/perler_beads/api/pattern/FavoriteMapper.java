package com.cshlands.perler_beads.api.pattern;

import org.apache.ibatis.annotations.*;

import java.util.Collection;
import java.util.List;

@Mapper
interface FavoriteMapper {
    @Insert("INSERT IGNORE INTO favorite (user_id, pattern_id) VALUES (#{userId}, #{patternId})")
    int insertFavorite(@Param("userId") Long userId, @Param("patternId") Long patternId);

    @Delete("DELETE FROM favorite WHERE pattern_id = #{patternId} AND user_id = #{userId}")
    int deleteFavorite(@Param("userId") Long userId, @Param("patternId") Long patternId);

    List<PatternFavoriteRow> selectFavoritesByUserId(@Param("userId") Long userId, @Param("offset") int offset, @Param("limit") int limit);

    long countFavorites(@Param("userId") Long userId);

    @Select("SELECT EXISTS (SELECT 1 FROM favorite WHERE user_id = #{userId} AND pattern_id = #{patternId})")
    boolean exists(@Param("userId") Long userId, @Param("patternId") Long patternId);

    /** 这些图纸里该用户收藏过的 id。patternIds 不能为空，userId 不能为 null。 */
    List<Long> selectFavoritedPatternIds(@Param("userId") Long userId, @Param("patternIds") Collection<Long> patternIds);
}
