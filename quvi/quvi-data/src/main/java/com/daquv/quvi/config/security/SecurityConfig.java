package com.daquv.quvi.config.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import com.daquv.quvi.config.filter.AuditLogFilter;
import com.daquv.quvi.config.filter.SessionWriteOriginFilter;
import com.daquv.quvi.config.filter.ProbePaths;
import com.daquv.quvi.controller.ExternalApprovalCallbackController;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    // 사람을 확인한 앞단(API key 를 쥔 web_quvi)만 보낼 수 있는 요청의 판정. 경로마다 식을 복사하지 않는다 —
    // 판정을 바꿀 때 한 벌만 고치고 나머지가 옛 판정으로 남는다.
    private static final AuthorizationManager<RequestAuthorizationContext> API_KEY_ONLY =
            (authentication, context) -> new AuthorizationDecision(
                    authentication.get() instanceof ApiKeyAuthenticationToken);

    private final QuviAuthenticationFilter quviAuthenticationFilter;
    private final AuditLogFilter auditLogFilter;
    private final SessionWriteOriginFilter sessionWriteOriginFilter;
    private final CorsProperties corsProperties;
    private final ObjectMapper objectMapper;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                // CSRF token 은 쓰지 않는다 — 호출자 대부분이 token 을 받아 둘 수 없는 API client 다. session cookie 로
                // 든 브라우저 쓰기는 SessionWriteOriginFilter 가 출처로 막는다.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                        .sessionFixation(fixation -> fixation.migrateSession())
                )
                .headers(headers -> headers
                        .frameOptions(frameOptions -> frameOptions.sameOrigin())                    // X-Frame-Options 헤더 설정
                )
                // MdcFilter·SlowRequestFilter 는 이 chain 에 넣지 않는다 — servlet filter 로 이 chain 보다 먼저 돌고 순서는
                // 그 @Order 가 정한다. 여기 넣어도 OncePerRequestFilter 라 두 번째로는 돌지 않아 자리를 옮겨도 아무것도 안 바뀐다.
                .addFilterBefore(quviAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                // Audit Log 입구는 인증 뒤·인가 앞 — 행위자가 선 채로, 역할·미인증으로 막힌 쓰기도
                // 통과한 것과 같은 줄에 남는다. chain 밖(servlet filter)에 서면 막힌 요청은 여기 안 온다.
                .addFilterAfter(auditLogFilter, QuviAuthenticationFilter.class)
                // session cookie 로 든 쓰기의 출처 검사 — CSRF token 대신이다. Audit Log 입구 뒤라 막힌 쓰기도 남는다.
                .addFilterAfter(sessionWriteOriginFilter, AuditLogFilter.class)
                .authorizeHttpRequests(auth -> auth
                        // ASYNC/ERROR 재디스패치는 인가 대상에서 제외. SseEmitter 같은
                        // async 응답이 끝나면 컨테이너가 필터 체인을 한 번 더
                        // 태우는데, 인증을 세우는 QuviAuthenticationFilter 는 OncePerRequestFilter 라
                        // 재디스패치에서 안 도는 반면 AuthorizationFilter 는 돈다 → 빈 SecurityContext 로
                        // anyRequest().authenticated() 평가 → 이미 커밋된 응답에 401 을 쓰려다 스택이 찍힌다.
                        // 인가는 최초 REQUEST 디스패치에서 이미 끝났으므로 재평가할 것이 없다.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        // 공개 경로
                        .requestMatchers("/api/auth/**").permitAll()                    // 인증 관련 API (로그인, 로그아웃 등)
                        // 앞단·감시가 인증 없이 부른다 — 응답은 상태와 version 뿐이다(HealthController).
                        .requestMatchers(HttpMethod.GET, ProbePaths.ALL.toArray(String[]::new)).permitAll()
                        // 배포가 부른다 — 자기 비밀값을 컨트롤러가 직접 잰다(InstanceController).
                        .requestMatchers(HttpMethod.GET, ProbePaths.INSTANCE).permitAll()
                        // Query Guard 운영자 콘솔 — 메타데이터 크롤/LLM 비용/학습 데이터 wipe/템플릿 CRUD 전부
                        // Universe Admin·System Admin 전용. read·write·미래 엔드포인트를 한 곳에서 닫는다.
                        .requestMatchers("/query-guard/**").hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN")
                        // OAuth consent bootstrap — 브라우저(Chat 사용자)엔 quvi session 이 없다.
                        // authorize: 암호화 ticket(또는 session)으로 행위자 결정 / callback: state 로 검증.
                        .requestMatchers("/mcp/oauth/authorize", "/mcp/oauth/callback").permitAll()
                        // MCP 정방향 서버(control-plane) — permitAll + 컨트롤러 self-guard.
                        // initialize 인증실패=401, 미상/만료 session=404 를 McpServerController 가 직접 낸다
                        // (authenticated() 면 401 밖에 못 내는데 MCP 는 stale session 에 404 재-init 관례).
                        // token 검증은 McpOAuthAuthenticationStrategy/컨트롤러가 소유. 상류 인증 표면(NL2SQL·REPORT)은
                        // ApiKeyAuthenticationStrategy 가 매 호출 신원을 세우고 컨트롤러가 없으면 401.
                        // 경로를 여기 다시 적지 않는다 — 두 벌이면 새 표면이 이 줄에서만 빠져 401 로 막힌다.
                        .requestMatchers(McpServer.ENDPOINT_MATCHER).permitAll()
                        // MCP 정방향 서버의 authorization server — 발견·client 등록·token 은 client 가 token 없이 부른다.
                        // 사람을 확인하는 자리는 여기 없다(web_quvi 의 로그인과 동의 화면).
                        .requestMatchers(HttpMethod.GET, McpOAuthServer.PATH_PROTECTED_RESOURCE,
                                McpOAuthServer.PATH_PROTECTED_RESOURCE + "/**",
                                McpOAuthServer.PATH_AUTHORIZATION_SERVER).permitAll()
                        .requestMatchers(HttpMethod.POST, McpOAuthServer.PATH_TOKEN, McpOAuthServer.PATH_REGISTER,
                                McpOAuthServer.PATH_INTROSPECT)
                                .permitAll()
                        // 콘솔 agent plugin 꾸러미 — 제품 사용법과 MCP 주소뿐이라 인증 없이 연다.
                        .requestMatchers(HttpMethod.GET, "/plugins/**").permitAll()
                        // 바깥 승인 시스템의 되부름 — 사람도 앞단도 아니다. 신원은 본문에 대한 서명이고 서비스가 잰다(서명·시각·되풀이).
                        .requestMatchers(HttpMethod.POST, ExternalApprovalCallbackController.PATH).permitAll()
                        // 동의 화면의 뒤 — code 를 내는 자리라 사람을 확인한 앞단(web_quvi 의 API key)만 연다. session 으로
                        // 열면 남이 만든 링크를 연 사람의 브라우저가 동의 없이 code 를 받아 갈 수 있다.
                        .requestMatchers(McpOAuthServer.PATH_AUTHORIZE + "/**")
                                .access(API_KEY_ONLY)
                        // login 때 Assignment Condition 으로 자기 Universe 를 다시 정하는 자리 — 역할이 아니라
                        // 인증 경로로 가른다. 대상이 늘 호출자 자신이라 역할로 가를 것이 없고, 조건이 읽는
                        // Request Attribute 는 header 라 신원과 같은 주체(API key 를 쥔 앞단)가 세웠을 때만
                        // 믿을 수 있다. session 으로 열면 사용자가 header 를 적어 원하는 Universe 에 선다.
                        // API key 는 한 종류이고 사용자에 묶이지 않아 앞단과 다른 key 소지자를 가를 수 없다 —
                        // key 소지자를 앞단으로 믿는다. 어차피 key 는 아무 사용자·역할을 자칭할 수 있다.
                        // ⛔ 아래 `/universes/**` 운영자 줄보다 먼저 와야 한다 — 거기 걸리면 역할 없는 사람 전원의
                        //    login 배정이 403 으로 조용히 멈춘다(web_quvi 가 그 실패를 삼킨다).
                        .requestMatchers(HttpMethod.POST, "/universes/reassign-by-attributes")
                                .access(API_KEY_ONLY)
                        // Universe 를 *만들고 없애는* 연산 — System Admin 전용. 배포의 데이터 경계
                        // 자체를 바꾸는 일이다.
                        // ⛔ 이 줄은 아래 운영자 큐레이션 줄보다 **먼저** 와야 한다. 매처는 첫 매칭이
                        // 이기므로 순서가 뒤집히면 `/universes/**` 가 이 둘을 먼저 삼켜 Universe Admin 에게
                        // 열린다 — 그 회귀는 응답이 200 이라 화면에서 안 보인다
                        // (SecurityMatcherOrderTest 가 순서를 잠근다).
                        // ⛔ 배정(`/universes/*/assign`)은 여기 없다. 그것은 아래 배정 줄에 걸리고, 어느 Universe 로 세울 수 있는지는 매처가 아니라
                        // UniverseScopeGuard 가 잰다 — 조립·해체에는 그 게이트가 없으므로 이 줄로
                        // 되돌리면 안 된다.
                        // Universe *안의 내용물* 은 반대로 role 이 아니라 Universe 로 갈린다(UniverseScopeGuard).
                        .requestMatchers(HttpMethod.POST, "/universes", "/universes/*/delete")
                                .hasRole("SYSTEM_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/universes/*/delete-preview")
                                .hasRole("SYSTEM_ADMIN")
                        // 운영자 큐레이션 scope — read+write 모두 Universe Admin·System Admin.
                        // SL 카탈로그/version 편집·조회와 db-connection 조회.
                        // `/universes/**` 의 나머지(목록·이름·소스 조회, 그리고 배정)가 여기
                        // 남는다 — 무엇이 보이는지는 컨트롤러가 Universe 로 좁히고, 배정은 대상 Universe 를
                        // Universe 게이트가 다시 잰다.
                        // 관리 역할 사이에는 위계가 없어(RoleHierarchy 없음) Universe Admin 의 일에는 System Admin 도 적는다.
                        // Semantic Layer 역할은 사다리라 권한이 펼쳐져 실린다(QuviRole#expand) — SL_EDITOR 하나가 세 단계를
                        // 모두 연다. 읽기는 Semantic Layer 역할·Auditor 까지, 쓰기는 Semantic Layer 역할까지. 그 안에서 branch
                        // 편집은 VersionWriteGuard 가 Editor 를, merge·revert 는 Approver 를 다시 잰다(Universe Admin 이라도
                        // 정의를 고치지 못한다). 매처는 "이 문에 설 수 있나" 만 묻는다.
                        // Masking Exception — 남의 값을 누가 볼지 넓히는 쓰기라 System Admin 만, 읽기는 curation reader.
                        .requestMatchers(HttpMethod.GET, "/masking-exceptions")
                                .hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN", "SL_EDITOR", "AUDITOR")
                        .requestMatchers("/masking-exceptions").hasRole("SYSTEM_ADMIN")
                        // Custom Role 은 읽기뿐이다 — Approval Rule 의 승인할 사람을 고르는 Universe Admin 도 읽는다. 그 자체로 아무것도 열지 않는다.
                        .requestMatchers(HttpMethod.GET, "/custom-roles", "/custom-roles/**")
                                .hasAnyRole("ACCESS_ADMIN", "UNIVERSE_ADMIN", "SYSTEM_ADMIN")
                        .requestMatchers("/custom-roles", "/custom-roles/**").hasRole("ACCESS_ADMIN")
                        // Masking Release 의 신청·결정 — 로그인한 누구나 서고, 결정할 수 있는지는 호출마다 서비스가 저장소에서 잰다.
                        .requestMatchers("/chat/release-request/**").hasRole("SIGNED_IN")
                        .requestMatchers(HttpMethod.GET, "/semantic-layer/**")
                                .hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN", "SL_EDITOR", "AUDITOR")
                        // 몸통을 실어 POST 로 오지만 아무것도 쓰지 않는 읽기 — 권한 셰이핑·암호화 미리보기, 자기 Branch 포인터
                        // 옮기기. Auditor 가 읽는 화면의 일부라 GET 과 같은 사람에게 연다.
                        .requestMatchers(HttpMethod.POST,
                                "/semantic-layer/tables/*/access-rules/preview", "/semantic-layer/tables/*/enc/preview",
                                "/semantic-layer/versions/active-branch")
                                .hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN", "SL_EDITOR", "AUDITOR")
                        .requestMatchers("/semantic-layer/**")
                                .hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN", "SL_EDITOR")
                        // Universe 목록·이름은 사람을 세우는 Access Admin 과, Semantic Layer 화면에 서는 역할도 읽는다.
                        // 무엇이 보이는지는 컨트롤러가 Universe 로 좁힌다.
                        .requestMatchers(HttpMethod.GET, "/universes/**")
                                .hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN", "ACCESS_ADMIN", "SL_EDITOR", "AUDITOR")
                        // Assignment Condition 은 배정을 미리 적어 두는 것이라 배정과 같은 사람이 쓴다(requireAssigner).
                        .requestMatchers(HttpMethod.POST, "/universes/*/assign", "/universes/*/assignment-condition")
                                .hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN", "ACCESS_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/db-connections/**")
                                .hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN", "SL_EDITOR")
                        // DB Source 쓰기·연결 테스트는 System Admin 이다 — DB Source 는 Universe 를 가로질러
                        // 묶여 Universe gate 로 좁힐 수 없다.
                        .requestMatchers("/db-connections/**")
                                .hasRole("SYSTEM_ADMIN")
                        // Starter Question 저작 — Universe 안의 내용물이라 Semantic Layer 역할도 선다. 판정 전부는 컨트롤러의
                        // Semantic Layer Editor 역할과 Universe 게이트다. 읽기는 위 GET 줄에 이미 걸린다.
                        // ⛔ 아래 `/universes/**` 운영자 줄보다 반드시 위 — 거기 걸리면 Semantic Layer Editor 혼자서는
                        //    검토 화면은 열리고 모든 저장·판정이 403 이다.
                        .requestMatchers("/universes/*/starter-questions", "/universes/*/starter-questions/**")
                                .hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN", "SL_EDITOR")
                        .requestMatchers("/universes/**")
                                .hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN")
                        // Document Query·Document entry 는 Version 의 행이라 Semantic Layer 와 같은 사람이 읽고(Auditor 포함),
                        // 쓰기는 Semantic Layer 역할까지다. 그 안에서 Version 쓰기는 VersionWriteGuard 가 Editor 를 다시 잰다.
                        .requestMatchers(HttpMethod.GET, "/document/**")
                                .hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN", "SL_EDITOR", "AUDITOR")
                        .requestMatchers(HttpMethod.POST, "/document/queries/preview")
                                .hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN", "SL_EDITOR", "AUDITOR")
                        .requestMatchers("/document/**").hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN", "SL_EDITOR")
                        // 자기 Universe 를 읽는 표면 — 로그인한 누구나 서고 판정은 Universe 가 한다
                        // (UniverseScopeGuard). 요청이 universeId 를 실어 오지 않고 서버가 신원에서
                        // 유도하므로, 이것이 순수하게 Universe 축으로만 갈리는 표면이다.
                        // ⛔ 이 prefix 아래에 쓰기를 두지 말 것 — 쓰기는 운영자 역할을 요구하는 원래 표면에
                        //    남는다(ScopeSurfaceIsReadOnlyTest 가 GET 외 매핑 = 0 을 강제한다).
                        .requestMatchers("/scope/**").hasRole("SIGNED_IN")
                        // 대상을 요청 파라미터로 지정하는 운영 표면 — introspection 은 connectionId,
                        // eval 는 universeId 를 그대로 받는다. 그래서 이 floor 위에 Universe 게이트가
                        // 함께 걸린다(UniverseScopeGuard.requireConnection/requireUniverse 등) — 매처는
                        // "운영자인가" 만 묻고 "내 Universe 인가" 는 컨트롤러가 묻는다. 새 엔드포인트를 이
                        // prefix 에 더할 때 그 호출을 빠뜨리면 남의 Universe 가 열린다.
                        // introspection 은 Semantic Layer Editor 도 쓴다 — Model 을 들여오려면 물리 schema 를 읽어야 한다.
                        .requestMatchers("/introspection/**")
                                .hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN", "SL_EDITOR")
                        // Eval — Eval Case 와 그 결과는 Semantic Layer 를 고치는 사람의 검증 수단이라 그 역할도 돌리고,
                        // Auditor 는 읽는다. Eval Case 쓰기는 Version 쓰기라 VersionWriteGuard 가 Editor 를 다시 잰다.
                        .requestMatchers(HttpMethod.GET, "/api/eval/**")
                                .hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN", "SL_EDITOR", "AUDITOR")
                        .requestMatchers("/api/eval/**")
                                .hasAnyRole("UNIVERSE_ADMIN", "SYSTEM_ADMIN", "SL_EDITOR")
                        // 로그 조회(슬로우 신호) — ring 은 JVM 전체의 줄이고 줄에 Universe 가 없어 한 Universe 로 좁히지 못한다.
                        // 그래서 System Admin 만 읽는다. 서비스 간 push 경로인 /internal/logs 와는 별개다(그쪽은 web_quvi 가
                        // 자기 로그를 밀어넣는 쓰기).
                        .requestMatchers("/logs/**").hasRole("SYSTEM_ADMIN")
                        // 서비스 간 push — 쓰는 쪽은 web_quvi 뿐이다. session·token 으로 열면 web_quvi 로그 ring 에
                        // 아무 사용자나 줄을 써 넣어 getLog·Slow Log 가 읽는 것을 위조한다. API key 도 web_quvi 가 안쪽
                        // 홉에 싣는 key 만 이 token 이 된다 — 위임용 key 는 ApiKeyAuthenticationStrategy 가 거른다(ConsoleHopKey).
                        .requestMatchers("/internal/logs/**")
                                .access(API_KEY_ONLY)
                        // 첫 이용자 설치 흐름 — 역할 문턱이 없는 것이 의도다. 이 표면의 존재 이유가
                        // "아직 아무 Universe 도 못 받은 사람이 자기 첫 Universe 를 세우는 것" 이라,
                        // 운영자 역할을 요구하면 정확히 대상 사용자만 못 쓰게 된다. 대신 전 연산이
                        // 자기 자신에 대해서만 돌고(대상 인자 없음) 두 번째 호출은 서비스가 거절한다.
                        .requestMatchers("/setup/**").authenticated()
                        // 보호된 경로
                        .requestMatchers("/api/**").authenticated()                  // API는 인증 필수
                        // 나머지 모든 요청은 인증 필수
                        .anyRequest().authenticated()
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) ->
                                writeError(response, HttpStatus.UNAUTHORIZED, "인증이 필요합니다."))
                        .accessDeniedHandler((request, response, accessDeniedException) ->
                                writeError(response, HttpStatus.FORBIDDEN, "접근 권한이 없습니다."))
                );
        return http.build();
    }

    private void writeError(HttpServletResponse response, HttpStatus status, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(GlobalExceptionHandler.body(status, message)));
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new PBKDF2PasswordEncoder();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(corsProperties.getAllowedOrigins());
        // GET/POST only — 고객사 엣지(프록시·WAF)가 PUT/DELETE/PATCH 차단 대비
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "OPTIONS"));
        configuration.setAllowedHeaders(Arrays.asList(
            "Authorization", "Content-Type", "X-Requested-With",
            "X-Quvi-User-Id", "Accept", "Origin", "Cache-Control"
        ));
        configuration.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
