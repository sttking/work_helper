package com.daquv.quvi.chat.service;

import com.daquv.quvi.config.security.QuviRole;
import java.util.Set;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.dto.ChatVocCreateRequest;
import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.chat.dto.ChatVocThreadEntry;
import com.daquv.quvi.chat.entity.ChatVoc;
import com.daquv.quvi.chat.entity.ChatVocStatus;
import com.daquv.quvi.chat.repository.ChatVocRepository;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueUpdateRequest;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.issue.IssueService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — 운영자는 신고를 kind VOC 인 Issue 로 다룬다. 등록이 신고자가 연 열린 Issue 를 만든다. 답은 Issue 를 닫지
 *          않고 차례만 신고자에게 넘기며, 신고자가 이어 말하면 운영자 차례로 돌아오고 닫힌 신고는 다시 열린다. 닫기는 운영자가
 *          하고, 여느 Issue 처럼 차례와 상관없이 답 없이도 된다 — 답 없이 닫힌 신고는 신고자의 마지막 말이 답을 받지 못한
 *          채로 남아 신고자 화면이 완료와 가른다. 닫는 사유는 없을 때만 완료가 되고, 알아볼 수 없는 사유로는 닫히지 않으며 그
 *          사유로 답하면서 닫으려던 답도 신고자에게 가지 않는다. 메뉴의 점과 "나에게 맡겨진 것"에는 운영자 차례인 신고만
 *          선다. 신고자에게 닿는 것은 답뿐이고 운영자끼리의 댓글은 닿지 않으며, 답한 사람은 "운영자"로만 보인다. 철회하면 그
 *          Issue 도 사라지고, 한 번이라도 답한 신고는 신고자 쪽 표시가 없어도 철회되지 않는다. 신고자 쪽 표시 없이 한 답도
 *          신고자에게는 답변된(닫혔으면 완료된) 신고이고 새 답변으로 세어지며, 열어 보면 새 답변에서 내려간다. 신고자가 앞
 *          답을 본 뒤에 표시 없이 온 답도 마찬가지이고, 신고자에게 보이는 답변 시각은 그 뒤의 답의 시각이다.
 *
 * Rule: ISS-C7, ISS-C8, ISS-I12, VOC-A4, VOC-C1, VOC-C2, VOC-C3, VOC-C6, VOC-C8, VOC-C9, VOC-C10, VOC-C11, VOC-I11, VOC-I12, VOC-I15, VOC-I16, VOC-I17
 */
class VocIsAnIssueTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 930_001L;
    private static final String REPORTER = "voc-issue-reporter";

    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private ChatVocService chatVocService;
    @Autowired private ChatVocRepository chatVocRepository;
    @Autowired private IssueService issueService;
    @Autowired private UserRepository userRepository;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private EntityManager entityManager;

    private final IssueService.Actor operator = new IssueService.Actor("voc-issue-operator", UNIVERSE, false);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 신고를_등록하면_신고자가_연_열린_VOC_Issue_가_운영자_차례로_생긴다() {
        ChatVocDto voc = register("[틀린 숫자] 매출 합계가 다릅니다");

        IssueDto issue = issueService.get(UNIVERSE, voc.issueId());

        assertThat(issue.kind()).isEqualTo("VOC");
        assertThat(issue.state()).isEqualTo("OPEN");
        assertThat(issue.createdBy()).isEqualTo(REPORTER);
        assertThat(issue.assigneeId()).isNull();
        assertThat(issue.body()).isEqualTo("[틀린 숫자] 매출 합계가 다릅니다");
        assertThat(issue.voc().workflowId()).isEqualTo("wf-voc-issue");
        assertThat(issue.voc().utterance()).isEqualTo("Q: 매출\nA: 100");
        assertThat(issue.links()).anyMatch(l -> "TRACE".equals(l.type()) && "wf-voc-issue".equals(l.refId()));
        assertThat(issue.vocTurn()).isEqualTo(IssueService.VOC_TURN_OPERATOR);
    }

    @Test
    void 신고자에게_답해도_열린_채_신고자_차례가_되고_신고자는_답한_사람을_운영자로만_본다() {
        ChatVocDto voc = register("[틀린 숫자] 합계");

        issueService.answerVoc(operator, voc.issueId(), "필터가 빠져 있었습니다", null);

        IssueDto issue = issueService.get(UNIVERSE, voc.issueId());
        assertThat(issue.state()).isEqualTo("OPEN");
        assertThat(issue.vocTurn()).isEqualTo(IssueService.VOC_TURN_REPORTER);
        ChatVocDto mine = asReporter(() -> chatVocService.myVoc(voc.id()));
        assertThat(mine.status()).isEqualTo(ChatVocStatus.ANSWERED);
        assertThat(mine.closed()).isFalse();
        assertThat(mine.answerUnread()).isTrue();
        assertThat(mine.answer()).isEqualTo("필터가 빠져 있었습니다");
        assertThat(mine.thread()).singleElement().satisfies(e -> {
            assertThat(e.role()).isEqualTo(ChatVocThreadEntry.OPERATOR);
            assertThat(e.userId()).isNull();
        });
    }

    @Test
    void 답하면서_닫으면_고른_사유로_닫히고_신고자에게는_완료로_보인다() {
        ChatVocDto voc = register("[틀린 숫자] 합계");

        issueService.answerVoc(operator, voc.issueId(), "의도된 값입니다", "NOT_PLANNED");

        IssueDto issue = issueService.get(UNIVERSE, voc.issueId());
        assertThat(issue.state()).isEqualTo("CLOSED");
        assertThat(issue.closeReason()).isEqualTo("NOT_PLANNED");
        assertThat(issue.vocTurn()).isNull();
        assertThat(asReporter(() -> chatVocService.myVoc(voc.id())).closed()).isTrue();
        assertThat(asReporter(() -> chatVocService.myVocs(0, 20)).content())
                .filteredOn(v -> v.id().equals(voc.id())).singleElement()
                .satisfies(v -> assertThat(v.closed()).isTrue());
    }

    @Test
    void 신고자가_이어_말하면_운영자_차례로_돌아오고_닫힌_신고는_다시_열린다() {
        ChatVocDto waiting = register("[틀린 숫자] 합계");
        ChatVocDto closed = register("[틀린 숫자] 매출");
        issueService.answerVoc(operator, waiting.issueId(), "어느 기간을 보셨나요?", null);
        issueService.answerVoc(operator, closed.issueId(), "필터가 빠져 있었습니다", "COMPLETED");

        asReporter(() -> {
            chatVocService.reply(waiting.id(), "지난달입니다");
            chatVocService.reply(closed.id(), "여전히 다릅니다");
            return null;
        });

        for (ChatVocDto voc : new ChatVocDto[]{waiting, closed}) {
            IssueDto issue = issueService.get(UNIVERSE, voc.issueId());
            assertThat(issue.state()).isEqualTo("OPEN");
            assertThat(issue.vocTurn()).isEqualTo(IssueService.VOC_TURN_OPERATOR);
            ChatVocDto mine = asReporter(() -> chatVocService.myVoc(voc.id()));
            assertThat(mine.status()).isEqualTo(ChatVocStatus.WAITING_OPERATOR);
            assertThat(mine.closed()).isFalse();
            assertThat(mine.thread()).extracting(ChatVocThreadEntry::role)
                    .containsExactly(ChatVocThreadEntry.OPERATOR, ChatVocThreadEntry.REPORTER);
        }
    }

    @Test
    void 운영자_차례에도_답_없이_닫히고_신고자에게는_답_없이_닫힌_채로_보이며_답글이_다시_연다() {
        ChatVocDto voc = register("[틀린 숫자] 합계");

        IssueDto closed = issueService.close(operator, voc.issueId(), "NOT_PLANNED", "같은 신고가 이미 있습니다");
        assertThat(closed.state()).isEqualTo("CLOSED");
        assertThat(closed.closeReason()).isEqualTo("NOT_PLANNED");
        ChatVocDto mine = asReporter(() -> chatVocService.myVoc(voc.id()));
        assertThat(mine.closed()).isTrue();
        assertThat(mine.status()).isEqualTo(ChatVocStatus.WAITING_OPERATOR);
        assertThat(mine.thread()).isEmpty();

        asReporter(() -> {
            chatVocService.reply(voc.id(), "중복이 아닙니다");
            return null;
        });
        assertThat(issueService.get(UNIVERSE, voc.issueId()).vocTurn()).isEqualTo(IssueService.VOC_TURN_OPERATOR);

        issueService.answerVoc(operator, voc.issueId(), "어느 기간을 보셨나요?", null);
        asReporter(() -> {
            chatVocService.reply(voc.id(), "지난달입니다");
            return null;
        });
        issueService.close(operator, voc.issueId(), "COMPLETED", null);
        mine = asReporter(() -> chatVocService.myVoc(voc.id()));
        assertThat(mine.closed()).isTrue();
        assertThat(mine.status()).isEqualTo(ChatVocStatus.WAITING_OPERATOR);

        assertThatThrownBy(() -> issueService.answerVoc(operator, voc.issueId(), "  ", null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void 닫는_사유를_알아볼_수_없으면_닫지_않고_사유가_없을_때만_완료로_닫는다() {
        ChatVocDto voc = register("[틀린 숫자] 합계");
        issueService.answerVoc(operator, voc.issueId(), "의도된 값입니다", null);

        assertThatThrownBy(() -> issueService.close(operator, voc.issueId(), "NOT_PLANED", null))
                .isInstanceOf(BusinessException.class);
        assertThat(issueService.get(UNIVERSE, voc.issueId()).state()).isEqualTo("OPEN");

        IssueDto closed = issueService.close(operator, voc.issueId(), "  ", null);
        assertThat(closed.state()).isEqualTo("CLOSED");
        assertThat(closed.closeReason()).isEqualTo("COMPLETED");
    }

    @Test
    void 답하면서_닫는_사유를_알아볼_수_없으면_답도_신고자에게_가지_않고_열린_채다() {
        ChatVocDto voc = register("[틀린 숫자] 합계");

        assertThatThrownBy(() -> issueService.answerVoc(operator, voc.issueId(), "의도된 값입니다", "NOT_PLANED"))
                .isInstanceOf(BusinessException.class);
        assertThat(issueService.get(UNIVERSE, voc.issueId()).state()).isEqualTo("OPEN");
        assertThat(asReporter(() -> chatVocService.myVoc(voc.id())).thread()).isEmpty();
    }

    @Test
    void 운영자끼리의_댓글은_신고자에게_닿지_않는다() {
        ChatVocDto voc = register("[틀린 숫자] 합계");

        issueService.comment(operator, voc.issueId(), "Gold SQL 쪽 문제 같습니다");

        assertThat(asReporter(() -> chatVocService.myVoc(voc.id())).thread()).isEmpty();
    }

    @Test
    void 철회하면_신고_Issue_도_사라지고_답한_신고는_철회되지_않는다() {
        ChatVocDto open = register("[틀린 숫자] 실수로 눌렀습니다");
        ChatVocDto answered = register("[틀린 숫자] 합계");
        issueService.answerVoc(operator, answered.issueId(), "확인했습니다", null);

        asReporter(() -> {
            chatVocService.withdraw(open.id());
            return null;
        });

        assertThat(chatVocRepository.findById(open.id())).isEmpty();
        assertThatThrownBy(() -> issueService.get(UNIVERSE, open.issueId())).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> asReporter(() -> {
            chatVocService.withdraw(answered.id());
            return null;
        })).isInstanceOf(BusinessException.class);
        assertThat(issueService.get(UNIVERSE, answered.issueId()).kind()).isEqualTo("VOC");
    }

    @Test
    void 신고자_쪽_표시_없이_답한_신고도_철회되지_않는다() {
        ChatVocDto voc = register("[틀린 숫자] 합계");
        issueService.answerVoc(operator, voc.issueId(), "확인했습니다", null);
        forgetAnswerOnReporterSide(voc.id());

        assertThatThrownBy(() -> asReporter(() -> {
            chatVocService.withdraw(voc.id());
            return null;
        })).isInstanceOf(BusinessException.class);
        assertThat(chatVocRepository.findById(voc.id())).isPresent();
        assertThat(issueService.get(UNIVERSE, voc.issueId()).kind()).isEqualTo("VOC");
    }

    @Test
    void 신고자_쪽_표시_없이_답한_신고도_신고자에게는_답변_완료와_새_답변으로_읽히고_열면_새_답변에서_내려간다() {
        ChatVocDto open = register("[틀린 숫자] 합계");
        ChatVocDto closed = register("[틀린 숫자] 매출");
        issueService.answerVoc(operator, open.issueId(), "어느 기간을 보셨나요?", null);
        issueService.answerVoc(operator, closed.issueId(), "필터가 빠져 있었습니다", "COMPLETED");
        forgetAnswerOnReporterSide(open.id());
        forgetAnswerOnReporterSide(closed.id());

        assertThat(asReporter(() -> chatVocService.myVocs(0, 20)).content())
                .extracting(ChatVocDto::id, ChatVocDto::status, ChatVocDto::closed, ChatVocDto::answerUnread)
                .containsExactlyInAnyOrder(
                        tuple(open.id(), ChatVocStatus.ANSWERED, false, true),
                        tuple(closed.id(), ChatVocStatus.ANSWERED, true, true));
        assertThat(asReporter(chatVocService::countMyAwaiting)).isEqualTo(2L);

        ChatVocDto shown = asReporter(() -> chatVocService.myVoc(closed.id()));
        assertThat(shown.status()).isEqualTo(ChatVocStatus.ANSWERED);
        assertThat(shown.closed()).isTrue();
        assertThat(shown.answerUnread()).isTrue();
        assertThat(shown.answeredAt()).isNotNull();
        asReporter(() -> {
            chatVocService.markSeen(closed.id(), shown.answeredAt());
            return null;
        });
        entityManager.flush();
        entityManager.clear();

        ChatVocDto seen = asReporter(() -> chatVocService.myVoc(closed.id()));
        assertThat(seen.status()).isEqualTo(ChatVocStatus.ANSWERED);
        assertThat(seen.closed()).isTrue();
        assertThat(seen.answerUnread()).isFalse();
        assertThat(seen.answeredAt()).isEqualTo(shown.answeredAt());
        assertThat(asReporter(chatVocService::countMyAwaiting)).isEqualTo(1L);
    }

    @Test
    void 앞_답을_본_뒤_신고자_쪽_표시_없이_온_답도_새_답변으로_읽히고_세어지며_열면_새_답변에서_내려간다() {
        ChatVocDto voc = register("[틀린 숫자] 합계");
        issueService.answerVoc(operator, voc.issueId(), "어느 기간을 보셨나요?", null);
        ChatVocDto first = asReporter(() -> chatVocService.myVoc(voc.id()));
        asReporter(() -> {
            chatVocService.markSeen(voc.id(), first.answeredAt());
            return null;
        });
        entityManager.flush();
        entityManager.clear();
        LocalDateTime known = chatVocRepository.findById(voc.id()).orElseThrow().getAnsweredAt();
        entityManager.clear();

        issueService.answerVoc(operator, voc.issueId(), "지난달 기준으로 다시 맞췄습니다", null);
        forgetAnswerOnReporterSide(voc.id(), known);

        assertThat(asReporter(() -> chatVocService.myVocs(0, 20)).content()).singleElement().satisfies(row -> {
            assertThat(row.status()).isEqualTo(ChatVocStatus.ANSWERED);
            assertThat(row.answerUnread()).isTrue();
            assertThat(row.answer()).isEqualTo("지난달 기준으로 다시 맞췄습니다");
            assertThat(row.answeredAt()).isAfter(known);
        });
        assertThat(asReporter(chatVocService::countMyAwaiting)).isEqualTo(1L);

        ChatVocDto shown = asReporter(() -> chatVocService.myVoc(voc.id()));
        assertThat(shown.answerUnread()).isTrue();
        assertThat(shown.answeredAt()).isAfter(known);
        asReporter(() -> {
            chatVocService.markSeen(voc.id(), shown.answeredAt());
            return null;
        });
        entityManager.flush();
        entityManager.clear();

        ChatVocDto seen = asReporter(() -> chatVocService.myVoc(voc.id()));
        assertThat(seen.answerUnread()).isFalse();
        assertThat(seen.answeredAt()).isEqualTo(shown.answeredAt());
        assertThat(asReporter(chatVocService::countMyAwaiting)).isZero();
    }

    private void forgetAnswerOnReporterSide(Long vocId) {
        forgetAnswerOnReporterSide(vocId, null);
    }

    // quvi.chat.enabled 를 끈 사이의 답 — 답 줄은 Issue 에 남지만 신고자 쪽 표시를 세우는 듣는 쪽이 없었다. 표시는 그 전에
    // 알던 답의 시각(knownAnsweredAt, 없었으면 null)에 머문다.
    private void forgetAnswerOnReporterSide(Long vocId, LocalDateTime knownAnsweredAt) {
        entityManager.flush();
        entityManager.createQuery("UPDATE QuviChatVoc v SET v.answeredAt = :answeredAt, v.answerUnread = :unread "
                        + "WHERE v.vocId = :vocId")
                .setParameter("answeredAt", knownAnsweredAt)
                .setParameter("unread", Boolean.FALSE)
                .setParameter("vocId", vocId)
                .executeUpdate();
        entityManager.clear();
    }

    @Test
    void 나에게_맡겨진_목록과_메뉴의_점에는_운영자_차례인_열린_신고만_선다() {
        ChatVocDto open = register("[틀린 숫자] 합계");
        ChatVocDto waiting = register("[틀린 숫자] 매출");
        ChatVocDto replied = register("[틀린 숫자] 비용");
        long before = issueService.countOpenVoc(operator);
        issueService.answerVoc(operator, waiting.issueId(), "어느 기간을 보셨나요?", null);
        issueService.answerVoc(operator, replied.issueId(), "어느 기간을 보셨나요?", null);
        asReporter(() -> {
            chatVocService.reply(replied.id(), "지난달입니다");
            return null;
        });

        IssueService.Search assignedToMe = new IssueService.Search("OPEN", null, operator.userId(), null, null, null,
                null, null, true);
        IssueService.Search assignedToMeOnly = new IssueService.Search("OPEN", null, operator.userId(), null, null,
                null, null, null, false);

        assertThat(issueService.search(operator, assignedToMe, 0, 20).content())
                .extracting(IssueDto::id).contains(open.issueId(), replied.issueId()).doesNotContain(waiting.issueId());
        assertThat(issueService.search(operator, assignedToMeOnly, 0, 20).content())
                .extracting(IssueDto::id).doesNotContain(open.issueId());
        assertThat(issueService.countOpenVoc(operator)).isEqualTo(before - 1);
    }

    @Test
    void 맡겨진_신고는_신고자_차례여도_나에게_맡겨진_목록에_남고_메뉴의_점에서만_빠진다() {
        operatorIsAssignable();
        ChatVocDto waiting = register("[틀린 숫자] 매출");
        ChatVocDto open = register("[틀린 숫자] 비용");
        assignToOperator(waiting.issueId());
        assignToOperator(open.issueId());
        long before = issueService.countOpenAssigned(operator);
        issueService.answerVoc(operator, waiting.issueId(), "어느 기간을 보셨나요?", null);

        IssueService.Search assignedToMe = new IssueService.Search("OPEN", null, operator.userId(), null, null, null,
                null, null, true);

        assertThat(issueService.countOpenAssigned(operator)).isEqualTo(before - 1);
        assertThat(issueService.search(operator, assignedToMe, 0, 20).content())
                .extracting(IssueDto::id).contains(open.issueId(), waiting.issueId());
    }

    @Test
    void 운영자가_수동으로_다시_연_신고는_신고자_답글이_없어도_운영자_차례라_나에게_맡겨진_목록과_메뉴의_점에_선다() {
        operatorIsAssignable();
        ChatVocDto reopened = register("[틀린 숫자] 매출");
        issueService.answerVoc(operator, reopened.issueId(), "어느 기간을 보셨나요?", "COMPLETED");
        issueService.reopen(operator, reopened.issueId());
        assignToOperator(reopened.issueId());

        IssueService.Search assignedToMe = new IssueService.Search("OPEN", null, operator.userId(), null, null, null,
                null, null, true);

        assertThat(issueService.get(UNIVERSE, reopened.issueId()).vocTurn()).isEqualTo(IssueService.VOC_TURN_OPERATOR);
        assertThat(issueService.countOpenAssigned(operator)).isEqualTo(1);
        assertThat(issueService.search(operator, assignedToMe, 0, 20).content())
                .extracting(IssueDto::id).contains(reopened.issueId());
        assertThat(issueService.search(operator, turn("operator"), 0, 20).content())
                .extracting(IssueDto::id).contains(reopened.issueId());
    }

    @Test
    void 운영자가_수동으로_다시_연_신고는_답_없이_다시_닫혀도_신고자에게는_답변된_채로_남는다() {
        ChatVocDto reopened = register("[틀린 숫자] 매출");
        issueService.answerVoc(operator, reopened.issueId(), "필터가 빠져 있었습니다", "COMPLETED");
        issueService.reopen(operator, reopened.issueId());

        ChatVocDto mine = asReporter(() -> chatVocService.myVoc(reopened.id()));
        assertThat(mine.status()).isEqualTo(ChatVocStatus.ANSWERED);
        assertThat(mine.closed()).isFalse();

        issueService.close(operator, reopened.issueId(), "COMPLETED", null);
        assertThat(issueService.get(UNIVERSE, reopened.issueId()).state()).isEqualTo("CLOSED");
        mine = asReporter(() -> chatVocService.myVoc(reopened.id()));
        assertThat(mine.status()).isEqualTo(ChatVocStatus.ANSWERED);
        assertThat(mine.closed()).isTrue();
    }

    @Test
    void 다른_사람에게_맡겨진_열린_신고는_나에게_맡겨진_목록과_메뉴의_점에_없고_맡은_사람에게만_선다() {
        operatorIsAssignable();
        ChatVocDto unassigned = register("[틀린 숫자] 합계");
        ChatVocDto assigned = register("[틀린 숫자] 매출");
        assignToOperator(assigned.issueId());
        IssueService.Actor other = new IssueService.Actor("voc-issue-other-operator", UNIVERSE, false);
        long otherBefore = issueService.countOpenVoc(other);

        IssueService.Search assignedToMe = new IssueService.Search("OPEN", null, other.userId(), null, null, null,
                null, null, true);

        assertThat(issueService.search(other, assignedToMe, 0, 50).content())
                .extracting(IssueDto::id).contains(unassigned.issueId()).doesNotContain(assigned.issueId());
        assertThat(issueService.countOpenVoc(other)).isEqualTo(otherBefore);
        assertThat(issueService.search(operator, new IssueService.Search("OPEN", null, operator.userId(), null, null,
                null, null, null, true), 0, 50).content())
                .extracting(IssueDto::id).contains(assigned.issueId());
        assertThat(issueService.countOpenVoc(operator)).isEqualTo(otherBefore);
    }

    @Test
    void 옛_신고만_있는_신고자도_내_신고_목록을_본다() {
        String legacyReporter = "voc-issue-legacy-reporter";
        ChatVoc legacy = ChatVoc.builder().userId(legacyReporter).universeId(UNIVERSE).workflowId("wf-legacy")
                .sessionId("sess-legacy").registeredAt(LocalDateTime.now()).build();
        legacy = chatVocRepository.saveAndFlush(legacy);
        Long legacyId = legacy.getVocId();

        assertThat(as(legacyReporter, () -> chatVocService.myVocs(0, 20)).content())
                .singleElement()
                .satisfies(v -> {
                    assertThat(v.id()).isEqualTo(legacyId);
                    assertThat(v.closed()).isFalse();
                });
    }

    // 담당자는 그 Universe 에서 Issue 를 다루는 역할의 사람이어야 한다(ISS-I5).
    private void operatorIsAssignable() {
        User user = new User(operator.userId(), "pw", operator.userId(), false);
        user.assignUniverse(UNIVERSE);
        userRepository.save(user);
        UserFixtures.grant(userRoleRepository, user.getUserId(), Set.of(QuviRole.SL_EDITOR));
    }

    private void assignToOperator(Long issueId) {
        issueService.update(operator, issueId, new IssueUpdateRequest(null, null, operator.userId(), null, null, null));
    }

    @Test
    void 목록은_열린_신고를_차례로_거르고_행마다_차례를_싣는다() {
        ChatVocDto open = register("[틀린 숫자] 합계");
        ChatVocDto waiting = register("[틀린 숫자] 매출");
        issueService.answerVoc(operator, waiting.issueId(), "어느 기간을 보셨나요?", null);

        assertThat(issueService.search(operator, turn("reporter"), 0, 50).content())
                .extracting(IssueDto::id).contains(waiting.issueId()).doesNotContain(open.issueId());
        assertThat(issueService.search(operator, turn("operator"), 0, 50).content())
                .filteredOn(i -> i.id().equals(open.issueId()) || i.id().equals(waiting.issueId()))
                .extracting(IssueDto::id, IssueDto::vocTurn)
                .containsExactly(tuple(open.issueId(), IssueService.VOC_TURN_OPERATOR));
    }

    private static IssueService.Search turn(String turn) {
        return new IssueService.Search(null, null, null, null, null, null, null, null, false, turn);
    }

    @Test
    void VOC_는_초안으로_고르거나_바꿔_달_수_있는_종류가_아니다() {
        ChatVocDto voc = register("[틀린 숫자] 합계");

        assertThatThrownBy(() -> issueService.update(operator, voc.issueId(),
                new IssueUpdateRequest(null, "SEMANTIC_LAYER", null, null, null, null)))
                .isInstanceOf(BusinessException.class);
        assertThat(issueService.get(UNIVERSE, voc.issueId()).kind()).isEqualTo("VOC");
    }

    private ChatVocDto register(String content) {
        if (userRepository.findLive(REPORTER).isEmpty()) {
            User reporter = new User(REPORTER, "pw", REPORTER, false);
            reporter.assignUniverse(UNIVERSE);
            userRepository.save(reporter);
        }
        LocalDateTime at = LocalDateTime.of(2026, 11, 10, 9, 0);
        workflowRepository.save(Workflow.builder().workflowId("wf-voc-issue").sessionId("sess-voc-issue")
                .workflowType(WorkflowType.NL2SQL).userId(REPORTER).universeId(UNIVERSE)
                .workflowStart(at).workflowEnd(at.plusMinutes(1)).workflowStatus(WorkflowStatus.completed).build());
        UserFixtures.setAuthentication(UserFixtures.createUser(REPORTER));
        return chatVocService.create(new ChatVocCreateRequest(REPORTER, UNIVERSE, "wf-voc-issue", "sess-voc-issue",
                "Q: 매출\nA: 100", content));
    }

    private static <T> T asReporter(Supplier<T> call) {
        return as(REPORTER, call);
    }

    private static <T> T as(String userId, Supplier<T> call) {
        UserFixtures.setAuthentication(UserFixtures.createUser(userId));
        try {
            return call.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
