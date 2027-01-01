package com.daquv.quvi.controller;

import com.daquv.quvi.i18n.DeploymentUiLanguage;
import com.daquv.quvi.dto.auth.UserResponseDto;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.auth.LoginSessionService;
import com.daquv.quvi.service.user.UserService;
import com.daquv.quvi.config.security.AuthContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService quviUserService;
    private final DeploymentUiLanguage deploymentUiLanguage;
    private final LoginSessionService loginSessionService;

    /** 앞단이 이 요청을 낸 web UI 로그인 세션의 id 를 싣는 헤더. */
    public static final String LOGIN_SESSION_HEADER = "X-Quvi-Login-Session";

    @GetMapping("/list")
    @PreAuthorize("hasAnyRole('UNIVERSE_ADMIN', 'SYSTEM_ADMIN', 'ACCESS_ADMIN')")
    public ResponseEntity<SuccessResponse<List<UserResponseDto>>> listUsers() {
        List<UserResponseDto> users = quviUserService.listUsers();
        return ResponseEntity.ok(SuccessResponse.success(users));
    }

    /**
     * 로그인한 본인. 브라우저 진입 계층이 session 을 세울 때 자기 행을 확인하는 자리.
     *
     * <p>계약: {@code X-Quvi-Login-Session} 을 실으면 그 로그인 세션이 쓰였다고 적고, 더 새 로그인에 밀려 끝났는지를
     * {@code loginSessionEnded} 로 답한다(AR-I28) — 앞단이 요청마다 이 행을 읽으므로 왕복을 하나 더 두지 않는다.
     */
    @GetMapping("/me")
    public ResponseEntity<SuccessResponse<UserResponseDto>> me(
            @RequestHeader(value = LOGIN_SESSION_HEADER, required = false) String loginSessionId) {
        UserResponseDto me = quviUserService.getMe();
        me.setAppliedUiLanguage(deploymentUiLanguage.appliedTo(me.getUiLanguage()).code());
        if (loginSessionId != null && !loginSessionId.isBlank()) {
            me.setLoginSessionEnded(!loginSessionService.touch(loginSessionId, me.getUserId()));
        }
        return ResponseEntity.ok(SuccessResponse.success(me));
    }

    @PostMapping("/me/ui-language")
    public ResponseEntity<SuccessResponse<Void>> updateMyUiLanguage(
            @RequestBody Map<String, String> body) {
        String userId = AuthContext.getCurrentUserId();
        quviUserService.updateMyUiLanguage(userId, body.get("uiLanguage"));
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/me/ui-theme")
    public ResponseEntity<SuccessResponse<Void>> updateMyUiTheme(
            @RequestBody Map<String, String> body) {
        String userId = AuthContext.getCurrentUserId();
        quviUserService.updateMyUiTheme(userId, body.get("uiTheme"));
        return ResponseEntity.ok(SuccessResponse.success());
    }
}
