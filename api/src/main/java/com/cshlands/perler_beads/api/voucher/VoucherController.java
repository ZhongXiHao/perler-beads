package com.cshlands.perler_beads.api.voucher;

import com.cshlands.perler_beads.api.common.auth.PublicApi;
import com.cshlands.perler_beads.api.common.page.PageQuery;
import com.cshlands.perler_beads.api.common.page.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
class VoucherController {
    private final VoucherService voucherService;

    @PublicApi
    @GetMapping("/shops/{id}/vouchers")
    PageResult<VoucherVO> getVouchers(
            @PathVariable long id,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        return voucherService.getVouchers(id, PageQuery.of(page, size));
    }
}
