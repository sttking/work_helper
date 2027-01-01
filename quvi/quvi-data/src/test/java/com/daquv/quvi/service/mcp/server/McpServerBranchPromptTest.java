package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.dto.sl.BranchListResponse;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.service.sl.SlVersionService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — MCP {@code prompts/list}·{@code prompts/get} 계약. branch 를 다루는 창구가
 * agent 의 tool 이 아니라 <b>사람이 치는 슬래시 커맨드</b>({@code /mcp__quvi-data__branch})라는 것이
 * 이 표면의 요점이므로, 그 계약을 잠근다 — prompt 이름/인자, 전환 시 채널 포인터 동반
 * 갱신, main 선택 시 포인터 해제. 읽은 기록은 session 에 없으므로 전환이 비울 것도 없다.
 *
 * 막힌 {@code new}·전환도 허용된 줄과 같은 Action·Target 모양으로 Audit Log 에 남는다 — 공통 입구를 타지 않는
 * 표면이라 여기서 남기지 않으면 "누가 Branch 를 열려다 막혔나" 에 답이 없다.
 *
 * Rule: AU-I2, AU-I3, MSF-I2, SV-I28, MSF-C5, MSF-I9, SS-I9, UX-I4, UX-I7
 */
@ExtendWith(MockitoExtension.class)
class McpServerBranchPromptTest {

    private static final Long UNIVERSE_ID = 901L;
    private static final String USER = "qv_demo";
    private static final String BRANCH_A = "mcp-qv_demo-20260720-v0001";
    private static final String BRANCH_B = "mcp-qv_demo-20260720-v0002";

    @Mock
    private BranchContextService branchContextService;
    @Mock
    private SlVersionService slVersionService;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private SettingService settingService;
    @InjectMocks
    private McpServerPromptService promptService;

    private McpSession session;

    @BeforeEach
    void setUp() {
        session = new McpSession("mcp-sess-1", McpSurface.BOT, USER, UNIVERSE_ID, System.currentTimeMillis());
        lenient().when(settingService.universeIdOf(USER)).thenReturn(UNIVERSE_ID);
        // 이 표면은 문턱을 지난 사람만 부른다 — Branch 를 읽는 사람 가운데 아무것도 쓰지 않는 Auditor 로 선다.
        signIn(QuviRole.AUDITOR);
    }

