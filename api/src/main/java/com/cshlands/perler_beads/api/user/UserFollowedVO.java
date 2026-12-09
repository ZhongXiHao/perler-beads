package com.cshlands.perler_beads.api.user;

record UserFollowedVO(
        Long id,
        String nickName,
        String icon,
        boolean followed
) {
}
