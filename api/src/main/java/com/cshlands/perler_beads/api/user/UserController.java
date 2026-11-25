package com.cshlands.perler_beads.api.user;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.cshlands.perler_beads.api.common.auth.BearerToken;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.common.auth.UserHolder;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

@RestController
@RequestMapping("/user")
class UserController {

    private static final String PHONE_REGEX = "^1[3-9]\\d{9}$";

    private final UserService userService;

    UserController(UserService userService) {
        this.userService = userService;
    }

    /** 发送登录验证码。 */
    @PostMapping("/code")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void sendCode(@Valid @RequestBody SendCodeRequest request) {
        userService.sendCode(request.phone());
    }

    /** 验证码登录，未注册的手机号自动注册。 */
    @PostMapping("/login")
    LoginResponse login(@Valid @RequestBody LoginRequest request) {
        return new LoginResponse(userService.login(request.phone(), request.code()));
    }

    /** 当前登录用户。 */
    @GetMapping("/me")
    LoginUser me() {
        return UserHolder.require();
    }

    /** 退出登录，删除 token 对应的登录态。 */
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest request) {
        userService.logout(BearerToken.resolve(request));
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
