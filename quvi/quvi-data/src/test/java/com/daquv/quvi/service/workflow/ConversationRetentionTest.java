package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.entity.ChatMessage;
import com.daquv.quvi.chat.entity.ChatMessageRole;
import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
import com.daquv.quvi.chat.repository.ChatMessageRepository;
import com.daquv.quvi.chat.service.ChatTextStoreService;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.InquiryPurposeChoice;
import com.daquv.quvi.entity.InquiryPurposeInquiry;
import com.daquv.quvi.entity.InquiryPurposeInquiryKind;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.SessionStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.entity.Generation;
import com.daquv.quvi.repository.GenerationRepository;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.repository.InquiryPurposeChoiceRepository;
import com.daquv.quvi.repository.InquiryPurposeInquiryRepository;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.sql.Timestamp;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 대화 보관 기간 정리는 기간이 켜졌을 때만, 기간 뒤로 아무 일 없는 대화만 통째로 지우고 이어지는 대화·
 * 기간 안의 질의는 남긴다.
 *
 * <p>잠그는 주장: 기본(0)은 아무것도 안 지운다 · 오래 쉰 대화는 turn·말·본문·session(맡아 둔 Trigger turn 의 표시 포함)이 함께 가고 이어지는 대화는 오래된 turn 이
 * 있어도 그대로다 · 콘솔 대화·테스트 turn 이 남은 대화는 그 turn 째 남고 그 정리가 걷은 뒤에야 간다 · session 없는 사람의 질의 turn(부모가 없거나 quvi-data 의 turn 이 아닌 것 포함)은 나이로 가고 하위 turn 도 따른다 · 가리키는 turn 이 없어진 조회 목적
 * 선택만 가고 남은 turn 이나 남은 조회 줄이 가리키는 것은 남는다 · 기간 앞의 조회 줄(ExecuteSql·결과 파일)은 나이로 가고 기간 안의 것은 남는다 · 지운 turn 을 대상으로 부른 Support Call 은 발화를 담은 본문까지 함께 가고 대상 없는 호출은 남는다 · 다른 instance 가 lease 를 쥔 동안은 지우지 않는다 · 지운 일은 Audit Log 에 한 줄 남는다.
 *
 * Rule: TR-C5
 */
class ConversationRetentionTest extends BaseIntegrationTest {

    @Autowired private SessionRepository sessionRepository;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private WorkflowDataEraser eraser;
    @Autowired private TextStoreService textStoreService;
    @Autowired private InquiryPurposeChoiceRepository choiceRepository;
    @Autowired private InquiryPurposeInquiryRepository inquiryRepository;
    @Autowired private ChatMessageRepository chatMessageRepository;
    @Autowired private ChatTextStoreService chatTextStoreService;
    @Autowired private ObjectProvider<ChatMessageRepository> chatMessageProvider;
    @Autowired private ObjectProvider<ChatTextStoreService> chatTextProvider;
    @Autowired private AuditLogService auditLogService;
    @Autowired private SupportCallRecorder supportCallRecorder;
    @Autowired private NodeService nodeService;
    @Autowired private GenerationRepository generationRepository;
    @Autowired private NodeRepository nodeRepository;
    @Autowired private SchedulerLockService lockService;
    @Autowired private InstanceIdProvider instanceIdProvider;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    // lease 는 자기 트랜잭션에서 커밋되므로 테스트 롤백이 거두지 않는다.
    @AfterEach
    void releaseTheOtherInstancesLease() {
        lockService.release(SchedulerLock.LOCK_CONVERSATION_RETENTION, "instance-other");
    }

    @Test
    void 기간이_꺼져_있으면_오래된_대화도_지우지_않는다() {
        String session = idleSession("s-off", 400);

        scheduler(0).purgeExpired();

        assertThat(sessionExists(session)).isTrue();
    }

    @Test
    void 오래_쉰_대화는_turn_말_본문_session_이_함께_간다() {
        String session = idleSession("s-idle", 400);
        String turn = turnIn(session, "wf-idle", 400);
        String child = childOf(turn, session, "wf-idle-child", 400);
        Long message = messageIn(session, "질문", 400);
        textStoreService.write(TextStoreEntityType.SESSION, session, "sessionQuestion", "질문");
        sessionRepository.holdTriggerTurn(session, Boolean.TRUE);

        ConversationRetentionScheduler.Result result = scheduler(30).purgeBefore(LocalDateTime.now().minusDays(30));

        assertThat(result.sessions()).isEqualTo(1);
        assertThat(result.turns()).isEqualTo(2);
        assertThat(sessionExists(session)).isFalse();
        assertThat(workflowRepository.existsById(turn)).isFalse();
        assertThat(workflowRepository.existsById(child)).isFalse();
        assertThat(chatMessageRepository.existsById(message)).isFalse();
        assertThat(count("quvi_chat_text_store WHERE entity_type = 'MESSAGE' AND entity_id = '" + message + "'"))
                .isZero();
        assertThat(count("quvi_text_store WHERE entity_type = 'SESSION' AND entity_id = '" + session + "'")).isZero();
        assertThat(sessionRepository.countTriggerTurnHeld(session, Boolean.TRUE) > 0).as("맡아 둔 Trigger turn 의 표시도 함께 간다").isFalse();
    }

