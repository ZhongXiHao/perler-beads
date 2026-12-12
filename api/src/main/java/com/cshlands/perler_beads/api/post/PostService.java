package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.common.auth.UserHolder;
import com.cshlands.perler_beads.api.common.exception.BizException;
import com.cshlands.perler_beads.api.common.page.PageQuery;
import com.cshlands.perler_beads.api.common.page.PageResult;
import com.cshlands.perler_beads.api.common.page.ScrollQuery;
import com.cshlands.perler_beads.api.common.page.ScrollResult;
import com.cshlands.perler_beads.api.common.transaction.AfterCommit;
import com.cshlands.perler_beads.api.pattern.PatternRefService;
import com.cshlands.perler_beads.api.pattern.PatternRefVO;
import com.cshlands.perler_beads.api.shop.ShopBriefVO;
import com.cshlands.perler_beads.api.shop.ShopService;
import com.cshlands.perler_beads.api.user.FollowQuery;
import com.cshlands.perler_beads.api.user.UserService;
import com.cshlands.perler_beads.api.user.UserVO;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
class PostService {
    private static final Logger log = LoggerFactory.getLogger(PostService.class);

    private final PatternRefService patternRefService;
    private final ShopService shopService;
    private final PostMapper postMapper;
    private final UserService userService;
    private final StringRedisTemplate stringRedisTemplate;
    private final PostHotRank postHotRank;
    private final PostFeed postFeed;
    private final FollowQuery followQuery;

    private static final Pattern IMAGE_URL =
            Pattern.compile("^/api/uploads/\\d{4}/\\d{2}/[0-9a-f]{32}\\.(jpg|png|webp)$");

    /** 点赞明细：{@code post:liked:{postId}} → ZSET，member 是用户 id，score 是点赞时间戳（毫秒）。 */
    static final String LIKED_KEY_PREFIX = "post:liked:";
    /** 点赞用户列表最多返回几个。 */
    private static final int MAX_LIKERS = 5;

    PostVO getDetail(long postId) {
        return toVOs(List.of(requirePost(postId)), currentUserIdOrNull()).getFirst();
    }

    @Transactional
    PostVO create(NewPostRequest request) {
        long userId = UserHolder.require().id();
        PostType type = request.type();

        // 1. 不查库的检查：字段组合、图片地址格式
        type.checkFields(request.patternId(), request.shopId(), request.images().size());
        checkImageUrls(request.images());

        // 2. 店铺存在（只读）
        if (request.shopId() != null && shopService.getBriefByIds(List.of(request.shopId())).isEmpty()) {
            throw new BizException(PostErrorCode.POST_SHOP_INVALID);
        }

        // 3. 引用图纸：检查和加计数是同一条 UPDATE，没有「检查完又被撤回」的空隙
        if (request.patternId() != null) {
            Long requiredAuthorId = type.patternMustBeOwn() ? userId : null;
            if (!patternRefService.addReference(request.patternId(), requiredAuthorId)) {
                throw new BizException(PostErrorCode.POST_PATTERN_INVALID,
                        type.patternMustBeOwn() ? "只能分享自己已发布的图纸" : "引用的图纸不存在或未发布");
            }
        }
        // 4. 插入帖子；这之后抛的任何异常都会让第 3 步一起回滚
        NewPost post = NewPost.fromRequest(request, userId);
        postMapper.insert(post);

        // 5. 事务提交后再加进热门榜：在事务里写的话，事务回滚后榜单里就多了一个不存在的帖子
        AfterCommit.run("更新帖子 " + post.getId() + " 的热门分数", () -> postHotRank.addOrUpdatePostScore(post.getId()));
        PostVO detail = getDetail(post.getId());

        // 6. 同样在提交后推送到粉丝的收件箱。score 用库里的 create_time，和帖子显示的时间一致
        AfterCommit.run("推送帖子 " + post.getId() + " 到作者 " + userId + " 的粉丝收件箱",
                () -> postFeed.pushToFans(userId, detail.id(), detail.createTime()));
        return detail;
    }

