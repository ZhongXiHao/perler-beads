package com.cshlands.perler_beads.api.user;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface FollowMapper {

    /** 用唯一索引判断用户是否已关注指定用户。 */
    @Select("SELECT EXISTS(SELECT 1 FROM follow WHERE user_id = #{userId} AND follow_user_id = #{followeeId})")
    boolean isFollowed(@Param("userId") Long userId, @Param("followeeId") Long followeeId);

    @Insert("INSERT IGNORE INTO follow (user_id, follow_user_id) VALUES (#{userId}, #{followeeId})")
    int insert(@Param("userId") Long userId, @Param("followeeId") Long followeeId);
}
