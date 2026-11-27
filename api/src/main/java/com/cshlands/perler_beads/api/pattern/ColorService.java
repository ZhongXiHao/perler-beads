package com.cshlands.perler_beads.api.pattern;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
class ColorService {
    private final ColorMapper colorMapper;

    public List<ColorVO> getColors(String brand, Integer series) {
        return colorMapper.selectByBrand(brand, series);
    }

    public List<ColorVO> getColorsByIds(List<Integer> colorIds) {
        return colorMapper.selectByIds(colorIds);
    }
}
