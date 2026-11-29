package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.common.auth.UserHolder;
import com.cshlands.perler_beads.api.common.exception.BizException;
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
import java.util.Set;
import java.util.regex.Pattern;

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
        LoginUser viewer = UserHolder.get();   // 公开接口，可能为 null
        Long viewerId = viewer == null ? null : viewer.id();
        // 帖子保存的关联 id 一定指向存在过的记录（图纸只做软删除，店铺不删除，用户不删除），
        // 查不到说明数据坏了：抛异常返回 500，不能返回 null 让前端当成「没有关联」
        PatternRefVO pattern = null;
        if (row.patternId() != null) {
            pattern = requireFound(patternRefService.getRefsByIds(List.of(row.patternId()), viewerId),
                    row.patternId(), "图纸", row.id());
        }
        ShopBriefVO shop = null;
        if (row.shopId() != null) {
            shop = requireFound(shopService.getBriefByIds(List.of(row.shopId())), row.shopId(), "店铺", row.id());
        }
        UserVO author = requireFound(userService.getBriefByIds(List.of(row.userId())), row.userId(), "作者", row.id());

        //TODO: 这里的 liked 要等 Redis 里有了点赞数据再改成从 Redis 里查，先写死 false 避免报错
        boolean liked = false;
        return PostVO.fromRow(row, author, pattern, shop, liked);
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
