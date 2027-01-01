package com.daquv.quvi.service.inquirypurpose;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeChoiceDto;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeInquiryDto;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeOption;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeOption.Reason;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposePolicy;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeTiming;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeUndeclaredDto;
import com.daquv.quvi.entity.InquiryPurposeChoice;
import com.daquv.quvi.entity.InquiryPurposeInquiry;
import com.daquv.quvi.entity.InquiryPurposeInquiryKind;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.InquiryPurposeChoiceRepository;
import com.daquv.quvi.repository.InquiryPurposeInquiryRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowsService;
import com.daquv.quvi.service.nl2sql.Nl2sqlRowsFileService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.workflow.WorkflowService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 조회 목적을 받는 Universe 의 시점이 판정을 가른다. 조회마다 받는 Universe 는 조회마다 자기 줄을 갖고 목적이 없으면
 *          거절하며, 나중에 선언하는 Universe 는 거절하지 않고 목적 없는 조회를 선언 없는 것으로 받는다(질문 turn 은 표시로, ExecuteSql 과
 *          내려받기는 조회 줄로 남는다). 선언 없는 조회는 본인만 선언할 수 있고 한 번만이며, 하나라도 본인 것이 아니면 아무것도 쓰지 않는다.
 *          산출물을 조회로 세는 Universe 에서만 결과 파일이 목적을 요구하고 줄을 남기며, 결과 파일을 내는 두 길이 모두 그 관문을 지난다.
 *          사람의 turn 안에서 맡긴 질문은 판정만 받고 새 줄 없이 맡긴 turn 의 줄 아래에 선다. 선언 전에 사람에게 묻기 위한 판정은 선언이
 *          거절할 것을 같은 거절로 거절하고 아무것도 쓰지 않는다.
 *
 * Rule: IP-I3
 * Rule: IP-I7
 * Rule: IP-I8
 * Rule: IP-I9
 * Rule: MSF-SC11
 */
class InquiryPurposeTimingTest extends BaseIntegrationTest {

    private static final long UNIVERSE = 987_660_301L;
    private static final long OTHER = 987_660_302L;
    private static final String PERSON = "iqt-person";
    private static final String COLLEAGUE = "iqt-colleague";
    private static final String ELSEWHERE = "iqt-elsewhere";
    private static final RequestAttributes ANALYSIS = RequestAttributes.of(Map.of("inquiryPurpose", "ANALYSIS"));
    private static final RequestAttributes NOTHING = RequestAttributes.empty();

    @Autowired private InquiryPurposeService service;
    @Autowired private InquiryPurposeChoiceRepository choiceRepository;
    @Autowired private InquiryPurposeInquiryRepository inquiryRepository;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private WorkflowService workflowService;
    @Autowired private TextStoreService textStoreService;
    @Autowired private UserRepository userRepository;

    @BeforeEach
    void seat() {
        userRepository.save(userIn(PERSON, UNIVERSE));
        userRepository.save(userIn(COLLEAGUE, UNIVERSE));
        userRepository.save(userIn(ELSEWHERE, OTHER));
    }

