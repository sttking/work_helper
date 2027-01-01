package com.daquv.quvi.service.audit;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.QuviBotSessionState;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.audit.ConversationReadTargets.Kind;
import com.daquv.quvi.service.audit.ConversationReadTargets.Reading;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import com.daquv.quvi.service.notification.NotificationResponseLink;
import com.daquv.quvi.service.workflow.QuviBotSessionStateStore;
import com.daquv.quvi.service.workflow.QuviBotSessionStore;
import com.daquv.quvi.service.workflow.WorkflowSpawnRecorder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 한 번의 열람은 한 번의 "열기" 로 센다. 대화를 여는 요청만 알아보고, 열린 대화 안의 이동(뒤쪽 행
 * page · 보고서 · node 상태 · generation)과 목록은 알아보지 않는다.
 *
 * Rule: AU-C8
 */
class ConversationReadTargetsTest {

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void sessionAndWorkflowDetailAreOpenings() {
        assertThat(ConversationReadTargets.match("/trace/sessions/s-1", null))
                .contains(new Reading(Kind.SESSION, "s-1"));
        assertThat(ConversationReadTargets.match("/trace/workflows/wf-1", null))
                .contains(new Reading(Kind.WORKFLOW, "wf-1"));
        assertThat(ConversationReadTargets.match("/trace/workflows/wf-1/result", null))
                .contains(new Reading(Kind.WORKFLOW, "wf-1"));
    }

    @Test
    void theChatScreensSessionDetailIsAnOpeningButItsTriggerGroupListsAreNot() {
        assertThat(ConversationReadTargets.match("/sessions/s-1", null))
                .contains(new Reading(Kind.SESSION, "s-1"));
        assertThat(ConversationReadTargets.match("/sessions", null)).isEmpty();
        assertThat(ConversationReadTargets.match("/sessions/trigger-groups", null)).isEmpty();
        assertThat(ConversationReadTargets.match("/sessions/trigger-groups/t-1", null)).isEmpty();
    }

    @Test
    void theConsoleConversationScreensSessionDetailIsAnOpeningButItsListIsNot() {
        assertThat(ConversationReadTargets.match("/quvi-bot/sessions/s-1", null))
                .contains(new Reading(Kind.QUVIBOT_SESSION, "s-1"));
        assertThat(ConversationReadTargets.match("/quvi-bot/sessions", null)).isEmpty();
        assertThat(ConversationReadTargets.targetOf(new Reading(Kind.QUVIBOT_SESSION, "s-1"), "alice"))
                .contains("session s-1 (owner alice)");
    }

    @Test
    void aQuviBotSessionsOwnerIsWhoeverListsItOrElseWhoStartedIt() {
        QuviBotSessionStore sessions = mock(QuviBotSessionStore.class);
        QuviBotSessionStateStore states = mock(QuviBotSessionStateStore.class);
        when(sessions.find("alice", "listed")).thenReturn(new QuviBotSessionStore.SessionMeta(
                "listed", QuviBotSessionStore.MODE_QUVIBOT, "t", 1L, 1L, null, null));
        when(states.find("listed")).thenReturn(Optional.empty());
        when(states.find("started")).thenReturn(Optional.of(
                QuviBotSessionState.builder().sessionId("started").startedBy("bob").build()));
        when(states.find("nobody")).thenReturn(Optional.empty());
        ConversationReadTargets targets = new ConversationReadTargets(
                mock(SessionRepository.class), mock(WorkflowRepository.class), mock(DownloadLinkSigner.class),
                mock(NotificationResponseLink.class), mock(WorkflowSpawnRecorder.class), sessions, states);

        signIn("alice");
        // 목록은 사람마다 따로다 — 요청자의 목록에 선 대화는 연 사람이 적혀 있지 않아도(Trigger 가 연 대화) 그 사람 것이다.
        assertThat(targets.ownerOf(new Reading(Kind.QUVIBOT_SESSION, "listed"))).contains("alice");
        assertThat(targets.ownerOf(new Reading(Kind.QUVIBOT_SESSION, "started"))).contains("bob");
        // 아무도 열지 않은 id 는 소유자가 없다 — 그 열기는 시도로 남는다.
        assertThat(targets.ownerOf(new Reading(Kind.QUVIBOT_SESSION, "nobody"))).isEmpty();

        signIn("operator");
        assertThat(targets.ownerOf(new Reading(Kind.QUVIBOT_SESSION, "listed"))).isEmpty();
    }

