package com.cshlands.perler_beads.api.user;

record UserInfoVO(
        Long id,
        String nickName,
        String icon,
        String introduce,
        Integer fanCount,
        Integer followeeCount,
        boolean followed
) {
    static UserInfoVO fromRow(UserInfoRow row, boolean followed) {
        return new UserInfoVO(
                row.id(),
                row.nickName(),
                row.icon(),
                row.introduce(),
                row.fanCount(),
                row.followeeCount(),
                followed
        );
    }
}
