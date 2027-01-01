package com.daquv.quvi.service.branchcontext;

import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.QuviBotBranchPointer;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.workflow.QuviBotSessionStore;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — branch 격리(호출자 session branch 만 편집) + turn 시작점
 * (active main → main 에 선다, fork 하지 않는다 · active branch → reuse).
 *
 * Rule: MSF-I2, SV-A12, SV-A13, SV-I27, SV-A9, SV-C17, SV-C20, TI-I14
 */
@ExtendWith(MockitoExtension.class)
class BranchContextServiceTest {

    private static final Long UNIVERSE = 901L;

    // TTL 의 경계를 ms 단위로 재려면 서비스와 test 가 같은 '지금'을 봐야 한다.
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-13T09:00:00Z"), ZoneOffset.UTC);
    private static final long NOW = CLOCK.millis();
    private static final LocalDateTime NOW_AT = LocalDateTime.now(CLOCK);

    @Mock
    private SlVersionService slVersionService;

    @Mock
    private BranchNameGenerator branchNameGenerator;

    @Mock
    private QuviBotSessionStore sessionStore;

    @Mock
    private QuviBotBranchPointerStore pointerStore;

    @Mock
    private McpBranchPointerStore mcpPointerStore;

    private BranchContextService service;

    @BeforeEach
    void setUp() {
        service = new BranchContextService(slVersionService, branchNameGenerator, sessionStore, pointerStore,
                mcpPointerStore, CLOCK);
    }

    @AfterEach
    void cleanup() {
        ConsoleBranchContext.clear();
        SecurityContextHolder.clearContext();
    }