    @Test
    void aSessionsTranscriptIsAnOpeningWholeOrPageByPage() {
        assertThat(ConversationReadTargets.match("/chat/sessions/s-1/messages", null))
                .contains(new Reading(Kind.SESSION, "s-1"));
        assertThat(ConversationReadTargets.matchTranscriptPage("/chat/messages", "s-1"))
                .contains(new Reading(Kind.SESSION, "s-1"));
        assertThat(ConversationReadTargets.matchTranscriptPage("/chat/messages", " ")).isEmpty();
        assertThat(ConversationReadTargets.matchTranscriptPage("/chat/sessions/trigger-running", "s-1")).isEmpty();
    }

    @Test
    void theTranscriptOfAnOpenedSessionFollowsThatOpening() {
        assertThat(ConversationReadTargets.followsOpenedSession(new Reading(Kind.SESSION, "s-1"), "s-1")).isTrue();
        assertThat(ConversationReadTargets.followsOpenedSession(new Reading(Kind.SESSION, "s-2"), "s-1")).isFalse();
        assertThat(ConversationReadTargets.followsOpenedSession(new Reading(Kind.WORKFLOW, "s-1"), "s-1")).isFalse();
        assertThat(ConversationReadTargets.followsOpenedSession(new Reading(Kind.SESSION, "s-1"), null)).isFalse();
    }

    @Test
    void resultRowsAreOpenedByTheFirstPageAndByEveryFileDownload() {
        assertThat(ConversationReadTargets.match("/workflow/wf-1/sqls/0/rows", null)).isPresent();
        assertThat(ConversationReadTargets.match("/workflow/wf-1/sqls/0/rows", "0")).isPresent();
        assertThat(ConversationReadTargets.match("/workflow/wf-1/sqls/2/rows.csv", "500")).isPresent();
        assertThat(ConversationReadTargets.match("/workflow/wf-1/sqls/2/rows.xlsx", null)).isPresent();
    }

    @Test
    void everyOffsetTheRowsHandlerServesAsTheFirstPageIsAnOpening() {
        // handler 는 offset 을 int 로 읽고 0 아래를 0 으로 당긴다 — 이 값들은 모두 첫 page 를 돌려준다.
        assertThat(ConversationReadTargets.match("/workflow/wf-1/sqls/0/rows", "00")).isPresent();
        assertThat(ConversationReadTargets.match("/workflow/wf-1/sqls/0/rows", "+0")).isPresent();
        assertThat(ConversationReadTargets.match("/workflow/wf-1/sqls/0/rows", "-1")).isPresent();
        assertThat(ConversationReadTargets.match("/workflow/wf-1/sqls/0/rows", " 0 ")).isPresent();
        // 읽지 못하는 값은 열기로 남긴다.
        assertThat(ConversationReadTargets.match("/workflow/wf-1/sqls/0/rows", "0x0")).isPresent();
    }

