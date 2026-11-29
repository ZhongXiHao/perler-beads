package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.common.exception.BizException;
import com.cshlands.perler_beads.api.common.mybatis.CodeEnum;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

@Accessors(fluent = true)
@RequiredArgsConstructor
enum PostType implements CodeEnum {
    //            编码  显示名      图纸                  店铺                  最少图片  图纸必须是自己的
    PATTERN_SHARE(1, "发布图纸", PostTypeFieldRule.REQUIRED, PostTypeFieldRule.FORBIDDEN, 0, true),
    SHOWCASE(2, "晒成品", PostTypeFieldRule.OPTIONAL, PostTypeFieldRule.FORBIDDEN, 1, false),
    SHOP_VISIT(3, "探店打卡", PostTypeFieldRule.OPTIONAL, PostTypeFieldRule.REQUIRED, 0, false);

    // 字段顺序就是构造器参数顺序（@RequiredArgsConstructor），和上面常量的列一一对应，不要调换
    @Getter
    private final int code;
    @Getter
    private final String label;
    private final PostTypeFieldRule patternRule;
    private final PostTypeFieldRule shopRule;
    private final int minImages;
    @Getter
    private final boolean patternMustBeOwn;

    /**
     * 检查这种类型的字段组合，不满足时抛 POST_FIELDS_INVALID。
     */
    void checkFields(Long patternId, Long shopId, int imageCount) {
        patternRule.check(patternId, "图纸", this);
        shopRule.check(shopId, "店铺", this);
        if (imageCount < minImages) {
            throw new BizException(PostErrorCode.POST_FIELDS_INVALID,
                    label + "至少需要 " + minImages + " 张图片");
        }
    }
}