    /**
     * 软删除帖子，并释放它引用的图纸（被引用数减 1），两步在同一个事务里。重复删除返回 404，理由同图纸的删除。
     * <p>
     * 先 UPDATE 再 SELECT，和图纸的 loadForWrite（先查再改）相反：UPDATE 拿到行锁之后才有第一次查询，
     * 读到的一定是最新状态；先查的话，影响 0 行后再查一次读到的是事务里的旧快照，分不清是不是刚被别人删了。
     * 代价是不是作者的请求也会锁住这一行，直到事务结束。
     */
    @Transactional
    void delete(long postId) {
        long userId = UserHolder.require().id();
        int affected = postMapper.softDelete(postId, userId);
        PostRow row = postMapper.selectById(postId);
        if (affected == 0) {
            // 帖子对所有人可见，不需要隐藏它的存在：没删除就只可能是因为不是作者
            throw new BizException(row == null || row.deleted() != 0
                    ? PostErrorCode.POST_NOT_FOUND
                    : PostErrorCode.POST_FORBIDDEN);
        }
        // 走到这里说明是这次请求把帖子从未删除变成已删除，并发的重复删除到不了这里，计数不会减两次。
        // 计数已经是 0 时不再减，照常删除成功；抛异常时帖子的删除也一起回滚
        if (row.patternId() != null) {
            patternRefService.removeReference(row.patternId());
        }
        // 事务提交之后再清理：在事务里清理的话，事务回滚后帖子还在，点赞记录和热门分数却没了
        AfterCommit.run("从热门榜移除帖子 " + postId, () -> postHotRank.deletePostScore(postId));
        AfterCommit.run("删除帖子 " + postId + " 的点赞记录", () -> stringRedisTemplate.delete(likedKey(postId)));
    }

    /**
     * 热门帖子榜：按 ZSET 的分数倒序取出本页 id，再批量查帖子、按榜单的顺序排列（SQL 的返回顺序不可依赖）。
     * total 是榜单里的帖子数（最多 1000），超出范围的页返回空列表，total 照常。
     * <p>
     * 榜单里可能残留刚删除的帖子（算分和删帖并发时），查询时按 deleted = 0 过滤掉，这一页会少一条。
     */
    PageResult<PostVO> getHotPosts(PageQuery query) {
        List<Long> postIds = postHotRank.getHotPostIds(query.offset(), query.size());
        if (postIds.isEmpty()) {
            return new PageResult<>(List.of(), postHotRank.getHotPostCount());
        }
        Map<Long, PostRow> posts = postMapper.selectByIds(postIds).stream()
                .collect(Collectors.toMap(PostRow::id, row -> row));
        List<PostRow> sorted = postIds.stream().map(posts::get).filter(Objects::nonNull).toList();
        return new PageResult<>(toVOs(sorted, currentUserIdOrNull()), postHotRank.getHotPostCount());
    }

    /** 最新帖子列表，type、authorId 为 null 时不按它筛选。 */
    PageResult<PostVO> list(PageQuery query, PostType type, Long authorId) {
        List<PostRow> rows = postMapper.selectByUserIdAndType(authorId, type, query.offset(), query.size());
        return new PageResult<>(toVOs(rows, currentUserIdOrNull()), postMapper.countByUserIdAndType(authorId, type));
    }

    /**
     * 关注 Feed：读收件箱的一页，去掉已删除的帖子和已取关的作者的帖子，按收件箱的顺序返回。
     * <p>
     * 过滤后 items 可能比 size 少，甚至为空，但后面还有：是否还有更多只看 minTime 是不是 0。
     */
    ScrollResult<PostVO> feed(ScrollQuery query) {
        long viewerId = UserHolder.require().id();
        FeedPage page = postFeed.readPage(viewerId, query);
        if (page.postIds().isEmpty()) {
            return new ScrollResult<>(List.of(), page.minTime(), page.nextOffset());
        }

        Map<Long, PostRow> posts = postMapper.selectByIds(page.postIds()).stream()   // SQL 里已过滤 deleted
                .collect(Collectors.toMap(PostRow::id, row -> row));
        Set<Long> followedAuthorIds = followQuery.filterFollowed(viewerId, collectIds(posts.values(), PostRow::userId));
        List<PostRow> rows = page.postIds().stream()
                .map(posts::get)
                .filter(row -> row != null && followedAuthorIds.contains(row.userId()))
                .toList();
        return new ScrollResult<>(toVOs(rows, viewerId), page.minTime(), page.nextOffset());
    }