    @Test
    @DisplayName("Access Admin 만 가진 사람 — 문턱은 지나도 Branch 는 큐레이션 몫이라 prompt 가 없고, 쳐도 아무것도 보이거나 옮기지 않는다")
    void anAccessAdminAloneHasNoBranchPrompt() {
        signIn(QuviRole.ACCESS_ADMIN);
        session.pinBranch(500L, BRANCH_A, false);

        JsonNode list = promptService.listPrompts();
        String text = text(promptService.getPrompt(session, "branch", Map.of("target", BRANCH_B)));

        assertThat(list.path("prompts")).isEmpty();
        assertThat(text).doesNotContain(BRANCH_A).contains("Nothing was changed");
        assertThat(session.getPinnedVersionId()).isEqualTo(500L);
        verifyNoInteractions(branchContextService, slVersionService);
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("prompts/list — branch 하나만 노출하고 target 인자는 선택이다")
    void listExposesSingleBranchPrompt() {
        // When
        JsonNode result = promptService.listPrompts();

        // Then — /resume 은 없다. MCP 는 대화를 소유하지 않으므로 복원할 것이 branch 뿐이고,
        // 그래서 resume 과 branch 가 같아진다(대화 재개는 client 의 몫).
        assertThat(result.get("prompts").size()).isEqualTo(1);
        JsonNode prompt = result.get("prompts").get(0);
        assertThat(prompt.get("name").asText()).isEqualTo("branch");
        assertThat(prompt.get("arguments").get(0).get("name").asText()).isEqualTo("target");
        assertThat(prompt.get("arguments").get(0).get("required").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("prompts/get — 알 수 없는 이름은 null 로 알려 컨트롤러가 invalid params 를 내게 한다")
    void unknownPromptReturnsNull() {
        assertThat(promptService.getPrompt(session, "resume", Map.of())).isNull();
    }

    @Test
    @DisplayName("인자 없음 — 현재 branch 와 선택 가능한 목록을 대화에 주입한다")
    void noArgumentShowsStatusAndChoices() {
        // Given
        session.pinBranch(500L, BRANCH_A, false);
        when(slVersionService.listBranchesForUniverse(UNIVERSE_ID, LayerVersionStatus.ACTIVE.name()))
                .thenReturn(BranchListResponse.builder()
                        .branches(List.of(branch(500L, BRANCH_A), branch(900L, BRANCH_B)))
                        .build());

        // When
        JsonNode result = promptService.getPrompt(session, "branch", Map.of());

        // Then
        String text = text(result);
        assertThat(text).contains(BRANCH_A).contains(BRANCH_B);
        assertThat(session.getPinnedVersionId()).isEqualTo(500L); // 조회는 상태를 바꾸지 않는다
    }

    @Test
    @DisplayName("인자 없음 — pin 한 branch 가 머지됐으면 연결을 main 으로 옮기고 그렇다고 말한다")
    void noArgumentOnAMergedBranchMovesToMainAndSaysSo() {
        // Given
        session.pinBranch(500L, BRANCH_A, false);
        LayerVersion merged = LayerVersionFixtures.withId(500L, LayerVersion.builder().branchName(BRANCH_A)
                .status(LayerVersionStatus.MERGED).universeId(UNIVERSE_ID).build());
        when(slVersionService.findVersionById(500L)).thenReturn(Optional.of(merged));
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(version(200L, LayerVersion.MAIN_BRANCH_NAME, null)));
        when(slVersionService.listBranchesForUniverse(UNIVERSE_ID, LayerVersionStatus.ACTIVE.name()))
                .thenReturn(BranchListResponse.builder().branches(List.of(branch(900L, BRANCH_B))).build());

        // When
        String text = text(promptService.getPrompt(session, "branch", Map.of()));

        // Then
        assertThat(text).contains(BRANCH_A + "' that this connection was pinned to was merged into main")
                .contains("currently writing to: main");
        assertThat(session.isPinnedMain()).isTrue();
        assertThat(session.getPinnedVersionId()).isEqualTo(200L);
    }

    @Test
    @DisplayName("인자 없음 — 이름 없이 pin 된 Branch 가 이미 지워졌으면 알림이 빈 이름 대신 이름 없는 문장으로 말한다")
    void noArgumentOnADeletedBranchWithoutANameSaysSoWithoutAQuotedName() {
        // Given — 채널 포인터가 가리키던 Branch 가 pin 을 잡기 전에 지워져 이름 없이 pin 됐다.
        session.pinBranch(500L, null, false);
        when(slVersionService.findVersionById(500L)).thenReturn(Optional.empty());
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(version(200L, LayerVersion.MAIN_BRANCH_NAME, null)));
        when(slVersionService.listBranchesForUniverse(UNIVERSE_ID, LayerVersionStatus.ACTIVE.name()))
                .thenReturn(BranchListResponse.builder().branches(List.of(branch(900L, BRANCH_B))).build());

        // When
        String text = text(promptService.getPrompt(session, "branch", Map.of()));

        // Then
        assertThat(text).contains("The Branch that this connection was pinned to was deleted")
                .doesNotContain("null");
        assertThat(session.isPinnedMain()).isTrue();
    }

    @Test
    @DisplayName("인자 없음 — 지금 branch 가 main 보다 뒤처졌으면 rebase 하고 다시 접속하라고 알린다 — 분기 뒤 main 에 붙은"
            + " 도구는 그 branch 의 tools/list 에 없다")
    void noArgumentWarnsWhenPinnedBranchIsBehindMain() {
        // Given — A 는 옛 main(100)에서, B 는 지금 main(200)에서 났다.
        session.pinBranch(500L, BRANCH_A, false);
        when(slVersionService.listBranchesForUniverse(UNIVERSE_ID, LayerVersionStatus.ACTIVE.name()))
                .thenReturn(BranchListResponse.builder()
                        .main(version(200L, LayerVersion.MAIN_BRANCH_NAME, null))
                        .branches(List.of(version(500L, BRANCH_A, 100L), version(900L, BRANCH_B, 200L)))
                        .build());

        // When
        String text = text(promptService.getPrompt(session, "branch", Map.of()));

        // Then
        assertThat(text).contains("  - " + BRANCH_A + " (behind main)").contains("  - " + BRANCH_B + "\n");
        assertThat(text).contains("This branch is behind main").contains("reconnect");
    }

    @Test
    @DisplayName("인자 없음 — 지금 branch 가 main 위에 있으면 뒤처짐을 말하지 않는다")
    void noArgumentIsQuietWhenPinnedBranchIsCurrent() {
        session.pinBranch(900L, BRANCH_B, false);
        when(slVersionService.listBranchesForUniverse(UNIVERSE_ID, LayerVersionStatus.ACTIVE.name()))
                .thenReturn(BranchListResponse.builder()
                        .main(version(200L, LayerVersion.MAIN_BRANCH_NAME, null))
                        .branches(List.of(version(900L, BRANCH_B, 200L)))
                        .build());

        assertThat(text(promptService.getPrompt(session, "branch", Map.of())))
                .doesNotContain("behind main");
    }

    @Test
    @DisplayName("이름 전환 — pin 과 채널 포인터를 함께 옮긴다")
    void switchMovesPinAndPointer() {
        // Given — A 에 pin 된 상태
        session.pinBranch(500L, BRANCH_A, false);
        when(slVersionService.listBranchesForUniverse(UNIVERSE_ID, LayerVersionStatus.ACTIVE.name()))
                .thenReturn(BranchListResponse.builder().branches(List.of(branch(900L, BRANCH_B))).build());

        // When
        JsonNode result = promptService.getPrompt(session, "branch", Map.of("target", BRANCH_B));

        // Then — pin 이동 + 포인터 동반 갱신(재접속 연속성). 다시 읽으라는 안내가 붙는다 — B 의 내용은 A 와 다를 수 있다.
        assertThat(text(result)).contains(BRANCH_B).contains("Re-read");
        assertThat(session.getPinnedVersionId()).isEqualTo(900L);
        verify(branchContextService).rememberMcpBranch(USER, UNIVERSE_ID, 900L);
    }

    @Test
    @DisplayName("없는 이름 — 거부하고 목록을 되돌려주되 pin 은 그대로 둔다")
    void unknownBranchNameKeepsPin() {
        // Given
        session.pinBranch(500L, BRANCH_A, false);
        when(slVersionService.listBranchesForUniverse(UNIVERSE_ID, LayerVersionStatus.ACTIVE.name()))
                .thenReturn(BranchListResponse.builder().branches(List.of(branch(500L, BRANCH_A))).build());

        // When
        JsonNode result = promptService.getPrompt(session, "branch", Map.of("target", "someone-elses-branch"));

        // Then
        assertThat(text(result)).contains("No active branch named");
        assertThat(session.getPinnedVersionId()).isEqualTo(500L);
        verify(auditLogService).recordAs(eq(USER), eq(AuditLogService.ACTION_BRANCH_SWITCH),
                eq("Branch someone-elses-branch"), eq(false), anyString(),
                eq("MCP /branch universeId=" + UNIVERSE_ID));
    }

    @Test
    @DisplayName("new — fork 하고 pin·포인터를 새 branch 로 옮긴다")
    void newForksAndRepins() {
        // Given
        signIn(QuviRole.SL_EDITOR);
        session.pinBranch(500L, BRANCH_A, false);
        when(branchContextService.forkBranchForUser(USER, UNIVERSE_ID))
                .thenReturn(new BranchContextService.EnsureResult(900L, BRANCH_B, true));

        // When
        JsonNode result = promptService.getPrompt(session, "branch", Map.of("target", "new"));

        // Then
        assertThat(text(result)).contains(BRANCH_B);
        assertThat(session.getPinnedVersionId()).isEqualTo(900L);
        assertThat(session.isPinnedMain()).isFalse();
        verify(branchContextService).rememberMcpBranch(USER, UNIVERSE_ID, 900L);
        // 공통 입구를 타지 않는 Branch 작업이라 여기서 직접 남는다 — 화면에서 같은 일을 하면 남는 줄이다.
        verify(auditLogService).recordAs(eq(USER), eq(AuditLogService.ACTION_BRANCH_CREATE), eq("Branch " + BRANCH_B),
                eq(true), isNull(), eq("MCP /branch new universeId=" + UNIVERSE_ID + " versionId=900"));
    }

    @Test
    @DisplayName("new — Semantic Layer Editor 가 아닌 사람(Auditor·Universe Admin)은 Branch 를 열지 못하고 pin 도 그대로다")
    void newIsRefusedWithoutSemanticLayerEditor() {
        for (QuviRole role : new QuviRole[]{QuviRole.AUDITOR, QuviRole.UNIVERSE_ADMIN}) {
            // Given
            signIn(role);
            session.pinBranch(500L, BRANCH_A, false);

            // When
            String text = text(promptService.getPrompt(session, "branch", Map.of("target", "new")));

            // Then
            assertThat(text).as(role.name()).contains("Semantic Layer Editor");
            assertThat(session.getPinnedVersionId()).as(role.name()).isEqualTo(500L);
        }
        verify(branchContextService, never()).forkBranchForUser(anyString(), anyLong());
        verify(branchContextService, never()).rememberMcpBranch(anyString(), anyLong(), anyLong());
        // 화면·console 에서 막힌 Branch 열기와 같이 막힌 줄로 남는다 — 허용된 줄과 같은 Action 이다.
        verify(auditLogService, times(2)).recordAs(eq(USER), eq(AuditLogService.ACTION_BRANCH_CREATE),
                isNull(), eq(false), contains("Semantic Layer Editor"),
                eq("MCP /branch new universeId=" + UNIVERSE_ID));
    }

    @Test
    @DisplayName("main — 포인터를 해제해, 다음 write 가 새 branch 를 fork 하게 한다")
    void mainReleasesTheChannelPointer() {
        // Given
        session.pinBranch(500L, BRANCH_A, false);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID)).thenReturn(Optional.of(branch(100L, "main")));

