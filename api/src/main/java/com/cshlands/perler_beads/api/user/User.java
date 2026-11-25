package com.cshlands.perler_beads.api.user;

import java.time.LocalDateTime;

import lombok.Data;

/**
 * user 表。时间字段是 UTC。
 */
@Data
class User {

    private Long id;
    private String phone;
    private String nickName;
    private String icon;
    /** 0 普通用户，1 商家，见 LoginUser.ROLE_* */
    private Integer role;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
