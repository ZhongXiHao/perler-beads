package com.cshlands.perler_beads.api.common.auth;

import java.util.Map;

/**
 * 当前登录用户，登录时写进 Redis Hash，请求进来时由拦截器读出放进 {@link UserHolder}。
 * <p>
 * 只放渲染页面头部和做权限判断需要的字段，不放手机号等敏感信息。
 *
 * @param role 0 普通用户，1 商家，对应 user.role
 */
public record LoginUser(long id, String nickName, String icon, int role) {

    public static final int ROLE_USER = 0;
    public static final int ROLE_MERCHANT = 1;

    public boolean isMerchant() {
        return role == ROLE_MERCHANT;
    }

    /** 转成 Redis Hash 的字段，值都是字符串。 */
    public Map<String, String> toHash() {
        return Map.of(
                "id", Long.toString(id),
                "nickName", nickName,
                "icon", icon,
                "role", Integer.toString(role));
    }

    /** 从 Redis Hash 还原；hash 为空（token 不存在或已过期）时返回 null。 */
    public static LoginUser fromHash(Map<Object, Object> hash) {
        if (hash == null || hash.isEmpty()) {
            return null;
        }
        return new LoginUser(
                Long.parseLong((String) hash.get("id")),
                (String) hash.get("nickName"),
                (String) hash.get("icon"),
                Integer.parseInt((String) hash.get("role")));
    }
}