        // When
        JsonNode result = promptService.getPrompt(session, "branch", Map.of("target", "main"));

        // Then — main 은 직접 write 되지 않으므로 포인터를 들고 있을 이유가 없다.
        assertThat(text(result)).contains("main");
        assertThat(session.isPinnedMain()).isTrue();
        verify(branchContextService).forgetMcpBranch(USER, UNIVERSE_ID);
    }

    @Test
    @DisplayName("Universe 미설정 operator — 상태 변경 없이 안내만 한다")
    void noUniverseIsExplained() {
        // Given
        McpSession noUniverse =
                new McpSession("mcp-sess-2", McpSurface.BOT, USER, null, System.currentTimeMillis());
        when(settingService.universeIdOf(USER)).thenReturn(null);

        // When
        JsonNode result = promptService.getPrompt(noUniverse, "branch", Map.of("target", "new"));

        // Then
        assertThat(text(result)).contains("No universe");
        assertThat(noUniverse.getPinnedVersionId()).isNull();
    }

    @Test
    @DisplayName("session 이 열린 뒤 그 사람의 Universe 가 바뀌면 조회·new·전환 모두 옛 Universe 에서 하지 않고 재접속을 안내한다")
    void universeChangedAfterInitializeRefusesEveryTarget() {
        // Given — pin 은 initialize 때의 Universe(901) 것인데, 그 사이 이 사람은 902 로 옮겨졌다
        signIn(QuviRole.SL_EDITOR);
        session.pinBranch(500L, BRANCH_A, false);
        when(settingService.universeIdOf(USER)).thenReturn(902L);

        for (String target : new String[]{null, "new", "main", BRANCH_B}) {
            // When
            Map<String, Object> args = target == null ? Map.of() : Map.of("target", target);
            String text = text(promptService.getPrompt(session, "branch", args));

            // Then — 떠난 Universe 의 Branch 를 나열·생성·전환하지 않는다
            assertThat(text).as(String.valueOf(target)).contains("Universe changed").contains("reconnect");
            assertThat(session.getPinnedVersionId()).as(String.valueOf(target)).isEqualTo(500L);
        }
        verifyNoInteractions(branchContextService, slVersionService);
        // new·전환은 막힌 줄로 남고, 조회는 허용돼도 줄이 없으니 막혀도 남지 않는다
        verify(auditLogService).recordAs(eq(USER), eq(AuditLogService.ACTION_BRANCH_CREATE),
                isNull(), eq(false), contains("universe changed"),
                eq("MCP /branch new universeId=" + UNIVERSE_ID));
        verify(auditLogService).recordAs(eq(USER), eq(AuditLogService.ACTION_BRANCH_SWITCH),
                eq("Branch main"), eq(false), contains("universe changed"),
                eq("MCP /branch main universeId=" + UNIVERSE_ID));
        verify(auditLogService).recordAs(eq(USER), eq(AuditLogService.ACTION_BRANCH_SWITCH),
                eq("Branch " + BRANCH_B), eq(false), contains("universe changed"),
                eq("MCP /branch universeId=" + UNIVERSE_ID));
        verify(auditLogService, never()).recordAs(anyString(), anyString(), anyString(), eq(true), any(), any());
    }

    @Test
    @DisplayName("대소문자만 다른 ACTIVE Branch 가 둘 — 쓴 그대로의 이름이 목록 뒤에 있어도 그 Branch 로 옮긴다")
    void theBranchWrittenExactlyAsTheTargetWins() {
        // Given
        session.pinBranch(500L, BRANCH_A, false);
        when(slVersionService.listBranchesForUniverse(UNIVERSE_ID, LayerVersionStatus.ACTIVE.name()))
                .thenReturn(new BranchListResponse(null, List.of(branch(601L, "Sales"), branch(602L, "sales"))));

        // When
        String text = text(promptService.getPrompt(session, "branch", Map.of("target", "sales")));

        // Then
        assertThat(text).contains("Switched to branch 'sales'");
        assertThat(session.getPinnedVersionId()).isEqualTo(602L);
        verify(branchContextService).rememberMcpBranch(USER, UNIVERSE_ID, 602L);
    }

    @Test
    @DisplayName("쓴 그대로의 이름이 없고 대소문자만 다른 둘이 맞는다 — 아무것도 옮기지 않고 둘의 이름을 댄다")
    void severalBranchesMatchingOnlyIgnoringCaseSwitchNothing() {
        // Given
        session.pinBranch(500L, BRANCH_A, false);
        when(slVersionService.listBranchesForUniverse(UNIVERSE_ID, LayerVersionStatus.ACTIVE.name()))
                .thenReturn(new BranchListResponse(null, List.of(branch(601L, "Sales"), branch(602L, "sales"))));

        // When
        String text = text(promptService.getPrompt(session, "branch", Map.of("target", "SALES")));

        // Then
        assertThat(text).contains("'Sales', 'sales'").contains("unchanged");
        assertThat(session.getPinnedVersionId()).isEqualTo(500L);
        verify(branchContextService, never()).rememberMcpBranch(anyString(), anyLong(), anyLong());
        verify(auditLogService).recordAs(eq(USER), eq(AuditLogService.ACTION_BRANCH_SWITCH),
                eq("Branch SALES"), eq(false), anyString(), eq("MCP /branch universeId=" + UNIVERSE_ID));
    }

    @Test
    @DisplayName("전환 실패 — 원문(driver 문구) 대신 일반 문장과 오류 ID 를 낸다 — 원문은 MCP client 에 나가지 않는다")
    void switchFailureHidesRawTextBehindErrorId() {
        // Given
        when(slVersionService.listBranchesForUniverse(UNIVERSE_ID, LayerVersionStatus.ACTIVE.name()))
                .thenThrow(new IllegalStateException("ORA-00942: table or view QUVI_LAYER_VERSION does not exist"));

        // When
        String text = withRequestId("req-branch-1",
                () -> text(promptService.getPrompt(session, "branch", Map.of("target", BRANCH_B))));

        // Then
        assertThat(text).doesNotContain("ORA-00942").doesNotContain("QUVI_LAYER_VERSION").contains("req-branch-1");
    }

    @Test
    @DisplayName("목록 조회 실패 — 현재 상태는 보여 주되 목록 자리에 원문 대신 오류 ID 를 둔다")
    void listFailureInStatusHidesRawTextBehindErrorId() {
        // Given
        session.pinBranch(500L, BRANCH_A, false);
        when(slVersionService.listBranchesForUniverse(UNIVERSE_ID, LayerVersionStatus.ACTIVE.name()))
                .thenThrow(new IllegalStateException("Connection refused: db-internal.corp:5432"));

        // When
        String text = withRequestId("req-branch-2", () -> text(promptService.getPrompt(session, "branch", Map.of())));

        // Then
        assertThat(text).contains(BRANCH_A).contains("could not list branches").contains("req-branch-2")
                .doesNotContain("db-internal.corp");
    }

    @Test
    @DisplayName("호출자가 고칠 수 있는 거절 — 그 문장을 그대로 낸다")
    void refusalIsShownAsWritten() {
        // Given
        signIn(QuviRole.SL_EDITOR);
        when(branchContextService.forkBranchForUser(USER, UNIVERSE_ID))
                .thenThrow(new IllegalArgumentException("Close one of your open branches before starting a new one."));

        // When
        String text = text(promptService.getPrompt(session, "branch", Map.of("target", "new")));

        // Then
        assertThat(text).contains("Close one of your open branches before starting a new one.");
        verify(auditLogService).recordAs(eq(USER), eq(AuditLogService.ACTION_BRANCH_CREATE),
                isNull(), eq(false),
                eq("Close one of your open branches before starting a new one."),
                eq("MCP /branch new universeId=" + UNIVERSE_ID));
    }

    // ─── helpers ───

    private static void signIn(QuviRole role) {
        QuviUserDetails details = new QuviUserDetails(User.builder().userId(USER).build(), Set.of(role));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private static String withRequestId(String requestId, Supplier<String> call) {
        MDC.put("requestId", requestId);
        try {
            return call.get();
        } finally {
            MDC.remove("requestId");
        }
    }


    private static String text(JsonNode promptResult) {
        // JSON Pointer 는 없는 경로에 MissingNode 를 돌려준다 — 체인 중간에서 NPE 로 끊기지 않고
        // "응답 모양이 바뀌었다"를 응답 전문과 함께 남길 수 있다.
        JsonNode node = promptResult.at("/messages/0/content/text");
        assertThat(node.isMissingNode()).as("prompt 응답 모양이 바뀌었다: %s", promptResult).isFalse();
        return node.asText();
    }

    private static LayerVersion branch(Long versionId, String name) {
        return version(versionId, name, null);
    }

    private static LayerVersion version(Long versionId, String name, Long sourceVersionId) {
        LayerVersion v = LayerVersion.builder()
                .branchName(name)
                .sourceVersionId(sourceVersionId)
                .status(LayerVersionStatus.ACTIVE)
                .build();
        return LayerVersionFixtures.withId(versionId, v);
    }
}
