package com.cshlands.perler_beads.api.shop;

record ShopRow (
        Long id,
        Long ownerId,
        String name,
        String images,
        String area,
        String address,
        double x,
        double y,
        long avgPrice,
        int score,
        String openHours
){
}
