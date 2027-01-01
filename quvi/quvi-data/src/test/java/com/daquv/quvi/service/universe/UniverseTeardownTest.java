package com.daquv.quvi.service.universe;

import com.daquv.quvi.entity.DecisionExample;
import com.daquv.quvi.entity.DecisionExampleSource;
import com.daquv.quvi.entity.TrainingExampleStatus;
import com.daquv.quvi.entity.DecisionHead;
import com.daquv.quvi.entity.DecisionHeadParam;
import com.daquv.quvi.entity.TrainingRunStatus;
import com.daquv.quvi.entity.DecisionTrainingRun;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.DecisionExampleRepository;
import com.daquv.quvi.repository.DecisionHeadParamRepository;
import com.daquv.quvi.repository.DecisionHeadRepository;
import com.daquv.quvi.repository.DecisionTrainingRunRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Op;
import com.daquv.quvi.service.checkpoint.VersionChain;
import com.daquv.quvi.service.checkpoint.VersionItemKind;

import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
import com.daquv.quvi.chat.entity.ChatVoc;
import com.daquv.quvi.chat.repository.ChatVocRepository;
import com.daquv.quvi.chat.service.ChatTextStoreService;
import com.daquv.quvi.dto.issue.IssueVoc;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.dto.prospector.ProspectorSettings.UniverseDefault;
import com.daquv.quvi.repository.IssueRepository;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.entity.ColumnLabelCandidate;
import com.daquv.quvi.entity.ColumnLabelEvidence;
import com.daquv.quvi.entity.ColumnLabelHistory;
import com.daquv.quvi.entity.ColumnLabelHistoryAction;
import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.ColumnProfileValue;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.SignupCode;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.entity.SlTableOwner;
import com.daquv.quvi.entity.SlOwnerKind;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.SessionStatus;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.repository.ColumnLabelCandidateRepository;
import com.daquv.quvi.repository.ColumnLabelEvidenceRepository;
import com.daquv.quvi.repository.ColumnLabelHistoryRepository;
import com.daquv.quvi.repository.ColumnProfileRepository;
import com.daquv.quvi.repository.ColumnProfileValueRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.entity.CodeAutoValue;
import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.GuardrailEvent;
import com.daquv.quvi.entity.InquiryPurposeChoice;
import com.daquv.quvi.entity.InquiryPurposeInquiry;
import com.daquv.quvi.entity.InquiryPurposeInquiryKind;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.GuardrailEventRepository;
import com.daquv.quvi.repository.InquiryPurposeChoiceRepository;
import com.daquv.quvi.repository.InquiryPurposeInquiryRepository;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.repository.SignupCodeRepository;
import com.daquv.quvi.repository.StarterQuestionRepository;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.SlTableOwnerRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.anomaly.AnomalyRules;
import com.daquv.quvi.service.anomaly.AnomalyRulesStore;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.mcpevent.McpEventStore;
import com.daquv.quvi.service.issue.AnswerBranchService;
import com.daquv.quvi.service.branchcontext.McpBranchPointerStore;
import com.daquv.quvi.service.branchcontext.QuviBotBranchPointerStore;
import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.service.notification.NotificationSettingsStore;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;
import com.daquv.quvi.service.sl.drift.DriftWatchSettings;
import com.daquv.quvi.service.sl.drift.DriftWatchStore;
import com.daquv.quvi.service.eval.EvalProfileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

/**
 * Purpose: invariant — 범위 해체의 안전장치와 보존 결정.
 *
 * <p>잠그는 주장 넷:
 * <ol>
 *   <li>Universe 자체를 해체하는 것은 master 만 할 수 있다.
 *   <li>배포 기본 범위는 해체할 수 없다 — 배정이 빈 사용자 전원이 갈 곳을 잃는데, 그 상실은
 *       오류가 아니라 빈 결과로 나타나 관측되지 않는다.
 *   <li>해체 표시(DELETING)가 서 있는 동안 배정도 편집도 <b>전원에게</b> 거부된다. master 도 예외가
 *       아닌 이유는 지우는 사람이 곧 그 범위에 쓸 수 있는 사람이기 때문이다.
 *   <li>보존 대상은 해체 뒤에도 무손상이다 — 대화 기록은 그 범위가 사라져도 남는다.
 *   <li><b>사람이 서 있으면 지우지 않는다.</b> 배정된 사용자가 하나라도 있으면 거부하고 그 이름을
 *       돌려준다 — 대신 배정을 풀어 주지 않는다. 풀면 그 사람은 다음 로그인부터 다른 데이터를 보는데
 *       아무도 그렇게 하기로 결정한 적이 없고, 화면상으로는 그냥 "데이터가 달라졌다" 라 관측되지 않는다.
 *   <li>지우는 것은 자손까지 지운다 — 라벨 후보를 지우면 그 후보를 가리키는 증거도 사라진다(FK 가 없어
 *       DB 가 대신 지워 주지 않는다).
 *   <li>해체 요약은 해체가 지우는 종류마다 수를 싣는다 — 요약에 없는 종류는 운영자가 모르는 채로 사라진다.
 *       남기는 종류(session·Workflow·Node·Inquiry Purpose 기록·Guardrail 이벤트·DB Source)도 남는 수로 싣는다 — 수가 없으면 남는 것과 빠뜨린 것이 구별되지 않는다.
 *   <li>신고의 신고자 쪽은 신고 Issue 와 함께 지운다 — 남기면 가리키는 Issue 가 없어, 신고자 목록에 남은 신고가
 *       대화도 답글도 없이 선다.
 * </ol>
 *
 * Rule: UNI-C11, UNI-C12, UNI-C13, UNI-C14, UNI-I11, UNI-I12, DL-I5, RV-C7, ISS-C9
 */
