package com.daquv.quvi.config.security;

import com.daquv.quvi.fixture.AccountRows;
import org.junit.jupiter.api.BeforeEach;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.user.DeletedUserIdService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ActorRoles;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.auth.ApiKeyGuard;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;

import java.time.LocalDateTime;
import java.util.Optional;

import static com.daquv.quvi.fixture.TestConstants.*;
import static com.daquv.quvi.fixture.Present.of;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/**
 * Purpose: invariant — REST API key 인증의 핵심 contract — REST 시스템 갈래의
 *          "API key + X-Quvi-User-Id impersonation" 검증.
 *          잠그는 invariant:
 *            (1) Authorization 헤더 형식 게이트: 없음 / non-Bearer / JWT (3-segment) → null
 *                (다른 strategy 가 처리하도록 양보)
 *            (2) 키가 유효하지 않으면 → null
 *            (3) 단일 API key 종류 — `X-Quvi-User-Id` 헤더 *필수* (null/blank → null), 헤더가
 *                가리키는 user 가 DB 에 *존재* 해야 함 (per-user 모드), principal = acting user
 *            (4) 2-segment token (`a.b`) 은 API key 로 처리 (3-segment JWT 와 구분)
 *
 *          키 한 장이 유효한지의 판정(DB 상태·서명·last_used_at)은 {@code ApiKeyGuardTest} 소관.
 *
 * Rule: AR-A4, AR-A7, AR-C18, AR-I3, AR-I16, AR-I24
 */
@ExtendWith(MockitoExtension.class)
public class ApiKeyAuthenticationStrategyTest {

    @Mock
    private ApiKeyGuard apiKeyGuard;

    @Mock
    private UserRepository quviUserRepository;

    @Mock
    private HttpServletRequest request;

    @Mock
    private DeletedUserIdService deletedUserIds;

    @Mock
    private SettingService settingService;

    @Mock
    private ConsoleHopKey consoleHopKey;

    private ApiKeyAuthenticationStrategy strategy;

    @BeforeEach
    void rolesFromTheStore() {
        strategy = strategyWithDefaultUniverse(null);
        // 콘솔 입구가 아닌 REST 경로 — 매처가 서블릿 경로를 읽는다.
        lenient().when(request.getServletPath()).thenReturn("/nl2sql");
    }

    @Test
    public void testAuthenticate_NoAuthHeader_ReturnsNull() {
        when(request.getHeader("Authorization")).thenReturn(null);

        Authentication result = strategy.authenticate(request);

        assertThat(result).isNull();
    }

    @Test
    public void testAuthenticate_NoBearerPrefix_ReturnsNull() {
        when(request.getHeader("Authorization")).thenReturn("Basic abc123");

        Authentication result = strategy.authenticate(request);

        assertThat(result).isNull();
    }

    @Test
    public void testAuthenticate_JwtToken_ReturnsNull() {
        when(request.getHeader("Authorization")).thenReturn("Bearer " + JWT_TOKEN);

        Authentication result = strategy.authenticate(request);

        assertThat(result).isNull();
        verifyNoInteractions(apiKeyGuard);
    }

    @Test
    public void testAuthenticate_KeyRejected_ReturnsNull() {
        when(request.getHeader("Authorization")).thenReturn("Bearer " + API_KEY_VALUE);
        when(apiKeyGuard.verify(API_KEY_VALUE)).thenReturn(Optional.empty());

        Authentication result = strategy.authenticate(request);

        assertThat(result).isNull();
    }

    @Test
    public void testAuthenticate_NoActingUserHeader_ReturnsNull() {
        when(request.getHeader("Authorization")).thenReturn("Bearer " + API_KEY_VALUE);
        when(request.getHeader("X-Quvi-User-Id")).thenReturn(null);
        when(apiKeyGuard.verify(API_KEY_VALUE)).thenReturn(Optional.of(ApiKeyFixtures.createApiKey()));

        Authentication result = strategy.authenticate(request);

        assertThat(result).isNull();
    }

    @Test
    public void testAuthenticate_BlankActingUser_ReturnsNull() {
        when(request.getHeader("Authorization")).thenReturn("Bearer " + API_KEY_VALUE);
        when(request.getHeader("X-Quvi-User-Id")).thenReturn("   ");
        when(apiKeyGuard.verify(API_KEY_VALUE)).thenReturn(Optional.of(ApiKeyFixtures.createApiKey()));

        Authentication result = strategy.authenticate(request);

        assertThat(result).isNull();
    }