    @Test
    void 이어지는_대화는_오래된_turn_이_있어도_남긴다() {
        String ongoing = idleSession("s-ongoing", 400);
        String oldTurn = turnIn(ongoing, "wf-ongoing-old", 400);
        turnIn(ongoing, "wf-ongoing-new", 2);

        String chatting = idleSession("s-chatting", 400);
        String chattingTurn = turnIn(chatting, "wf-chatting-old", 400);
        messageIn(chatting, "최근 말", 2);

        scheduler(30).purgeBefore(LocalDateTime.now().minusDays(30));

        assertThat(sessionExists(ongoing)).isTrue();
        assertThat(workflowRepository.existsById(oldTurn)).isTrue();
        assertThat(sessionExists(chatting)).as("최근 말이 있는 대화").isTrue();
        assertThat(workflowRepository.existsById(chattingTurn)).isTrue();
    }

    @Test
    void 콘솔_대화_테스트_turn_이_남은_대화는_그_정리가_걷을_때까지_남긴다() {
        String test = idleSession("s-eval", 400);
        String testTurn = typedTurnIn(test, "wf-eval", 400, WorkflowType.EVAL);
        String bot = idleSession("s-quvibot", 400);
        String botTurn = typedTurnIn(bot, "wf-quvibot", 400, WorkflowType.QUVI_BOT);

        ConversationRetentionScheduler.Result kept = scheduler(30).purgeBefore(LocalDateTime.now().minusDays(30));

        assertThat(kept.sessions()).isZero();
        assertThat(kept.turns()).isZero();
        assertThat(sessionExists(test)).isTrue();
        assertThat(workflowRepository.existsById(testTurn)).as("테스트 turn 은 다른 정리의 몫").isTrue();
        assertThat(sessionExists(bot)).isTrue();
        assertThat(workflowRepository.existsById(botTurn)).as("콘솔 대화 turn 은 다른 정리의 몫").isTrue();

        workflowRepository.deleteByWorkflowId(testTurn);
        ConversationRetentionScheduler.Result reaped = scheduler(30).purgeBefore(LocalDateTime.now().minusDays(30));

        assertThat(reaped.sessions()).isEqualTo(1);
        assertThat(sessionExists(test)).as("그 정리가 turn 을 걷은 뒤").isFalse();
    }

    @Test
    void session_없는_질의_turn_은_나이로_가고_하위도_따른다() {
        String old = sessionlessTurn("wf-api-old", 400, WorkflowType.NL2SQL, null);
        String child = sessionlessTurn("wf-api-old-child", 400, WorkflowType.NL2SQL, old);
        String recent = sessionlessTurn("wf-api-recent", 2, WorkflowType.NL2SQL, null);
        String bot = sessionlessTurn("wf-bot-old", 400, WorkflowType.QUVI_BOT, null);

        scheduler(30).purgeBefore(LocalDateTime.now().minusDays(30));

        assertThat(workflowRepository.existsById(old)).isFalse();
        assertThat(workflowRepository.existsById(child)).isFalse();
        assertThat(workflowRepository.existsById(recent)).as("기간 안").isTrue();
        assertThat(workflowRepository.existsById(bot)).as("콘솔 대화 turn 은 다른 정리의 몫").isTrue();
    }

    @Test
    void 부모가_quvi_의_turn_이_아닌_session_없는_질의_turn_도_나이로_간다() {
        String stranger = sessionlessTurn("wf-api-stranger", 400, WorkflowType.NL2SQL, "outside-caller-turn");
        String strangerChild = sessionlessTurn("wf-api-stranger-child", 400, WorkflowType.NL2SQL, stranger);
        String recent = sessionlessTurn("wf-api-stranger-recent", 2, WorkflowType.NL2SQL, "outside-caller-turn");

        scheduler(30).purgeBefore(LocalDateTime.now().minusDays(30));

        assertThat(workflowRepository.existsById(stranger)).isFalse();
        assertThat(workflowRepository.existsById(strangerChild)).isFalse();
        assertThat(workflowRepository.existsById(recent)).as("기간 안").isTrue();
    }

