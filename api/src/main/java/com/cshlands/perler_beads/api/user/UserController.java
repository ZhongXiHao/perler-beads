package com.cshlands.perler_beads.api.user;

import com.cshlands.perler_beads.api.common.auth.BearerToken;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.common.auth.PublicApi;
import com.cshlands.perler_beads.api.common.auth.UserHolder;
import com.cshlands.perler_beads.api.common.page.PageQuery;
import com.cshlands.perler_beads.api.common.page.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
class UserController {

    private static final String PHONE_REGEX = "^1[3-9]\\d{9}$";

    private final UserService userService;
    private final FollowService followService;

    UserController(UserService userService, FollowService followService) {
        this.userService = userService;
        this.followService = followService;
    }

    /** 发送登录验证码。 */
    @PublicApi
    @PostMapping("/user/code")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void sendCode(@Valid @RequestBody SendCodeRequest request) {
        userService.sendCode(request.phone());
    }

    /** 验证码登录，未注册的手机号自动注册。 */
    @PublicApi
    @PostMapping("/user/login")
    LoginResponse login(@Valid @RequestBody LoginRequest request) {
        return new LoginResponse(userService.login(request.phone(), request.code()));
    }

    /** 当前登录用户。 */
    @GetMapping("/user/me")
    LoginUser me() {
        return UserHolder.require();
    }

    /** 退出登录，删除 token 对应的登录态。 */
    @PostMapping("/user/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest request) {
        userService.logout(BearerToken.resolve(request));
    }

    /** 获取指定用户的公开信息（昵称、头像、简介、粉丝数、关注数），并标记当前登录用户是否已关注。 */
    @PublicApi
    @GetMapping("/users/{id}")
    UserInfoVO getInfo(@PathVariable("id") Long userId) {
        return userService.getInfo(userId);
    }

    @PutMapping("/users/{id}/follow")
    FansVO follow(@PathVariable("id") Long followeeId) {
        return followService.follow(followeeId);
    }

    /** 取关，幂等：没关注过也返回 200。 */
    @DeleteMapping("/users/{id}/follow")
    FansVO unfollow(@PathVariable("id") Long followeeId) {
        return followService.unfollow(followeeId);
    }

    @PublicApi
    @GetMapping("/users/{id}/followees")
    PageResult<UserFollowedVO> getFollowedUsers(
            @PathVariable("id") Long userId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        return followService.getFollowedUsers(userId, PageQuery.of(page, size));
    }

    @PublicApi
    @GetMapping("/users/{id}/fans")
    PageResult<UserFollowedVO> getFans(
            @PathVariable("id") Long userId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        return followService.getFans(userId, PageQuery.of(page, size));
    }

    @GetMapping("/users/{id}/common-follows")
    List<UserFollowedVO> getCommonFollowedUsers(@PathVariable("id") Long userId) {
        return followService.getCommonFollowedUsers(userId);
    }

    record SendCodeRequest(@NotBlank @Pattern(regexp = PHONE_REGEX, message = "手机号格式不正确") String phone) {
    }

    record LoginRequest(
            @NotBlank @Pattern(regexp = PHONE_REGEX, message = "手机号格式不正确") String phone,
            @NotBlank @Pattern(regexp = "^\\d{6}$", message = "验证码是 6 位数字") String code) {
    }

    record LoginResponse(String token) {
    }
}