    @Test
    void aResultFileLinkOpensTheWorkflowItsSignedTokenNames() {
        DownloadLinkSigner signer = new DownloadLinkSigner(
                "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8), Clock.systemUTC());
        ConversationReadTargets targets = new ConversationReadTargets(
                mock(SessionRepository.class), mock(WorkflowRepository.class), signer,
                mock(NotificationResponseLink.class), mock(WorkflowSpawnRecorder.class),
                mock(QuviBotSessionStore.class), mock(QuviBotSessionStateStore.class));
        String rows = signer.rowsToken("wf-1", 0, "csv");

        assertThat(targets.matchRowsLink("/files/rows/" + rows)).contains(new Reading(Kind.WORKFLOW, "wf-1"));
        // 서명이 맞지 않거나 다른 대상을 가리키는 링크는 아무 대화도 열지 않는다.
        assertThat(targets.matchRowsLink("/files/rows/" + rows + "x")).isEmpty();
        assertThat(targets.matchRowsLink("/files/rows/" + signer.workspaceToken("alice", "s-1", "a.csv"))).isEmpty();
        assertThat(targets.matchRowsLink("/files/workspace/" + rows)).isEmpty();
    }

    @Test
    void aNotificationResponseLinkOpensTheWorkflowItsSignedTokenNamesOnTheTableAndTheFile() {
        NotificationResponseLink link = new NotificationResponseLink(new byte[32], Clock.systemUTC(),
                new PublicBaseUrl("https://quvi.example"));
        ConversationReadTargets targets = new ConversationReadTargets(
                mock(SessionRepository.class), mock(WorkflowRepository.class), mock(DownloadLinkSigner.class), link,
                mock(WorkflowSpawnRecorder.class), mock(QuviBotSessionStore.class), mock(QuviBotSessionStateStore.class));
        String url = link.url(1L, "wf-1", 0, 20, "ops@example.com", "alice", null);
        String token = url.substring(url.indexOf("?t=") + 3);
        Reading opened = new Reading(Kind.WORKFLOW, "wf-1");

        assertThat(targets.matchNotificationResponse("/chat/notification-response", token)).contains(opened);
        assertThat(targets.matchNotificationResponse("/chat/notification-response/rows.csv", token)).contains(opened);
        assertThat(targets.matchNotificationResponse("/chat/notification-response/rows.xlsx", token)).contains(opened);
        // 서명이 맞지 않거나 없는 링크는 아무 대화도 열지 않는다.
        assertThat(targets.matchNotificationResponse("/chat/notification-response", token + "x")).isEmpty();
        assertThat(targets.matchNotificationResponse("/chat/notification-response", null)).isEmpty();
        // 응답(신고·기록)을 남기는 경로는 열기가 아니다.
        assertThat(targets.matchNotificationResponse("/chat/notification-response/report", token)).isEmpty();
        assertThat(targets.matchNotificationResponse("/chat/notification-response/records", token)).isEmpty();
    }

    @Test
    void laterRowPagesAreMovesInsideAnOpenedResultNotOpenings() {
        assertThat(ConversationReadTargets.match("/workflow/wf-1/sqls/0/rows", "1000")).isEmpty();
    }

    @Test
    void callsMadeFromAnOpenedWorkflowAreNotOpenings() {
        assertThat(ConversationReadTargets.match("/trace/workflows/wf-1/report", null)).isEmpty();
        assertThat(ConversationReadTargets.match("/trace/workflows/wf-1/nodes/n-1/state", null)).isEmpty();
        assertThat(ConversationReadTargets.match("/trace/workflows/wf-1/generations/g-1", null)).isEmpty();
    }

    @Test
    void theResultAndSubRunsOfAnOpenedWorkflowFollowThatOpening() {
        WorkflowSpawnRecorder spawns = mock(WorkflowSpawnRecorder.class);
        when(spawns.parentOf("child-1")).thenReturn(Optional.of("wf-1"));
        when(spawns.parentOf("other")).thenReturn(Optional.empty());
        ConversationReadTargets targets = new ConversationReadTargets(
                mock(SessionRepository.class), mock(WorkflowRepository.class), mock(DownloadLinkSigner.class),
                mock(NotificationResponseLink.class), spawns, mock(QuviBotSessionStore.class),
                mock(QuviBotSessionStateStore.class));

        assertThat(targets.followsOpened(new Reading(Kind.WORKFLOW, "wf-1"), "wf-1")).isTrue();
        assertThat(targets.followsOpened(new Reading(Kind.WORKFLOW, "child-1"), "wf-1")).isTrue();
        // 연 화면과 이어지지 않는 workflow 는 그 헤더를 달고 와도 열기다.
        assertThat(targets.followsOpened(new Reading(Kind.WORKFLOW, "other"), "wf-1")).isFalse();
        assertThat(targets.followsOpened(new Reading(Kind.WORKFLOW, "child-1"), "wf-2")).isFalse();
        assertThat(targets.followsOpened(new Reading(Kind.SESSION, "wf-1"), "wf-1")).isFalse();
        assertThat(targets.followsOpened(new Reading(Kind.WORKFLOW, "wf-1"), " ")).isFalse();
    }

    @Test
    void listsAndSummariesAreNotOpenings() {
        assertThat(ConversationReadTargets.match("/trace/sessions", null)).isEmpty();
        assertThat(ConversationReadTargets.match("/trace/workflows", null)).isEmpty();
        assertThat(ConversationReadTargets.match("/trace/summary", null)).isEmpty();
        assertThat(ConversationReadTargets.match("/analysis-evidence/overview", null)).isEmpty();
    }

    @Test
    void analysisEvidenceRecordsAreAnOpeningWithNoOwner() {
        Optional<Reading> reading = ConversationReadTargets.match("/analysis-evidence/records", null);

        assertThat(reading).contains(new Reading(Kind.EVIDENCE, null));
        assertThat(ConversationReadTargets.targetOf(reading.orElseThrow(), null)).isEmpty();
    }

    @Test
    void theTargetNamesTheConversationAndItsOwner() {
        Reading workflow = new Reading(Kind.WORKFLOW, "wf-1");

        assertThat(ConversationReadTargets.targetOf(workflow, "alice")).contains("workflow wf-1 (owner alice)");
        assertThat(ConversationReadTargets.targetOf(workflow, null)).contains("workflow wf-1");
    }

    private static void signIn(String userId) {
        QuviUserDetails principal = new QuviUserDetails(User.builder().userId(userId).build(), Set.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
