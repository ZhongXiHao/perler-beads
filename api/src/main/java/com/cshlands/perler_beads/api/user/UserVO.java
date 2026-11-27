package com.cshlands.perler_beads.api.user;

public record UserVO(
        Long id,
        String nickName,
        String icon
) {
    static UserVO fromUser(User user) {
        return new UserVO(user.getId(), user.getNickName(), user.getIcon());
    }
}
