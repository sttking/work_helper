package com.daquv.quvi.config.security;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.entity.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.daquv.quvi.fixture.TestDatabases;
import org.springframework.test.context.TestPropertySource;

/**
 * Purpose: invariant — Admin UI scope(`/api/{admin scope}/**` — pipelines·prompts·
 *          semantic-layer 등)는 Universe Admin·System Admin 이 서며, 역할 없는 사람은 그 endpoint 에
 *          닿지 못한다.
 *
 * SL 카탈로그 / version / db-connection / Universe 소스 조회 surface 전체
 * (/semantic-layer/**, /db-connections/**, /universes/**)가 quvi 레이어 {@link SecurityConfig} 매처로 Universe Admin·
 * System Admin 에 잠긴다는 것을 read(GET) + write(POST) 양쪽에서 잠근다(db-connection 쓰기는 System Admin 만 — 아래 따로).
 * quvi 엔 RoleHierarchy bean 이 없어 UNIVERSE_ADMIN·SYSTEM_ADMIN 을 매처에 둘 다 명시하므로, 역할 없는 사람 차단 +
 * 두 역할 통과를 셋 다 검증한다. 매처 한 줄이라도 빠지거나 hasAnyRole 이 hasRole("UNIVERSE_ADMIN") 으로 좁혀지면
 * (=System Admin 탈락) 즉시 깨짐.
 *
 * 같은 이유로 대상을 요청 파라미터로 받는 운영 표면(/introspection 의 connectionId, /api/eval 의
 * universeId)도 함께 잠근다 — 호출자 신원에서 스코프가 유도되지 않아 역할 매처가 유일한 방어선이다.
 * Document(/document/**)도 여기 있다: 관리 표면이고, 그 바닥은 이제 핸들러 본문이 아니라 매처가 건다.
 *
 * 반대 방향도 한 클래스에서 함께 잠근다 — 자기 범위를 <b>읽는</b> 표면(/scope/**)과 콘솔
 * transport 는 역할 없는 사람이 통과한다. 이 domain 의 경계가 역할이 아니라 <b>소유</b>라서, 같은 사람이
 * 같은 내용을 어디서 만나느냐로 갈리기 때문이다. 둘 중 하나만 고치는 회귀를 눈에 띄게 하려고
 * 붙여 둔다.
 *
 * (이전엔 이 컨트롤러들이 write 에만 per-method 게이트를 갖거나(SemanticLayer/SlVersion/Universe
 * 는 아예 없음) read 가 무방비였고, customer 차단은 web_quvi UI 매처에만 의존 — 데이터 권위인
 * quvi 레이어에는 미적용이었다. 2026-06-08 정합화. /introspection·/api/eval·콘솔 대화 transport 는
 * 같은 누락이 남아 있었고 2026-08-20 에 customer session 으로 실제 통과가 확인돼 닫았다. 콘솔 대화
 * transport 는 2026-08-27 에 다시 customer 로 내렸다 — 방어선이 콘솔 안으로 옮겨 갔다.)
 *
 * Rule: DOC-C8
 */
