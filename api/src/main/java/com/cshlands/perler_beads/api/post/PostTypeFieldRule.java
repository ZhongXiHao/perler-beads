package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.common.exception.BizException;

enum PostTypeFieldRule {
    REQUIRED, OPTIONAL, FORBIDDEN;

    /**
     * 不满足时抛 POST_FIELDS_INVALID，detail 里带上字段名和类型。
     */
    void check(Object value, String fieldLabel, PostType type) {
        switch (this) {
            case REQUIRED -> {
                if (value == null)
                    throw new BizException(PostErrorCode.POST_FIELDS_INVALID, type.label() + "必须关联" + fieldLabel);
            }
            case FORBIDDEN -> {
                if (value != null)
                    throw new BizException(PostErrorCode.POST_FIELDS_INVALID, type.label() + "不能关联" + fieldLabel);
            }
            case OPTIONAL -> {
            }
        }
    }
}
