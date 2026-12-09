package com.cshlands.perler_beads.api.user;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;
import java.util.Set;

@Mapper
interface FollowMapper {

    /** 用唯一索引判断用户是否已关注指定用户。 */
    @Select("SELECT EXISTS(SELECT 1 FROM follow WHERE user_id = #{userId} AND follow_user_id = #{followeeId})")
    boolean isFollowed(@Param("userId") Long userId, @Param("followeeId") Long followeeId);

    @Insert("INSERT IGNORE INTO follow (user_id, follow_user_id) VALUES (#{userId}, #{followeeId})")
    int insert(@Param("userId") Long userId, @Param("followeeId") Long followeeId);

    /** 删除关注关系（物理删除，follow 表没有软删除），返回影响行数：0 表示本来就没关注。 */
    @Delete("DELETE FROM follow WHERE user_id = #{userId} AND follow_user_id = #{followeeId}")
    int delete(@Param("userId") Long userId, @Param("followeeId") Long followeeId);

    /** userId 关注的人，最近关注的在前（follow.id 倒序，id 唯一，翻页不重不漏）。 */
    @Select("SELECT follow_user_id FROM follow WHERE user_id = #{userId} " +
            "ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}")
    List<Long> selectFolloweeIds(@Param("userId") Long userId, @Param("offset") int offset, @Param("limit") int limit);

    /** 和 selectFolloweeIds 同一个条件；只有一个条件，注解里也没法共用 <sql>，条件变多时改成 XML 再抽出来。 */
    @Select("SELECT COUNT(*) FROM follow WHERE user_id = #{userId}")
    int countFollowees(@Param("userId") Long userId);

    /** candidateIds 中 userId 关注了的那些人（一次 IN 查询）。candidateIds 不能为空，否则生成非法的 IN ()，由 Service 先判断。 */
    Set<Long> selectFollowedIn(@Param("userId") Long userId, @Param("candidateIds") Collection<Long> candidateIds);

    /** userId 的粉丝，最近关注的在前（follow.id 倒序），走索引。 */
    @Select("SELECT user_id FROM follow WHERE follow_user_id = #{userId} ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}")
    List<Long> selectFanIds(@Param("userId") Long userId, @Param("offset") int offset, @Param("limit") int limit);

    /** 和 selectFanIds 同一个条件；只有一个条件，注解里也没法共用 <sql>，条件变多时改成 XML 再抽出来。 */
    @Select("SELECT COUNT(*) FROM follow WHERE follow_user_id = #{userId}")
    int countFans(@Param("userId") Long userId);

}