@SpringBootTest(
        classes = {
                QuviApplication.class,
                AdminCurationScopeAuthzTest.AuthzProbeController.class,
                AdminCurationScopeAuthzTest.DisableWebSocketConfig.class
        },
        properties = "spring.main.allow-bean-definition-overriding=true"
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ResourceLock("h2-admin-curation-authz")
@TestPropertySource(properties = TestDatabases.OWN + "admin-curation-authz" + TestDatabases.OPTIONS)
class AdminCurationScopeAuthzTest {

    /** 운영자로 분류된 큐레이션 scope + 대상을 파라미터로 받는 운영 표면의 path prefix 들. */
    private static final String[] GATED_PREFIXES = {
            "/semantic-layer", "/db-connections", "/universes",
            "/introspection", "/api/eval", "/document"
    };

    private static final String PROBE = "/__authztest";

    @Autowired
    private MockMvc mockMvc;

    // ── 역할 없음: 운영자 큐레이션 scope read+write 모두 차단 (403) ──

    @Test
    @WithMockUser(authorities = "ROLE_SIGNED_IN")
    void customer_isForbidden_onAdminCurationScope_readAndWrite() throws Exception {
        for (String base : GATED_PREFIXES) {
            mockMvc.perform(get(base + PROBE)).andExpect(status().isForbidden());
            mockMvc.perform(post(base + PROBE)).andExpect(status().isForbidden());
        }
    }

    @Test
    @WithMockUser(authorities = "ROLE_SIGNED_IN")
    void customer_forbidden_emitsAccessDeniedJson() throws Exception {
        String body = mockMvc.perform(get("/semantic-layer" + PROBE))
                .andExpect(status().isForbidden())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("접근 권한이 없습니다");
    }

    // ── Universe Admin: 통과 (read+write) ──

    @Test
    @WithMockUser(authorities = {"ROLE_SIGNED_IN", "ROLE_UNIVERSE_ADMIN"})
    void universeAdmin_isAllowed_onAdminCurationScope_readAndWrite() throws Exception {
        for (String base : GATED_PREFIXES) {
            mockMvc.perform(get(base + PROBE)).andExpect(status().isOk());
            if (!base.equals("/db-connections")) {
                mockMvc.perform(post(base + PROBE)).andExpect(status().isOk());
            }
        }
    }

    // ── DB Source 쓰기: System Admin 만 (Universe Admin 은 읽기까지) ──

    /**
     * DB Source 는 Universe 를 가로질러 묶이므로 Universe Admin 이 고치거나 테스트하면 남의 Universe 가 쓰는 접속을
     * 바꾸거나 저장된 비밀번호를 고른 곳으로 보낼 수 있다 — 쓰기와 테스트는 System Admin 만 연다.
     */
    @Test
    @WithMockUser(authorities = {"ROLE_SIGNED_IN", "ROLE_UNIVERSE_ADMIN"})
    void universeAdmin_cannotWriteOrTestDbSources() throws Exception {
        mockMvc.perform(post("/db-connections" + PROBE)).andExpect(status().isForbidden());
        mockMvc.perform(post("/db-connections")).andExpect(status().isForbidden());
        mockMvc.perform(post("/db-connections/test").param("id", "1")).andExpect(status().isForbidden());
    }

    // ── 로그 ring: System Admin 만 ──

    /** ring 은 JVM 전체의 줄이고 줄에 Universe 가 없어 좁힐 수 없다 — 다른 Universe 의 오류 줄을 읽게 두지 않는다. */
    @Test
    @WithMockUser(authorities = {"ROLE_SIGNED_IN", "ROLE_UNIVERSE_ADMIN", "ROLE_AUDITOR", "ROLE_SL_EDITOR"})
    void onlySystemAdminReadsTheLogRing() throws Exception {
        mockMvc.perform(get("/logs" + PROBE)).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(authorities = {"ROLE_SIGNED_IN", "ROLE_SYSTEM_ADMIN"})
    void systemAdminReadsTheLogRing() throws Exception {
        mockMvc.perform(get("/logs" + PROBE)).andExpect(status().isOk());
    }

    // ── System Admin: Universe Admin 의 scope 통과 (RoleHierarchy 부재 → 매처가 SYSTEM_ADMIN 을 명시 포함) ──

    @Test
    @WithMockUser(authorities = {"ROLE_SIGNED_IN", "ROLE_SYSTEM_ADMIN"})
    void systemAdmin_isAllowed_onAdminCurationScope_readAndWrite() throws Exception {
        for (String base : GATED_PREFIXES) {
            mockMvc.perform(get(base + PROBE)).andExpect(status().isOk());
            mockMvc.perform(post(base + PROBE)).andExpect(status().isOk());
        }
    }

    // ── 자기 범위 읽기 표면: 같은 customer 가 여기서는 통과한다 ──

    /**
     * 위 차단과 <b>짝</b>이다. 이 domain 의 경계는 등급이 아니라 소유라서, 같은 사람이 같은 내용을
     * 어디서 만나느냐에 따라 갈린다 — 저작 표면은 막히고 자기 범위를 읽는 표면은 열린다.
     * 한 클래스에 같이 두는 이유는 둘 중 하나만 고치는 회귀를 눈에 띄게 하기 위해서다.
     */
    @Test
    @WithMockUser(authorities = "ROLE_SIGNED_IN")
    void customer_isAllowed_onOwnScopeReadSurface() throws Exception {
        mockMvc.perform(get("/scope" + PROBE)).andExpect(status().isOk());
    }

    // ── 콘솔 대화 transport: 바닥이 customer 다 (2026-08-27) ──

    /**
     * <b>뒤집힌 단언</b>이다 — 2026-08-20 에 이 자리를 admin 으로 닫았고, 2026-08-27 에 콘솔의
     * 관객이 둘이 되면서 다시 열었다. 그때의 근거("session 이 열리면 SL 변경 툴이 자기 role 검사 없이
     * 돈다")는 여전히 참이고, 그 전제를 지금은 콘솔 <i>안의</i> 두 방어선이 떠맡는다:
     * {@code SlashRegistryFloorTest}(쓰기 슬래시는 Universe Admin·System Admin)와
     * {@code ConsoleAgentIsOperatorOnlyTest}(customer session 은 자연어 진입을 안 연다).
     *
     * <p>⛔ 그 둘 중 하나라도 무르면 이 줄을 admin 으로 되돌려야 한다. 셋은 같이 움직인다.
     *
     * <p>통과측을 403 부재로만 재는 이유는 예전과 같다 — 인가 이후는 transport 사정(WS 업그레이드
     * 헤더·SSE 배포 flag)이라 상태코드가 인가 결과를 대변하지 못한다.
     */
    /**
     * 콘솔의 신원은 web_quvi 의 안쪽 홉이 다시 세운 것뿐이다 — quvi-data 에 직접 로그인한 session(홉이 아닌 신원)은 역할이 있어도
     * transport 에 서지 못한다. 열리면 web_quvi 의 콘솔 바닥을 건너뛴 콘솔이 생긴다.
     */
    /** 역할 없는 사람을 web_quvi 가 안쪽 홉(API key + X-Quvi-User-Id)으로 세운 신원. */
    private static ApiKeyAuthenticationToken hopIdentity() {
        return new ApiKeyAuthenticationToken(new QuviUserDetails(User.builder().userId("customer").build(), Set.of()));
    }

    /**
     * 매처(path 기반) 자체만 잠그기 위한 probe endpoint — 실제 컨트롤러/서비스 의존 없이
     * 게이트된 prefix 아래에서 200 을 돌려 인가 경계만 노출한다.
     */
    @RestController
    static class AuthzProbeController {
        @GetMapping({
                "/semantic-layer/__authztest",
                "/db-connections/__authztest",
                "/universes/__authztest",
                "/introspection/__authztest",
                "/api/eval/__authztest",
                "/document/__authztest",
                "/logs/__authztest",
                // 반대 방향 — 자기 범위를 읽는 표면은 customer 가 통과한다.
                "/scope/__authztest"
        })
        String probeGet() {
            return "ok";
        }

        @PostMapping({
                "/semantic-layer/__authztest",
                "/db-connections/__authztest",
                "/universes/__authztest",
                "/introspection/__authztest",
                "/api/eval/__authztest",
                "/document/__authztest"
        })
        String probePost() {
            return "ok";
        }
    }

    /**
     * MockMvc 환경엔 실제 서블릿 컨테이너가 없어 WebSocketConfig 의
     * {@code ServletServerContainerFactoryBean.afterPropertiesSet()} 가 실패한다.
     * 같은 이름의 no-op 빈으로 override (web_quvi SecurityConfigTest 동일 패턴).
     */
    @TestConfiguration
    static class DisableWebSocketConfig {
        @Bean
        @Primary
        public ServletServerContainerFactoryBean createWebSocketContainer() {
            return new ServletServerContainerFactoryBean() {
                @Override
                public void afterPropertiesSet() {
                    // no-op
                }
            };
        }
    }
}