    @Test
    @DisplayName("resolveActiveBranch — main 위에선 fork 하지 않고 main 을 돌려준다")
    void resolveStaysOnMain() {
        ConsoleBranchContext.init(UNIVERSE, state -> {});
        ConsoleBranchContext.setActiveBranch(100L, "main");

        BranchContextService.EnsureResult result = service.resolveActiveBranch("qv_demo");

        assertThat(result.versionId()).isEqualTo(100L);
        assertThat(result.branchName()).isEqualTo("main");
        assertThat(result.wasForked()).isFalse();
        verify(slVersionService, never()).createBranchForUniverse(any(), anyString(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("session 키에 남은 Branch 가 다른 Universe 의 것이면 이어받지 않는다 — 버리고 main 에 선다")
    void ensureDoesNotTakeAPersistedBranchOfAnotherUniverse() {
        ConsoleBranchContext.init(UNIVERSE, state -> {});
        ConsoleBranchContext.setActiveBranch(100L, "main");
        ConsoleBranchContext.setSessionId(QuviBotSessionStore.MODE_QUVIBOT, "sess-1");
        when(sessionStore.loadBranch("sess-1")).thenReturn(700L);
        LayerVersion elsewhere = LayerVersion.builder()
                .universeId(UNIVERSE + 1)
                .branchName("mcp-someone-20260520-v0001")
                .status(LayerVersionStatus.ACTIVE)
                .build();
        LayerVersionFixtures.withId(700L, elsewhere);
        when(slVersionService.findVersionById(700L)).thenReturn(Optional.of(elsewhere));

        BranchContextService.EnsureResult result = service.resolveActiveBranch("qv_demo");

        assertThat(result.versionId()).isEqualTo(100L);
        assertThat(result.branchName()).isEqualTo("main");
        verify(sessionStore).clearBranch("sess-1");
        verify(slVersionService, never()).createBranchForUniverse(any(), anyString(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("resolveActiveBranch — ctx 가 main 이어도 영속 ACTIVE branch 있으면 재사용 (2026-06-04 매-턴 재fork 회귀)")
    void ensureReusesPersistedBranchWhenCtxMain() {
        // Given — session ctx 는 main(재연결/session 재생성으로 리셋)이지만, 이 접속 session 의 영속 포인터에
        // ACTIVE branch 가 있음 (connection-owned: branch 는 sessionId 로 키잉)
        ConsoleBranchContext.init(UNIVERSE, state -> {});
        ConsoleBranchContext.setActiveBranch(100L, "main");
        ConsoleBranchContext.setSessionId(QuviBotSessionStore.MODE_QUVIBOT, "sess-1");

        when(sessionStore.loadBranch("sess-1")).thenReturn(500L);
        LayerVersion persisted = LayerVersion.builder()
                .universeId(UNIVERSE)
                .branchName("quvibot-qv_demo-20260520-v0003")
                .status(LayerVersionStatus.ACTIVE)
                .build();
        LayerVersionFixtures.withId(500L, persisted);
        when(slVersionService.findVersionById(500L)).thenReturn(Optional.of(persisted));

        // When
        BranchContextService.EnsureResult result = service.resolveActiveBranch("qv_demo");

        // Then — fork 하지 않고 영속 branch 재사용
        assertThat(result.wasForked()).isFalse();
        assertThat(result.versionId()).isEqualTo(500L);
        verify(slVersionService, never()).createBranchForUniverse(anyLong(), anyString(), anyString(), anyString(), anyLong());
        assertThat(ConsoleBranchContext.currentVersionId()).isEqualTo(500L);
    }

    @Test
    @DisplayName("resolveActiveBranch — branch 위에선 그대로 reuse, fork 안 함")
    void ensureReusesWhenOnBranch() {
        // Given — 이미 branch 위에 있음 (그 branch 는 아직 열려 있다)
        ConsoleBranchContext.init(UNIVERSE, state -> {});
        ConsoleBranchContext.setActiveBranch(500L, "quvibot-qv_demo-20260520-v0003");
        givenOpenBranch(500L, "quvibot-qv_demo-20260520-v0003");

        // When
        BranchContextService.EnsureResult result = service.resolveActiveBranch("qv_demo");

        // Then
        assertThat(result.wasForked()).isFalse();
        assertThat(result.versionId()).isEqualTo(500L);
        assertThat(result.branchName()).isEqualTo("quvibot-qv_demo-20260520-v0003");
        verify(branchNameGenerator, never()).nextName(anyString(), anyString(), anyLong());
        verify(slVersionService, never()).createBranchForUniverse(anyLong(), anyString(), anyString(), anyString(), anyLong());
    }

    @Test
    @DisplayName("resolveActiveBranch — active DB 없으면 예외")
    void ensureThrowsWhenNoActiveDb() {
        // Given — init 안 됨

        // When / Then
        assertThatThrownBy(() -> service.resolveActiveBranch("qv_demo"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Active Universe/branch not initialized");
    }

    @Test
    @DisplayName("openInSession — 사람 없이 연 turn 의 Branch 는 agent 가 지은 이름으로 그 session 키에만 남고 운영자 포인터를 옮기지 않는다")
    void openInSessionLeavesTheOperatorPointer() {
        LayerVersion opened = LayerVersion.builder()
                .branchName("fix-revenue")
                .status(LayerVersionStatus.ACTIVE)
                .build();
        LayerVersionFixtures.withId(601L, opened);
        when(slVersionService.createBranchForUniverse(UNIVERSE, "fix-revenue", "why", "qv_demo", 100L))
                .thenReturn(opened);

        BranchContextService.EnsureResult result =
                service.openInSession("fix-revenue", "why", "qv_demo", UNIVERSE, 100L, "trig-sess");

        assertThat(result.versionId()).isEqualTo(601L);
        assertThat(result.branchName()).isEqualTo("fix-revenue");
        verify(sessionStore).saveBranch("trig-sess", 601L);
                verify(pointerStore, never()).point(any(), any(), any(), any());
    }

    @Test
    @DisplayName("forkBranchForUser — 운영자 TUI session 의 branch 포인터를 건드리지 않는다 (2026-07-20 MCP fork 포인터 강탈 회귀)")
    void forkForUserDoesNotTouchOperatorSessionPointer() {
        // Given — MCP 정방향 진입점이 main 에서 fork 한다. 예전에는 그 결과를 mostRecentSessionId 가
        // 가리키는 TUI session(운영자가 지정한 적 없는 '가장 최근 updatedAt' 슬롯)에 영속해, TUI 의 active
        // branch 를 말없이 MCP branch 로 끌어갔다 (connection-owned 위반).
        LayerVersion main = LayerVersion.builder()
                .branchName("main")
                .status(LayerVersionStatus.ACTIVE)
                .build();
        LayerVersionFixtures.withId(100L, main);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));
        when(branchNameGenerator.nextName("mcp", "qv_demo", UNIVERSE))
                .thenReturn("mcp-qv_demo-20260720-v0001");
        LayerVersion forked = LayerVersion.builder()
                .branchName("mcp-qv_demo-20260720-v0001")
                .status(LayerVersionStatus.ACTIVE)
                .build();
        LayerVersionFixtures.withId(501L, forked);
        when(slVersionService.createBranchForUniverse(eq(UNIVERSE), eq("mcp-qv_demo-20260720-v0001"),
                anyString(), eq("qv_demo"), eq(100L))).thenReturn(forked);

        // When
        BranchContextService.EnsureResult result = service.forkBranchForUser("qv_demo", UNIVERSE);

        // Then — fork 는 하되 운영자 session 포인터는 조회도 write 도 하지 않는다
        assertThat(result.wasForked()).isTrue();
        assertThat(result.versionId()).isEqualTo(501L);
        assertThat(result.branchName()).startsWith("mcp-");
        verify(sessionStore, never()).saveBranch(anyString(), anyLong());
    }

    @Test
    @DisplayName("forkBranchForUser — active DB 없으면 예외")
    void forkForUserThrowsWhenNoDb() {
        assertThatThrownBy(() -> service.forkBranchForUser("qv_demo", null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Active Universe not set");
    }

    @Test
    @DisplayName("resolveMcpBranch — MCP 채널이 직전에 쓰던 branch 를 재접속에서 이어받는다")
    void resolveMcpBranchResumesTheChannelsOwnBranch() {
        // Given — MCP session 이 죽고(유휴 TTL·client 재시작·서버 재기동) client 가 말없이 재-initialize 한
        // 상황. 채널 포인터에는 오전에 쓰던 branch 가 남아 있다. 이게 없으면 main 에서 새로 fork 해
        // 오전 작업과 오후 작업이 다른 branch 로 갈라진다.
        LayerVersion mine = LayerVersion.builder()
                .branchName("mcp-qv_demo-20260720-v0001")
                .status(LayerVersionStatus.ACTIVE)
                .universeId(UNIVERSE)
                .build();
        LayerVersionFixtures.withId(501L, mine);
        when(mcpPointerStore.load("qv_demo", UNIVERSE)).thenReturn(501L);
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(mine));

        // When
        BranchContextService.BranchSnapshot snapshot = service.resolveMcpBranch("qv_demo", UNIVERSE);

        // Then — 자기 branch 로 복귀. 운영자의 TUI 포인터는 보지 않는다(남의 활성 branch 상속 금지).
        assertThat(snapshot.versionId()).isEqualTo(501L);
        assertThat(snapshot.isMain()).isFalse();
    }

    @Test
    @DisplayName("resolveMcpBranch — 포인터가 stale 이면 정리하고 main 으로 준다")
    void resolveMcpBranchFallsBackToMainWhenStale() {
        // Given — 운영자가 그 branch 를 merge 해버렸다
        LayerVersion merged = LayerVersion.builder()
                .branchName("mcp-qv_demo-20260720-v0001")
                .status(LayerVersionStatus.MERGED)
                .universeId(UNIVERSE)
                .build();
        LayerVersionFixtures.withId(501L, merged);
        LayerVersion main = LayerVersion.builder()
                .branchName("main")
                .status(LayerVersionStatus.ACTIVE)
                .universeId(UNIVERSE)
                .build();
        LayerVersionFixtures.withId(100L, main);
        when(mcpPointerStore.load("qv_demo", UNIVERSE)).thenReturn(501L);
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(merged));
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));

        // When
        BranchContextService.BranchSnapshot snapshot = service.resolveMcpBranch("qv_demo", UNIVERSE);

        // Then — main pin(fork 하지 않는다). stale 포인터는 정리된다.
        assertThat(snapshot.versionId()).isEqualTo(100L);
        assertThat(snapshot.isMain()).isTrue();
        verify(mcpPointerStore).clear("qv_demo", UNIVERSE);
    }

    @Test
    @DisplayName("mcpChannelPin — 포인터가 stale 이어도 지우지 않고 그 branch 를 pin 으로 준다(호출이 실패하고 main 으로 내려가지 않는다)")
    void mcpChannelPinKeepsAStalePointerAsThePin() {
        // Given — session 없는 revision 은 요청마다 포인터를 다시 읽는다. 그 branch 를 운영자가 merge 했다.
        LayerVersion merged = LayerVersion.builder()
                .branchName("mcp-qv_demo-20260720-v0001")
                .status(LayerVersionStatus.MERGED)
                .universeId(UNIVERSE)
                .build();
        LayerVersionFixtures.withId(501L, merged);
        when(mcpPointerStore.load("qv_demo", UNIVERSE)).thenReturn(501L);
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(merged));

        // When
        BranchContextService.BranchSnapshot snapshot = service.mcpChannelPin("qv_demo", UNIVERSE);

        // Then — 낡은 pin 그대로. main 으로 내려가면 다음 write 가 main 에서 새 branch 를 몰래 fork 한다.
        assertThat(snapshot.versionId()).isEqualTo(501L);
        assertThat(snapshot.isMain()).isFalse();
        verify(mcpPointerStore, never()).clear(anyString(), any());
    }

    @Test
    @DisplayName("MCP 포인터는 TUI session 저장에 들지 않는다 — /resume 목록 오염 금지")
    void mcpPointerDoesNotEnterTheTuiSessionIndex() {
        // Given/When — 포인터는 MCP 채널 포인터 행에만 쓴다. session 저장(Branch·인덱스)에 쓰면 mostRecentSessionId 가 잡는다.
        service.rememberMcpBranch("qv_demo", UNIVERSE, 501L);

        // Then
        verify(mcpPointerStore).point("qv_demo", UNIVERSE, 501L);
        verify(sessionStore, never()).saveBranch(anyString(), anyLong());
    }

    /**
     * freeze 중 작업 컨텍스트 — PR 이 열려도 포인터는 그 branch 에 머문다.
     * 자동으로 main 으로 되돌리면 이후 편집이 main 에서 새 branch 를 fork 해 작업이 조용히 갈라지는데,
     * 그 분기가 사용자에게 보이지 않는다 (관측 불가능한 오염).
     */
    @Test
    @DisplayName("resolveMcpBranch — PR 이 열린 branch 는 포인터를 유지한다 (편집만 거부되고 컨텍스트는 안 옮김)")
    void resolveMcpBranchKeepsPointerWhilePrIsOpen() {
        // Given — 운영자가 이 branch 로 PR 을 열었다. branch 는 살아 있고 편집만 막힌 상태.
        LayerVersion prOpen = LayerVersion.builder()
                .branchName("mcp-qv_demo-20260720-v0001")
                .status(LayerVersionStatus.PR_OPEN)
                .universeId(UNIVERSE)
                .build();
        LayerVersionFixtures.withId(501L, prOpen);
        when(mcpPointerStore.load("qv_demo", UNIVERSE)).thenReturn(501L);
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(prOpen));

        // When
        BranchContextService.BranchSnapshot snapshot = service.resolveMcpBranch("qv_demo", UNIVERSE);

        // Then — 그대로 그 branch. 포인터를 정리하지 않는다(정리하면 다음 write 가 새 branch 로 갈라진다).
        assertThat(snapshot.versionId()).isEqualTo(501L);
        assertThat(snapshot.isMain()).isFalse();
        verify(mcpPointerStore, never()).clear(anyString(), any());
    }

    @Test
    @DisplayName("resolveMcpBranch — CLOSED 는 여전히 stale 로 정리된다 (완화 대상은 PR_OPEN 뿐)")
    void resolveMcpBranchStillDropsClosedBranch() {
        // Given — 죽은 branch 는 계속 걸러져야 한다
        LayerVersion closed = LayerVersion.builder()
                .branchName("mcp-qv_demo-20260720-v0001")
                .status(LayerVersionStatus.CLOSED)
                .universeId(UNIVERSE)
                .build();
        LayerVersionFixtures.withId(501L, closed);
        LayerVersion main = LayerVersion.builder()
                .branchName("main")
                .status(LayerVersionStatus.ACTIVE)
                .universeId(UNIVERSE)
                .build();
        LayerVersionFixtures.withId(100L, main);
        when(mcpPointerStore.load("qv_demo", UNIVERSE)).thenReturn(501L);
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(closed));
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));

