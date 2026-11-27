package com.cshlands.perler_beads.api.user;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Select;

@Mapper
interface UserMapper {

    @Select("SELECT id, phone, nick_name, icon, role, create_time, update_time FROM user WHERE phone = #{phone}")
    User selectByPhone(String phone);

    @Insert("INSERT INTO user (phone, nick_name, icon, role) VALUES (#{phone}, #{nickName}, #{icon}, #{role})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(User user);

    /** 注册时建一行默认的 user_info，与 user 一对一。 */
    @Insert("INSERT INTO user_info (user_id) VALUES (#{userId})")
    int insertInfo(long userId);

    @Select("SELECT id, phone, nick_name, icon, role, create_time, update_time FROM user WHERE id = #{id}")
    User selectById(Long id);
}