    @Test
    void 가리키는_turn_이_없어진_조회_목적_선택만_지운다() {
        Long kept = choice(400);
        Long orphan = choice(400);
        Long recent = choice(2);
        sessionlessTurnPointing("wf-choice-recent", 2, kept);

        scheduler(30).purgeBefore(LocalDateTime.now().minusDays(30));

        assertThat(choiceRepository.existsById(kept)).as("남은 turn 이 가리킨다").isTrue();
        assertThat(choiceRepository.existsById(orphan)).isFalse();
        assertThat(choiceRepository.existsById(recent)).as("기간 안").isTrue();
    }

    @Test
    void 조회_줄은_나이로_가고_남은_조회_줄이_가리키는_선택은_남는다() {
        Long onlyOldInquiries = choice(400);
        Long pointedByRecent = choice(400);
        Long recentChoice = choice(2);
        Long oldInquiry = inquiry(onlyOldInquiries, 400);
        Long undeclaredOld = inquiry(null, 400);
        Long recentInquiry = inquiry(pointedByRecent, 2);
        Long recentUnderRecentChoice = inquiry(recentChoice, 2);

        ConversationRetentionScheduler.Result result = scheduler(30).purgeBefore(LocalDateTime.now().minusDays(30));

        assertThat(result.inquiries()).isEqualTo(2);
        assertThat(inquiryRepository.existsById(oldInquiry)).isFalse();
        assertThat(inquiryRepository.existsById(undeclaredOld)).isFalse();
        assertThat(inquiryRepository.existsById(recentInquiry)).as("기간 안").isTrue();
        assertThat(inquiryRepository.existsById(recentUnderRecentChoice)).as("기간 안").isTrue();
        assertThat(choiceRepository.existsById(onlyOldInquiries)).as("가리키던 조회 줄이 함께 갔다").isFalse();
        assertThat(choiceRepository.existsById(pointedByRecent)).as("기간 안의 조회 줄이 가리킨다").isTrue();
        assertThat(choiceRepository.existsById(recentChoice)).as("기간 안").isTrue();
    }

    @Test
    void 지운_turn_을_대상으로_부른_Support_Call_은_발화_본문까지_함께_간다() {
        String turn = sessionlessTurn("wf-call-subject", 400, WorkflowType.NL2SQL, null);
        String about = supportCall("wf-call-about", "gen-call-about", "고객 발화");
        supportCallRecorder.record(about, SupportCallRecorder.Relation.ABOUT, turn);
        String free = supportCall("wf-call-free", "gen-call-free", "색인 요청");

        scheduler(30).purgeBefore(LocalDateTime.now().minusDays(30));

        assertThat(workflowRepository.existsById(turn)).isFalse();
        assertThat(workflowRepository.existsById(about)).isFalse();
        assertThat(count("quvi_node WHERE workflow_id = '" + about + "'")).isZero();
        assertThat(count("quvi_generation WHERE id = 'gen-call-about'")).isZero();
        assertThat(count("quvi_text_store WHERE entity_type = 'GENERATION' AND entity_id = 'gen-call-about'")).isZero();
        assertThat(workflowRepository.existsById(free)).as("대상 없는 호출은 대화 본문이 없다").isTrue();
        assertThat(count("quvi_text_store WHERE entity_type = 'GENERATION' AND entity_id = 'gen-call-free'"))
                .isEqualTo(1);
    }

    @Test
    void 지운_일을_한_줄_남기고_지울_것이_없으면_남기지_않는다() {
        idleSession("s-audit", 400);
        long before = auditLines();

        ConversationRetentionScheduler.Result first = scheduler(30).purgeBefore(LocalDateTime.now().minusDays(30));
        long afterFirst = auditLines();
        ConversationRetentionScheduler.Result second = scheduler(30).purgeBefore(LocalDateTime.now().minusDays(30));

        assertThat(first.sessions()).isGreaterThanOrEqualTo(1);
        assertThat(afterFirst).isEqualTo(before + 1);
        assertThat(second.sessions() + second.turns() + second.inquiries() + second.choices()).isZero();
        assertThat(auditLines()).isEqualTo(afterFirst);
    }

    @Test
    void 다른_instance_가_lease_를_쥐고_있으면_지우지_않는다() {
        String session = idleSession("s-leased", 400);
        assertThat(lockService.tryAcquire(SchedulerLock.LOCK_CONVERSATION_RETENTION, "instance-other", 600)).isTrue();

        scheduler(30).purgeExpired();

        assertThat(sessionExists(session)).isTrue();
    }

    private ConversationRetentionScheduler scheduler(int retentionDays) {
        ConversationRetentionScheduler scheduler = new ConversationRetentionScheduler(sessionRepository,
                workflowRepository, eraser, textStoreService, choiceRepository, inquiryRepository, chatMessageProvider, chatTextProvider,
                auditLogService, lockService, instanceIdProvider, transactionManager);
        ReflectionTestUtils.setField(scheduler, "retentionDays", retentionDays);
        return scheduler;
    }

