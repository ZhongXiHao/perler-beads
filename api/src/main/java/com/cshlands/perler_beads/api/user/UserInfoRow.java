package com.cshlands.perler_beads.api.user;

record UserInfoRow(
        Long id,
        String nickName,
        String icon,
        String introduce,
        Integer fanCount,
        Integer followeeCount,
        Long infoUserId
) {
}
