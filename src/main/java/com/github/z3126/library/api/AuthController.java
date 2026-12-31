package com.github.z3126.library.api;

import com.github.z3126.library.dto.AuthDtos.AuthResponse;
import com.github.z3126.library.dto.AuthDtos.LoginRequest;
import com.github.z3126.library.dto.AuthDtos.LogoutAllResponse;
import com.github.z3126.library.dto.AuthDtos.RegisterRequest;
import com.github.z3126.library.dto.AuthDtos.UserView;
import com.github.z3126.library.security.AuthUser;
import com.github.z3126.library.service.AuthService;
import com.github.z3126.library.service.ClientIpResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证端点：注册、登录、当前用户、登出。
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final ClientIpResolver clientIpResolver;

    public AuthController(AuthService authService, ClientIpResolver clientIpResolver) {
        this.authService = authService;
        this.clientIpResolver = clientIpResolver;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse register(@RequestBody RegisterRequest request, HttpServletRequest httpRequest) {
        return authService.register(request, clientIpResolver.resolve(httpRequest));
    }

    @PostMapping("/login")
    public AuthResponse login(@RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        return authService.login(request, clientIpResolver.resolve(httpRequest));
    }

    @GetMapping("/me")
    public UserView me(@AuthenticationPrincipal AuthUser user) {
        return authService.me(user);
    }

    /** 撤销当前请求使用的令牌；其他设备/会话签发的令牌不受影响。 */
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(Authentication authentication) {
        Object details = authentication.getDetails();
        authService.logout(details instanceof String hash ? hash : null);
    }

    /** 撤销当前用户全部令牌（所有设备/会话），返回撤销数量；本请求所用令牌也随即失效。 */
    @PostMapping("/logout-all")
    public LogoutAllResponse logoutAll(@AuthenticationPrincipal AuthUser user) {
        return authService.logoutAll(user);
    }
}
