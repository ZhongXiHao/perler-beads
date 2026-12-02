package com.cshlands.perler_beads.api.pattern;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface FavoriteMapper {
    @Insert("INSERT IGNORE INTO favorite (user_id, pattern_id) VALUES (#{userId}, #{patternId})")
    int insertFavorite(@Param("userId") Long userId, @Param("patternId") Long patternId);
}
