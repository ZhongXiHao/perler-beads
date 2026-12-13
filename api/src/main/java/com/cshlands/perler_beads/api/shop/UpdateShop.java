package com.cshlands.perler_beads.api.shop;

/** 修改店铺的 SQL 参数。ownerId 用在 WHERE 里，不会修改店主。 */
record UpdateShop(
        long id,
        long ownerId,
        String name,
        String images,
        String area,
        String address,
        Double x,
        Double y,
        Integer avgPrice,
        String openHours
) {
    static UpdateShop fromRequest(long shopId, long ownerId, UpdateShopRequest request) {
        return new UpdateShop(
                shopId,
                ownerId,
                request.name(),
                String.join(",", request.images()),
                request.area(),
                request.address(),
                request.x(),
                request.y(),
                request.avgPrice(),
                request.openHours()
        );
    }
}
