package com.cshlands.perler_beads.api.shop;

import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.common.auth.UserHolder;
import com.cshlands.perler_beads.api.common.exception.BizException;
import com.cshlands.perler_beads.api.common.page.PageQuery;
import com.cshlands.perler_beads.api.common.page.PageResult;
import com.cshlands.perler_beads.api.shop.ShopGeo.NearbyShop;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 店铺：详情、附近的店，以及给其他模块用的批量查询。
 */
@Service
@RequiredArgsConstructor
public class ShopService {
    private static final Logger log = LoggerFactory.getLogger(ShopService.class);

    /** 附近的店的搜索半径，单位米。 */
    private static final int DEFAULT_RADIUS = 5_000;
    private static final int MAX_RADIUS = 50_000;

    private final ShopMapper shopMapper;
    private final ShopGeo shopGeo;

    /**
     * 按 id 批量查店铺卡片，用一次 IN 查询避免 N+1。
     * <p>
     * 返回 id → 店铺；查不到的 id 不在结果里，缺失怎么处理由调用方决定（发帖时是参数错误，展示时是数据坏了）。
     * 传入空集合时直接返回空 Map，也避免生成非法的 IN ()。
     */
    public Map<Long, ShopBriefVO> getBriefByIds(Collection<Long> shopIds) {
        if (shopIds == null || shopIds.isEmpty()) {
            return Map.of();
        }
        return shopMapper.selectBriefByIds(List.copyOf(new LinkedHashSet<>(shopIds))).stream()
                .collect(Collectors.toMap(ShopBriefVO::id, s -> s));
    }

    /** 店铺详情。 */
    ShopVO get(long id) {
        ShopRow row = shopMapper.selectById(id);
        if (row == null) {
            throw new BizException(ShopErrorCode.SHOP_NOT_FOUND);
        }
        return ShopVO.of(row, row.isManagedBy(UserHolder.get()));
    }

    /**
     * 附近的店，由近到远。
     *
     * @param x      经度
     * @param y      纬度
     * @param radius 半径，单位米，null 时用默认值
     */
    PageResult<ShopDistanceVO> getNearby(double x, double y, Integer radius, PageQuery query) {
        if (!ShopGeo.isValidCoordinate(x, y)) {
            throw new BizException(ShopErrorCode.SHOP_COORDINATE_INVALID);
        }
        int radiusMeters = radius == null ? DEFAULT_RADIUS : radius;
        if (radiusMeters < 1 || radiusMeters > MAX_RADIUS) {
            throw new BizException(ShopErrorCode.SHOP_RADIUS_INVALID);
        }

        List<NearbyShop> all = shopGeo.search(x, y, radiusMeters);
        List<NearbyShop> page = all.stream().skip(query.offset()).limit(query.size()).toList();
        return new PageResult<>(toDistanceVOs(page), all.size());
    }

    /** 一次 IN 查询补全店铺资料。IN 不保证顺序，按传入的顺序（由近到远）组装。 */
    private List<ShopDistanceVO> toDistanceVOs(List<NearbyShop> nearby) {
        if (nearby.isEmpty()) {
            return List.of();
        }
        Map<Long, ShopRow> rows = shopMapper.selectByIds(nearby.stream().map(NearbyShop::id).toList()).stream()
                .collect(Collectors.toMap(ShopRow::id, row -> row));
        LoginUser viewer = UserHolder.get();
        List<ShopDistanceVO> vos = new ArrayList<>(nearby.size());
        for (NearbyShop shop : nearby) {
            ShopRow row = rows.get(shop.id());
            if (row == null) {
                // GEO 是 MySQL 的副本，可能是旧的：跳过这一家，不能让整页失败
                log.warn("{} 里的店铺 {} 在数据库中不存在", ShopGeo.GEO_KEY, shop.id());
                continue;
            }
            vos.add(ShopDistanceVO.of(row, Math.round(shop.distance()), row.isManagedBy(viewer)));
        }
        return vos;
    }
}