    /**
     * 点赞，幂等。以 ZADD NX 的返回值决定要不要加计数：它是一条命令，并发的重复请求只有一个返回 true，
     * 先查后写则可能两个都认为没点过。
     * <p>
     * 不加 @Transactional：只有一条 UPDATE，而且最后要读到它之后的最新计数，不能读事务里的旧快照。
     */
    LikedVO like(long postId) {
        requirePost(postId);
        String key = likedKey(postId);
        String member = String.valueOf(UserHolder.require().id());

        Boolean added = stringRedisTemplate.opsForZSet().addIfAbsent(key, member, System.currentTimeMillis());
        if (Boolean.TRUE.equals(added)) {
            int affected;
            try {
                affected = postMapper.incrementLikeCount(postId);
            } catch (RuntimeException e) {
                compensate(e, () -> stringRedisTemplate.opsForZSet().remove(key, member));
                throw e;
            }
            if (affected == 0) {
                // 检查之后帖子被删了：撤回，不给已删除的帖子留下点赞记录
                stringRedisTemplate.opsForZSet().remove(key, member);
                throw new BizException(PostErrorCode.POST_NOT_FOUND);
            }
            // 没有事务，直接算；失败只记日志，不影响点赞的结果
            postHotRank.addOrUpdatePostScore(postId);
        }
        // 重新查一次：UPDATE 之前读到的计数是旧的，在旧值上自己加 1 在并发时也不准
        return new LikedVO(true, requirePost(postId).liked());
    }

    /**
     * 取消点赞，幂等。以 ZREM 的返回值决定要不要减计数，理由同 {@link #like}。
     * <p>
     * UPDATE 影响 0 行时不恢复 Redis 记录：它只表示计数已经是 0（和 Redis 对不上），
     * 恢复的话用户就永远取消不了。只有抛异常时才恢复，让用户可以重试。
     */
    LikedVO unlike(long postId) {
        requirePost(postId);
        String key = likedKey(postId);
        String member = String.valueOf(UserHolder.require().id());

        // 先取出点赞时间，只用来在异常时恢复；要不要减计数仍看 ZREM 的返回值
        Double score = stringRedisTemplate.opsForZSet().score(key, member);
        Long removed = stringRedisTemplate.opsForZSet().remove(key, member);
        if (removed != null && removed > 0) {
            try {
                if (postMapper.decrementLikeCount(postId) == 0) {
                    log.warn("帖子 {} 的点赞数已经是 0，但 Redis 里有用户 {} 的点赞记录", postId, member);
                }
            } catch (RuntimeException e) {
                // ZSCORE 和 ZREM 之间刚好点了赞时 score 是 null，用当前时间。
                // NX：这期间用户又点了赞的话，不覆盖
                double original = score != null ? score : System.currentTimeMillis();
                compensate(e, () -> stringRedisTemplate.opsForZSet().addIfAbsent(key, member, original));
                throw e;
            }
            postHotRank.addOrUpdatePostScore(postId);
        }
        return new LikedVO(false, requirePost(postId).liked());
    }

    /** 最早点赞的用户，最多 {@link #MAX_LIKERS} 个，按点赞时间正序。 */
    List<UserVO> listLikers(long postId) {
        requirePost(postId);
        // range 返回的是 LinkedHashSet，保持 ZSET 的顺序
        Set<String> members = stringRedisTemplate.opsForZSet().range(likedKey(postId), 0, MAX_LIKERS - 1);
        if (members == null || members.isEmpty()) {
            return List.of();
        }
        List<Long> userIds = members.stream().map(Long::valueOf).toList();
        Map<Long, UserVO> users = userService.getBriefByIds(userIds);
        return userIds.stream().map(id -> requireFound(users, id, "点赞用户", postId)).toList();
    }

    /** 数据库失败后撤回 Redis 的改动；撤回也失败时挂到原异常上，不盖掉它。 */
    private static void compensate(RuntimeException cause, Runnable undo) {
        try {
            undo.run();
        } catch (RuntimeException e) {
            cause.addSuppressed(e);
        }
    }

    private static String likedKey(long postId) {
        return LIKED_KEY_PREFIX + postId;
    }

