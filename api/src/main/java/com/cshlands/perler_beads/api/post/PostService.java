package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.common.auth.UserHolder;
import com.cshlands.perler_beads.api.common.exception.BizException;
import com.cshlands.perler_beads.api.common.page.PageQuery;
import com.cshlands.perler_beads.api.common.page.PageResult;
import com.cshlands.perler_beads.api.pattern.PatternRefService;
import com.cshlands.perler_beads.api.pattern.PatternRefVO;
import com.cshlands.perler_beads.api.shop.ShopBriefVO;
import com.cshlands.perler_beads.api.shop.ShopService;
import com.cshlands.perler_beads.api.user.UserService;
import com.cshlands.perler_beads.api.user.UserVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
    private final PatternRefService patternRefService;
    private final ShopService shopService;
    private final PostMapper postMapper;
    private final UserService userService;

    private static final Pattern IMAGE_URL =
            Pattern.compile("^/api/uploads/\\d{4}/\\d{2}/[0-9a-f]{32}\\.(jpg|png|webp)$");

    PostVO getDetail(long postId) {
        PostRow row = postMapper.selectById(postId);
        if (row == null || row.deleted() != 0) {
            throw new BizException(PostErrorCode.POST_NOT_FOUND);
        }
        return toVOs(List.of(row), currentUserIdOrNull()).getFirst();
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

        // TODO: 5. 事务提交后再加进热门榜（afterCommit）
        return getDetail(post.getId());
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
        // TODO: 事务提交后（afterCommit）从热门榜移除，并删除 post:liked:{id}
    }

    /** 最新帖子列表，type、authorId 为 null 时不按它筛选。 */
    PageResult<PostVO> list(PageQuery query, PostType type, Long authorId) {
        List<PostRow> rows = postMapper.selectByUserIdAndType(authorId, type, query.offset(), query.size());
        return new PageResult<>(toVOs(rows, currentUserIdOrNull()), postMapper.countByUserIdAndType(authorId, type));
    }

    /**
     * 批量补全作者、图纸卡片、店铺，保持 rows 的顺序。每种关联数据只查一次，不对每个帖子单独查（避免 N+1）。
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
        return rows.stream().map(row -> {
            UserVO author = requireFound(authors, row.userId(), "作者", row.id());
            PatternRefVO pattern = row.patternId() == null ? null : requireFound(patterns, row.patternId(), "图纸", row.id());
            ShopBriefVO shop = row.shopId() == null ? null : requireFound(shops, row.shopId(), "店铺", row.id());
            // TODO: liked 等 Redis 里有了点赞数据，再改成用一次 pipeline 查完整页，先写死 false
            boolean liked = false;
            return PostVO.fromRow(row, author, pattern, shop, liked);
        }).toList();
    }

    /** 取出某一列关联 id，去掉 null（没有关联）和重复。 */
    private static Set<Long> collectIds(List<PostRow> rows, Function<PostRow, Long> column) {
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
