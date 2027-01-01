package com.daquv.quvi.config.security;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.fixture.UserFixtures;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/**
 * Purpose: invariant — `QuviAuthenticationFilter` 의 strategy chain 동작 잠금
 *          (quvi-data 가 identity provider 로서 *복수* 채널을
 *          한 filter 안에서 순차 시도: Session for web UI · API Key for system delegate).
 *          잠그는 invariant:
 *            (1) 첫 strategy 성공 → SecurityContext 에 auth 설정 후 후속 strategy *호출 안 함*
 *                (silent re-auth 차단 — 두 strategy 모두 통과 시 두 번째가 첫 번째를 덮어쓰는
 *                 사고 방지)
 *            (2) 첫 strategy null → 다음 시도 (fallback chain)
 *            (3) 모두 null → auth 설정 안 되지만 `filterChain.doFilter` 는 계속 호출 (인증 미설정
 *                이 곧 401 이 아니다 — 그 결정은 다음 단계 `@PreAuthorize` 가)
 *            (4) strategy 예외 → propagate (swallowing 금지 — config 오류가 silent 통과
 *                되면 보안 stance 무력화)
 */
@ExtendWith(MockitoExtension.class)
public class QuviAuthenticationFilterTest {

    @Mock
    private AuthenticationStrategy strategy1;

    @Mock
    private AuthenticationStrategy strategy2;

    @Mock
    private HttpServletRequest request;

    @Mock
    private HttpServletResponse response;

    @Mock
    private FilterChain filterChain;

    @Mock
    private AttributeMappingService attributeMappingService;

    @BeforeEach
    public void setUp() {
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    public void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private Authentication createAuth(User user) {
        QuviUserDetails details = new QuviUserDetails(user, UserFixtures.OPERATOR_ROLES);
        return new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities());
    }

    @Test
    public void testDoFilter_FirstStrategySucceeds_SetsAuth() throws ServletException, IOException {
        // Given
        User user = UserFixtures.createAdminUser();
        Authentication auth = createAuth(user);
        when(strategy1.authenticate(request)).thenReturn(auth);
        QuviAuthenticationFilter filter = new QuviAuthenticationFilter(List.of(strategy1, strategy2), attributeMappingService);

        // When
        filter.doFilterInternal(request, response, filterChain);

        // Then
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(auth);
    }

    @Test
    public void testDoFilter_FirstStrategySucceeds_SkipsSecond() throws ServletException, IOException {
        // Given
        User user = UserFixtures.createAdminUser();
        Authentication auth = createAuth(user);
        when(strategy1.authenticate(request)).thenReturn(auth);
        QuviAuthenticationFilter filter = new QuviAuthenticationFilter(List.of(strategy1, strategy2), attributeMappingService);

        // When
        filter.doFilterInternal(request, response, filterChain);

        // Then
        verify(strategy2, never()).authenticate(any());
    }

    @Test
    public void testDoFilter_FirstFails_TriesSecond() throws ServletException, IOException {
        // Given
        User user = UserFixtures.createCustomerUser();
        Authentication auth = createAuth(user);
        when(strategy1.authenticate(request)).thenReturn(null);
        when(strategy2.authenticate(request)).thenReturn(auth);
        QuviAuthenticationFilter filter = new QuviAuthenticationFilter(List.of(strategy1, strategy2), attributeMappingService);

        // When
        filter.doFilterInternal(request, response, filterChain);

        // Then
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(auth);
        verify(strategy1).authenticate(request);
        verify(strategy2).authenticate(request);
    }

    @Test
    public void testDoFilter_AllFail_NoAuth() throws ServletException, IOException {
        // Given
        when(strategy1.authenticate(request)).thenReturn(null);
        when(strategy2.authenticate(request)).thenReturn(null);
        QuviAuthenticationFilter filter = new QuviAuthenticationFilter(List.of(strategy1, strategy2), attributeMappingService);

        // When
        filter.doFilterInternal(request, response, filterChain);

        // Then
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    public void testDoFilter_AllFail_StillContinuesChain() throws ServletException, IOException {
        // Given
        when(strategy1.authenticate(request)).thenReturn(null);
        when(strategy2.authenticate(request)).thenReturn(null);
        QuviAuthenticationFilter filter = new QuviAuthenticationFilter(List.of(strategy1, strategy2), attributeMappingService);

        // When
        filter.doFilterInternal(request, response, filterChain);

        // Then
        verify(filterChain).doFilter(request, response);
    }

    @Test
    public void testDoFilter_Success_ContinuesChain() throws ServletException, IOException {
        // Given
        User user = UserFixtures.createAdminUser();
        Authentication auth = createAuth(user);
        when(strategy1.authenticate(request)).thenReturn(auth);
        QuviAuthenticationFilter filter = new QuviAuthenticationFilter(List.of(strategy1), attributeMappingService);

        // When
        filter.doFilterInternal(request, response, filterChain);

        // Then
        verify(filterChain).doFilter(request, response);
    }

    @Test
    public void testDoFilter_EmptyStrategies_ContinuesChain() throws ServletException, IOException {
        // Given
        QuviAuthenticationFilter filter = new QuviAuthenticationFilter(Collections.emptyList(), attributeMappingService);

        // When
        filter.doFilterInternal(request, response, filterChain);

        // Then
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(filterChain).doFilter(request, response);
    }

    @Test
    public void testDoFilter_StrategyException_Propagates() {
        // Given
        RuntimeException exception = new RuntimeException("strategy error");
        when(strategy1.authenticate(request)).thenThrow(exception);
        QuviAuthenticationFilter filter = new QuviAuthenticationFilter(List.of(strategy1), attributeMappingService);

        // When / Then
        assertThatThrownBy(() -> filter.doFilterInternal(request, response, filterChain))
                .isSameAs(exception);
    }
}
