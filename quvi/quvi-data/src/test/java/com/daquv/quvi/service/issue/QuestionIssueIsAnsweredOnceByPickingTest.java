package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.agent.UserQuestion;
import com.daquv.quvi.dto.issue.IssueAnswerRequest;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueQuestion;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — <b>질문 Issue 는 담당자 없이 열리고, 그 질문의 선택지(하나만 고르는 질문이면 하나까지)나 자유 답으로 한 번만
 * 답할 수 있다. 답하면 질문이 닫히고 답이 타임라인에 남는다.</b> 남의 Universe 사람은 — 모든 Universe 의 Issue 를 다루는
 * System Admin 이라도 — 답하지 못하고, 답에 실은 Branch 는 이
 * Universe 의 열린 Branch 여야 한다(main 은 Branch 가 아니다). 목록은 형태로 질문과 작업을 가른다. 답한 질문은 다시 열지
 * 못한다 — 답 없이 닫힌 질문은 다시 열려 답을 받는다. 몸이 깨진 질문은 질문이 아니라고 거절되지 않고 몸을 읽지 못했다고
 * 거절된다.
 *
 * Rule: ISS-I9 · ISS-I10 · ISS-C7
 */
class QuestionIssueIsAnsweredOnceByPickingTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 930_001L;
    private static final Long ELSEWHERE = 930_002L;

    @Autowired private IssueService issueService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private TextStoreService textStore;

    private final IssueService.Actor bot = new IssueService.Actor("operator", UNIVERSE, true);
    private final IssueService.Actor me = new IssueService.Actor("answerer", UNIVERSE, false);

    @Test
    void 질문은_담당자_없이_열리고_형태로_작업과_갈린다() {
        IssueDto q = open(false);
        Long work = issueService.create(me, new IssueCreateRequest("작업", null, "GOLD_SQL", null, null, null,
                false, "draft-" + UUID.randomUUID())).id();

        assertThat(q.assigneeId()).isNull();
        assertThat(q.question().options()).extracting(UserQuestion.Option::label).containsExactly("STATUS_CD", "CLOSE_YN");
        assertThat(ids("question")).contains(q.id()).doesNotContain(work);
        assertThat(ids("work")).contains(work).doesNotContain(q.id());
        assertThat(issueService.countOpenQuestions(UNIVERSE)).isGreaterThanOrEqualTo(1);
    }

    @Test
    void 선택지가_아닌_답과_빈_답과_하나만_고르는_질문의_둘은_거절된다() {
        Long id = open(false).id();

        assertThatThrownBy(() -> issueService.answer(me, id, new IssueAnswerRequest(List.of("없는 답"), null, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> issueService.answer(me, id, new IssueAnswerRequest(List.of(), "  ", null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> issueService.answer(me, id,
                new IssueAnswerRequest(List.of("STATUS_CD", "CLOSE_YN"), null, null)))
                .isInstanceOf(BusinessException.class);
        assertThat(issueService.get(UNIVERSE, id).state()).isEqualTo("OPEN");
    }

    @Test
    void 답하면_닫히고_답이_남고_두_번은_답하지_못한다() {
        Long id = open(true).id();

        IssueDto answered = issueService.answer(me, id,
                new IssueAnswerRequest(List.of("STATUS_CD", "CLOSE_YN"), "월말 배치라 월중엔 STATUS_CD", null));

        assertThat(answered.state()).isEqualTo("CLOSED");
        assertThat(answered.closeReason()).isEqualTo("COMPLETED");
        IssueQuestion.Answer a = answered.question().answer();
        assertThat(a.labels()).containsExactly("STATUS_CD", "CLOSE_YN");
        assertThat(a.answeredBy()).isEqualTo("answerer");
        assertThat(answered.events()).anySatisfy(e -> {
            assertThat(e.type()).isEqualTo("ANSWERED");
            assertThat(e.body()).isEqualTo("월말 배치라 월중엔 STATUS_CD");
        });
        assertThatThrownBy(() -> issueService.answer(me, id, new IssueAnswerRequest(List.of("STATUS_CD"), null, null)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void 답한_질문은_다시_열지_못하고_답_없이_닫힌_질문은_다시_열려_답을_받는다() {
        Long answered = open(false).id();
        issueService.answer(me, answered, new IssueAnswerRequest(List.of("STATUS_CD"), null, null));
        Long dropped = open(false).id();
        issueService.close(me, dropped, "NOT_PLANNED", null);
        long waiting = issueService.countOpenQuestions(UNIVERSE);

        assertThatThrownBy(() -> issueService.reopen(me, answered)).isInstanceOf(BusinessException.class);
        assertThat(issueService.get(UNIVERSE, answered).state()).isEqualTo("CLOSED");
        assertThat(issueService.countOpenQuestions(UNIVERSE)).isEqualTo(waiting);

        assertThat(issueService.reopen(me, dropped).state()).isEqualTo("OPEN");
        assertThat(issueService.countOpenQuestions(UNIVERSE)).isEqualTo(waiting + 1);
        assertThat(issueService.answer(me, dropped, new IssueAnswerRequest(List.of("CLOSE_YN"), null, null)).state())
                .isEqualTo("CLOSED");
    }

    @Test
    void 자유_답만으로도_답이_된다() {
        Long id = open(false).id();

        IssueDto answered = issueService.answer(me, id, new IssueAnswerRequest(null, "둘 다 아니고 이력 table 의 마지막 상태", null));

        assertThat(answered.question().answer().labels()).isEmpty();
        assertThat(answered.question().answer().text()).isEqualTo("둘 다 아니고 이력 table 의 마지막 상태");
    }

    @Test
    void 남의_Universe_사람은_답하지_못한다() {
        Long id = open(false).id();

        assertThatThrownBy(() -> issueService.answer(new IssueService.Actor("far", ELSEWHERE, false), id,
                new IssueAnswerRequest(List.of("STATUS_CD"), null, null)))
                .isInstanceOf(BusinessException.class);
        assertThat(issueService.get(UNIVERSE, id).state()).isEqualTo("OPEN");
    }

    @Test
    void 모든_Universe_를_보는_사람도_남의_Universe_질문에는_답하지_못한다() {
        Long id = open(false).id();
        IssueService.Actor systemAdmin = new IssueService.Actor("sysadmin", ELSEWHERE, false, true);

        assertThatThrownBy(() -> issueService.answer(systemAdmin, id,
                new IssueAnswerRequest(List.of("STATUS_CD"), null, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("다른 Universe");
        assertThat(issueService.get(UNIVERSE, id).state()).isEqualTo("OPEN");
        assertThat(issueService.get(UNIVERSE, id).question().answer()).isNull();
    }

    @Test
    void 답의_Branch_로_main_은_받지_않고_열린_Branch_는_받는다() {
        Long id = open(false).id();
        Long main = version(1, LayerVersion.MAIN_BRANCH_NAME);
        Long branch = version(2, "answer-branch");

        assertThatThrownBy(() -> issueService.answer(me, id, new IssueAnswerRequest(List.of("STATUS_CD"), null, main)))
                .isInstanceOf(BusinessException.class);
        assertThat(issueService.get(UNIVERSE, id).state()).isEqualTo("OPEN");

        IssueDto answered = issueService.answer(me, id, new IssueAnswerRequest(List.of("STATUS_CD"), null, branch));
        assertThat(answered.question().answer().branchVersionId()).isEqualTo(branch);
    }

    @Test
    void 몸이_깨진_질문은_질문이_아니라고_하지_않고_몸을_읽지_못했다고_거절된다() {
        Long id = open(false).id();
        textStore.write(TextStoreEntityType.ISSUE, String.valueOf(id), "question", "{not json");

        assertThatThrownBy(() -> issueService.answer(me, id, new IssueAnswerRequest(List.of("STATUS_CD"), null, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("몸을 읽지 못해")
                .hasMessageNotContaining("질문 Issue 가 아닙니다");
        assertThat(issueService.get(UNIVERSE, id).state()).isEqualTo("OPEN");
    }

    private Long version(int number, String branchName) {
        return versionRepository.save(LayerVersion.builder().universeId(UNIVERSE).version(number)
                .branchName(branchName).status(LayerVersionStatus.ACTIVE).build()).getVersionId();
    }

    private IssueDto open(boolean multi) {
        return issueService.openQuestion(bot, new IssueQuestion("QUVI_BOT", "wf-1", "ACCOUNT.CLOSE_YN · ACCOUNT.STATUS_CD",
                "의미 상충", "해지 계좌는 어느 column 으로 고르나요?",
                List.of(new UserQuestion.Option("STATUS_CD", "매일 갱신"), new UserQuestion.Option("CLOSE_YN", "월말")),
                multi, new IssueQuestion.Evidence("SELECT 1", List.of("n"), List.of(List.of("1")), null, null), null), null);
    }

    private List<Long> ids(String form) {
        return issueService.search(UNIVERSE, new IssueService.Search("ALL", null, null, null, null, null, null, form),
                0, 200).content().stream().map(IssueDto::id).toList();
    }
}
