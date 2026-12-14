package com.cshlands.perler_beads.api.voucher;

import com.cshlands.perler_beads.api.common.page.PageQuery;
import com.cshlands.perler_beads.api.common.page.PageResult;
import com.cshlands.perler_beads.api.shop.ShopService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
class VoucherService {
    private final ShopService shopService;
    private final VoucherMapper voucherMapper;

    /** 店铺在售的券。已结束的秒杀券不返回，还没开始的返回。 */
    PageResult<VoucherVO> getVouchers(long shopId, PageQuery query) {
        shopService.requireExists(shopId);
        // 只取一次时间：两条 SQL 各取一次的话，正好有券在中间结束时 items 和 total 对不上
        Instant now = Instant.now();
        List<VoucherVO> vouchers = voucherMapper.selectOnSaleByShopId(shopId, now, query.offset(), query.size())
                .stream().map(VoucherVO::from).toList();
        return new PageResult<>(vouchers, voucherMapper.countOnSaleByShopId(shopId, now));
    }
}