    @Test
    public void testAuthenticate_DeletedActingUser_DoesNotStandAsVirtualCustomer() {
        // incident 2026-10-21(#2278): 기본 범위가 있는 배포는 미등록 id 를 가상 customer 로 세우는데, 지워진 id 까지 세우면
        // 남은 보고서·대화 기록을 그 id 로 다시 연다.
        strategy = strategyWithDefaultUniverse(1L);
        when(request.getHeader("Authorization")).thenReturn("Bearer " + API_KEY_VALUE);
        when(request.getHeader("X-Quvi-User-Id")).thenReturn(ACTING_USER_ID);
        when(apiKeyGuard.verify(API_KEY_VALUE)).thenReturn(Optional.of(ApiKeyFixtures.createApiKey()));
        when(quviUserRepository.findLive(ACTING_USER_ID)).thenReturn(Optional.empty());
        when(deletedUserIds.isBlocked(ACTING_USER_ID)).thenReturn(true);

        assertThat(strategy.authenticate(request)).isNull();
    }

    @Test
    public void testAuthenticate_StoppedActingUser_DoesNotStandAsVirtualCustomer() {
        // 만료·회수된 계정을 없는 사람과 같은 길로 보내면 기본 범위가 있는 배포에서 역할 없는 가상 customer 로 다시 들어온다.
        strategy = strategyWithDefaultUniverse(1L);
        User revoked = UserFixtures.createUser(ACTING_USER_ID);
        AccountRows.revokeAt(revoked, LocalDateTime.now());
        User expired = UserFixtures.createUser(ACTING_USER_ID);
        AccountRows.expireAt(expired, LocalDateTime.now().minusMinutes(1));
        when(request.getHeader("Authorization")).thenReturn("Bearer " + API_KEY_VALUE);
        when(request.getHeader("X-Quvi-User-Id")).thenReturn(ACTING_USER_ID);
        when(apiKeyGuard.verify(API_KEY_VALUE)).thenReturn(Optional.of(ApiKeyFixtures.createApiKey()));

        when(quviUserRepository.findLive(ACTING_USER_ID)).thenReturn(Optional.of(revoked));
        assertThat(strategy.authenticate(request)).isNull();
        when(quviUserRepository.findLive(ACTING_USER_ID)).thenReturn(Optional.of(expired));
        assertThat(strategy.authenticate(request)).isNull();
    }

    @Test
    public void testAuthenticate_ActingUserNotFound_ReturnsNull() {
        when(request.getHeader("Authorization")).thenReturn("Bearer " + API_KEY_VALUE);
        when(request.getHeader("X-Quvi-User-Id")).thenReturn(ACTING_USER_ID);
        when(apiKeyGuard.verify(API_KEY_VALUE)).thenReturn(Optional.of(ApiKeyFixtures.createApiKey()));
        when(quviUserRepository.findLive(ACTING_USER_ID)).thenReturn(Optional.empty());

        Authentication result = strategy.authenticate(request);

        assertThat(result).isNull();
    }

    @Test
    public void testAuthenticate_ValidKey_ReturnsAuthWithActingUser() {
        ApiKey apiKey = ApiKeyFixtures.createApiKey();
        User actingUser = UserFixtures.createUser(ACTING_USER_ID);

        when(request.getHeader("Authorization")).thenReturn("Bearer " + API_KEY_VALUE);
        when(request.getHeader("X-Quvi-User-Id")).thenReturn(ACTING_USER_ID);
        when(apiKeyGuard.verify(API_KEY_VALUE)).thenReturn(Optional.of(apiKey));
        when(quviUserRepository.findLive(ACTING_USER_ID)).thenReturn(Optional.of(actingUser));

        Authentication result = of(strategy.authenticate(request), "API 키 인증 결과");

        QuviUserDetails details = (QuviUserDetails) result.getPrincipal();
        assertThat(details.getUserId()).isEqualTo(ACTING_USER_ID);
    }

    @Test
    public void testAuthenticate_OneDotToken_ProcessedAsApiKey() {
        String oneDotToken = "part1.part2";
        when(request.getHeader("Authorization")).thenReturn("Bearer " + oneDotToken);
        when(apiKeyGuard.verify(oneDotToken)).thenReturn(Optional.empty());

        Authentication result = strategy.authenticate(request);

        // token was processed (not skipped as JWT)
        assertThat(result).isNull();
        verify(apiKeyGuard).verify(oneDotToken);
    }

    private ApiKeyAuthenticationStrategy strategyWithDefaultUniverse(Long defaultUniverseId) {
        lenient().when(settingService.deploymentDefaultUniverseId()).thenReturn(defaultUniverseId);
        // 행위자 판정은 실제 UserRoleService 가 한다 — 이 테스트들의 사람은 역할이 없다.
        UserRoleService userRoleService = ActorRoles.over(quviUserRepository, deletedUserIds, settingService);
        return new ApiKeyAuthenticationStrategy(apiKeyGuard, userRoleService, consoleHopKey);
    }
}
