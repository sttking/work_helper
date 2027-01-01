package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.tool.ToolState;
import static org.mockito.ArgumentMatchers.eq;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import static org.mockito.Mockito.mock;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.CreateBranchHandler;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.McpBranchPointerRepository;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.service.branchcontext.McpBranchPointerStore;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-07-20 MCP 정방향 session 의 target branch 가 운영자의 TUI session 전환에 따라
 * 조용히 바뀌던 wrong-target 회귀. 증상: MCP 가 아직 write 를 안 한 session 은 매 호출
 * {@code mostRecentSessionId}(운영자의 가장 최근 TUI session)로 branch 를 다시 해석해, 운영자가 TUI 에서
 * {@code /branch}·{@code /clear}·{@code /resume} 하면 같은 MCP session 안에서 read 가 본 branch 와
 * write 가 쓰는 branch 가 어긋났다(GetTableSchema read-before-edit 게이트는 A 로 통과, edit 은 B 에 착지).
 * runTest 도 어느 branch 를 테스트했는지가 호출 순간의 TUI 상태에 좌우됐다. MCP 엔 status bar 도
 * branch picker 도 없어 관측 불가능한 오염이었다.
 *
 * branch 관리 tool({@code getBranch}/{@code useBranch})은 agent 카탈로그에서 제거됐으므로 여기서
 * 검증하지 않는다 — 사람용 창구는 {@link McpServerPromptService} 와 그 테스트가 소유한다.
 *
 * 2026-11-12 추가 — 같은 사람의 첫 write 두 개가 동시에 오면(session 없는 revision 은 요청마다 lock 이 새롭다) 각자 branch 를
 * fork 해 하나만 포인터에 남고 나머지는 아무도 읽지 않는 branch 로 쓰였다.
 *
 * PR 이 열려 얼린 branch 는 stale pin 이 아니다 — 작업 채널은 그 branch 를 계속 가리키고, read 는 통과하며 edit 은
 * write 게이트가 "PR 을 취소하면 재개" 이유로 거절한다(다른 branch 를 고르라는 안내로 끊지 않는다).
 *
 * 2026-11-26 — pin 한 Branch 를 콘솔에서 머지하자 그 연결의 tools/list 가 거절돼 읽기 도구까지 통째로 사라졌고, 재접속도 같은
 * Branch 에 다시 pin 해 사람이 branch 명령을 칠 때까지 풀리지 않았다. 이제 머지·닫힘·삭제된 pin 은 지금 main 으로 옮기고 알린다.
 *
 * session 이 열린 동안 그 사람의 Universe 가 바뀌면 호출을 끊는다 — pin·fork 는 옛 Universe 를, 도구 표면은 새 Universe 를 봐
 * 한 호출이 두 Universe 를 섞었다.
 *
 * main pin 에서 CreateBranch 가 다른 열린 Branch 의 이름을 받으면 거절하고 session 은 main 에 남는다 — 이 표면에는 사람이 있어,
 * 번호를 붙여 여는 것은 사람 없는 run 의 길이다.
 *
 * main pin 에서 Version 의 값을 실은 확인 카드(설정, Eval Case 파일 반입)는 이름으로는 write 가 아니라 fork 할 길 없이 main 의
 * versionId 를 실었고, 사람이 받아들인 결정은 version write guard 에 거절됐다(run issue #9993) — 카드를 세울 때 첫 write 처럼 fork 한다.
 * 사람에게 물을 수 없는 client 의 카드는 아무것도 쓰지 못하니 fork 하지 않는다.
 *
 * Rule: MSF-I2, SV-I27, MSF-A5, MSF-A6, MSF-C2, MSF-C6, MSF-C8, MSF-I1, MSF-I4, SV-C20
 */
@ExtendWith(MockitoExtension.class)
class McpSessionBranchPinTest {

    private static final Long UNIVERSE_ID = 901L;
    private static final String USER = "qv_demo";

    @Mock
    private QuviRuntimeConfigurationProvider configProvider;
    @Mock
    private ComponentFactory componentFactory;
    @Mock
    private BranchContextService branchContextService;
    @Mock
    private SlVersionService slVersionService;

    @Mock
    private ToolPolicyService toolPolicyService;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private SettingService settingService;

    // 호출마다 시작점의 DB 를 푼다 — 비어 있으면 시작점 없이 돈다
    @Mock
    private DbSourceService dbConnectionService;

    @InjectMocks
    private McpServerToolService toolService;

    /** dispatch 된 operator tool handler 가 실제로 본 versionId — pin 이 지켜졌는지의 관측점. */
    private final AtomicReference<Long> dispatchedVersionId = new AtomicReference<>();

    private McpSession session;

    @BeforeEach
    void setUp() {
        lenient().when(toolPolicyService.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        lenient().when(settingService.universeIdOf(USER)).thenReturn(UNIVERSE_ID);
        session = new McpSession("mcp-sess-1", McpSurface.ONE, USER, UNIVERSE_ID, System.currentTimeMillis());
    }

    @Test
    @DisplayName("pin 된 session 은 운영자가 TUI 에서 branch 를 바꿔도 같은 branch 로 dispatch 한다")
    void pinnedSessionIgnoresOperatorBranchSwitch() {
        // Given — session 은 branch A(500) 에 pin 됐고, 그 사이 운영자는 TUI 에서 B(900) 로 옮겼다
        session.pinBranch(500L, "mcp-qv_demo-20260720-v0001", false);
        when(slVersionService.findVersionById(500L))
                .thenReturn(Optional.of(branch(500L, "mcp-qv_demo-20260720-v0001", LayerVersionStatus.ACTIVE)));
        stubSurface();

        // When — read tool 호출 (write 이력이 없어 예전 모델이면 여기서 재해석됐다)
        JsonNode result = toolService.callTool(session, "GetTableSchema", Map.of());

        // Then — A 로 dispatch. 운영자 session 은 조회조차 하지 않는다
        assertThat(result.get("isError").asBoolean()).isFalse();
        assertThat(dispatchedVersionId.get()).isEqualTo(500L);
        verify(branchContextService, never()).resolveActiveBranchForUser(anyString(), anyLong());
    }

    @Test
    @DisplayName("pin 한 Branch 가 머지되면 연결을 지금 main 으로 옮겨 읽기를 통과시키고, 그 사실을 응답 맨 앞에 싣는다")
    void aMergedPinMovesToMainAndTheReadPasses() {
        // Given — 운영자가 그 branch 를 merge 했고 채널 포인터는 아직 그것을 가리킨다
        session.pinBranch(500L, "mcp-qv_demo-20260720-v0001", false);
        when(slVersionService.findVersionById(500L))
                .thenReturn(Optional.of(branch(500L, "mcp-qv_demo-20260720-v0001", LayerVersionStatus.MERGED)));
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(branch(200L, "main", LayerVersionStatus.ACTIVE)));
        when(branchContextService.mcpChannelPin(USER, UNIVERSE_ID))
                .thenReturn(new BranchContextService.BranchSnapshot(500L, "mcp-qv_demo-20260720-v0001", false));
        stubSurface();

        // When
        JsonNode result = toolService.callTool(session, "GetTableSchema", Map.of());

        // Then — 지금 main 으로 읽고, 재접속이 같은 Branch 에 다시 pin 하지 않게 포인터를 지운다
        assertThat(result.get("isError").asBoolean()).isFalse();
        assertThat(dispatchedVersionId.get()).isEqualTo(200L);
        assertThat(session.isPinnedMain()).isTrue();
        assertThat(result.get("content").get(0).get("text").asText())
                .contains("mcp-qv_demo-20260720-v0001").contains("merged into main").contains("current main");
        verify(branchContextService).forgetMcpBranch(USER, UNIVERSE_ID);
        verify(branchContextService, never()).forkBranchForUser(anyString(), anyLong());
    }

    @Test
    @DisplayName("머지된 Branch 의 pin 위의 쓰기는 main 에 쓰지 않고 지금 main 에서 새 Branch 를 fork 한다")
    void aWriteOnAMergedPinForksFromTheCurrentMain() {
        // Given
        session.pinBranch(500L, "mcp-qv_demo-20260720-v0001", false);
        when(slVersionService.findVersionById(500L))
                .thenReturn(Optional.of(branch(500L, "mcp-qv_demo-20260720-v0001", LayerVersionStatus.CLOSED)));
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(branch(200L, "main", LayerVersionStatus.ACTIVE)));
        when(branchContextService.forkBranchForUser(USER, UNIVERSE_ID))
                .thenReturn(new BranchContextService.EnsureResult(700L, "mcp-qv_demo-20260720-v0002", true));
        stubSurface();

        // When
        JsonNode result = toolService.callTool(session, "editColumn", Map.of());

        // Then — main pin 규칙 그대로: 새 Branch 에 쓰고 그것을 pin 한다
        assertThat(result.get("content").get(0).get("text").asText()).contains("was closed");
        assertThat(dispatchedVersionId.get()).isEqualTo(700L);
        assertThat(session.isPinnedMain()).isFalse();
        assertThat(session.getPinnedVersionId()).isEqualTo(700L);
    }

    @Test
    @DisplayName("묻고 답하는 사이 pin 한 Branch 가 머지되면, 받아들인 결정은 지금 main 에서 fork 한 Branch 에 쓰고 그 사실을 알린다")
    void aDecisionOnAMergedPinForksFromTheCurrentMain() {
        // Given — 결정을 물을 때의 Branch 가 답을 받기 전에 머지됐고, 채널 포인터는 아직 그것을 가리킨다
        session.pinBranch(500L, "mcp-qv_demo-20260720-v0001", false);
        when(slVersionService.findVersionById(500L))
                .thenReturn(Optional.of(branch(500L, "mcp-qv_demo-20260720-v0001", LayerVersionStatus.MERGED)));
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(branch(200L, "main", LayerVersionStatus.ACTIVE)));
        when(branchContextService.mcpChannelPin(USER, UNIVERSE_ID))
                .thenReturn(new BranchContextService.BranchSnapshot(500L, "mcp-qv_demo-20260720-v0001", false));
        when(branchContextService.forkBranchForUser(USER, UNIVERSE_ID))
                .thenReturn(new BranchContextService.EnsureResult(700L, "mcp-qv_demo-20260720-v0002", true));
        AtomicReference<Long> written = new AtomicReference<>();
        AtomicReference<String> told = new AtomicReference<>();

        // When
        JsonNode result = toolService.decide(session, b -> {
            written.set(b.get());
            told.set(b.notice());
            return McpToolSupport.toolResult(JsonMappers.DEFAULT, "{\"decision\":\"apply\"}", false);
        });

        // Then — 사라진 Branch 가 아니라 지금 main 에서 연 새 Branch 에 쓴다
        assertThat(written.get()).isEqualTo(700L);
        assertThat(session.getPinnedVersionId()).isEqualTo(700L);
        assertThat(result.get("content").get(0).get("text").asText())
                .contains("mcp-qv_demo-20260720-v0001").contains("merged into main");
        assertThat(branchCreated(result)).isTrue();
        // 결정이 다시 물으면(input_required, content 없음) 이 알림을 물음에 싣는다
        assertThat(told.get()).contains("mcp-qv_demo-20260720-v0001").contains("merged into main");
        verify(branchContextService).forgetMcpBranch(USER, UNIVERSE_ID);
    }

    @Test
    @DisplayName("다른 Universe 의 Version 에 pin 돼 있으면 결정도 main 으로 옮기지 않고 그 pin 을 넘긴다 — 쓰기 경로가 거절한다")
    void aDecisionOnAPinOfAnotherUniverseDoesNotMove() {
        session.pinBranch(500L, "mcp-qv_demo-20260720-v0001", false);
        LayerVersion foreign = LayerVersionFixtures.withId(500L, LayerVersion.builder()
                .branchName("mcp-qv_demo-20260720-v0001").status(LayerVersionStatus.ACTIVE).universeId(902L).build());
        when(slVersionService.findVersionById(500L)).thenReturn(Optional.of(foreign));
        AtomicReference<Long> written = new AtomicReference<>();

        toolService.decide(session, b -> {
            written.set(b.get());
            return McpToolSupport.toolResult(JsonMappers.DEFAULT, "{\"decision\":\"apply\"}", false);
        });

        assertThat(written.get()).isEqualTo(500L);
        verify(branchContextService, never()).forkBranchForUser(anyString(), anyLong());
        verify(branchContextService, never()).forgetMcpBranch(anyString(), anyLong());
    }

    @Test
    @DisplayName("다른 Universe 의 Version 에 pin 돼 있으면 main 으로 옮기지 않고 호출을 끊는다")
    void aPinOfAnotherUniverseFailsWithoutMoving() {
        // Given
        session.pinBranch(500L, "mcp-qv_demo-20260720-v0001", false);
        LayerVersion foreign = LayerVersionFixtures.withId(500L, LayerVersion.builder()
                .branchName("mcp-qv_demo-20260720-v0001").status(LayerVersionStatus.ACTIVE).universeId(902L).build());
        when(slVersionService.findVersionById(500L)).thenReturn(Optional.of(foreign));

        // When
        JsonNode result = toolService.callTool(session, "editColumn", Map.of());

        // Then
        assertThat(result.get("isError").asBoolean()).isTrue();
        assertThat(result.get("content").get(0).get("text").asText())
                .contains("not an active branch of this connection's universe").contains("/mcp__quvi-data__branch");
        assertThat(session.getPinnedVersionId()).isEqualTo(500L);
        verifyNoInteractions(componentFactory);
        verify(branchContextService, never()).forgetMcpBranch(anyString(), anyLong());
    }

    @Test
    @DisplayName("session 이 열린 뒤 그 사람의 Universe 가 바뀌면 옛 Universe 의 pin 으로 dispatch 하지 않는다")
    void universeChangedAfterInitializeFailsTheCall() {
        // Given — Branch pin 은 initialize 때의 Universe(901) 것인데, 그 사이 이 사람은 902 로 옮겨졌다
        session.pinBranch(500L, "mcp-qv_demo-20260720-v0001", false);
        when(settingService.universeIdOf(USER)).thenReturn(902L);

        // When
        JsonNode result = toolService.callTool(session, "GetTableSchema", Map.of());

        // Then — 새 Universe 의 도구 표면을 옛 Branch 로 조립하지 않고, 재접속 안내로 끊는다
        assertThat(result.get("isError").asBoolean()).isTrue();
        assertThat(result.get("content").get(0).get("text").asText())
                .contains("Universe changed")
                .contains("reconnect");
        verifyNoInteractions(componentFactory);
        assertThat(session.getPinnedVersionId()).isEqualTo(500L);
    }

    @Test
    @DisplayName("Universe 가 바뀐 main pin session 의 write 는 옛 Universe 에 Branch 를 만들지 않는다")
    void universeChangedWriteOnMainPinCreatesNoBranch() {
        // Given
        session.pinBranch(100L, "main", true);
        when(settingService.universeIdOf(USER)).thenReturn(902L);

        // When
        JsonNode result = toolService.callTool(session, "editColumn", Map.of());

        // Then
        assertThat(result.get("isError").asBoolean()).isTrue();
        assertThat(session.isPinnedMain()).isTrue();
        verify(branchContextService, never()).forkBranchForUser(anyString(), any());
        verify(branchContextService, never()).rememberMcpBranch(anyString(), any(), any());
    }

    @Test
    @DisplayName("PR 이 열려 얼린 branch 에 pin 된 session 의 read 는 그 branch 로 dispatch 된다")
    void frozenPinStillServesReads() {
        // Given — session 이 pin 한 branch 에 PR 이 열렸다
        session.pinBranch(500L, "mcp-qv_demo-20260720-v0001", false);
        when(slVersionService.findVersionById(500L))
                .thenReturn(Optional.of(branch(500L, "mcp-qv_demo-20260720-v0001", LayerVersionStatus.PR_OPEN)));
        stubSurface();

        // When
        JsonNode result = toolService.callTool(session, "GetTableSchema", Map.of());

        // Then — stale pin 으로 끊지 않고 같은 branch 를 읽는다
        assertThat(result.get("isError").asBoolean()).isFalse();
        assertThat(dispatchedVersionId.get()).isEqualTo(500L);
    }

    @Test
    @DisplayName("PR 이 열려 얼린 branch 에 pin 된 session 의 write 는 write 게이트까지 가고 pin 은 그대로다")
    void frozenPinWriteReachesWriteGateWithoutMovingPin() {
        // Given — 얼린 branch 에 pin. write 게이트는 PR_OPEN 을 PR 취소 안내로 거절한다
        session.pinBranch(500L, "mcp-qv_demo-20260720-v0001", false);
        when(slVersionService.findVersionById(500L))
                .thenReturn(Optional.of(branch(500L, "mcp-qv_demo-20260720-v0001", LayerVersionStatus.PR_OPEN)));
        stubSurface();

        // When
        JsonNode result = toolService.callTool(session, "editColumn", Map.of());

        // Then — 핸들러가 그 branch 로 불렸고(거절 이유는 거기서 정해진다), stale pin 안내도 fork 도 없다
        assertThat(dispatchedVersionId.get()).isEqualTo(500L);
        assertThat(result.get("content").get(0).get("text").asText())
                .doesNotContain("not an active branch of this connection");
        assertThat(session.isPinnedMain()).isFalse();
        assertThat(session.getPinnedVersionId()).isEqualTo(500L);
    }

    @Test
    @DisplayName("main pin session 의 첫 write 만 fork 하고, 이후 read 도 그 branch 를 본다")
    void mainPinnedSessionForksOnFirstWriteOnly() {
        // Given — main 에 pin (initialize 가 fork 하지 않았다)
        session.pinBranch(100L, "main", true);
        when(branchContextService.forkBranchForUser(USER, UNIVERSE_ID))
                .thenReturn(new BranchContextService.EnsureResult(501L, "mcp-qv_demo-20260720-v0001", true));
        lenient().when(slVersionService.findVersionById(501L))
                .thenReturn(Optional.of(branch(501L, "mcp-qv_demo-20260720-v0001", LayerVersionStatus.ACTIVE)));
        stubSurface();

        // When — write 한 번, 그 다음 read 한 번
        toolService.callTool(session, "editColumn", Map.of());
        Long afterWrite = dispatchedVersionId.get();
        toolService.callTool(session, "GetTableSchema", Map.of());

        // Then — fork 는 1회뿐이고 read 도 같은 branch
        assertThat(afterWrite).isEqualTo(501L);
        assertThat(dispatchedVersionId.get()).isEqualTo(501L);
        verify(branchContextService).forkBranchForUser(USER, UNIVERSE_ID);
        assertThat(session.getPinnedVersionId()).isEqualTo(501L);
        assertThat(session.isPinnedMain()).isFalse();
    }

    @Test
    @DisplayName("fork 는 MCP 채널 포인터에 기록된다 — session 이 죽어도 다음 접속이 이어받도록")
    void forkIsRememberedOnTheMcpChannelPointer() {
        // Given — main pin session
        session.pinBranch(100L, "main", true);
        when(branchContextService.forkBranchForUser(USER, UNIVERSE_ID))
                .thenReturn(new BranchContextService.EnsureResult(501L, "mcp-qv_demo-20260720-v0001", true));
        stubSurface();

        // When — 첫 write 가 fork 를 일으킨다
        toolService.callTool(session, "editColumn", Map.of());

        // Then — session pin 만으로 끝내지 않는다. session 은 유휴 TTL·client 재시작·서버 재기동으로 언제든
        // 죽고 그때 client 는 말없이 재-initialize 하므로, 포인터에
        // 남기지 않으면 재접속이 main 에서 새로 fork 해 작업이 갈라진다.
        verify(branchContextService).rememberMcpBranch(USER, UNIVERSE_ID, 501L);
    }

    @Test
    @DisplayName("채널 포인터를 읽지 못하면 main pin 의 write 는 fork 하기 전에 실패한다 — 다음 write 가 포인터의 Branch 를 이어받는다")
    void aWriteFailsBeforeForkingWhenTheChannelPointerCannotBeRead() {
        // Given — 읽기는 포인터가 사는 행에서 실패한다
        session.pinBranch(100L, "main", true);
        BranchContextService overBrokenStorage = overBrokenPointerStorage();
        when(branchContextService.resolveMcpBranch(USER, UNIVERSE_ID))
                .thenAnswer(inv -> overBrokenStorage.resolveMcpBranch(USER, UNIVERSE_ID));
        stubSurface();

        // When
        JsonNode result = toolService.callTool(session, "editColumn", Map.of());

        // Then
        assertThat(result.get("isError").asBoolean()).isTrue();
        assertThat(result.toString()).contains("retry shortly").doesNotContain("db down");
        assertThat(dispatchedVersionId.get()).isNull();
        assertThat(session.isPinnedMain()).isTrue();
        verify(branchContextService, never()).forkBranchForUser(anyString(), anyLong());
        verify(branchContextService, never()).rememberMcpBranch(anyString(), anyLong(), anyLong());
    }

    @Test
    @DisplayName("머지된 pin 을 옮기다 채널 포인터를 읽지 못하면 pin 은 그대로다 — 다음 호출이 옮기며 알린다")
    void aMergedPinStaysWhenTheChannelPointerCannotBeRead() {
        // Given
        session.pinBranch(500L, "mcp-qv_demo-20260720-v0001", false);
        when(slVersionService.findVersionById(500L))
                .thenReturn(Optional.of(branch(500L, "mcp-qv_demo-20260720-v0001", LayerVersionStatus.MERGED)));
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(branch(200L, "main", LayerVersionStatus.ACTIVE)));
        BranchContextService overBrokenStorage = overBrokenPointerStorage();
        when(branchContextService.mcpChannelPin(USER, UNIVERSE_ID))
                .thenAnswer(inv -> overBrokenStorage.mcpChannelPin(USER, UNIVERSE_ID));
        stubSurface();

        // When
        JsonNode result = toolService.callTool(session, "GetTableSchema", Map.of());

        // Then
        assertThat(result.get("isError").asBoolean()).isTrue();
        assertThat(session.getPinnedVersionId()).isEqualTo(500L);
        assertThat(session.isPinnedMain()).isFalse();
    }

    @Test
    @DisplayName("같은 사람의 첫 write 두 개가 동시에 와도 branch 는 하나만 만들고 둘 다 그것에 쓴다")
    void concurrentFirstWritesOnMainPinShareOneFork() throws Exception {
        // Given — session 없는 revision 처럼 요청마다 새 session(새 lock)이 main 에 pin 돼 있고, 채널 포인터는 아직 main 이다
        AtomicReference<BranchContextService.BranchSnapshot> pointer = new AtomicReference<>(
                new BranchContextService.BranchSnapshot(100L, "main", true));
        AtomicInteger forks = new AtomicInteger();
        when(branchContextService.resolveMcpBranch(USER, UNIVERSE_ID)).thenAnswer(inv -> pointer.get());
        when(branchContextService.forkBranchForUser(USER, UNIVERSE_ID)).thenAnswer(inv -> {
            forks.incrementAndGet();
            Thread.sleep(200); // 다른 요청이 포인터를 읽을 틈
            return new BranchContextService.EnsureResult(501L, "mcp-qv_demo-20260720-v0001", true);
        });
        doAnswer(inv -> {
            pointer.set(new BranchContextService.BranchSnapshot(501L, "mcp-qv_demo-20260720-v0001", false));
            return null;
        }).when(branchContextService).rememberMcpBranch(USER, UNIVERSE_ID, 501L);
        stubSurface();
        McpSession first = new McpSession("req-1", McpSurface.ONE, USER, UNIVERSE_ID, System.currentTimeMillis());
        McpSession second = new McpSession("req-2", McpSurface.ONE, USER, UNIVERSE_ID, System.currentTimeMillis());
        first.pinBranch(100L, "main", true);
        second.pinBranch(100L, "main", true);

        // When
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<JsonNode> results = new ArrayList<>();
        try {
            List<Future<JsonNode>> calls = Stream.of(first, second)
                    .map(s -> pool.submit(() -> {
                        start.await();
                        return toolService.callTool(s, "editColumn", Map.of());
                    }))
                    .toList();
            start.countDown();
            for (Future<JsonNode> call : calls) {
                results.add(call.get(10, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        // Then — 뒤 요청은 앞 요청이 남긴 branch 를 이어받아, 포인터가 가리키지 않는 고아 branch 가 생기지 않는다
        assertThat(forks.get()).isEqualTo(1);
        assertThat(first.getPinnedVersionId()).isEqualTo(501L);
        assertThat(second.getPinnedVersionId()).isEqualTo(501L);
        // 이어받은 쪽은 fork 하지 않았으므로 새 branch 를 만들었다고 답하지 않는다
        assertThat(results).extracting(McpSessionBranchPinTest::branchCreated).containsExactlyInAnyOrder(true, false);
    }

    @Test
    @DisplayName("main pin 은 지금 배포된 main 이다 — merge 로 main 이 바뀌면 다음 호출부터 새 main 을 읽는다")
    void mainPinFollowsTheCurrentMainAfterAMerge() {
        session.pinBranch(100L, "main", true);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(branch(200L, "main", LayerVersionStatus.ACTIVE)));
        stubSurface();

        toolService.callTool(session, "GetTableSchema", Map.of());

        assertThat(dispatchedVersionId.get()).isEqualTo(200L);
        assertThat(session.isPinnedMain()).isTrue();
        assertThat(session.getPinnedVersionId()).isEqualTo(200L);
    }

    @Test
    @DisplayName("main pin session 이 read 만 하면 branch 를 만들지 않는다")
    void mainPinnedReadOnlySessionCreatesNoBranch() {
        // Given
        session.pinBranch(100L, "main", true);
        stubSurface();

        // When
        toolService.callTool(session, "GetTableSchema", Map.of());

        // Then — main 그대로, fork 없음 (읽기만 하는 session 이 쓰레기 branch 를 남기지 않는다)
        assertThat(dispatchedVersionId.get()).isEqualTo(100L);
        verify(branchContextService, never()).forkBranchForUser(anyString(), anyLong());
    }

    @Test
    @DisplayName("Tool Policy 가 막은 write 는 main pin session 에 branch 를 만들지 않는다")
    void refusedWriteOnMainPinCreatesNoBranch() {
        // Given — main pin session, 이 사람에게 EditExpression 은 막혀 있다(client 의 캐시된 목록에서 부른다)
        session.pinBranch(100L, "main", true);
        lenient().when(branchContextService.forkBranchForUser(USER, UNIVERSE_ID))
                .thenReturn(new BranchContextService.EnsureResult(501L, "mcp-qv_demo-20260720-v0001", true));
        stubSurface((actingUserId, tool) -> "EditExpression".equals(tool)
                ? ToolCallGate.Decision.deny("EditExpression is not permitted", "policy")
                : ToolCallGate.Decision.ALLOW);

        // When
        JsonNode result = toolService.callTool(session, "EditExpression", Map.of());

        // Then — 거절만 돌아오고 pin 도 채널 포인터도 그대로다. 응답에 branch 안내가 붙지 않는다
        assertThat(result.get("isError").asBoolean()).isTrue();
        assertThat(result.get("content")).singleElement()
                .satisfies(item -> assertThat(item.get("text").asText()).contains("NOT_PERMITTED"));
        assertThat(session.isPinnedMain()).isTrue();
        assertThat(session.getPinnedVersionId()).isEqualTo(100L);
        verify(branchContextService, never()).forkBranchForUser(anyString(), anyLong());
        verify(branchContextService, never()).rememberMcpBranch(anyString(), anyLong(), anyLong());
    }

    @Test
    @DisplayName("main pin session 의 Suggest 호출은 branch 를 만들지 않는다 — 이 표면에서는 아무것도 쓰지 않는다")
    void suggestOnMainPinCreatesNoBranch() {
        // Given
        session.pinBranch(100L, "main", true);
        stubSurface();

        // When
        toolService.callTool(session, "SuggestAddEvalCase", Map.of());

        // Then
        assertThat(dispatchedVersionId.get()).isEqualTo(100L);
        assertThat(session.isPinnedMain()).isTrue();
        verify(branchContextService, never()).forkBranchForUser(anyString(), anyLong());
    }

    @Test
    @DisplayName("main pin 에서 Version 의 값을 실은 카드(설정·Eval Case 파일 반입)를 세우면 그때 fork 해, 카드가 main 이 아니라 그 Branch 를 싣는다")
    void aCardCarryingVersionValuesOnMainPinForksWhenRaised() {
        // Given — 이름으로는 write 가 아닌 도구다. 핸들러가 Version 의 값을 실은 카드를 세우기 직전 Branch 를 요구한다
        session.pinBranch(100L, "main", true);
        when(branchContextService.forkBranchForUser(USER, UNIVERSE_ID))
                .thenReturn(new BranchContextService.EnsureResult(501L, "mcp-qv_demo-20260720-v0001", true));
        stubSurface(cardHandler(true));

        // When — client 가 사람에게 물을 수 있다
        JsonNode result;
        try (McpPersonReach.Scope ignored = McpPersonReach.open(McpPersonReach.FORM)) {
            result = toolService.callTool(session, "EditResources", Map.of());
        }

        // Then — 카드가 싣는 versionId(사람이 받아들이면 쓸 곳)가 새 Branch 이고, 재접속도 그것을 잇는다
        assertThat(dispatchedVersionId.get()).isEqualTo(501L);
        assertThat(session.isPinnedMain()).isFalse();
        assertThat(session.getPinnedVersionId()).isEqualTo(501L);
        assertThat(branchCreated(result)).isTrue();
        verify(branchContextService).rememberMcpBranch(USER, UNIVERSE_ID, 501L);
    }

    @Test
    @DisplayName("main pin 에서 사람에게 물을 수 없는 client 의 카드는 Version 의 값을 실어도 Branch 를 만들지 않는다")
    void aCardTheClientCannotAskOnMainPinCreatesNoBranch() {
        // Given — elicitation 을 밝히지 않은 client 다. 카드는 아무것도 쓰지 못한다
        session.pinBranch(100L, "main", true);
        stubSurface(cardHandler(true));

        // When
        toolService.callTool(session, "EditResources", Map.of());

        // Then
        assertThat(dispatchedVersionId.get()).isEqualTo(100L);
        assertThat(session.isPinnedMain()).isTrue();
        verify(branchContextService, never()).forkBranchForUser(anyString(), anyLong());
        verify(branchContextService, never()).rememberMcpBranch(anyString(), anyLong(), anyLong());
    }

    @Test
    @DisplayName("main pin 에서 Version 밖의 값만 실은 설정 카드나 Eval Run 은 Branch 를 만들지 않는다")
    void aCardOutsideTheVersionOnMainPinCreatesNoBranch() {
        // Given — 핸들러가 Branch 를 요구하지 않는다(Universe 의 설정, op run)
        session.pinBranch(100L, "main", true);
        stubSurface(cardHandler(false));

        // When
        JsonNode settings;
        try (McpPersonReach.Scope ignored = McpPersonReach.open(McpPersonReach.FORM)) {
            settings = toolService.callTool(session, "EditResources", Map.of());
            toolService.callTool(session, "EditEval", Map.of("op", "run"));
        }

        // Then
        assertThat(dispatchedVersionId.get()).isEqualTo(100L);
        assertThat(session.isPinnedMain()).isTrue();
        assertThat(settings.get("content")).singleElement();
        verify(branchContextService, never()).forkBranchForUser(anyString(), anyLong());
    }

    @Test
    @DisplayName("tools/list 조립이 실패하면 빈 목록이 아니라 이유를 실은 오류로 답한다")
    void toolsListFailureIsAnErrorNotAnEmptyCatalog() {
        // Given — operator tools 카탈로그 조립 실패(운영자 설정 미비)
        session.pinBranch(100L, "main", true);
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenThrow(new IllegalStateException("no pipeline configured"));

        // When / Then — 빈 목록은 성공한 응답이라 client 는 "연결됨·도구 0개" 만 본다
        assertThatThrownBy(() -> toolService.listTools(session))
                .isInstanceOfSatisfying(McpServerToolService.ToolListUnavailable.class, e -> {
                    assertThat(e.getCode()).isEqualTo(McpServer.ERR_INTERNAL);
                    assertThat(e.getMessage()).contains("could not assemble");
                });
    }

    @Test
    @DisplayName("pin 한 Branch 가 머지돼도 tools/list 는 거절하지 않고 지금 main 으로 조립한다")
    void toolsListOnAMergedPinIsBuiltFromTheLiveMain() {
        // Given — pin 된 Branch 를 운영자가 merge 했다
        session.pinBranch(500L, "mcp-qv_demo-20260720-v0001", false);
        when(slVersionService.findVersionById(500L))
                .thenReturn(Optional.of(branch(500L, "mcp-qv_demo-20260720-v0001", LayerVersionStatus.MERGED)));
        stubSurface();

        // When
        toolService.listTools(session);

        // Then — 은퇴한 Version 이 아니라 지금 main(versionId 없음)으로. 연결을 옮기는 것은 알릴 수 있는 tools/call 이 한다
        verify(configProvider).buildToolSurfaceConfiguration(anyString(), eq(null), any());
        assertThat(session.getPinnedVersionId()).isEqualTo(500L);
        verify(branchContextService, never()).forgetMcpBranch(anyString(), anyLong());
    }

    @Test
    @DisplayName("Branch pin session 의 tools/list 는 그 Branch 의 wiring 으로 조립한다 — main 에 나중에 들어온 tool 이 보이지 않는다")
    void toolsListIsBuiltFromThePinnedBranch() {
        // Given — Branch(500) 에 pin
        session.pinBranch(500L, "mcp-qv_demo-20260720-v0001", false);
        when(slVersionService.findVersionById(500L))
                .thenReturn(Optional.of(branch(500L, "mcp-qv_demo-20260720-v0001", LayerVersionStatus.ACTIVE)));
        stubSurface();

        // When
        toolService.listTools(session);

        // Then — 목록 조립이 받은 versionId 는 tools/call 과 같은 pin
        verify(configProvider).buildToolSurfaceConfiguration(anyString(), eq(500L), any());
    }

    @Test
    @DisplayName("main pin session 의 tools/list 는 versionId 없이(지금 main) 조립한다")
    void toolsListOnMainPinUsesLiveMain() {
        // Given
        session.pinBranch(100L, "main", true);
        stubSurface();

        // When
        toolService.listTools(session);

        // Then
        verify(configProvider).buildToolSurfaceConfiguration(anyString(), eq(null), any());
    }

    @Test
    @DisplayName("main pin 의 CreateBranch 는 열린 Branch 가 가진 이름을 거절하고 번호를 붙여 열지 않으며 pin 은 main 에 남는다")
    void createBranchWithATakenNameIsRejectedAndStaysOnMain() {
        // Given — main pin. fix-revenue 는 다른 열린 Branch 가 가졌고, 번호 붙인 이름이면 열 수 있다
        session.pinBranch(100L, "main", true);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(branch(100L, "main", LayerVersionStatus.ACTIVE)));
        lenient().when(slVersionService.unusedBranchName(UNIVERSE_ID, "fix-revenue")).thenReturn("fix-revenue-2");
        lenient().when(slVersionService.createBranchForUniverse(eq(UNIVERSE_ID), eq("fix-revenue"), any(), eq(USER),
                eq(100L))).thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT,
                "이미 활성 상태인 Branch 가 존재합니다: fix-revenue"));
        lenient().when(slVersionService.createBranchForUniverse(eq(UNIVERSE_ID), eq("fix-revenue-2"), any(), eq(USER),
                eq(100L))).thenReturn(branch(502L, "fix-revenue-2", LayerVersionStatus.ACTIVE));
        stubSurface(new CreateBranchHandler(mock(LayerVersionRepository.class), null, settingService));

        // When
        JsonNode result = toolService.callTool(session, "CreateBranch", Map.of("name", "fix-revenue"));

        // Then
        assertThat(result.get("isError").asBoolean()).isTrue();
        assertThat(result.get("content").get(0).get("text").asText())
                .contains("fix-revenue")
                .doesNotContain("fix-revenue-2");
        assertThat(session.isPinnedMain()).isTrue();
        assertThat(session.getPinnedVersionId()).isEqualTo(100L);
        verify(branchContextService, never()).rememberMcpBranch(anyString(), any(), any());
    }

    // ─── helpers ───

    /** 문 하나의 operator tools 표면을 stub — dispatch 시점의 {@code state.getVersionId()} 를 포착한다. */
    private BranchContextService overBrokenPointerStorage() {
        McpBranchPointerRepository rows = mock(McpBranchPointerRepository.class);
        when(rows.findByUserIdAndUniverseId(USER, UNIVERSE_ID)).thenThrow(new IllegalStateException("db down"));
        return new BranchContextService(slVersionService, null, null, null, new McpBranchPointerStore(rows));
    }

    private void stubSurface() {
        stubSurface(ToolCallGate.ALLOW_ALL);
    }

    private void stubSurface(ToolHandler<ToolState> handler) {
        ToolSurface<AgentState> surface = new ToolSurface<>(List.of(),
                new ToolDispatcher<>(List.of(handler), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL));
        QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder().build();
        lenient().when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenReturn(config);
        lenient().when(componentFactory.buildOneDoorToolSurface(eq(config), any())).thenReturn(surface);
    }

    private void stubSurface(ToolCallGate gate) {
        ToolHandler<ToolState> capturing = new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
                dispatchedVersionId.set(state.getVersionId());
                return "{\"success\":true}";
            }
        };
        ToolSurface<AgentState> surface =
                new ToolSurface<>(List.of(), new ToolDispatcher<>(List.of(capturing), mock(AuditLogService.class), gate));
        QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder().build();
        lenient().when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenReturn(config);
        lenient().when(componentFactory.buildOneDoorToolSurface(eq(config), any())).thenReturn(surface);
    }

    // 설정 카드·Eval Case 파일 반입의 핸들러처럼 쓸 자리를 스스로 알아본다 — Version 의 값을 실을 때만 카드를 세우기 전에 Branch 를 요구한다.
    private ToolHandler<ToolState> cardHandler(boolean versionValues) {
        return new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
                if (versionValues) {
                    state.beforeBranchWrite();
                }
                dispatchedVersionId.set(state.getVersionId());
                return "{\"success\":true,\"data\":{\"confirmRequired\":true}}";
            }
        };
    }

    private static boolean branchCreated(JsonNode result) {
        JsonNode content = result.get("content");
        try {
            return JsonMappers.DEFAULT.readTree(content.get(content.size() - 1).get("text").asText())
                    .get("branch").get("created").asBoolean();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static LayerVersion branch(Long versionId, String name, LayerVersionStatus status) {
        LayerVersion v = LayerVersion.builder()
                .branchName(name)
                .status(status)
                .universeId(UNIVERSE_ID)
                .build();
        return LayerVersionFixtures.withId(versionId, v);
    }
}