    /** 查帖子，不存在或已删除时抛 POST_NOT_FOUND。 */
    PostRow requirePost(long postId) {
        PostRow row = postMapper.selectById(postId);
        if (row == null || row.deleted() != 0) {
            throw new BizException(PostErrorCode.POST_NOT_FOUND);
        }
        return row;
    }

    /**
     * 批量补全作者、图纸卡片、店铺、是否点过赞，保持 rows 的顺序。每种关联数据只查一次，不对每个帖子单独查（避免 N+1）。
     * <p>
     * 帖子保存的关联 id 一定指向存在过的记录（图纸只做软删除，店铺不删除，用户不删除），
     * 查不到说明数据坏了：抛异常返回 500，不能返回 null 让前端当成「没有关联」。
     *
     * @param viewerId 当前用户的 id，匿名为 null
     */
    private List<PostVO> toVOs(List<PostRow> rows, Long viewerId) {
        Map<Long, UserVO> authors = userService.getBriefByIds(collectIds(rows, PostRow::userId));
        Map<Long, PatternRefVO> patterns = patternRefService.getRefsByIds(collectIds(rows, PostRow::patternId), viewerId);
        Map<Long, ShopBriefVO> shops = shopService.getBriefByIds(collectIds(rows, PostRow::shopId));
        Set<Long> likedPostIds = findLikedPostIds(rows, viewerId);
        return rows.stream().map(row -> {
            UserVO author = requireFound(authors, row.userId(), "作者", row.id());
            PatternRefVO pattern = row.patternId() == null ? null : requireFound(patterns, row.patternId(), "图纸", row.id());
            ShopBriefVO shop = row.shopId() == null ? null : requireFound(shops, row.shopId(), "店铺", row.id());
            return PostVO.fromRow(row, author, pattern, shop, likedPostIds.contains(row.id()));
        }).toList();
    }

    /** rows 里 viewerId 点过赞的帖子 id，用一次 pipeline 查完。匿名时不查 Redis，返回空集合。 */
    private Set<Long> findLikedPostIds(List<PostRow> rows, Long viewerId) {
        if (viewerId == null || rows.isEmpty()) {
            return Set.of();
        }
        byte[] member = String.valueOf(viewerId).getBytes(StandardCharsets.UTF_8);
        // pipeline 里每条命令都返回 null，结果在最后按命令的顺序一起返回；回调本身必须返回 null
        List<Object> scores = stringRedisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (PostRow row : rows) {
                connection.zSetCommands().zScore(likedKey(row.id()).getBytes(StandardCharsets.UTF_8), member);
            }
            return null;
        });
        Set<Long> liked = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            if (scores.get(i) != null) {
                liked.add(rows.get(i).id());
            }
        }
        return liked;
    }

    /** 取出某一列关联 id，去掉 null（没有关联）和重复。 */
    private static Set<Long> collectIds(Collection<PostRow> rows, Function<PostRow, Long> column) {
        return rows.stream().map(column).filter(Objects::nonNull).collect(Collectors.toSet());
    }

    /** 公开接口用：匿名访问时返回 null。 */
    private static Long currentUserIdOrNull() {
        LoginUser user = UserHolder.get();
        return user == null ? null : user.id();
    }

    private static <T> T requireFound(Map<Long, T> byId, Long id, String what, Long postId) {
        T value = byId.get(id);
        if (value == null) {
            throw new IllegalStateException("帖子 " + postId + " 引用的" + what + "不存在，id=" + id);
        }
        return value;
    }

    private void checkImageUrls(List<String> images) {
        Set<String> uniqueUrls = new HashSet<>(images.size());
        for (String url : images) {
            // 验前缀和格式（/api/uploads/yyyy/MM/32 位十六进制.扩展名），不检查文件是否真的存在
            if (!IMAGE_URL.matcher(url).matches()) {
                throw new BizException(PostErrorCode.POST_IMAGES_INVALID, "图片地址不合法：" + url);
            }
            // 验证图片地址的唯一性
            if (!uniqueUrls.add(url)) {
                throw new BizException(PostErrorCode.POST_IMAGES_INVALID, "图片地址重复：" + url);
            }
        }
    }
}