class UniverseTeardownTest extends BaseIntegrationTest {

    @Autowired private UniverseDeletionService deletionService;
    @Autowired private QuviBotBranchPointerStore quvibotBranchPointerStore;
    @Autowired private McpBranchPointerStore mcpBranchPointerStore;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private UniverseCrudService universeCrudService;
    @Autowired private UniverseScopeGuard scopeGuard;
    @Autowired private SettingService settingService;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private NodeRepository nodeRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ColumnLabelCandidateRepository columnLabelCandidateRepository;
    @Autowired private ColumnLabelEvidenceRepository columnLabelEvidenceRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private SlTableOwnerRepository slTableOwnerRepository;
    @Autowired private CheckpointVersionService versions;
    @Autowired private DocumentQueryRepository documentQueryRepository;
    @Autowired private SignupCodeRepository signupCodeRepository;
    @Autowired private StarterQuestionRepository starterQuestionRepository;
    @Autowired private NotificationSettingsStore notificationSettingsStore;
    @Autowired private GuardrailPolicyService guardrailPolicyService;
    @Autowired private AnomalyRulesStore anomalyRulesStore;
    @Autowired private DriftWatchStore driftWatchStore;
    @Autowired private McpEventStore mcpEventStore;
    @Autowired private EvalProfileService evalProfileService;
    @Autowired private ChatVocRepository chatVocRepository;
    @Autowired private ChatTextStoreService chatTextStoreService;
    @Autowired private IssueService issueService;
    @Autowired private IssueRepository issueRepository;
    @Autowired private ColumnLabelHistoryRepository columnLabelHistoryRepository;
    @Autowired private UniverseConfigRepository universeConfigRepository;
    @Autowired private ProspectorSettingsService prospectorSettingsService;
    @Autowired private AnswerBranchService answerBranchService;
    @Autowired private DecisionExampleRepository decisionExampleRepository;
    @Autowired private DecisionTrainingRunRepository decisionRunRepository;
    @Autowired private DecisionHeadRepository decisionHeadRepository;
    @Autowired private DecisionHeadParamRepository decisionParamRepository;
    @Autowired private ColumnProfileRepository columnProfileRepository;
    @Autowired private ColumnProfileValueRepository columnProfileValueRepository;
    @Autowired private CodeCollectionRepository codeCollectionRepository;
    @Autowired private CodeAutoValueRepository codeAutoValueRepository;
    @Autowired private InquiryPurposeChoiceRepository inquiryPurposeChoiceRepository;
    @Autowired private InquiryPurposeInquiryRepository inquiryPurposeInquiryRepository;
    @Autowired private GuardrailEventRepository guardrailEventRepository;

    private Long doomed;
    private Long survivor;
    private User master;

    @BeforeEach
    void setUp() {
        // 마지막 하나는 해체할 수 없으므로(옮겨 갈 범위가 없어진다) 늘 둘을 세운다.
        doomed = universeRepository.save(Universe.builder().name("doomed").build()).getUniverseId();
        survivor = universeRepository.save(Universe.builder().name("survivor").build()).getUniverseId();
        universeSourceRepository.save(UniverseSource.builder()
                .universeId(doomed).sourceKind(UniverseSourceKind.DB).sourceId(4242L).build());

        // master 는 <b>지워질 범위가 아닌 쪽</b>에 선다 — doomed 에 서 있으면 배정 가드에 스스로 걸린다.
        // 그게 정상 동작이고, 그 케이스는 아래 aUniverseWithPeopleStandingInItIsRefused 가 따로 잠근다.
        master = userRepository.save(UserFixtures.createUser("teardown-master"));
        UserFixtures.grant(userRoleRepository, master.getUserId(), UserFixtures.DEPLOYMENT_ADMIN_ROLES);
        master.assignUniverse(survivor);
        userRepository.save(master);

        sessionRepository.save(Session.builder()
                .sessionId("s-doomed").userId(master.getUserId()).universeId(doomed)
                .sessionStart(LocalDateTime.now()).sessionStatus(SessionStatus.active).build());

        UserFixtures.setAuthentication(master, UserFixtures.DEPLOYMENT_ADMIN_ROLES);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        ReflectionTestUtils.setField(settingService, "defaultUniverseId", null);
    }

    @Test
    void teardownIsMasterOnly() {
        UserFixtures.setAuthentication(UserFixtures.createUser("an-admin"), UserFixtures.OPERATOR_ROLES);

        assertThatThrownBy(() -> deletionService.delete(doomed))
                .isInstanceOf(BusinessException.class);
        assertThat(universeRepository.findById(doomed)).isPresent();
    }

