package com.daquv.quvi.service;

import java.util.List;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import com.daquv.quvi.fixture.AccountRows;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Overlay;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.UniverseRepository;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.DashboardConfig;
import com.daquv.quvi.entity.Nl2sqlResult;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.DashboardConfigRepository;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.issue.AnswerBranchService;
import com.daquv.quvi.service.branchcontext.McpBranchPointerStore;
import com.daquv.quvi.service.branchcontext.QuviBotBranchPointerStore;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 계정을 지우면 그 사람의 개인 데이터(개인 보고서·직접 저장한 개인 SQL·홈 보고서 지정·콘솔 대화)는 함께
 * 사라지고, 범위에 공유된 것과 대화·기록은 남는다. 계정 행은 이름·배정·Signup Code 연결 같은 칸을 비운 묘비로 남아 새 계정의 승계를 막는다.
 *
 * Rule: AR-I16, DL-C2
 */
class UserDeletionPersonalDataTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 880_601L;

    @Autowired private List<UserDeletionParticipant> participants;
    @Autowired private UserRepository userRepository;
    @Autowired private ReportCrudService reportService;
    @Autowired private ReportRepository reportRepository;
    @Autowired private SavedSqlRepository bookmarkRepository;
    @Autowired private DashboardConfigRepository dashboardConfigRepository;
    @Autowired private Nl2sqlResultRepository resultRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private SessionWorkspaceService workspaceService;
    @Autowired private QuviBotBranchPointerStore pointerStore;
    @Autowired private McpBranchPointerStore mcpPointerStore;
    @Autowired private ProspectorSettingsService prospectorSettingsService;
    @Autowired private AnswerBranchService answerBranchService;
    @PersistenceContext private EntityManager em;

    // 계정 행은 quring 이 묘비로 만들고, quvi-data 에 남은 그 사람의 것은 참여자들이 지운다.
    private void delete(String userId) {
        participants.forEach(p -> p.purgeForUserDeletion(userId));
        userRepository.saveAndFlush(AccountRows.tombstone(userRepository.findById(userId).orElseThrow(), LocalDateTime.now()));
    }

    private void persistUser(String userId) {
        User user = User.builder().userId(userId).userPwd("pw").userNm(userId).build();
        user.assignUniverse(UNIVERSE);
        user.chooseUiLanguage("ko");
        user.chooseUiTheme("BLACK");
        userRepository.saveAndFlush(user);
    }

    private Long saveReport(String userId) {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("보고서");
        request.setUserQuestion("매출");
        request.setSqlQuery("SELECT 1");
        request.setTemplateSource("<div>view-spec</div>");
        return reportService.save(request, userId).getReportId();
    }

    private SavedSql saveBookmark(String userId, SavedSqlSource source, boolean shared) {
        SavedSql bookmark = SavedSql.builder().userId(userId).universeId(UNIVERSE).source(source).build();
        if (shared) {
            bookmark.shareToUniverse();
        }
        return bookmarkRepository.saveAndFlush(bookmark);
    }

    private void writeConsoleConversationIndex(String key, String sessionId) {
        textStoreService.write(TextStoreEntityType.QUVIBOT_SESSION_INDEX, key, "index",
                "{\"sessions\":[{\"sessionId\":\"" + sessionId + "\",\"mode\":\"QUVI_BOT\",\"title\":\"t\","
                        + "\"createdAt\":1,\"updatedAt\":1}]}");
        textStoreService.write(TextStoreEntityType.QUVIBOT_SESSION, sessionId, "messages", "[]");
    }

    @Test
    void personalDataGoesWithTheAccountAndSharedDataStays() {
        String userId = "pd_owner";
        persistUser(userId);
        Long personal = saveReport(userId);
        Long shared = saveReport(userId);
        Report sharedRow = reportRepository.findById(shared).orElseThrow();
        sharedRow.shareToUniverse();
        reportRepository.saveAndFlush(sharedRow);
        SavedSql personalSql = saveBookmark(userId, SavedSqlSource.USER, false);
        SavedSql sharedSql = saveBookmark(userId, SavedSqlSource.USER, true);
        dashboardConfigRepository.saveAndFlush(
                DashboardConfig.builder().userId(userId).universeId(UNIVERSE).reportId(personal).build());
        resultRepository.saveAndFlush(new Nl2sqlResult("pd-wf-1", userId, LocalDateTime.now()));
        em.flush();
        em.clear();

        delete(userId);
        em.flush();
        em.clear();

        assertThat(reportRepository.findById(personal)).as("개인 보고서는 계정과 함께 지운다").isEmpty();
        assertThat(reportRepository.findById(shared)).as("범위에 공유한 보고서는 소유자 없이 남는다").isPresent();
        assertThat(bookmarkRepository.findById(personalSql.getBookmarkId())).as("개인 저장된 SQL 은 지운다").isEmpty();
        assertThat(bookmarkRepository.findById(sharedSql.getBookmarkId())).as("범위에 연 저장된 SQL 은 남는다").isPresent();
        assertThat(dashboardConfigRepository.findByUserIdAndUniverseId(userId, UNIVERSE)).isEmpty();
        assertThat(resultRepository.findByWorkflowId("pd-wf-1"))
                .as("대화·기록(Nl2sqlResult 등)은 보존이다 — 승계는 id 막기가 막는다").isPresent();
    }

    @Test
    void consoleConversationsInEveryUniverseAreRemovedButOtherPeoplesAreNot() {
        String userId = "pd_bot_user";
        persistUser(userId);
        writeConsoleConversationIndex(userId + ":1", "pd-s-1");
        writeConsoleConversationIndex(userId + ":2", "pd-s-2");
        writeConsoleConversationIndex(userId + "x:1", "pd-s-other");
        textStoreService.write(TextStoreEntityType.QUVIBOT_SESSION, "mcp:" + userId + ":1", "activeBranch", "9");
        textStoreService.write(TextStoreEntityType.QUVIBOT_SESSION, "quvibot:" + userId + ":2", "activeBranch", "9");
        pointerStore.point(userId, 1L, 9L, LocalDateTime.now());
        pointerStore.point(userId, 2L, 9L, LocalDateTime.now());
        pointerStore.point(userId + "x", 1L, 9L, LocalDateTime.now());
        mcpPointerStore.point(userId, 1L, 9L);
        mcpPointerStore.point(userId, 2L, 9L);
        mcpPointerStore.point(userId + "x", 1L, 9L);

        delete(userId);

        assertThat(textStoreService.exists(TextStoreEntityType.QUVIBOT_SESSION_INDEX, userId + ":1", "index")).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.QUVIBOT_SESSION_INDEX, userId + ":2", "index")).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.QUVIBOT_SESSION, "pd-s-1", "messages")).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.QUVIBOT_SESSION, "pd-s-2", "messages")).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.QUVIBOT_SESSION, "mcp:" + userId + ":1", "activeBranch")).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.QUVIBOT_SESSION, "quvibot:" + userId + ":2", "activeBranch")).isFalse();
        assertThat(pointerStore.load(userId, 1L)).as("콘솔 대화 채널의 Branch 포인터는 모든 Universe 에서 지운다").isEmpty();
        assertThat(pointerStore.load(userId, 2L)).isEmpty();
        assertThat(pointerStore.load(userId + "x", 1L)).as("다른 사람의 포인터는 그대로다").isPresent();
        assertThat(mcpPointerStore.load(userId, 1L)).as("MCP 채널의 Branch 포인터도 모든 Universe 에서 지운다").isNull();
        assertThat(mcpPointerStore.load(userId, 2L)).isNull();
        assertThat(mcpPointerStore.load(userId + "x", 1L)).as("다른 사람의 MCP 포인터는 그대로다").isEqualTo(9L);
        assertThat(textStoreService.exists(TextStoreEntityType.QUVIBOT_SESSION_INDEX, userId + "x:1", "index"))
                .as("id 가 이 id 로 시작하는 다른 사람의 대화는 그대로다").isTrue();
        assertThat(textStoreService.exists(TextStoreEntityType.QUVIBOT_SESSION, "pd-s-other", "messages")).isTrue();
    }

    @Test
    void prospectorOverlayReadPositionAndAnswerBranchGoWithTheAccount() {
        String userId = "pd_prospector_user";
        persistUser(userId);
        Long universeId = universeRepository.save(Universe.builder().name("pd-prospector-universe").build())
                .getUniverseId();
        prospectorSettingsService.saveOverlay(userId, universeId, new Overlay(true, null, null, null, null));
        textStoreService.write(TextStoreEntityType.PROSPECTOR, "u:" + userId, "overlay", "{}");
        prospectorSettingsService.writeWatermark(universeId, userId, LocalDateTime.of(2026, 11, 12, 0, 0));
        prospectorSettingsService.writeWatermark(universeId, userId + "x", LocalDateTime.of(2026, 11, 12, 0, 0));
        textStoreService.write(TextStoreEntityType.PROSPECTOR, universeId + ":" + userId, "watermark", "2026-11-12T00:00:00");
        answerBranchService.remember(universeId, userId, 9L);
        answerBranchService.remember(universeId, userId + "x", 9L);
        textStoreService.write(TextStoreEntityType.SURVEY, universeId + ":" + userId, "branch", "9");
        textStoreService.write(TextStoreEntityType.SURVEY, universeId + ":" + userId + "x", "branch", "9");

        delete(userId);

        assertThat(userRepository.findById(userId).orElseThrow().getProspectorOverlay()).isNull();
        assertThat(textStoreService.exists(TextStoreEntityType.PROSPECTOR, "u:" + userId, "overlay"))
                .as("기동 보정이 옮기지 못한 옛 칸도 지운다").isFalse();
        assertThat(prospectorSettingsService.watermark(universeId, userId)).isNull();
        assertThat(prospectorSettingsService.watermark(universeId, userId + "x"))
                .as("id 가 그 사람 id 로 시작하는 다른 사람의 읽은 자리는 남는다").isNotNull();
        assertThat(textStoreService.exists(TextStoreEntityType.PROSPECTOR, universeId + ":" + userId, "watermark"))
                .as("기동 보정이 아직 옮기지 못한 옛 칸도 지운다").isFalse();
        assertThat(answerBranchService.remembered(universeId, userId)).isNull();
        assertThat(answerBranchService.remembered(universeId, userId + "x"))
                .as("id 가 그 사람 id 로 시작하는 다른 사람의 Branch 기억은 남는다").isEqualTo(9L);
        assertThat(textStoreService.exists(TextStoreEntityType.SURVEY, universeId + ":" + userId, "branch"))
                .as("기동 보정이 아직 옮기지 못한 옛 칸도 지운다").isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.SURVEY, universeId + ":" + userId + "x", "branch"))
                .as("이름이 그 사람 id 로 시작하는 다른 사람의 칸은 남는다").isTrue();
    }

    @Test
    void workspaceFilesOfTheDeletedSessionsStayUntilTheDeletionCommits(@TempDir Path root) throws Exception {
        String userId = "pd_ws_user";
        persistUser(userId);
        writeConsoleConversationIndex(userId + ":1", "pd-ws-1");
        // 이 test profile 은 작업 공간이 꺼져 있다 — 켜고 끝나면 되돌린다. 공유 context 의 bean 이라 값이 새면 안 된다.
        Object wasRoot = ReflectionTestUtils.getField(workspaceService, "root");
        Object wasEnabled = ReflectionTestUtils.getField(workspaceService, "enabled");
        ReflectionTestUtils.setField(workspaceService, "root", root);
        ReflectionTestUtils.setField(workspaceService, "enabled", true);
        try {
            workspaceService.put(userId, "pd-ws-1", "memo.txt", "x".getBytes());
            workspaceService.put("pd_ws_other", "pd-ws-2", "memo.txt", "y".getBytes());
            assertThat(workspaceService.list(userId, "pd-ws-1")).hasSize(1);

            delete(userId);

            // 이 test 의 트랜잭션은 커밋되지 않는다 — 커밋된 뒤 지우는 쪽은 QuviBotWorkspaceFilesGoAfterCommitTest 가 본다.
            assertThat(textStoreService.exists(TextStoreEntityType.QUVIBOT_SESSION, "pd-ws-1", "messages")).isFalse();
            assertThat(Files.isDirectory(root.resolve(userId).resolve("pd-ws-1")))
                    .as("되돌려질 수 있는 삭제가 지울 수 없는 파일을 먼저 지우지 않는다").isTrue();
        } finally {
            ReflectionTestUtils.setField(workspaceService, "root", wasRoot);
            ReflectionTestUtils.setField(workspaceService, "enabled", wasEnabled);
        }
    }
}
