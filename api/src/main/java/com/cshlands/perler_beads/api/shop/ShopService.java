package com.cshlands.perler_beads.api.shop;

import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.common.auth.UserHolder;
import com.cshlands.perler_beads.api.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 店铺：详情，以及给其他模块用的批量查询。
 */
@Service
@RequiredArgsConstructor
public class ShopService {
    private final ShopMapper shopMapper;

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

    /** 店铺详情。mine 的条件和写操作的鉴权一致（是商家，而且是这家店的店主），匿名和未认领的店都是 false。 */
    ShopVO get(long id) {
        ShopRow row = shopMapper.selectById(id);
        if (row == null) {
            throw new BizException(ShopErrorCode.SHOP_NOT_FOUND);
        }

        LoginUser viewer = UserHolder.get();
        boolean mine = viewer != null && viewer.isMerchant() && Objects.equals(viewer.id(), row.ownerId());
        return ShopVO.of(row, mine);
    }
}
