package com.cshlands.perler_beads.api.user;

import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
interface UserMapper {

    @Select("SELECT id, phone, nick_name, icon, role, create_time, update_time FROM user WHERE phone = #{phone}")
    User selectByPhone(String phone);

    @Insert("INSERT INTO user (phone, nick_name, icon, role) VALUES (#{phone}, #{nickName}, #{icon}, #{role})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(User user);

    /**
     * 注册时建一行默认的 user_info，与 user 一对一。
     */
    @Insert("INSERT INTO user_info (user_id) VALUES (#{userId})")
    int insertInfo(long userId);

    List<User> selectByIds(@Param("userIds") List<Long> userIds);

    @Select("SELECT u.id, u.nick_name AS nickName, u.icon, i.introduce, i.fans AS fanCount, i.followee AS followeeCount, i.user_id AS infoUserId " +
            "FROM user u LEFT JOIN user_info i ON u.id = i.user_id WHERE u.id = #{userId}")
    UserInfoRow selectInfoById(@Param("userId") Long userId);

    @Select("SELECT EXISTS(SELECT 1 FROM user WHERE id = #{userId})")
    boolean existsById(@Param("userId") Long userId);

    @Update("UPDATE user_info SET followee = followee + 1 WHERE user_id = #{userId}")
    int incrementFolloweeCount(@Param("userId") Long userId);

    @Update("UPDATE user_info SET fans = fans + 1 WHERE user_id = #{userId}")
    int incrementFanCount(@Param("userId") Long userId);

    /** 减 1 带 followee > 0：UNSIGNED 列减成负数会报错。 */
    @Update("UPDATE user_info SET followee = followee - 1 WHERE user_id = #{userId} AND followee > 0")
    int decrementFolloweeCount(@Param("userId") Long userId);

    @Update("UPDATE user_info SET fans = fans - 1 WHERE user_id = #{userId} AND fans > 0")
    int decrementFanCount(@Param("userId") Long userId);

    @Select("SELECT fans FROM user_info WHERE user_id = #{userId}")
    Integer countFans(@Param("userId") Long userId);
}
