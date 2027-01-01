package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.SessionAuthenticationStrategy;
import com.daquv.quvi.dto.auth.LoginResponseDto;
import com.daquv.quvi.dto.auth.SecondFactorRequests;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.auth.ApiKeyGuard;
import com.daquv.quvi.service.auth.PasswordLogin;
import com.daquv.quvi.service.auth.AuthService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactor;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorTicket;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 2차 인증. 앞쪽 셋({@code /api/auth/second-factor/**})은 로그인의 연장이라 증표로 서고, 뒤쪽은 로그인한 사람 자신의
 * 설정이다.
 *
 * <p>{@code /api/auth/**} 는 필터 체인에서 열려 있다 — 인가는 증표가 한다. 증표 없이 코드만으로는 아무것도 열리지 않는다.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class SecondFactorController {

    private final SecondFactorService secondFactorService;
    private final SecondFactorTicket ticket;
    private final AuthService authService;
    private final AuditLogService auditLogService;
    private final ApiKeyGuard apiKeyGuard;
    private final PasswordLogin passwordLogin;

    // 2차 인증 단계는 공통 입구가 남기지 않는다 — 증표에서 막힌 요청(위조·만료·다른 단계의 증표)도 여기서 남겨야 표에 있다. 증표가 서지
    // 않았으니 행위자는 모른다.
    private String requireTicket(String challengeToken, SecondFactorTicket.Purpose purpose, BindingResult malformed,
                                 HttpServletRequest http, HttpServletResponse response) {
        // 이 단계의 줄(로그인 성공·막힘)도 앞단이 key 를 실어 불렀으면 원 단말의 출처를 단다 — 증표를 보기 전에 표시해야 증표에서
        // 막힌 줄도 그렇다. key 가 없으면 증표만으로 서고 줄은 소켓 값이다.
        AuthController.markKeyVerified(apiKeyGuard, http, response, http.getHeader("Authorization"));
        // 형식에서 거절된 단계(빈 코드·빈 증표)도 막힌 로그인으로 남긴다 — 비밀번호 단계와 같다. 증표가 서면 그 사람이고,
        // 증표가 비었거나 서지 않으면 행위자는 모른다.
        if (malformed.hasErrors()) {
            String reason = malformed.getFieldErrors().stream().findFirst()
                    .map(FieldError::getDefaultMessage)
                    .orElse(ExceptionMessage.INVALID_INPUT.getMessage());
            String userId = malformed.hasFieldErrors("challengeToken") ? null : userBehind(challengeToken, purpose);
            if (userId == null) {
                auditLogService.record(AuditLogService.ACTION_LOGIN, AuditLogService.MEANS_SECOND_FACTOR, false,
                        reason, null);
            } else {
                auditLogService.recordAs(userId, AuditLogService.ACTION_LOGIN, AuditLogService.MEANS_SECOND_FACTOR,
                        false, reason, null);
            }
            throw new BusinessException(HttpStatus.BAD_REQUEST, reason);
        }
        try {
            // 이 단계는 비밀번호 로그인의 뒷절반이다 — 끄기 전에 받은 증표가 재시작 뒤 몇 분 동안 비밀번호 로그인을 끝내지 못하게 한다.
            passwordLogin.requireEnabled();
            return ticket.requireUser(challengeToken, purpose);
        } catch (BusinessException e) {
            auditLogService.record(AuditLogService.ACTION_LOGIN, AuditLogService.MEANS_SECOND_FACTOR, false,
                    e.getMessage(), null);
            throw e;
        }
    }

    private String userBehind(String challengeToken, SecondFactorTicket.Purpose purpose) {
        try {
            return ticket.requireUser(challengeToken, purpose);
        } catch (BusinessException e) {
            return null;
        }
    }

    @PostMapping("/api/auth/second-factor/verify")
    public ResponseEntity<LoginResponseDto> verify(@Valid @RequestBody SecondFactorRequests.Verify request,
                                                   BindingResult malformed, HttpServletRequest http,
                                                   HttpServletResponse response) {
        String userId = requireTicket(request.challengeToken(), SecondFactorTicket.Purpose.VERIFY, malformed, http,
                response);
        SecondFactorService.Passed passed;
        try {
            passed = secondFactorService.verifyLogin(userId, request.otp());
        } catch (BusinessException e) {
            auditLogService.recordAs(userId, AuditLogService.ACTION_LOGIN, AuditLogService.MEANS_SECOND_FACTOR,
                    false, e.getMessage(), null);
            throw e;
        }
        User user = completeLogin(userId, passed, http);
        return ResponseEntity.ok(LoginResponseDto.builder()
                .user_id(user.getUserId()).mustChangePassword(user.getMustChangePassword()).build());
    }

    @PostMapping("/api/auth/second-factor/enroll/begin")
    public ResponseEntity<SecondFactorRequests.Provisioning> beginForLogin(
            @Valid @RequestBody SecondFactorRequests.Challenge request, BindingResult malformed,
            HttpServletRequest http, HttpServletResponse response) {
        String userId = requireTicket(request.challengeToken(), SecondFactorTicket.Purpose.ENROLL, malformed, http,
                response);
        return ResponseEntity.ok(provisioning(secondFactorService.beginEnrollment(userId)));
    }

    @PostMapping("/api/auth/second-factor/enroll/confirm")
    public ResponseEntity<SecondFactorRequests.EnrollLogin> confirmForLogin(
            @Valid @RequestBody SecondFactorRequests.Verify request, BindingResult malformed,
            HttpServletRequest http, HttpServletResponse response) {
        String userId = requireTicket(request.challengeToken(), SecondFactorTicket.Purpose.ENROLL, malformed, http,
                response);
        List<String> recoveryCodes;
        try {
            recoveryCodes = secondFactorService.confirmEnrollment(userId, request.otp());
        } catch (BusinessException e) {
            auditLogService.recordAs(userId, AuditLogService.ACTION_LOGIN, AuditLogService.MEANS_SECOND_FACTOR,
                    false, e.getMessage(), null);
            throw e;
        }
        User user = completeLogin(userId, SecondFactorService.Passed.TOTP, http);
        return ResponseEntity.ok(new SecondFactorRequests.EnrollLogin(
                user.getUserId(), user.getMustChangePassword(), recoveryCodes));
    }

    @GetMapping("/users/me/second-factor")
    public ResponseEntity<SuccessResponse<SecondFactorService.Status>> myStatus() {
        return ResponseEntity.ok(SuccessResponse.success(secondFactorService.statusOf(me())));
    }

    @PostMapping("/users/me/second-factor/begin")
    public ResponseEntity<SuccessResponse<SecondFactorRequests.Provisioning>> begin() {
        return ResponseEntity.ok(SuccessResponse.success(
                provisioning(secondFactorService.beginEnrollment(AuthContext.getCurrentUserId()))));
    }

    @PostMapping("/users/me/second-factor/confirm")
    public ResponseEntity<SuccessResponse<SecondFactorRequests.RecoveryCodes>> confirm(
            @Valid @RequestBody SecondFactorRequests.Otp request) {
        String userId = AuthContext.getCurrentUserId();
        var codes = secondFactorService.confirmEnrollment(userId, request.otp());
        return ResponseEntity.ok(SuccessResponse.success(new SecondFactorRequests.RecoveryCodes(codes)));
    }

    @PostMapping("/users/me/second-factor/disable")
    public ResponseEntity<SuccessResponse<Void>> disable(@Valid @RequestBody SecondFactorRequests.Otp request) {
        secondFactorService.disable(me(), request.otp());
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/users/me/second-factor/recovery-codes")
    public ResponseEntity<SuccessResponse<SecondFactorRequests.RecoveryCodes>> regenerate(
            @Valid @RequestBody SecondFactorRequests.Otp request) {
        var codes = secondFactorService.regenerateRecoveryCodes(AuthContext.getCurrentUserId(), request.otp());
        return ResponseEntity.ok(SuccessResponse.success(new SecondFactorRequests.RecoveryCodes(codes)));
    }

    /** 기기를 잃은 다른 사람의 2차 인증을 푼다. 푼 뒤 첫 로그인에서 필수 계정은 다시 등록하게 된다. */
    @PostMapping("/users/{userId}/second-factor/reset")
    @PreAuthorize("hasRole('ACCESS_ADMIN')")
    public ResponseEntity<SuccessResponse<Void>> reset(@PathVariable String userId) {
        // 찾은 계정으로 판정한다 — 대소문자를 가리지 않는 collation 에서는 다른 표기의 자기 id 도 이 계정을 찾는다.
        if (authService.requireExistingUser(userId).getUserId().equals(AuthContext.getCurrentUserId())) {
            throw new BusinessException(ExceptionMessage.SELF_SECOND_FACTOR_RESET_NOT_ALLOWED);
        }
        secondFactorService.reset(userId);
        return ResponseEntity.ok(SuccessResponse.success());
    }

    private User me() {
        return authService.getAuthenticatedUser(AuthContext.getCurrentUserId());
    }

    private User completeLogin(String userId, SecondFactorService.Passed passed, HttpServletRequest http) {
        User user;
        try {
            user = authService.getAuthenticatedUser(userId);
        } catch (BusinessException e) {
            // 비밀번호와 코드 사이에 만료·회수됐다 — 코드는 맞았어도 막힌 로그인이라 틀린 코드처럼 남긴다.
            auditLogService.recordAs(userId, AuditLogService.ACTION_LOGIN, AuditLogService.MEANS_SECOND_FACTOR,
                    false, e.getMessage(), null);
            throw e;
        }
        SessionAuthenticationStrategy.establish(http, user);
        auditLogService.recordAs(userId, AuditLogService.ACTION_LOGIN,
                passed == SecondFactorService.Passed.TOTP
                        ? AuditLogService.MEANS_PASSWORD_TOTP : AuditLogService.MEANS_PASSWORD_RECOVERY,
                true, null, null);
        return user;
    }

    private static SecondFactorRequests.Provisioning provisioning(SecondFactor.Provisioning p) {
        return new SecondFactorRequests.Provisioning(p.secret(), p.uri());
    }
}
