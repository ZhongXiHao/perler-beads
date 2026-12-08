package com.cshlands.perler_beads.api.user;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class FollowService {
    private final FollowMapper followMapper;

}