    private String idleSession(String id, int daysAgo) {
        sessionRepository.saveAndFlush(Session.builder().sessionId(id).userId("u-retention").universeId(1L)
                .sessionStart(LocalDateTime.now().minusDays(daysAgo)).sessionStatus(SessionStatus.active).build());
        return id;
    }

    private String supportCall(String workflowId, String generationId, String request) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId).userId("u-retention")
                .workflowType(WorkflowType.SUPPORT_CALL).workflowStart(LocalDateTime.now().minusDays(400))
                .workflowEnd(LocalDateTime.now().minusDays(400)).workflowStatus(WorkflowStatus.completed).build());
        nodeService.createNode(workflowId, "node-" + workflowId, "call");
        generationRepository.save(Generation.builder().id(generationId)
                .node(nodeRepository.findById("node-" + workflowId).orElseThrow())
                .generationStart(LocalDateTime.now()).build());
        textStoreService.write(TextStoreEntityType.GENERATION, generationId, "request", request);
        entityManager.flush();
        return workflowId;
    }

    private String turnIn(String sessionId, String workflowId, int daysAgo) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId).sessionId(sessionId).userId("u-retention")
                .workflowType(WorkflowType.NL2SQL).workflowStart(LocalDateTime.now().minusDays(daysAgo))
                .workflowEnd(LocalDateTime.now().minusDays(daysAgo)).workflowStatus(WorkflowStatus.completed).build());
        return workflowId;
    }

    private String typedTurnIn(String sessionId, String workflowId, int daysAgo, String type) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId).sessionId(sessionId).userId("u-retention")
                .workflowType(type).workflowStart(LocalDateTime.now().minusDays(daysAgo))
                .workflowEnd(LocalDateTime.now().minusDays(daysAgo)).workflowStatus(WorkflowStatus.completed).build());
        return workflowId;
    }

    private String childOf(String parent, String sessionId, String workflowId, int daysAgo) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId).sessionId(sessionId).userId("u-retention")
                .parentWorkflowId(parent).workflowType(WorkflowType.NL2SQL)
                .workflowStart(LocalDateTime.now().minusDays(daysAgo))
                .workflowEnd(LocalDateTime.now().minusDays(daysAgo)).workflowStatus(WorkflowStatus.completed).build());
        return workflowId;
    }

    private String sessionlessTurn(String workflowId, int daysAgo, String type, String parent) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId).userId("u-retention")
                .parentWorkflowId(parent).workflowType(type).workflowStart(LocalDateTime.now().minusDays(daysAgo))
                .workflowEnd(LocalDateTime.now().minusDays(daysAgo)).workflowStatus(WorkflowStatus.completed).build());
        return workflowId;
    }

    private void sessionlessTurnPointing(String workflowId, int daysAgo, Long choiceId) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId).userId("u-retention")
                .workflowType(WorkflowType.NL2SQL).workflowStart(LocalDateTime.now().minusDays(daysAgo))
                .workflowEnd(LocalDateTime.now().minusDays(daysAgo)).workflowStatus(WorkflowStatus.completed)
                .inquiryPurposeChoiceId(choiceId).build());
    }

    private Long choice(int daysAgo) {
        return choiceRepository.save(InquiryPurposeChoice.builder().universeId(1L).userId("u-retention")
                .purposeCode("P1").purposeName("목적").chosenAt(LocalDateTime.now().minusDays(daysAgo)).build()).getId();
    }

    private Long inquiry(Long choiceId, int daysAgo) {
        return inquiryRepository.save(InquiryPurposeInquiry.builder().universeId(1L).userId("u-retention")
                .kind(InquiryPurposeInquiryKind.EXECUTE_SQL).choiceId(choiceId)
                .occurredAt(LocalDateTime.now().minusDays(daysAgo)).build()).getId();
    }

    // 말의 시각은 만드는 쪽이 now() 로 찍는다 — 저장한 뒤 시각만 옮긴다(테스트만 하는 일).
    private Long messageIn(String sessionId, String text, int daysAgo) {
        ChatMessage saved = chatMessageRepository.save(ChatMessage.builder().sessionId(sessionId)
                .role(ChatMessageRole.USER).build());
        chatTextStoreService.insert(ChatTextStoreEntityType.MESSAGE, String.valueOf(saved.getMessageId()),
                "message", text);
        entityManager.flush();
        jdbc.update("UPDATE quvi_chat_message SET created_at = ? WHERE message_id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusDays(daysAgo)), saved.getMessageId());
        return saved.getMessageId();
    }

    private boolean sessionExists(String id) {
        return count("quvi_session WHERE session_id = '" + id + "'") > 0;
    }

    private long auditLines() {
        return count("quvi_audit_log WHERE actor = '" + AuditLogService.ACTOR_CONVERSATION_RETENTION + "'");
    }

    private long count(String fromWhere) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM " + fromWhere, Long.class);
        return n == null ? 0 : n;
    }
}
