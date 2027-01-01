package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.SessionAuthenticationStrategy;
import com.daquv.quvi.dto.auth.AccountState;
import com.daquv.quvi.dto.auth.LoginRecordRequest;
import com.daquv.quvi.dto.auth.LoginRequestDto;
import com.daquv.quvi.dto.auth.LoginResponseDto;
import com.daquv.quvi.dto.auth.LoginSessionEndRequest;
import com.daquv.quvi.dto.auth.LoginSessionOpenRequest;
import com.daquv.quvi.dto.auth.LogoutRecordRequest;
import com.daquv.quvi.dto.auth.UiProbeAccountDto;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.i18n.DeploymentUiLanguage;
import com.daquv.quvi.service.user.UserService;
import com.daquv.quvi.service.auth.ApiKeyGuard;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.service.auth.AuthService;
import com.daquv.quvi.service.auth.LoginAttemptGuard;
import com.daquv.quvi.service.auth.LoginSessionService;
import com.daquv.quvi.service.auth.SystemExpiry;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private static final String BEARER_PREFIX = "Bearer ";

    /** 로그인 세션 경로가 키에서 막혔을 때 그 줄의 Target — 끝의 이름이 없는 호출(열기, 남기지 않는 끝)이 쓴다. */
    private static final String LOGIN_SESSION_TARGET = "login-session";

    private final AuthService authService;
    private final AuditLogService auditLogService;
    private final UserService quviUserService;
    private final ApiKeyGuard apiKeyGuard;
    private final SystemExpiry systemExpiry;
    private final DeploymentUiLanguage deploymentUiLanguage;
    private final LoginSessionService loginSessionService;

    // 봉투(SuccessResponse) 없이 돌려준다 — 이 class 의 다른 경로와 다른 까닭은 이것이 비밀번호 확인을 앞단에 넘기는
    // identity provider 의 입구라서다: web_quvi 밖의 외부 시스템도 이 응답({user_id, secondFactor, challengeToken})을 그대로
    // 읽고, 2차 인증 마무리(SecondFactorController#verify)도 같은 모양으로 답한다. 감싸려면 그 둘과 모든 앞단이 함께 옮겨야 한다.
    @PostMapping("/login")
    public ResponseEntity<LoginResponseDto> login(@Valid @RequestBody LoginRequestDto loginRequestDto,
                                                   BindingResult malformed,
                                                   HttpServletRequest request, HttpServletResponse response) {
        // 인증 전의 자칭 id 라 로그 줄과 Audit Log 행위자에 제어 문자가 실려 줄을 위조하지 못하게 걷는다.
        String claimedId = LoginAttemptGuard.loggable(loginRequestDto.getUserId());
        log.info("Login attempt for user: {}", claimedId);
        // 앞단이 key 를 실어 불렀으면 그 위임 헤더(원 단말의 주소)를 믿는다 — 없으면 종전처럼 소켓 값이다.
        markKeyVerified(apiKeyGuard, request, response, request.getHeader("Authorization"));

        // 형식에서 거절된 시도도 여기서 남긴다 — 공통 입구는 이 경로를 남기지 않고, 앞단의 주소별 한도는 이 거절도 실패로 센다.
        // 남기지 않으면 표에 없는 실패로 주소가 막힌다.
        if (malformed.hasErrors()) {
            String reason = malformed.getFieldErrors().stream().findFirst()
                    .map(FieldError::getDefaultMessage)
                    .orElse(ExceptionMessage.INVALID_INPUT.getMessage());
            auditLogService.recordAs(claimedId, AuditLogService.ACTION_LOGIN,
                    AuditLogService.MEANS_PASSWORD, false, reason, null);
            throw new BusinessException(HttpStatus.BAD_REQUEST, reason);
        }

        LoginResponseDto responseDto;
        try {
            responseDto = authService.login(loginRequestDto);
        } catch (RuntimeException e) {
            // 실패한 로그인이 안 남으면 시도 자체가 안 보인다. 행위자는 자칭한 신원이다 —
            // 아직 아무것도 증명되지 않았지만, 그 자리를 비우면 누가 두드렸는지 사라진다.
            auditLogService.recordAs(claimedId, AuditLogService.ACTION_LOGIN,
                    AuditLogService.MEANS_PASSWORD, false, e.getMessage(), null);
            throw e;
        }

        // 비밀번호만 통과했다 — 로그인은 2차 인증이 끝나는 자리(SecondFactorController)에서 서고 거기서 남긴다.
        // 대기 중인 걸 막힘 줄로 남기지 않는다: 정상 로그인마다 실패 줄이 생겨 실패 건수가 부푼다.
        if (responseDto.getSecondFactor() != null) {
            return ResponseEntity.ok(responseDto);
        }

        // session 에 사용자 정보 저장
        User quviUser = authService.getAuthenticatedUser(responseDto.getUser_id());
        SessionAuthenticationStrategy.establish(request, quviUser);

        auditLogService.recordAs(quviUser.getUserId(), AuditLogService.ACTION_LOGIN,
                AuditLogService.MEANS_PASSWORD, true, null, null);

        log.info("session 생성 완료: userId={}", quviUser.getUserId());

        return ResponseEntity.ok(responseDto);
    }

    /**
     * 앞단이 끝낸 로그인을 이 표에 남긴다 — OIDC 와 앞단 인증이 여기로 온다.
     *
     * <p>기록만 하고 아무것도 바꾸지 않는다. 판정은 이미 앞단이 했고, 이 홉은 그 결과를 한 표에
     * 모으는 일만 한다 — 표가 하나여야 "여기 없으면 안 일어난 것" 이 성립한다.
     *
     * <p>{@code /api/auth/**} 가 필터 체인에서 열려 있으므로 인가는 여기서 직접 건다.
     */
    @PostMapping("/login-record")
    public ResponseEntity<SuccessResponse<Void>> recordLogin(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody LoginRecordRequest request, HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        requireApiKeyOrRecord(httpRequest, httpResponse, authorization, request.userId(),
                AuditLogService.ACTION_LOGIN, request.means());
        auditLogService.recordAs(request.userId(), AuditLogService.ACTION_LOGIN, request.means(),
                request.allowed(), request.reason(), null);
        return ResponseEntity.ok(SuccessResponse.success());
    }

    /**
     * 한 사람의 계정 상태. 앞단 인증이 "quvi 에 계정이 없다" 와 "계정이 있으나 멈췄다"·"지운 계정이 막아 둔 id 다" 를 가르는
     * 자리다 — 본인 행 조회({@code /users/me})는 모두 같은 401 로 돌려주므로 거기서는 가를 수 없다.
     *
     * <p>{@link #recordLogin} 과 같은 이유로 인가는 여기서 직접 건다.
     */
    @GetMapping("/account-state")
    public ResponseEntity<SuccessResponse<AccountState>> accountState(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam String userId) {
        requireApiKey(authorization);
        return ResponseEntity.ok(SuccessResponse.success(quviUserService.accountStateOf(userId)));
    }

    /**
     * 배포의 사용 기한 — 비밀번호를 보지 않고 사람을 세우는 앞단의 문(링크 진입·앞단 인증·UI 점검)이 세우기 전에 묻는 자리다. 기한은
     * quvi-data 의 설정이라 앞단은 날짜를 모른다. 지났으면 비밀번호 로그인과 같은 {@code SYSTEM_EXPIRED} 다.
     *
     * <p>{@link #recordLogin} 과 같은 이유로 인가는 여기서 직접 건다.
     */
    @GetMapping("/system-expiry")
    public ResponseEntity<SuccessResponse<Void>> systemExpiry(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        requireApiKey(authorization);
        systemExpiry.requireNotExpired();
        return ResponseEntity.ok(SuccessResponse.success());
    }

    /**
     * 배포의 화면 언어 — 로그인 전 화면(로그인·가입·첫 설정·비밀번호 변경)은 누구인지 몰라 이 값으로 그린다. 값의 주인이 quvi 라
     * 앞단은 이 자리에서 받아 간다.
     *
     * <p>{@link #accountState} 와 같은 이유로 행위자 없이 key 로만 서고 인가는 여기서 직접 건다. 읽기뿐이다.
     */
    @GetMapping("/ui-language")
    public ResponseEntity<SuccessResponse<Map<String, String>>> deploymentUiLanguage(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        requireApiKey(authorization);
        return ResponseEntity.ok(SuccessResponse.success(Map.of("uiLanguage", deploymentUiLanguage.get().code())));
    }

    /**
     * UI 점검 문이 세울 수 있는 계정의 목록 — 문을 지키는 쪽(web_quvi)이 열쇠를 쥔 점검자에게 보여 줄 후보를 모으는 자리다.
     * 허락이 꺼져 있지 않고 지금 들어올 수 있는 계정만 오며, 허락과 역할로 문이 실제로 열어 줄지의 판정은 문 쪽이 한다.
     *
     * <p>{@link #accountState} 와 같은 이유로 행위자 없이 key 로만 서고 인가는 여기서 직접 건다. 읽기뿐이다.
     */
    @GetMapping("/ui-probe-accounts")
    public ResponseEntity<SuccessResponse<List<UiProbeAccountDto>>> uiProbeAccounts(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        requireApiKey(authorization);
        return ResponseEntity.ok(SuccessResponse.success(quviUserService.uiProbeAccounts()));
    }

    /**
     * 앞단이 끝낸 session 을 이 표에 남긴다 — session 이 앞단에 있어서 quvi-data 는 로그아웃도 만료도 보지 못한다.
     * {@link #recordLogin} 과 같은 이유로 기록만 하고 인가는 여기서 직접 건다.
     */
    @PostMapping("/logout-record")
    public ResponseEntity<SuccessResponse<Void>> recordLogout(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody LogoutRecordRequest request, HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        requireApiKeyOrRecord(httpRequest, httpResponse, authorization, request.userId(),
                AuditLogService.ACTION_LOGOUT, request.ending());
        // 앞단이 원 단말의 주소를 싣지 않은 끝(쓰지 않아 만료된 session)은 받은 요청이 없는 줄이다 — 앞단 자신의 소켓 값을 달지 않는다.
        try (AuditOrigin.Scope ignored = AuditOrigin.bindWithoutRequest(!AuditOrigin.forwardsClientIp(httpRequest))) {
            auditLogService.recordAs(request.userId(), AuditLogService.ACTION_LOGOUT, request.ending(), true, null,
                    null);
        }
        return ResponseEntity.ok(SuccessResponse.success());
    }

    /**
     * 배포가 정한 web UI 로그인 유휴 시간 — 로그인 화면이 그 시간을 미리 알리고, 로그인이 새 session 에 건다. 값의 주인이 quvi 라
     * 앞단은 이 자리에서 받아 간다. {@code idleMinutes} 가 null 이면 앞단 배포의 기본 시간이다.
     *
     * <p>{@link #accountState} 와 같은 이유로 행위자 없이 key 로만 서고 인가는 여기서 직접 건다. 읽기뿐이다.
     */
    @GetMapping("/login-idle-time")
    public ResponseEntity<SuccessResponse<Map<String, Integer>>> loginIdleTime(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        requireApiKey(authorization);
        // Map.of 는 null 값을 받지 않는다 — 비어 있음이 이 답의 뜻 하나다.
        Map<String, Integer> body = new HashMap<>();
        body.put("idleMinutes", loginSessionService.idleMinutes());
        return ResponseEntity.ok(SuccessResponse.success(body));
    }

    /**
     * 앞단이 연 web UI 로그인 세션을 센다(AR-I28). 계정당 동시 로그인 수를 넘기면 가장 오래된 것을 끝내고 그 끝을 여기서 남긴다 —
     * 끝난 browser 는 다음 요청에서 {@code /users/me} 가 알려 준다.
     */
    @PostMapping("/login-session")
    public ResponseEntity<SuccessResponse<Map<String, String>>> openLoginSession(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody LoginSessionOpenRequest request, HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        // 공통 입구가 남기지 않는 경로다 — 키에서 막힌 시도도 여기서 남기지 않으면 남의 로그인 세션을 세우려 한 것이 어디에도 없다.
        requireApiKeyOrRecord(httpRequest, httpResponse, authorization, request.userId(),
                AuditLogService.ACTION_LOGIN, LOGIN_SESSION_TARGET);
        String id = loginSessionService.open(request.userId(), request.idleSeconds(), request.replaces());
        return ResponseEntity.ok(SuccessResponse.success(Map.of("loginSessionId", id)));
    }

    /**
     * 앞단이 끝낸 web UI 로그인 세션 — 더 세지 않고, {@code ending} 이 있으면 logout 으로 남긴다. 이미 밀려나 끝난 것이면 그 끝은
     * 밀어낸 로그인이 남겼으므로 다시 남기지 않는다. {@link #recordLogout} 과 같은 이유로 인가는 여기서 직접 건다.
     */
    @PostMapping("/login-session/end")
    public ResponseEntity<SuccessResponse<Void>> endLoginSession(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody LoginSessionEndRequest request, HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        requireApiKeyOrRecord(httpRequest, httpResponse, authorization, request.userId(),
                AuditLogService.ACTION_LOGOUT, request.ending() != null ? request.ending() : LOGIN_SESSION_TARGET);
        boolean pushedOut = loginSessionService.close(request.loginSessionId(), request.userId());
        if (!pushedOut && request.ending() != null) {
            try (AuditOrigin.Scope ignored = AuditOrigin.bindWithoutRequest(!AuditOrigin.forwardsClientIp(httpRequest))) {
                auditLogService.recordAs(request.userId(), AuditLogService.ACTION_LOGOUT, request.ending(), true, null,
                        null);
            }
        }
        return ResponseEntity.ok(SuccessResponse.success());
    }

    // 이 경로들은 공통 입구가 남기지 않는다(자기 자리에서 남긴다) — 키에서 막힌 요청도 여기서 남기지 않으면 표 어디에도 없다.
    // 남이 로그인 줄을 써 넣으려 한 시도가 바로 "누가 무엇을 하려다 막혔나" 다. 행위자는 자칭한 신원이다.
    private void requireApiKeyOrRecord(HttpServletRequest request, HttpServletResponse response, String authorization,
                                       String claimedUserId, String action, String target) {
        if (!markKeyVerified(apiKeyGuard, request, response, authorization)) {
            auditLogService.recordAs(claimedUserId, action, target, false, "API key 없음 또는 무효", null);
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }
    }

    /**
     * key 를 확인하고, 맞으면 이 요청의 위임 헤더를 믿도록 표시한다 — 이 경로는 인증 필터가 열어 두어 신원으로는 가를 수 없다.
     *
     * @return key 가 맞았는가
     */
    static boolean markKeyVerified(ApiKeyGuard apiKeyGuard, HttpServletRequest request, HttpServletResponse response,
                                   String authorization) {
        if (!keyVerified(apiKeyGuard, authorization)) {
            return false;
        }
        AuditOrigin.markKeyVerified(request, response);
        return true;
    }

    // /api/auth/** 는 필터 체인에서 열려 있어 이 검사가 이 경로들의 유일한 인가다 — 경로마다 손으로 풀지 말고 여기를 부른다.
    private void requireApiKey(String authorization) {
        if (!keyVerified(apiKeyGuard, authorization)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }
    }

    // 줄을 남기는 경로는 이쪽이다 — 확인만 하고 표시하지 않으면 그 줄은 앞단 자신의 주소와 direct 채널을 단다.
    private void requireApiKey(HttpServletRequest request, HttpServletResponse response, String authorization) {
        if (!markKeyVerified(apiKeyGuard, request, response, authorization)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }
    }

    private static boolean keyVerified(ApiKeyGuard apiKeyGuard, String authorization) {
        String token = authorization != null && authorization.startsWith(BEARER_PREFIX)
                ? authorization.substring(BEARER_PREFIX.length()) : null;
        return token != null && apiKeyGuard.verify(token).isPresent();
    }
}