    @Test
    void theHumanSurfaceRefusesWithoutTheNameTypedAgain() {
        String name = universeRepository.findById(doomed).orElseThrow().getName();

        assertThatThrownBy(() -> deletionService.deleteConfirmed(doomed, name + "-other"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이름");
        assertThatThrownBy(() -> deletionService.deleteConfirmed(doomed, null))
                .isInstanceOf(BusinessException.class);
        assertThat(universeRepository.findById(doomed)).isPresent();

        deletionService.deleteConfirmed(doomed, " " + name + " ");
        assertThat(universeRepository.findById(doomed)).isEmpty();
    }

    @Test
    void theDeploymentDefaultRangeCannotBeTornDown() {
        ReflectionTestUtils.setField(settingService, "defaultUniverseId", doomed);

        assertThat(deletionService.preview(doomed).blocked()).isNotNull();
        assertThatThrownBy(() -> deletionService.delete(doomed))
                .isInstanceOf(BusinessException.class);
        assertThat(universeRepository.findById(doomed)).isPresent();
    }

    /**
     * 표시가 <b>맨 먼저</b> 서기 때문에 그 뒤 단계가 도는 동안 새 행이 들어오지 못한다. master 도 막히는
     * 것이 요점이다 — 지우는 사람과 그 범위에 쓸 수 있는 사람이 같은 사람이다.
     */
    @Test
    void whileMarkedDeletingBothAssignmentAndEditingAreRefusedForEveryone() {
        // 해체 중인 범위에 <b>서 있는</b> master 로 잰다 — 안 그러면 편집 거부가 소유 검사 때문인지
        // DELETING 때문인지 구별되지 않아, 이 테스트가 잠그려는 주장을 실제로 잠그지 못한다.
        master.assignUniverse(doomed);
        userRepository.save(master);
        Universe dying = universeRepository.findById(doomed).orElseThrow();
        dying.markDeleting();
        universeRepository.save(dying);

        assertThatThrownBy(() -> universeCrudService.assign(master.getUserId(), doomed))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> scopeGuard.requireUniverse(doomed))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void teardownRemovesTheAnchorAndItsBindingsButKeepsTheLedgerAndConversations() {
        textStoreService.write(TextStoreEntityType.LIST_FOLDER, "universe:" + doomed, "codeMapping",
                "{\"folders\":[{\"id\":\"f1\",\"name\":\"A\"}],\"assign\":{}}");
        textStoreService.write(TextStoreEntityType.LIST_FOLDER, "universe:" + survivor, "codeMapping",
                "{\"folders\":[{\"id\":\"f1\",\"name\":\"A\"}],\"assign\":{}}");

        deletionService.delete(doomed);

        assertThat(universeRepository.findById(doomed)).isEmpty();
        assertThat(universeSourceRepository.findByUniverseId(doomed)).isEmpty();
        assertThat(universeRepository.findById(survivor)).isPresent();
        assertThat(textStoreService.read(TextStoreEntityType.LIST_FOLDER, "universe:" + doomed, "codeMapping")).isNull();
        assertThat(textStoreService.read(TextStoreEntityType.LIST_FOLDER, "universe:" + survivor, "codeMapping")).isNotNull();

        // 남는 것 — 누락이 아니라 결정이다.
        assertThat(sessionRepository.countByUniverseId(doomed)).isEqualTo(1);
    }

    @Test
    void theSummaryCountsEveryKindTeardownKeeps() {
        Workflow turn = workflowRepository.save(Workflow.builder().workflowId("w-doomed").sessionId("s-doomed")
                .userId(master.getUserId()).universeId(doomed).workflowStart(LocalDateTime.now()).build());
        nodeRepository.save(Node.builder().nodeId("n-doomed-1").workflow(turn).nodeName("a")
                .nodeStart(LocalDateTime.now()).build());
        nodeRepository.save(Node.builder().nodeId("n-doomed-2").workflow(turn).nodeName("b")
                .nodeStart(LocalDateTime.now()).build());
        // session 이 없는 turn(Prospector 읽기·Test turn)도 그 Universe 의 대화 기록이다.
        workflowRepository.save(Workflow.builder().workflowId("w-doomed-sessionless").universeId(doomed)
                .workflowStart(LocalDateTime.now()).build());
        Workflow elsewhere = workflowRepository.save(Workflow.builder().workflowId("w-survivor").universeId(survivor)
                .workflowStart(LocalDateTime.now()).build());
        nodeRepository.save(Node.builder().nodeId("n-survivor").workflow(elsewhere).nodeName("a")
                .nodeStart(LocalDateTime.now()).build());

        UniverseDeletionSummary summary = deletionService.preview(doomed);

        assertThat(summary.keptSessions()).isEqualTo(1);
        assertThat(summary.keptWorkflows()).isEqualTo(2);
        assertThat(summary.keptNodes()).isEqualTo(2);
        assertThat(summary.keptDbSources()).isEqualTo(1);

        deletionService.delete(doomed);

        assertThat(workflowRepository.countByUniverseId(doomed)).isEqualTo(2);
        assertThat(nodeRepository.countByWorkflowUniverseId(doomed)).isEqualTo(2);
    }

    /** 해체는 그 범위의 Assignment Condition 과 Model Owner 를 지운 것으로 남긴다 — 고친 적 없는 항목도 직전 모습과 함께. */
    @Test
    void teardownRecordsTheConditionAndTheTableOwnersAsDeletedEvenWithoutHistory() {
        universeConfigRepository.editRow(doomed, row -> row.setAssignmentCondition("dept == 'ops'"));
        slTableOwnerRepository.save(SlTableOwner.builder().universeId(doomed).universeSourceId(4242L)
                .tableName("orders").userId("owner-a").kind(SlOwnerKind.BUSINESS).createdBy("seed").build());

        deletionService.delete(doomed);

        assertThat(resourceOps("assignment:" + doomed)).containsExactly(Op.DELETE, Op.BASELINE);
        assertThat(resourceOps("owner:" + doomed + ":4242:orders")).containsExactly(Op.DELETE, Op.BASELINE);
        assertThat(slTableOwnerRepository.findByUniverseIdOrderByTableNameAscUserIdAsc(doomed)).isEmpty();
    }

    @Test
    void theSummaryCountsTheKindsTeardownDeletesBeyondTheSemanticLayer() {
        documentQueryRepository.save(DocumentQuery.builder().universeId(doomed).ref(0L).universeSourceId(4242L)
                .name("contracts").keyColumns("doc_key").hasUpdatedAt(false).build());
        signupCodeRepository.save(SignupCode.builder().codeHash("teardown-code").universeId(doomed).maxUses(1)
                .expiresAt(LocalDateTime.now().plusDays(1)).createdBy("op").build());
        starterQuestionRepository.save(StarterQuestion.builder().universeId(doomed).question("매출은?").build());
        slTableOwnerRepository.save(SlTableOwner.builder().universeId(doomed).universeSourceId(4242L)
                .tableName("orders").userId("owner-a").kind(SlOwnerKind.BUSINESS).createdBy("seed").build());
        universeConfigRepository.editRow(doomed, row -> row.setAssignmentCondition("dept == 'ops'"));

        UniverseDeletionSummary summary = deletionService.preview(doomed);

        assertThat(summary.documentQueries()).isEqualTo(1);
        assertThat(summary.signupCodes()).isEqualTo(1);
        assertThat(summary.starterQuestions()).isEqualTo(1);
        assertThat(summary.semanticTableOwners()).isEqualTo(1);
        assertThat(summary.assignmentConditions()).isEqualTo(1);
        assertThat(deletionService.preview(survivor).documentQueries()).isZero();

        deletionService.delete(doomed);

        assertThat(documentQueryRepository.countByUniverseId(doomed)).isZero();
        assertThat(signupCodeRepository.countByUniverseId(doomed)).isZero();
        assertThat(starterQuestionRepository.countByUniverseId(doomed)).isZero();
        assertThat(slTableOwnerRepository.countByUniverseId(doomed)).isZero();
    }

    @Test
    void theSummaryCountsTheOperatorAuthoredSettingsTeardownDeletes() {
        String id = String.valueOf(doomed);
        textStoreService.write(TextStoreEntityType.MCP_EVENT, id, "conditions", "[{\"id\":\"e1\",\"name\":\"late\"}]");
        McpEventSubscription subscription = new McpEventSubscription();
        subscription.setId("s1");
        subscription.setUniverseId(doomed);
        mcpEventStore.put(subscription);
        NotificationSettings.Recipient recipient = new NotificationSettings.Recipient();
        recipient.setId("r1");
        recipient.setName("ops");
        notificationSettingsStore.update(doomed, s -> s.getRecipients().add(recipient));
        guardrailPolicyService.addStarterRules(doomed);
        AnomalyRules rules = new AnomalyRules();
        rules.setEnabled(true);
        anomalyRulesStore.save(doomed, rules);
        driftWatchStore.saveSettings(doomed, new DriftWatchSettings(true, List.of()));
        evalProfileService.save(doomed, "p1", Map.of("dept", "ops"));

        UniverseDeletionSummary summary = deletionService.preview(doomed);

        assertThat(summary.mcpEvents()).isEqualTo(1);
        assertThat(summary.mcpEventSubscriptions()).isEqualTo(1);
        assertThat(summary.notificationRecipients()).isEqualTo(1);
        assertThat(summary.guardrailRules()).isEqualTo(guardrailPolicyService.read(doomed).rules().size()).isPositive();
        assertThat(summary.anomalyWatches()).isEqualTo(1);
        assertThat(summary.driftWatches()).isEqualTo(1);
        assertThat(summary.evalProfiles()).isEqualTo(1);

        UniverseDeletionSummary untouched = deletionService.preview(survivor);
        assertThat(List.of(untouched.mcpEvents(), untouched.mcpEventSubscriptions(),
                untouched.notificationRecipients(), untouched.guardrailRules(), untouched.anomalyWatches(),
                untouched.driftWatches(), untouched.evalProfiles())).containsOnly(0L);

        deletionService.delete(doomed);

        assertThat(textStoreService.read(TextStoreEntityType.MCP_EVENT, id, "conditions")).isNull();
        assertThat(mcpEventStore.count(doomed)).isZero();
        assertThat(guardrailPolicyService.read(doomed).rules()).isEmpty();
        assertThat(evalProfileService.names(doomed)).isEmpty();
    }

    @Test
    void theSummaryCountsTheSettingsAndTrailsTeardownDeletes() {
        labelCandidateWithEvidence(doomed);
        columnLabelHistoryRepository.save(ColumnLabelHistory.builder().universeId(doomed).columnLabelId(1L)
                .columnName("amt").action(ColumnLabelHistoryAction.CREATED).labelAfter("금액").actorId("op").build());
        universeConfigRepository.save(UniverseConfig.builder().universeId(doomed).build());
        prospectorSettingsService.saveDefault(doomed, UniverseDefault.OFF);
        prospectorSettingsService.writeCursor(doomed, LocalDateTime.now());
        prospectorSettingsService.writeWatermark(doomed, "user1", LocalDateTime.now());
        prospectorSettingsService.writeWatermark(doomed, "user2", LocalDateTime.now());
        answerBranchService.remember(doomed, "user1", 7L);
        quvibotBranchPointerStore.point("user1", doomed, 7L, LocalDateTime.now());
        quvibotBranchPointerStore.point("user2", doomed, 7L, LocalDateTime.now());
        quvibotBranchPointerStore.point("user1", survivor, 8L, LocalDateTime.now());
        mcpBranchPointerStore.point("user1", doomed, 7L);
        mcpBranchPointerStore.point("user1", survivor, 8L);

        UniverseDeletionSummary summary = deletionService.preview(doomed);

        assertThat(summary.columnLabelCandidates()).isEqualTo(1);
        assertThat(summary.columnLabelEvidence()).isEqualTo(1);
        assertThat(summary.columnLabelHistory()).isEqualTo(1);
        assertThat(summary.universeSettings()).isEqualTo(1);
        assertThat(summary.prospectorSettings()).isEqualTo(1);
        assertThat(summary.prospectorWatermarks()).isEqualTo(2);
        assertThat(summary.rememberedBranches()).isEqualTo(1);
        assertThat(summary.quvibotBranchPointers()).isEqualTo(2);
        assertThat(summary.mcpBranchPointers()).isEqualTo(1);

        UniverseDeletionSummary untouched = deletionService.preview(survivor);
        assertThat(List.of(untouched.columnLabelCandidates(), untouched.columnLabelEvidence(),
                untouched.columnLabelHistory(), untouched.universeSettings(), untouched.prospectorSettings(),
                untouched.prospectorWatermarks(), untouched.rememberedBranches())).containsOnly(0L);
        assertThat(untouched.quvibotBranchPointers()).isEqualTo(1);
        assertThat(untouched.mcpBranchPointers()).isEqualTo(1);

        deletionService.delete(doomed);

        assertThat(columnLabelCandidateRepository.countByUniverseId(doomed)).isZero();
        assertThat(columnLabelHistoryRepository.countByUniverseId(doomed)).isZero();
        assertThat(universeConfigRepository.findByUniverseId(doomed)).isEmpty();
        assertThat(prospectorSettingsService.hasUniverseEntry(doomed)).isFalse();
        assertThat(prospectorSettingsService.cursor(doomed)).isNull();
        assertThat(prospectorSettingsService.watermarkCount(doomed)).isZero();
        assertThat(answerBranchService.rememberedCount(doomed)).isZero();
        assertThat(deletionService.preview(survivor).quvibotBranchPointers()).isEqualTo(1);
        assertThat(quvibotBranchPointerStore.load("user1", doomed)).isEmpty();
        assertThat(quvibotBranchPointerStore.load("user2", doomed)).isEmpty();
        assertThat(quvibotBranchPointerStore.load("user1", survivor)).isPresent();
        assertThat(mcpBranchPointerStore.load("user1", doomed)).as("MCP 채널의 포인터도 Universe 와 함께 간다").isNull();
        assertThat(mcpBranchPointerStore.load("user1", survivor)).isEqualTo(8L);
    }

    @Test
    void theSummaryCountsFoldersCollectedValuesReporterRecordsAndWatchesThatAreOff() {
        textStoreService.write(TextStoreEntityType.LIST_FOLDER, "universe:" + doomed, "codeMapping",
                "{\"folders\":[{\"id\":\"f1\",\"name\":\"A\"},{\"id\":\"f2\",\"name\":\"B\"}],\"assign\":{}}");
        textStoreService.write(TextStoreEntityType.LIST_FOLDER, "universe:" + doomed, "document",
                "{\"folders\":[{\"id\":\"f1\",\"name\":\"A\"}],\"assign\":{}}");
        textStoreService.write(TextStoreEntityType.LIST_FOLDER, "universe:" + doomed, "mcpEvent", "not json");
        Long collection = codeCollectionRepository.save(CodeCollection.builder().universeId(doomed)
                .queryFingerprint("fp").build()).getId();
        codeAutoValueRepository.save(CodeAutoValue.builder().collectionId(collection).name("north").codeValue("N")
                .build());
        codeAutoValueRepository.save(CodeAutoValue.builder().collectionId(collection).name("south").codeValue("S")
                .build());
        vocWithIssue(doomed);
        anomalyRulesStore.save(doomed, new AnomalyRules());
        driftWatchStore.saveSettings(doomed, DriftWatchSettings.OFF);

        UniverseDeletionSummary summary = deletionService.preview(doomed);

        assertThat(summary.listFolders()).as("읽지 못하는 칸도 하나로 센다").isEqualTo(4);
        assertThat(summary.codeMappingCollectedValues()).isEqualTo(2);
        assertThat(summary.vocReporterRecords()).isEqualTo(1);
        assertThat(summary.anomalyWatches()).isEqualTo(1);
        assertThat(summary.driftWatches()).isEqualTo(1);

        UniverseDeletionSummary untouched = deletionService.preview(survivor);
        assertThat(List.of(untouched.listFolders(), untouched.codeMappingCollectedValues(),
                untouched.vocReporterRecords(), untouched.anomalyWatches(), untouched.driftWatches()))
                .containsOnly(0L);

        deletionService.delete(doomed);

        assertThat(codeAutoValueRepository.countByCollectionId(collection)).isZero();
        assertThat(anomalyRulesStore.stored(doomed)).isFalse();
        assertThat(driftWatchStore.stored(doomed)).isFalse();
    }

    @Test
    void theSummaryCountsTheAuditEvidenceTeardownKeeps() {
        for (Long universeId : List.of(doomed, doomed, survivor)) {
            Long choice = inquiryPurposeChoiceRepository.save(InquiryPurposeChoice.builder().universeId(universeId)
                    .userId("user1").purposeCode("audit").purposeName("감사").chosenAt(LocalDateTime.now()).build())
                    .getId();
            inquiryPurposeInquiryRepository.save(InquiryPurposeInquiry.builder().universeId(universeId)
                    .userId("user1").kind(InquiryPurposeInquiryKind.values()[0]).choiceId(choice)
                    .occurredAt(LocalDateTime.now()).build());
            guardrailEventRepository.save(GuardrailEvent.builder().occurredAt(LocalDateTime.now()).ruleId("r1")
                    .direction("INPUT").detector("REGEX").action("FLAG").surface("mcp").tool("t").actor("user1")
                    .universeId(universeId).build());
        }

        UniverseDeletionSummary summary = deletionService.preview(doomed);

        assertThat(summary.keptInquiryPurposeChoices()).isEqualTo(2);
        assertThat(summary.keptInquiryPurposeInquiries()).isEqualTo(2);
        assertThat(summary.keptGuardrailEvents()).isEqualTo(2);

        deletionService.delete(doomed);

        assertThat(inquiryPurposeChoiceRepository.countByUniverseId(doomed)).isEqualTo(2);
        assertThat(inquiryPurposeInquiryRepository.countByUniverseId(doomed)).isEqualTo(2);
        assertThat(guardrailEventRepository.countByUniverseId(doomed)).isEqualTo(2);
    }

    private List<Op> resourceOps(String key) {
        return versions.list(VersionChain.RESOURCES, null, 0, 500).items().stream()
                .filter(e -> e.entry().key().equals(key)).map(e -> e.entry().op()).toList();
    }

    @Test
    void teardownDeletesLabelCandidatesTogetherWithTheirEvidence() {
        Long doomedCandidate = labelCandidateWithEvidence(doomed);
        Long survivorCandidate = labelCandidateWithEvidence(survivor);

        deletionService.delete(doomed);

        assertThat(columnLabelCandidateRepository.findById(doomedCandidate)).isEmpty();
        assertThat(columnLabelEvidenceRepository.findAll())
                .extracting(ColumnLabelEvidence::getCandidateId)
                .doesNotContain(doomedCandidate)
                .contains(survivorCandidate);
    }

    @Test
    void teardownDeletesAVocsReporterSideTogetherWithItsIssue() {
        ChatVoc doomedVoc = vocWithIssue(doomed);
        ChatVoc survivorVoc = vocWithIssue(survivor);

        deletionService.delete(doomed);

        assertThat(issueRepository.findById(doomedVoc.getIssueId())).isEmpty();
        assertThat(chatVocRepository.findById(doomedVoc.getVocId())).isEmpty();
        assertThat(chatTextStoreService.read(ChatTextStoreEntityType.VOC, String.valueOf(doomedVoc.getVocId()),
                "content")).isNull();
        assertThat(chatVocRepository.findById(survivorVoc.getVocId())).isPresent();
        assertThat(chatTextStoreService.read(ChatTextStoreEntityType.VOC, String.valueOf(survivorVoc.getVocId()),
                "content")).isEqualTo("[오류] 숫자가 틀림");
    }

    @Test
    void teardownDeletesTheDecisionTrainingRowsAndTheirWeights() {
        Long doomedRun = decisionTraining(doomed);
        Long survivorRun = decisionTraining(survivor);

        deletionService.delete(doomed);

        assertThat(decisionExampleRepository.findByUniverseId(doomed)).isEmpty();
        assertThat(decisionRunRepository.findByUniverseId(doomed)).isEmpty();
        assertThat(decisionHeadRepository.findByUniverseId(doomed)).isEmpty();
        assertThat(decisionParamRepository.findByTrainingRunId(doomedRun)).isEmpty();
        assertThat(textStoreService.read(TextStoreEntityType.DECISION_RUN, String.valueOf(doomedRun), "result")).isNull();
        assertThat(decisionParamRepository.findByTrainingRunId(survivorRun)).isNotEmpty();
        assertThat(decisionHeadRepository.findByUniverseId(survivor)).hasSize(1);
    }

    @Test
    void teardownDeletesTheColumnProfilesAndTheirCollectedValues() {
        Long doomedProfile = columnProfileWithValues(doomed, "region", "north", "south");
        Long survivorProfile = columnProfileWithValues(survivor, "region", "east");

        UniverseDeletionSummary summary = deletionService.preview(doomed);

        assertThat(summary.columnProfiles()).isEqualTo(1);
        assertThat(summary.columnProfileValues()).isEqualTo(2);
        assertThat(deletionService.preview(survivor).columnProfileValues()).isEqualTo(1);

        deletionService.delete(doomed);

        assertThat(columnProfileRepository.findByUniverseId(doomed)).isEmpty();
        assertThat(columnProfileValueRepository.countByProfileId(doomedProfile)).isZero();
        assertThat(columnProfileRepository.findById(survivorProfile)).isPresent();
        assertThat(columnProfileValueRepository.countByProfileId(survivorProfile)).isEqualTo(1);
    }

    private Long columnProfileWithValues(Long universeId, String column, String... values) {
        Long profileId = columnProfileRepository.save(ColumnProfile.builder().universeId(universeId)
                .universeSourceId(4242L).tableName("orders").columnName(column).operatorUserId("op")
                .profileKey("k-" + universeId + "-" + column).build()).getId();
        for (String value : values) {
            columnProfileValueRepository.save(ColumnProfileValue.builder().profileId(profileId).itemValue(value)
                    .frequency(1L).build());
        }
        return profileId;
    }

    private Long decisionTraining(Long universeId) {
        decisionExampleRepository.save(DecisionExample.builder().universeId(universeId)
                .nodeType(NodeType.LABEL_REVIEW).itemName("amt").source(DecisionExampleSource.MANUAL)
                .status(TrainingExampleStatus.USED).build());
        Long runId = decisionRunRepository.save(DecisionTrainingRun.builder().universeId(universeId)
                .nodeType(NodeType.LABEL_REVIEW).versionId(1L).status(TrainingRunStatus.DONE).exampleCount(10)
                .heldOutCount(2).heldOutShare(0.2).build()).getId();
        textStoreService.write(TextStoreEntityType.DECISION_RUN, String.valueOf(runId), "result", "{}");
        decisionParamRepository.save(DecisionHeadParam.builder().trainingRunId(runId).part("b").rowNo(0).colNo(0)
                .paramValue(0.5).build());
        decisionHeadRepository.save(DecisionHead.builder().universeId(universeId).nodeType(NodeType.LABEL_REVIEW)
                .trainingRunId(runId).promptHash("p").modelName("m").choiceLabels("A,B,C").build());
        return runId;
    }

    private ChatVoc vocWithIssue(Long universeId) {
        ChatVoc voc = chatVocRepository.save(ChatVoc.builder()
                .userId("reporter").universeId(universeId).workflowId("wf-" + universeId)
                .registeredAt(LocalDateTime.now()).build());
        chatTextStoreService.write(ChatTextStoreEntityType.VOC, String.valueOf(voc.getVocId()), "content",
                "[오류] 숫자가 틀림");
        voc.linkIssue(issueService.openVoc(universeId, "reporter",
                new IssueVoc(voc.getVocId(), "reporter", voc.getWorkflowId(), null, null),
                "오류", "[오류] 숫자가 틀림", voc.getRegisteredAt(), List.of(), null));
        return chatVocRepository.save(voc);
    }

    private Long labelCandidateWithEvidence(Long universeId) {
        Long candidateId = columnLabelCandidateRepository.save(ColumnLabelCandidate.builder()
                .universeId(universeId).columnName("amt").labelHash("h-" + universeId).label("금액")
                .createdAt(LocalDateTime.now()).build()).getId();
        columnLabelEvidenceRepository.save(ColumnLabelEvidence.builder()
                .candidateId(candidateId).signature("sum:amt").build());
        return candidateId;
    }

    /**
     * <b>이 작업의 핵심 안전장치.</b> 배정된 사용자가 있으면 거부하고, 거부 메시지가 <b>누구인지</b>를
     * 싣는다 — 운영자가 다음에 할 일(그 사람들을 다른 범위로 배정)을 메시지만 보고 할 수 있어야 한다.
     * 판정은 {@code quvi_user.universe_id} 하나로만 한다: session·이력처럼 그 범위를 지나간 흔적은
     * 배정이 아니라서 세지 않는다(그렇지 않으면 한 번 질의한 범위는 영영 못 지운다).
     */
    @Test
    void aUniverseWithPeopleStandingInItIsRefused() {
        User stranded = userRepository.save(UserFixtures.createUser("stranded-user"));
        stranded.assignUniverse(doomed);
        userRepository.save(stranded);

        assertThat(deletionService.preview(doomed).blocked())
                .contains("stranded-user");
        assertThatThrownBy(() -> deletionService.delete(doomed))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("stranded-user");

        // 거부는 아무것도 건드리지 않는다 — 특히 배정을 대신 풀지 않는다.
        assertThat(universeRepository.findById(doomed)).isPresent();
        assertThat(universeRepository.findById(doomed).orElseThrow().isDeleting()).isFalse();
        assertThat(userRepository.findLive("stranded-user").orElseThrow().getUniverseId())
                .isEqualTo(doomed);
    }

    /**
     * session 은 배정이 아니다 — 그 범위를 지나간 흔적일 뿐이라 해체를 막지 않는다. 막게 두면 한 번이라도
     * 질의가 오간 범위는 영영 못 지운다(대화 기록은 영구 보존이라 그 흔적이 사라지지 않는다).
     */
    @Test
    void aPastConversationDoesNotBlockTeardown() {
        assertThat(sessionRepository.countByUniverseId(doomed)).isEqualTo(1);

        assertThat(deletionService.preview(doomed).blocked()).isNull();
        assertThatNoException().isThrownBy(() -> deletionService.delete(doomed));
    }

    /**
     * 끊긴 해체는 결국 이어서 지워지므로 남는 Universe 로 세지 않는다 — 세면 그 옆의 마지막 하나까지 해체돼
     * 배포에 Universe 가 하나도 남지 않는다.
     */
    @Test
    void aUniverseBeingDissolvedDoesNotCountAsOneLeft() {
        universeRepository.findAll().stream()
                .filter(universe -> !universe.getUniverseId().equals(doomed))
                .forEach(universe -> {
                    universe.markDeleting();
                    universeRepository.save(universe);
                });

        assertThat(deletionService.preview(doomed).blocked()).contains("마지막");
        assertThatThrownBy(() -> deletionService.delete(doomed))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("마지막");
        assertThat(universeRepository.findById(doomed).orElseThrow().isDeleting()).isFalse();
    }

    /** 표시가 이미 선 해체는 마지막 하나 판정을 지난 것이다 — 이어서 지울 때 다시 물으면 영영 반쯤 지워진 채 남는다. */
    @Test
    void aStoppedTeardownResumesEvenWhenNoOtherUniverseIsLeft() {
        Universe dying = universeRepository.findById(doomed).orElseThrow();
        dying.markDeleting();
        universeRepository.save(dying);
        universeRepository.findAll().stream()
                .filter(universe -> !universe.getUniverseId().equals(doomed))
                .forEach(universeRepository::delete);

        assertThat(deletionService.preview(doomed).blocked()).isNull();
        assertThatNoException().isThrownBy(() -> deletionService.delete(doomed));
        assertThat(universeRepository.findById(doomed)).isEmpty();
    }

    /**
     * Incident(2026-11-07, #2944): anchor 가 먼저 커밋된 뒤 Version 기록이 실패하면 다시 부른 해체가 NOT_FOUND 로 멈춰, 없는 Universe 가
     * Resources Version 에 영영 살아 있는 것으로 섰다. 기록이 실패한 해체는 anchor 를 남겨 다시 부를 수 있어야 한다.
     */
    @Test
    void aTeardownWhoseVersionRecordFailedKeepsTheAnchorAndRecordsOnRetry() {
        CheckpointVersionService failing = spy(AopTestUtils.<CheckpointVersionService>getUltimateTargetObject(versions));
        doThrow(new IllegalStateException("text_store 쓰기 실패")).doCallRealMethod().when(failing)
                .record(argThat(item -> item.kind() == VersionItemKind.UNIVERSE), any(), isNull());
        ReflectionTestUtils.setField(deletionService, "versions", failing);
        try {
            assertThatThrownBy(() -> deletionService.delete(doomed)).isInstanceOf(IllegalStateException.class);
            assertThat(universeRepository.findById(doomed)).isPresent();

            deletionService.delete(doomed);
        } finally {
            ReflectionTestUtils.setField(deletionService, "versions", versions);
        }

        assertThat(universeRepository.findById(doomed)).isEmpty();
        assertThat(resourceOps("universe:" + doomed)).containsExactly(Op.DELETE, Op.BASELINE);
    }

    /**
     * 해체는 단계마다 커밋하므로 중간에 끊길 수 있다. 끊긴 자리에서 다시 부르면 <b>이어서</b> 지운다 —
     * 이미 지나간 단계가 던지면 재실행이 첫 걸음에서 죽어 그 범위를 영영 못 지운다.
     */
    @Test
    void aStoppedTeardownResumesInsteadOfFailing() {
        // 앞 단계가 이미 지나간 상태를 만든다: 표시가 서 있고 binding 은 이미 없다.
        Universe dying = universeRepository.findById(doomed).orElseThrow();
        dying.markDeleting();
        universeRepository.save(dying);
        universeSourceRepository.deleteAll(universeSourceRepository.findByUniverseId(doomed));

        assertThatNoException().isThrownBy(() -> deletionService.delete(doomed));
        assertThat(universeRepository.findById(doomed)).isEmpty();
    }
}