        // When
        BranchContextService.BranchSnapshot snapshot = service.resolveMcpBranch("qv_demo", UNIVERSE);

        // Then
        assertThat(snapshot.isMain()).isTrue();
        verify(mcpPointerStore).clear("qv_demo", UNIVERSE);
    }

    // ── 운영자 채널 포인터 (eval 페이지가 agent 의 branch 를 따라가는 소스) ──

    /**
     * Purpose: incident — 2026-07-27 agent 의 `/branch` 로 바꾼 branch 가 eval 페이지에 반영 안 됨.
     * session id 는 첫 agent 턴에 lazy 발급이라, 접속 직후 `/branch` 만 하면 session 키 영속이 통째로
     * no-op 되어 서버에 아무 흔적도 안 남았다(text_store QUVIBOT_SESSION 0행 확인). 그래서 이
     * resolver 가 볼 것이 없어 main 을 답했고, 페이지는 계속 main 을 표시했다.
     */
    @Test
    @DisplayName("resolveActiveBranchForUser — 운영자 포인터가 있으면 session 조회 없이 그 branch (2026-07-27 /branch 미반영 회귀)")
    void resolveActiveBranchPrefersOperatorPointer() {
        // Given — `/branch` 가 session 과 무관하게 남긴 포인터만 있고, session 은 아직 하나도 없다.
        LayerVersion picked = LayerVersion.builder()
                .branchName("quvibot-qv_serp-20260727-v0001")
                .status(LayerVersionStatus.ACTIVE)
                .universeId(UNIVERSE)
                .build();
        LayerVersionFixtures.withId(501L, picked);
        when(pointerStore.load("qv_serp", UNIVERSE)).thenReturn(pointer("qv_serp", 501L, freshTouch()));
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(picked));

        // When
        BranchContextService.BranchSnapshot snapshot = service.resolveActiveBranchForUser("qv_serp", UNIVERSE);

        // Then — 그 branch. session 이 없어도(= mostRecentSessionId 를 볼 필요도 없이) 따라간다.
        assertThat(snapshot.versionId()).isEqualTo(501L);
        assertThat(snapshot.isMain()).isFalse();
    }

    @Test
    @DisplayName("resolveActiveBranchForUser — 포인터가 stale 이면 정리하고 main 으로 (session 도 없을 때)")
    void resolveActiveBranchDropsStaleOperatorPointer() {
        // Given — 그 branch 를 merge 해버렸다
        LayerVersion merged = LayerVersion.builder()
                .branchName("quvibot-qv_serp-20260727-v0001")
                .status(LayerVersionStatus.MERGED)
                .universeId(UNIVERSE)
                .build();
        LayerVersionFixtures.withId(501L, merged);
        LayerVersion main = LayerVersion.builder()
                .branchName("main")
                .status(LayerVersionStatus.ACTIVE)
                .universeId(UNIVERSE)
                .build();
        LayerVersionFixtures.withId(100L, main);
        when(pointerStore.load("qv_serp", UNIVERSE)).thenReturn(pointer("qv_serp", 501L, freshTouch()));
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(merged));
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));

        // When
        BranchContextService.BranchSnapshot snapshot = service.resolveActiveBranchForUser("qv_serp", UNIVERSE);

        // Then
        assertThat(snapshot.isMain()).isTrue();
        verify(pointerStore).clear("qv_serp", UNIVERSE);
    }

    /**
     * Purpose: invariant — 편집은 언제나 살아 있는 branch 에 떨어진다. 화면 위 version 줄에서 merge 를
     * 누르거나 다른 탭에서 branch 를 닫아도, 접속 수명 내내 사는 session ctx 가 그 죽은 branch 를 계속
     * 가리키면 이후 편집이 갈 곳 없는 자리에 쌓인다.
     */
    @Test
    @DisplayName("resolveActiveBranch — ctx 가 가리키던 branch 가 merge 됐으면 main 으로 내린다")
    void ensureFallsBackWhenCtxBranchWasMerged() {
        // Given — session 은 branch 500 위에 있는데 그 사이 밖에서 merge 됐다
        withAuthenticatedUser("qv_demo");
        ConsoleBranchContext.init(UNIVERSE, state -> {});
        ConsoleBranchContext.setActiveBranch(500L, "quvibot-qv_demo-20260520-v0003");
        ConsoleBranchContext.setSessionId(QuviBotSessionStore.MODE_QUVIBOT, "sess-1");
        LayerVersion merged = LayerVersion.builder()
                .branchName("quvibot-qv_demo-20260520-v0003")
                .status(LayerVersionStatus.MERGED)
                .build();
        LayerVersionFixtures.withId(500L, merged);
        when(slVersionService.findVersionById(500L)).thenReturn(Optional.of(merged));

        LayerVersion main = LayerVersion.builder().branchName("main").build();
        LayerVersionFixtures.withId(100L, main);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));

        // When
        BranchContextService.EnsureResult result = service.resolveActiveBranch("qv_demo");

        // Then — 죽은 branch 를 재사용하지 않고 main 에 선다 (다음 Branch 는 agent 가 main 에서 연다)
        assertThat(result.versionId()).isEqualTo(100L);
        assertThat(result.branchName()).isEqualTo("main");
        assertThat(ConsoleBranchContext.currentVersionId()).isEqualTo(100L);
        verify(slVersionService, never()).createBranchForUniverse(any(), anyString(), anyString(), anyString(), any());
    }

    /**
     * Purpose: invariant — 화면이 고를 수 있는 branch 와 session 이 실제로 쓰는 branch 는 같다. 죽은 branch 를
     * 받아 주면 전환 직후의 편집이 그대로 갈 곳 없는 자리에 떨어진다.
     */
    @Test
    @DisplayName("switchBranchById — 죽은 branch 는 거절하고 session 을 옮기지 않는다")
    void switchRejectsDeadBranch() {
        // Given
        withAuthenticatedUser("qv_demo");
        ConsoleBranchContext.init(UNIVERSE, state -> {});
        ConsoleBranchContext.setActiveBranch(100L, "main");
        LayerVersion closed = LayerVersion.builder()
                .universeId(UNIVERSE)
                .branchName("quvibot-qv_demo-20260520-v0003")
                .status(LayerVersionStatus.CLOSED)
                .build();
        LayerVersionFixtures.withId(500L, closed);
        when(slVersionService.findVersionById(500L)).thenReturn(Optional.of(closed));

        // When / Then
        assertThatThrownBy(() -> service.switchBranchById(500L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(ConsoleBranchContext.currentVersionId()).isEqualTo(100L);
    }

    @Test
    @DisplayName("switchBranchById — 열린 branch 로 옮기면 session 키·운영자 포인터가 함께 따라온다")
    void switchMovesSessionAndPointer() {
        // Given
        withAuthenticatedUser("qv_demo");
        ConsoleBranchContext.init(UNIVERSE, state -> {});
        ConsoleBranchContext.setActiveBranch(100L, "main");
        ConsoleBranchContext.setSessionId(QuviBotSessionStore.MODE_QUVIBOT, "sess-1");
        LayerVersion open = LayerVersion.builder()
                .universeId(UNIVERSE)
                .branchName("quvibot-qv_demo-20260520-v0003")
                .status(LayerVersionStatus.ACTIVE)
                .build();
        LayerVersionFixtures.withId(500L, open);
        when(slVersionService.findVersionById(500L)).thenReturn(Optional.of(open));

        // When
        BranchContextService.BranchSnapshot snapshot = service.switchBranchById(500L);

        // Then — 화면이 보는 값(snapshot)과 session 이 쓰는 값(ctx)과 다른 표면이 읽는 포인터가 한 값이다
        assertThat(snapshot.versionId()).isEqualTo(500L);
        assertThat(snapshot.isMain()).isFalse();
        assertThat(ConsoleBranchContext.currentVersionId()).isEqualTo(500L);
        verify(sessionStore).saveBranch("sess-1", 500L);
        verify(pointerStore).point("qv_demo", UNIVERSE, 500L, NOW_AT);
    }

    /**
     * Purpose: incident — 2026-07-27 (위 회귀의 반대편). session id 없이 version 줄에서 고른 branch 는 첫 턴에
     * session 키가 생길 때 그 session 에도 저장돼야 한다 — 안 그러면 재연결 시 ctx 가 main 으로 리셋되고
     * session 영속도 비어 있어 같은 작업이 그 branch 를 잃는다.
     */
    @Test
    @DisplayName("resolveActiveBranch — ctx 가 branch 인데 session 영속이 비면 첫 턴에 채운다 + 운영자 포인터도 남긴다")
    void ensureBackfillsSessionBranchAndOperatorPointer() {
        // Given — 접속 직후 version 줄에서 고른 상태(session id 는 첫 턴인 지금 막 발급됨)
        ConsoleBranchContext.init(UNIVERSE, state -> {});
        ConsoleBranchContext.setActiveBranch(501L, "quvibot-qv_serp-20260727-v0001");
        ConsoleBranchContext.setSessionId(QuviBotSessionStore.MODE_QUVIBOT, "sess-1");
        givenOpenBranch(501L, "quvibot-qv_serp-20260727-v0001");
        when(sessionStore.loadBranch("sess-1")).thenReturn(null);

        // When
        BranchContextService.EnsureResult result =
                service.resolveActiveBranch("qv_serp");

        // Then — fork 하지 않고 그대로 쓰되, 두 영속 지점이 모두 채워진다.
        assertThat(result.versionId()).isEqualTo(501L);
        assertThat(result.wasForked()).isFalse();
        verify(sessionStore).saveBranch("sess-1", 501L);
        verify(pointerStore).point("qv_serp", UNIVERSE, 501L, NOW_AT);
        verify(slVersionService, never()).createBranchForUniverse(anyLong(), anyString(), anyString(), anyString(), anyLong());
    }

    /**
     * Purpose: incident — 2026-07-27 (위 회귀의 뒷면). `/branch` 후 eval 로 갔다가 agent 로
     * 돌아오면 상태바가 main 으로 돌아갔다. 재진입은 새 WS 접속이라 attach 가 branch 를 다시 resolve
     * 하는데, session id 는 첫 턴에 lazy 발급이라 session 키 영속이 비어 있었고 attach 는 그것만 봤다.
     * 결과적으로 eval 는 branch, agent 는 main 을 가리켜 정합이 반대 방향으로 깨졌다.
     */
    @Test
    @DisplayName("attachSession — session 영속이 없으면 운영자 포인터의 branch 로 복원 (2026-07-27 재진입 시 main 회귀)")
    void attachRestoresFromOperatorPointerWhenSessionHasNone() {
        // Given — 대화 없이 `/branch` 만 한 뒤 페이지를 떠났다 돌아온 상태:
        // session 이 없어 reattach sessionId 는 null 이고, 포인터에만 그 branch 가 남아 있다.
        withAuthenticatedUser("qv_serp");
        LayerVersion main = LayerVersion.builder()
                .branchName("main").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(100L, main);
        LayerVersion picked = LayerVersion.builder()
                .branchName("quvibot-qv_serp-20260727-v0001")
                .status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(501L, picked);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));
        when(sessionStore.loadBranch(null)).thenReturn(null);              // session 키 없음
        when(pointerStore.load("qv_serp", UNIVERSE)).thenReturn(pointer("qv_serp", 501L, freshTouch()));
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(picked));

        // When — 새 접속 attach (reattach session 없음)
        List<BranchContextService.BranchSnapshot> pushed = new ArrayList<>();
        service.attachSession(UNIVERSE, pushed::add);

        // Then — main 이 아니라 방금 고른 branch 로 복원되고, 클라이언트에도 그것이 통지된다.
        assertThat(ConsoleBranchContext.currentVersionId()).isEqualTo(501L);
        assertThat(ConsoleBranchContext.currentBranchName()).isEqualTo("quvibot-qv_serp-20260727-v0001");
        assertThat(pushed).isNotEmpty();
        assertThat(pushed.get(pushed.size() - 1).isMain()).isFalse();
    }

    @Test
    @DisplayName("attachSession — 포인터도 없으면 main. 포인터를 지우지는 않는다 (main 은 기본값이지 명시 선택 아님)")
    void attachFallsBackToMainWithoutTouchingPointer() {
        // Given
        withAuthenticatedUser("qv_serp");
        LayerVersion main = LayerVersion.builder()
                .branchName("main").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(100L, main);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));
        when(sessionStore.loadBranch(null)).thenReturn(null);
        when(pointerStore.load("qv_serp", UNIVERSE)).thenReturn(Optional.empty());

        // When
        service.attachSession(UNIVERSE, snap -> {});

        // Then
        assertThat(ConsoleBranchContext.currentVersionId()).isEqualTo(100L);
        verify(pointerStore, never()).clear("qv_serp", UNIVERSE);
    }

    /**
     * Purpose: invariant — 운영자 채널 포인터는 sliding TTL 을 갖는다. pin 은 "지금 이 작업을
     * 하는 중"이라는 뜻이지 영구 선언이 아니다 — 방치되면 main 으로 돌아가야 어제 branch 를 오늘도
     * 가리키는 일이 없다.
     */
    @Test
    @DisplayName("resolveActiveBranchForUser — 포인터가 1시간 넘게 방치되면 만료되고 main")
    void resolveActiveBranchExpiresIdlePointer() {
        // Given — 2시간 전에 마지막으로 건드린 포인터
        LayerVersion main = LayerVersion.builder()
                .branchName("main").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(100L, main);
        LayerVersion idle = LayerVersion.builder()
                .branchName("edit-qv_serp-20261013-v0001").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(501L, idle);
        when(pointerStore.load("qv_serp", UNIVERSE)).thenReturn(pointer("qv_serp", 501L, NOW - Duration.ofHours(2).toMillis()));
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(idle));
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));

        // When
        BranchContextService.BranchSnapshot snapshot = service.resolveActiveBranchForUser("qv_serp", UNIVERSE);

        // Then — 아직 열려 있는 branch 라도 만료 포인터는 정리되고 main 이다.
        assertThat(snapshot.isMain()).isTrue();
        verify(pointerStore).clear("qv_serp", UNIVERSE);
    }

    /** Purpose: invariant — 포인터는 마지막 활동에서 정확히 한 시간이 지나면 만료되고, 그 전에는 만료되지 않는다. */
    @Test
    @DisplayName("resolveActiveBranchForUser — 마지막 활동 후 한 시간에서 1ms 모자라면 아직 그 branch")
    void resolveActiveBranchKeepsPointerUntilTtl() {
        // Given
        LayerVersion working = LayerVersion.builder()
                .branchName("quvibot-qv_serp-20260727-v0001").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(501L, working);
        when(pointerStore.load("qv_serp", UNIVERSE)).thenReturn(pointer("qv_serp", 501L, NOW - Duration.ofHours(1).toMillis() + 1));
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(working));

        // When
        BranchContextService.BranchSnapshot snapshot = service.resolveActiveBranchForUser("qv_serp", UNIVERSE);

        // Then — 아직 그 branch
        assertThat(snapshot.versionId()).isEqualTo(501L);
        verify(pointerStore, never()).clear("qv_serp", UNIVERSE);
    }

    @Test
    @DisplayName("resolveActiveBranchForUser — 마지막 활동 후 정확히 한 시간이면 만료되고 main")
    void resolveActiveBranchExpiresPointerAtTtl() {
        // Given
        LayerVersion main = LayerVersion.builder()
                .branchName("main").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(100L, main);
        when(pointerStore.load("qv_serp", UNIVERSE)).thenReturn(pointer("qv_serp", 501L, NOW - Duration.ofHours(1).toMillis()));
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));

        // When
        BranchContextService.BranchSnapshot snapshot = service.resolveActiveBranchForUser("qv_serp", UNIVERSE);

        // Then
        assertThat(snapshot.isMain()).isTrue();
        verify(pointerStore).clear("qv_serp", UNIVERSE);
    }

    @Test
    @DisplayName("화면 쓰기 touch — 포인터가 쓴 branch 를 가리키면 시각만 민다")
    void screenWriteSlidesPointerOnSameBranch() {
        // Given — 30분 전에 판 branch 에서 화면으로만 작업 중
        LayerVersion branch = LayerVersion.builder()
                .branchName("edit-qv_serp-20261013-v0001").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(501L, branch);
        when(pointerStore.load("qv_serp", UNIVERSE)).thenReturn(pointer("qv_serp", 501L, NOW - Duration.ofMinutes(30).toMillis()));
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(branch));

        // When
        service.touchOperatorBranchForUser("qv_serp", UNIVERSE, 501L);

        // Then
        verify(pointerStore).point("qv_serp", UNIVERSE, 501L, NOW_AT);
        verify(sessionStore, never()).saveBranch(anyString(), anyLong());
    }

    @Test
    @DisplayName("화면 쓰기 touch — 포인터가 살아서 다른 branch 를 가리키면 빼앗지 않는다")
    void screenWriteDoesNotStealPointer() {
        // Given — 콘솔에서 고른 502 가 살아 있는데 다른 탭이 501 에 쓴다
        LayerVersion picked = LayerVersion.builder()
                .branchName("quvibot-qv_serp-20261013-v0001").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(502L, picked);
        when(pointerStore.load("qv_serp", UNIVERSE)).thenReturn(pointer("qv_serp", 502L, freshTouch()));
        when(slVersionService.findVersionById(502L)).thenReturn(Optional.of(picked));

        // When
        service.touchOperatorBranchForUser("qv_serp", UNIVERSE, 501L);

        // Then — 포인터는 502 그대로
        verify(sessionStore, never()).saveBranch(anyString(), anyLong());
        verify(pointerStore, never()).point(any(), any(), any(), any());
    }

    @Test
    @DisplayName("화면 쓰기 touch — 포인터가 만료됐으면 지금 쓴 branch 로 다시 세운다")
    void screenWriteRestoresExpiredPointer() {
        // Given — 2시간 전 포인터. 화면은 그동안 열린 채 501 을 보고 있었다
        LayerVersion branch = LayerVersion.builder()
                .branchName("edit-qv_serp-20261013-v0001").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(501L, branch);
        when(pointerStore.load("qv_serp", UNIVERSE)).thenReturn(pointer("qv_serp", 501L, NOW - Duration.ofHours(2).toMillis()));
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(branch));

        // When
        service.touchOperatorBranchForUser("qv_serp", UNIVERSE, 501L);

        // Then
        verify(pointerStore).point("qv_serp", UNIVERSE, 501L, NOW_AT);
    }

    @Test
    @DisplayName("화면 쓰기 touch — main 이나 닫힌 branch 로는 포인터를 세우지 않는다")
    void screenWriteNeverPointsAtMainOrDeadBranch() {
        // Given — 포인터 없음
        LayerVersion main = LayerVersion.builder()
                .branchName("main").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(100L, main);
        LayerVersion closed = LayerVersion.builder()
                .branchName("edit-qv_serp-20261013-v0001").status(LayerVersionStatus.CLOSED).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(501L, closed);
        when(slVersionService.findVersionById(100L)).thenReturn(Optional.of(main));
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(closed));

        // When
        service.touchOperatorBranchForUser("qv_serp", UNIVERSE, 100L);
        service.touchOperatorBranchForUser("qv_serp", UNIVERSE, 501L);

        // Then
        verify(pointerStore, never()).point(any(), any(), any(), any());
    }

    @Test
    @DisplayName("resolveActiveBranch — 같은 branch 로 계속 작업하면 포인터 시각이 밀린다 (작업 중 만료 방지)")
    void ensureSlidesOperatorPointerWhileWorking() {
        // Given — 30분 전부터 같은 branch 로 작업 중 (session id 는 아직 없음)
        ConsoleBranchContext.init(UNIVERSE, state -> {});
        ConsoleBranchContext.setActiveBranch(501L, "quvibot-qv_serp-20260727-v0001");
        givenOpenBranch(501L, "quvibot-qv_serp-20260727-v0001");

        // When
        service.resolveActiveBranch("qv_serp");

        // Then — 같은 branch 로 지금 시각이 다시 적힌다. session 키는 없으니 건드리지 않는다.
        verify(pointerStore).point("qv_serp", UNIVERSE, 501L, NOW_AT);
        verify(sessionStore, never()).saveBranch(anyString(), anyLong());
    }

    /**
     * Purpose: invariant — agent 가 가리키는 branch 와 다른 표면이 보는 branch 는 항상
     * 같다. agent 쪽에서 branch 가 정해지는 모든 경로가 포인터를 맞춰야 성립하는데,
     * `/resume` 만 빠져 있으면 "agent 는 main, eval 는 직전 branch" 로 갈린다.
     */
    @Test
    @DisplayName("refreshActiveBranch(/resume) — main session 을 고르면 포인터도 함께 푼다 (두 화면 동기화)")
    void resumeToMainSessionReleasesOperatorPointer() {
        // Given — branch 를 가리키던 중 `/resume` 으로 main 을 튜닝하던 session 을 골랐다
        withAuthenticatedUser("qv_serp");
        ConsoleBranchContext.init(UNIVERSE, state -> {});
        ConsoleBranchContext.setActiveBranch(501L, "quvibot-qv_serp-20260727-v0001");
        ConsoleBranchContext.setSessionId(QuviBotSessionStore.MODE_QUVIBOT, "sess-main");
        LayerVersion main = LayerVersion.builder()
                .branchName("main").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(100L, main);
        when(sessionStore.loadBranch("sess-main")).thenReturn(null);   // 그 session 엔 branch 없음
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));

        // When
        service.refreshActiveBranch();

        // Then — 이 접속은 main 으로 가고 포인터도 풀린다. 고른 session 이 지시이므로 포인터로 되돌아가지 않는다.
        assertThat(ConsoleBranchContext.currentVersionId()).isEqualTo(100L);
        verify(pointerStore).clear("qv_serp", UNIVERSE);
        verify(pointerStore, never()).load("qv_serp", UNIVERSE);
    }

    /**
     * Purpose: invariant — 작업 중에는 pin 이 만료되지 않는다. 턴에서만 TTL 을 밀면
     * `/diff`·`/merge`·로그 조회로 한 시간을 보낸 운영자의 pin 이 작업 도중 풀린다.
     */
    @Test
    @DisplayName("touchActiveBranch — 명령이든 자연어든 입력이 들어오면 TTL 이 밀린다")
    void touchSlidesTtlOnAnyInput() {
        // Given — 50분 전부터 이 branch 로 작업 중 (만료까지 10분 남음)
        withAuthenticatedUser("qv_serp");
        ConsoleBranchContext.init(UNIVERSE, state -> {});
        ConsoleBranchContext.setActiveBranch(501L, "quvibot-qv_serp-20260727-v0001");
        LayerVersion working = LayerVersion.builder()
                .branchName("quvibot-qv_serp-20260727-v0001").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(501L, working);
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(working));
        when(pointerStore.load("qv_serp", UNIVERSE)).thenReturn(pointer("qv_serp", 501L, NOW - Duration.ofMinutes(50).toMillis()));

        // When — 입력 진입점이 호출
        service.touchActiveBranch();

        // Then — 같은 branch 로 지금 시각이 적혀 만료 시계가 다시 1시간.
        verify(pointerStore).point("qv_serp", UNIVERSE, 501L, NOW_AT);
        verify(sessionStore, never()).saveBranch(anyString(), anyLong());
    }

    @Test
    @DisplayName("touchActiveBranch — 다른 탭이 나중에 고른 branch 를 가리키는 살아 있는 포인터는 되돌리지 않는다")
    void touchDoesNotTakeBackAnotherTabsLaterChoice() {
        // Given — 이 탭은 501 위, 다른 탭이 방금 502 를 골랐다
        withAuthenticatedUser("qv_serp");
        ConsoleBranchContext.init(UNIVERSE, state -> {});
        ConsoleBranchContext.setActiveBranch(501L, "quvibot-qv_serp-20260727-v0001");
        LayerVersion picked = LayerVersion.builder()
                .branchName("quvibot-qv_serp-20261013-v0002").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(502L, picked);
        when(pointerStore.load("qv_serp", UNIVERSE)).thenReturn(pointer("qv_serp", 502L, freshTouch()));
        when(slVersionService.findVersionById(502L)).thenReturn(Optional.of(picked));

        // When — 이 탭에서 /diff
        service.touchActiveBranch();

        // Then — 포인터는 502 그대로
        verify(sessionStore, never()).saveBranch(anyString(), anyLong());
        verify(pointerStore, never()).point(any(), any(), any(), any());
    }

    @Test
    @DisplayName("touchActiveBranch — PR 이 열린 branch 위의 입력은 만료된 포인터를 그 branch 로 다시 세운다")
    void touchRestoresExpiredPointerOnPrOpenBranch() {
        // Given — 501 에 PR 을 열고 한 시간 넘게 쉬었다
        withAuthenticatedUser("qv_serp");
        ConsoleBranchContext.init(UNIVERSE, state -> {});
        ConsoleBranchContext.setActiveBranch(501L, "quvibot-qv_serp-20260727-v0001");
        LayerVersion prOpen = LayerVersion.builder()
                .branchName("quvibot-qv_serp-20260727-v0001").status(LayerVersionStatus.PR_OPEN).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(501L, prOpen);
        when(pointerStore.load("qv_serp", UNIVERSE)).thenReturn(pointer("qv_serp", 501L, NOW - Duration.ofHours(2).toMillis()));
        when(slVersionService.findVersionById(501L)).thenReturn(Optional.of(prOpen));

        // When — 이 탭에서 /diff
        service.touchActiveBranch();

        // Then — 다른 화면이 main 으로 떨어지지 않는다
        verify(pointerStore).point("qv_serp", UNIVERSE, 501L, NOW_AT);
    }

    @Test
    @DisplayName("touchActiveBranch — main 위에선 아무 것도 하지 않는다 (밀어둘 pin 이 없다)")
    void touchIsNoOpOnMain() {
        // Given
        withAuthenticatedUser("qv_serp");
        ConsoleBranchContext.init(UNIVERSE, state -> {});
        ConsoleBranchContext.setActiveBranch(100L, "main");

        // When
        service.touchActiveBranch();

        // Then
        verify(pointerStore, never()).point(any(), any(), any(), any());
        verify(sessionStore, never()).saveBranch(anyString(), anyLong());
    }

    /**
     * Purpose: incident — 2026-11-28. 화면에서 main 을 고른 뒤 이전 branch 를 보던 다른 탭이 저장하면 포인터가 그 branch 로
     * 되살아나, 새로고침해도 main 으로 가지지 않았다(main 선택이 포인터를 지워 "만료" 와 구분되지 않았다).
     */
    @Test
    @DisplayName("화면에서 main 을 고르면 포인터를 지우지 않고 main 을 가리키게 한다")
    void choosingMainPointsThePointerAtMain() {
        // Given
        LayerVersion main = LayerVersion.builder()
                .branchName("main").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(100L, main);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));

        // When
        BranchContextService.BranchSnapshot snapshot = service.switchBranchForUser("qv_serp", UNIVERSE, null);

        // Then
        assertThat(snapshot.isMain()).isTrue();
        verify(pointerStore).point("qv_serp", UNIVERSE, 100L, NOW_AT);
        verify(pointerStore, never()).clear(any(), any());
    }

    @Test
    @DisplayName("화면 쓰기 touch — 포인터가 main 을 가리키면 쓴 branch 로 되살리지 않는다")
    void screenWriteDoesNotOverridePointerAtMain() {
        // Given — main 을 고른 직후, 다른 탭이 501 에 쓴다
        LayerVersion main = LayerVersion.builder()
                .branchName("main").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(100L, main);
        when(pointerStore.load("qv_serp", UNIVERSE)).thenReturn(pointer("qv_serp", 100L, freshTouch()));
        when(slVersionService.findVersionById(100L)).thenReturn(Optional.of(main));

        // When
        service.touchOperatorBranchForUser("qv_serp", UNIVERSE, 501L);

        // Then — 포인터는 main 그대로
        verify(pointerStore, never()).point(any(), any(), any(), any());
        verify(sessionStore, never()).saveBranch(anyString(), anyLong());
    }

    @Test
    @DisplayName("main 을 가리키는 포인터는 오래 지나도, 병합으로 main 의 versionId 가 바뀌어도 지우지 않고 main 으로 읽는다")
    void pointerAtMainNeverExpiresOrGoesStale() {
        // Given — 2시간 전에 main(옛 versionId 100, 지금은 병합으로 밀려난 것)을 골랐다
        LayerVersion oldMain = LayerVersion.builder()
                .branchName("main").status(LayerVersionStatus.MERGED).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(100L, oldMain);
        LayerVersion currentMain = LayerVersion.builder()
                .branchName("main").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE).build();
        LayerVersionFixtures.withId(110L, currentMain);
        when(pointerStore.load("qv_serp", UNIVERSE))
                .thenReturn(pointer("qv_serp", 100L, NOW - Duration.ofHours(2).toMillis()));
        when(slVersionService.findVersionById(100L)).thenReturn(Optional.of(oldMain));
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(currentMain));

        // When
        BranchContextService.BranchSnapshot snapshot = service.resolveActiveBranchForUser("qv_serp", UNIVERSE);
        service.touchOperatorBranchForUser("qv_serp", UNIVERSE, 501L);

        // Then
        assertThat(snapshot.isMain()).isTrue();
        assertThat(snapshot.versionId()).isEqualTo(110L);
        verify(pointerStore, never()).clear(any(), any());
        verify(pointerStore, never()).point(any(), any(), any(), any());
    }

    /** TTL 판정용 — 방금 활동한 것으로 취급되는 시각. */
    private static Long freshTouch() {
        return NOW;
    }

    private static Optional<QuviBotBranchPointer> pointer(String userId, Long versionId, long touchedAtMillis) {
        return Optional.of(QuviBotBranchPointer.builder().userId(userId).universeId(UNIVERSE).versionId(versionId)
                .touchedAt(LocalDateTime.ofInstant(Instant.ofEpochMilli(touchedAtMillis), CLOCK.getZone())).build());
    }

    /** AuthContext 는 SecurityContext 의 QuviUserDetails 를 읽는다 — attach 경로가 그걸 쓴다. */
    private static void withAuthenticatedUser(String userId) {
        User user = User.builder().userId(userId).build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(new QuviUserDetails(user, UserFixtures.OPERATOR_ROLES), null, List.of()));
    }

    /**
     * ctx 가 가리키는 branch 가 아직 열려 있다고 세운다 — {@code resolveActiveBranch} 는 turn 전에
     * 그 branch 가 살아 있는지 확인하므로 이 stub 이 없으면 main 으로 내려간다.
     */
    private void givenOpenBranch(Long versionId, String branchName) {
        LayerVersion open = LayerVersion.builder()
                .branchName(branchName)
                .status(LayerVersionStatus.ACTIVE)
                .build();
        LayerVersionFixtures.withId(versionId, open);
        lenient().when(slVersionService.findVersionById(versionId)).thenReturn(Optional.of(open));
    }
}