    @AfterEach
    void signOut() {
        RequestAttributeContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void atEachInquiryEveryInquiryHasItsOwnLineAndTheLineTheScreenJustWroteIsTakenOnce() {
        policy(InquiryPurposeTiming.AT_EACH_INQUIRY, false);
        InquiryPurposeChoiceDto chosen = service.choose(PERSON, "ANALYSIS", null);

        Long first = service.admit(PERSON, ANALYSIS);
        pointAt(first, "iqt-wf-1", PERSON);
        Long second = service.admit(PERSON, ANALYSIS);

        assertThat(first).isEqualTo(chosen.id());
        assertThat(second).isNotNull().isNotEqualTo(first);
    }

    @Test
    void atEachInquiryAnOldUnusedLineIsNotTakenAndNoPurposeIsRefused() {
        policy(InquiryPurposeTiming.AT_EACH_INQUIRY, false);
        InquiryPurposeChoice stale = choiceRepository.save(InquiryPurposeChoice.builder().universeId(UNIVERSE)
                .userId(PERSON).purposeCode("ANALYSIS").purposeName("업무 분석")
                .chosenAt(LocalDateTime.now().minusMinutes(11)).build());

        assertThat(service.admit(PERSON, ANALYSIS)).isNotEqualTo(stale.getId());
        assertRequired(() -> service.admit(PERSON, NOTHING));
        assertRequired(() -> service.admit(PERSON, RequestAttributes.of(Map.of("inquiryPurpose", "HR"))));
    }

    @Test
    void atLoginTheSameDayLineIsStillReused() {
        policy(InquiryPurposeTiming.AT_LOGIN, false);

        Long first = service.admit(PERSON, ANALYSIS);
        pointAt(first, "iqt-wf-2", PERSON);

        assertThat(service.admit(PERSON, ANALYSIS)).isEqualTo(first);
        assertRequired(() -> service.admit(PERSON, NOTHING));
    }

    @Test
    void afterTheFactNothingIsRefusedAndAPurposeThatIsCarriedIsDeclaredRightAway() {
        policy(InquiryPurposeTiming.AFTER_THE_FACT, false);

        assertThat(service.admit(PERSON, NOTHING)).isEqualTo(InquiryPurposeGate.UNDECLARED);
        assertThat(service.admit(PERSON, RequestAttributes.of(Map.of("inquiryPurpose", "HR"))))
                .isEqualTo(InquiryPurposeGate.UNDECLARED);
        assertThat(service.admit(PERSON, RequestAttributes.of(Map.of("inquiryPurpose", "MARKETING"))))
                .as("사유가 필요한 목적에 사유가 없다").isEqualTo(InquiryPurposeGate.UNDECLARED);
        assertThat(service.admit(PERSON, ANALYSIS)).isPositive();
        assertThat(service.admit(ELSEWHERE, NOTHING)).as("받지 않는 Universe").isNull();
    }

    @Test
    void anUndeclaredQuestionIsMarkedAndAPurposeDoesNotUnmarkIt() {
        policy(InquiryPurposeTiming.AFTER_THE_FACT, false);
        question("iqt-wf-3", PERSON, UNIVERSE, null, "어제 매출");
        question("iqt-wf-4", PERSON, UNIVERSE, null, "declared one");

        workflowService.recordInquiryPurpose("iqt-wf-3", InquiryPurposeGate.UNDECLARED);
        workflowService.recordInquiryPurpose("iqt-wf-4", service.admit(PERSON, ANALYSIS));

        assertThat(workflowRepository.findByWorkflowId("iqt-wf-3").orElseThrow().isInquiryPurposeUndeclared()).isTrue();
        Workflow declared = workflowRepository.findByWorkflowId("iqt-wf-4").orElseThrow();
        assertThat(declared.isInquiryPurposeUndeclared()).isFalse();
        assertThat(declared.getInquiryPurposeChoiceId()).isNotNull();
    }

    @Test
    void executeSqlLeavesOneLineEachUnderTheTimingsRules() {
        policy(InquiryPurposeTiming.AT_LOGIN, false);
        Long login = service.admitExecuteSql(PERSON, ANALYSIS, true);
        assertThat(service.admitExecuteSql(PERSON, ANALYSIS, true)).isEqualTo(login);
        assertThat(inquiriesOf(PERSON)).extracting(InquiryPurposeInquiry::getChoiceId).containsExactly(login, login);

        policy(InquiryPurposeTiming.AFTER_THE_FACT, false);
        service.admitExecuteSql(PERSON, NOTHING, true);
        assertThat(inquiriesOf(PERSON)).hasSize(3);
        assertThat(inquiriesOf(PERSON).get(2).getChoiceId()).isNull();
        assertThat(inquiriesOf(PERSON).get(2).getKind()).isEqualTo(InquiryPurposeInquiryKind.EXECUTE_SQL);

        policy(InquiryPurposeTiming.AT_LOGIN, false);
        assertRequired(() -> service.admitExecuteSql(PERSON, NOTHING, true));
        assertThat(service.admitExecuteSql(ELSEWHERE, NOTHING, true)).isNull();
        assertThat(inquiriesOf(PERSON)).as("거절된 호출과 받지 않는 Universe 는 줄이 없다").hasSize(3);
    }

    @Test
    void aCallInsideAPersonsTurnIsCheckedButLeavesNoLineOfItsOwn() {
        policy(InquiryPurposeTiming.AT_EACH_INQUIRY, false);

        long before = choiceRepository.count();

        assertRequired(() -> service.admitExecuteSql(PERSON, NOTHING, false));
        service.admitExecuteSql(PERSON, ANALYSIS, false);

        assertThat(inquiriesOf(PERSON)).isEmpty();
        assertThat(choiceRepository.count()).isEqualTo(before);
    }

    @Test
    void atEachInquiryAQuestionDelegatedInsideAPersonsTurnStandsUnderThatTurnsLineAndWritesNone() {
        policy(InquiryPurposeTiming.AT_EACH_INQUIRY, false);
        InquiryPurposeChoiceDto chosen = service.choose(PERSON, "ANALYSIS", null);
        pointAt(service.admit(PERSON, ANALYSIS), "iqt-wf-delegating", PERSON);
        long before = choiceRepository.count();

        assertThat(service.admitDelegated(PERSON, ANALYSIS, "iqt-wf-delegating")).isEqualTo(chosen.id());
        assertThat(service.admitDelegated(PERSON, ANALYSIS, "iqt-wf-delegating")).isEqualTo(chosen.id());
        assertRequired(() -> service.admitDelegated(PERSON, NOTHING, "iqt-wf-delegating"));
        assertThat(service.admitDelegated(COLLEAGUE, ANALYSIS, "iqt-wf-delegating"))
                .as("다른 사람의 turn 은 가리키지 않는다").isNull();
        assertThat(service.admitDelegated(PERSON, ANALYSIS, null)).isNull();

        assertThat(choiceRepository.count()).isEqualTo(before);
    }

    @Test
    void undeclaredInquiriesAreDeclaredByTheirOwnerOnceAndAsOneLine() {
        policy(InquiryPurposeTiming.AFTER_THE_FACT, false);
        question("iqt-wf-5", PERSON, UNIVERSE, null, "q".repeat(300));
        question("iqt-wf-6", PERSON, UNIVERSE, null, "second");
        question("iqt-wf-sub", PERSON, UNIVERSE, "iqt-wf-5", "sub turn");
        question("iqt-wf-colleague", COLLEAGUE, UNIVERSE, null, "theirs");
        for (String id : List.of("iqt-wf-5", "iqt-wf-6", "iqt-wf-sub", "iqt-wf-colleague")) {
            workflowService.recordInquiryPurpose(id, InquiryPurposeGate.UNDECLARED);
        }
        service.admitExecuteSql(PERSON, NOTHING, true);

        List<InquiryPurposeUndeclaredDto> listed = service.undeclaredOf(PERSON, 0, 50).getContent();

        assertThat(listed).extracting(InquiryPurposeUndeclaredDto::kind).containsExactlyInAnyOrder("QUESTION",
                "QUESTION", "EXECUTE_SQL");
        assertThat(listed).extracting(InquiryPurposeUndeclaredDto::key).doesNotContain("Q:iqt-wf-sub",
                "Q:iqt-wf-colleague");
        assertThat(listed).extracting(InquiryPurposeUndeclaredDto::occurredAt).isSortedAccordingTo(
                Comparator.reverseOrder());
        assertThat(listed.stream().filter(d -> "Q:iqt-wf-5".equals(d.key())).findFirst().orElseThrow().preview())
                .hasSize(200);

        InquiryPurposeChoiceDto declared = service.declare(PERSON, "ANALYSIS", null,
                listed.stream().map(InquiryPurposeUndeclaredDto::key).toList());

        assertThat(declared.declared()).isEqualTo(3);
        assertThat(service.undeclaredOf(PERSON, 0, 50).getContent()).isEmpty();
        assertThat(workflowRepository.findByWorkflowId("iqt-wf-5").orElseThrow().getInquiryPurposeChoiceId())
                .isEqualTo(declared.id());
        assertThat(inquiriesOf(PERSON)).extracting(InquiryPurposeInquiry::getChoiceId).containsExactly(declared.id());
        assertThat(service.undeclaredOf(COLLEAGUE, 0, 50).getContent()).extracting(InquiryPurposeUndeclaredDto::key)
                .containsExactly("Q:iqt-wf-colleague");
        assertThatThrownBy(() -> service.declare(PERSON, "ANALYSIS", null, List.of("Q:iqt-wf-5")))
                .as("두 번째 선언").isInstanceOf(BusinessException.class);
        assertThat(service.inquiries(UNIVERSE, List.of(declared.id()))).extracting(InquiryPurposeInquiryDto::kind)
                .containsExactly("EXECUTE_SQL");
        assertThat(service.inquiries(OTHER, List.of(declared.id()))).isEmpty();
    }

    @Test
    void aDeclarationWithAnyoneElsesInquiryOrAMissingReasonWritesNothing() {
        policy(InquiryPurposeTiming.AFTER_THE_FACT, false);
        question("iqt-wf-7", PERSON, UNIVERSE, null, "mine");
        question("iqt-wf-8", COLLEAGUE, UNIVERSE, null, "theirs");
        workflowService.recordInquiryPurpose("iqt-wf-7", InquiryPurposeGate.UNDECLARED);
        workflowService.recordInquiryPurpose("iqt-wf-8", InquiryPurposeGate.UNDECLARED);
        long before = choiceRepository.count();

        assertThatThrownBy(() -> service.declare(PERSON, "ANALYSIS", null, List.of("Q:iqt-wf-7", "Q:iqt-wf-8")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT));
        assertThatThrownBy(() -> service.declare(PERSON, "ANALYSIS", null, List.of("Q:iqt-wf-7", "I:999999999")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.declare(PERSON, "ANALYSIS", null, List.of("Q:no-such-turn")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.declare(PERSON, "ANALYSIS", null, List.of("garbage")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.declare(PERSON, "ANALYSIS", null, List.of()))
                .isInstanceOf(BusinessException.class);
        assertRequired(() -> service.declare(PERSON, "MARKETING", " ", List.of("Q:iqt-wf-7")));
        assertThatThrownBy(() -> service.declare(PERSON, "HR", null, List.of("Q:iqt-wf-7")))
                .isInstanceOf(BusinessException.class);

        assertThat(choiceRepository.count()).isEqualTo(before);
        assertThat(service.undeclaredOf(PERSON, 0, 50).getContent()).extracting(InquiryPurposeUndeclaredDto::key)
                .containsExactly("Q:iqt-wf-7");
    }

    // 사람에게 묻기 전에 재는 판정은 선언이 거절할 것을 같은 거절로 거절하고, 받아들일 선언에도 아무것도 쓰지 않는다 — 답해도 쓰이지 않을
    // 물음이 서지 않고, 물음만으로 기록에 줄이 생기지 않는다.
    @Test
    void theCheckBeforeAskingRefusesWhatTheDeclarationWouldAndWritesNothing() {
        policy(InquiryPurposeTiming.AFTER_THE_FACT, false);
        question("iqt-wf-9", PERSON, UNIVERSE, null, "mine");
        question("iqt-wf-10", COLLEAGUE, UNIVERSE, null, "theirs");
        workflowService.recordInquiryPurpose("iqt-wf-9", InquiryPurposeGate.UNDECLARED);
        workflowService.recordInquiryPurpose("iqt-wf-10", InquiryPurposeGate.UNDECLARED);
        long before = choiceRepository.count();

        assertThatThrownBy(() -> service.checkDeclaration(PERSON, "ANALYSIS", null, List.of("Q:iqt-wf-9", "Q:iqt-wf-10")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.checkDeclaration(PERSON, "ANALYSIS", null, List.of()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.checkDeclaration(PERSON, "HR", null, List.of("Q:iqt-wf-9")))
                .isInstanceOf(BusinessException.class);
        assertRequired(() -> service.checkDeclaration(PERSON, "MARKETING", " ", List.of("Q:iqt-wf-9")));
        assertThat(service.checkDeclaration(PERSON, "ANALYSIS", null, List.of("Q:iqt-wf-9")).code())
                .isEqualTo("ANALYSIS");

        assertThat(choiceRepository.count()).isEqualTo(before);
        assertThat(service.undeclaredOf(PERSON, 0, 50).getContent()).extracting(InquiryPurposeUndeclaredDto::key)
                .containsExactly("Q:iqt-wf-9");
    }

    @Test
    void theRecordReadShowsEveryonesUndeclaredInquiriesOfTheUniverseOnly() {
        policy(InquiryPurposeTiming.AFTER_THE_FACT, false);
        question("iqt-wf-9", PERSON, UNIVERSE, null, "a");
        question("iqt-wf-10", COLLEAGUE, UNIVERSE, null, "b");
        workflowService.recordInquiryPurpose("iqt-wf-9", InquiryPurposeGate.UNDECLARED);
        workflowService.recordInquiryPurpose("iqt-wf-10", InquiryPurposeGate.UNDECLARED);
        service.admitExecuteSql(COLLEAGUE, NOTHING, true);

        List<InquiryPurposeUndeclaredDto> all = service.undeclaredRecord(UNIVERSE, null, null, null, 0, 50).getContent();

        assertThat(all).extracting(InquiryPurposeUndeclaredDto::userId).containsOnly(PERSON, COLLEAGUE);
        assertThat(all).hasSize(3);
        assertThat(service.undeclaredRecord(UNIVERSE, null, null, PERSON, 0, 50).getContent()).hasSize(1);
        assertThat(service.undeclaredRecord(OTHER, null, null, null, 0, 50).getContent()).isEmpty();
    }

    @Test
    void anOutputIsAnInquiryOnlyWhereTheUniverseCountsIt() {
        policy(InquiryPurposeTiming.AT_LOGIN, false);
        service.admitOutput(PERSON, NOTHING, "iqt-wf-11", 0, "csv");
        assertThat(inquiriesOf(PERSON)).as("산출물을 세지 않는 Universe").isEmpty();

        policy(InquiryPurposeTiming.AT_LOGIN, true);
        assertRequired(() -> service.admitOutput(PERSON, NOTHING, "iqt-wf-11", 0, "csv"));
        assertThat(inquiriesOf(PERSON)).isEmpty();
        service.admitOutput(PERSON, ANALYSIS, "iqt-wf-11", 2, "xlsx");
        InquiryPurposeInquiry row = inquiriesOf(PERSON).get(0);
        assertThat(row.getKind()).isEqualTo(InquiryPurposeInquiryKind.DOWNLOAD);
        assertThat(row.getChoiceId()).isNotNull();
        assertThat(row.getWorkflowId()).isEqualTo("iqt-wf-11");
        assertThat(row.getResultIndex()).isEqualTo(2);
        assertThat(row.getFileFormat()).isEqualTo("xlsx");

        policy(InquiryPurposeTiming.AFTER_THE_FACT, true);
        service.admitOutput(PERSON, NOTHING, "iqt-wf-11", 0, "csv");
        assertThat(inquiriesOf(PERSON)).hasSize(2);
        assertThat(inquiriesOf(PERSON).get(1).getChoiceId()).isNull();

        service.admitOutput(null, NOTHING, "iqt-wf-11", 0, "csv");
        assertThat(inquiriesOf(PERSON)).as("사람 없는 호출은 보지 않는다").hasSize(2);
    }

    @Test
    void bothWaysOutOfAResultFileGoThroughTheOutputGate() {
        policy(InquiryPurposeTiming.AT_EACH_INQUIRY, true);
        UserFixtures.setAuthentication(UserFixtures.createUser(PERSON));
        Nl2sqlResultRowsService rows = mock(Nl2sqlResultRowsService.class);
        // 관문은 행 쪽이 권한 검사 뒤에 부른다 — 여기서는 검사 없이 바로 부른다.
        Answer<Nl2sqlResultRowsService.RowStream> admitted = call -> {
            call.<Runnable>getArgument(2).run();
            return null;
        };
        when(rows.allRows(any(), anyInt(), any(Runnable.class))).thenAnswer(admitted);
        when(rows.allRowsForAsker(any(), anyInt(), any())).thenAnswer(admitted);
        when(rows.allRowsAsViewer(any(), anyInt(), any())).thenAnswer(admitted);
        when(rows.allRowsForAskerAsViewer(any(), anyInt(), any())).thenAnswer(admitted);
        Nl2sqlRowsFileService files = new Nl2sqlRowsFileService(rows, service);

        assertRequired(() -> files.file("iqt-wf-12", 0, Nl2sqlRowsFileService.CSV));
        assertRequired(() -> files.fileForAsker("iqt-wf-12", 0, Nl2sqlRowsFileService.CSV));
        assertRequired(() -> files.fileAsViewer("iqt-wf-12", 0, Nl2sqlRowsFileService.XLSX));
        assertRequired(() -> files.fileForAskerAsViewer("iqt-wf-12", 0, Nl2sqlRowsFileService.XLSX));
        RequestAttributeContext.set(ANALYSIS);
        files.file("iqt-wf-12", 0, Nl2sqlRowsFileService.CSV);
        RequestAttributeContext.set(ANALYSIS);
        files.fileAsViewer("iqt-wf-12", 1, Nl2sqlRowsFileService.XLSX);

        assertThat(inquiriesOf(PERSON)).extracting(InquiryPurposeInquiry::getFileFormat).containsExactly("csv", "xlsx");
        assertThat(inquiriesOf(PERSON)).extracting(InquiryPurposeInquiry::getChoiceId).doesNotContainNull()
                .doesNotHaveDuplicates();
    }

    private void policy(InquiryPurposeTiming timing, boolean countOutputs) {
        service.writePolicy(UNIVERSE, new InquiryPurposePolicy(true, true, null, List.of(
                new InquiryPurposeOption("ANALYSIS", "업무 분석", Reason.OPTIONAL),
                new InquiryPurposeOption("MARKETING", "마케팅", Reason.REQUIRED)), timing, countOutputs));
    }

    private void pointAt(Long choiceId, String workflowId, String userId) {
        question(workflowId, userId, UNIVERSE, null, "q");
        workflowService.recordInquiryPurpose(workflowId, choiceId);
    }

    private void question(String workflowId, String userId, long universeId, String parent, String text) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId).userId(userId).universeId(universeId)
                .parentWorkflowId(parent).workflowStatus(WorkflowStatus.completed)
                .workflowStart(LocalDateTime.now().minusSeconds(parent == null ? 5 : 1)).build());
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId, WorkflowService.INPUT_QUESTION_FIELD, text);
    }

    private List<InquiryPurposeInquiry> inquiriesOf(String userId) {
        return inquiryRepository.findAll().stream().filter(i -> userId.equals(i.getUserId()))
                .sorted(Comparator.comparing(InquiryPurposeInquiry::getId)).toList();
    }

    private static void assertRequired(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INQUIRY_PURPOSE_REQUIRED));
    }

    private static User userIn(String userId, Long universeId) {
        User user = User.builder().userId(userId).userPwd("").userNm(userId).build();
        user.assignUniverse(universeId);
        return user;
    }
}
