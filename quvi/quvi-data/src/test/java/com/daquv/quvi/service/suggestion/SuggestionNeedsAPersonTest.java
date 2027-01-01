package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.nl2sql.prompt.QuestionHistory;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.Suggestion.Status;
import com.daquv.quvi.dto.suggestion.SuggestionItemDto;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — <b>답하는 agent 의 편집 Suggestion 은 큐에만 들어가고, 사람이 확인 카드로 닫기 전에는 아무것도 바꾸지
 * 않는다.</b> Suggestion 은 운영자 agent 의 편집 도구가 받는 모양에 근거를 갖춰야 한다. 같은 자리를
 * 겨눈 건수는 순서만 바꾸고, 버림에 사유는 없어도 되며, 판정은 한 번이다. 남의 Universe 의 후보는 찾아지지 않는다.
 *
 * Rule: SG-C1, SG-C2, SG-I1, SG-I10, SG-I11, SG-I12, SG-I13
 */
class SuggestionNeedsAPersonTest extends BaseIntegrationTest {

    @Autowired private AgentSuggestionService suggestionService;
    @Autowired private SuggestionReviewService reviewService;
    @Autowired private SuggestionStore store;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;

    private Long universeId;

    @BeforeEach
    void seed() {
        universeId = universeRepository.save(Universe.builder().name("Suggestion 용").build()).getUniverseId();
        // Suggestion 의 범위는 남긴 사람이 선 범위다 — 셋 다 이 범위에 세운다.
        for (String userId : List.of("u1", "u2", "u3")) {
            User user = userRepository.findLive(userId)
                    .orElseGet(() -> UserFixtures.createUser(userId));
            user.assignUniverse(universeId);
            userRepository.save(user);
        }
    }

    @Test
    void aSuggestionIsQueuedPending() {
        Suggestion c = suggest("wf-a", "u1", "EditColumn",
                Map.of("columnName", "ACCT.ACCT_STAT_CD", "description", "해지(02)는 뺀다."));

        assertThat(c.status()).isEqualTo(Status.PENDING);
        assertThat(c.place()).isEqualTo("ACCT.ACCT_STAT_CD");
        assertThat(c.context()).extracting(Suggestion.Line::label)
                .containsExactly(Suggestion.Label.QUESTION, Suggestion.Label.REQUESTION,
                        Suggestion.Label.ANSWER);
    }

    @Test
    void aSuggestionNotShapedLikeAnEditToolIsRefused() {
        assertThatThrownBy(() -> suggest("wf-b", "u1", "ExecuteSql", Map.of("sql", "DELETE FROM t")))
                .isInstanceOf(AgentSuggestionService.Refused.class);
        assertThatThrownBy(() -> suggest("wf-b", "u1", "EditColumn", Map.of("description", "자리 없음")))
                .isInstanceOf(AgentSuggestionService.Refused.class);
        assertThatThrownBy(() -> suggestionService.suggestEdit("wf-b", "u1", "지난달 신규 계좌 수", List.of(),
                "EditColumn", Map.of("columnName", "ACCT.ACCT_STAT_CD", "description", "사유 없음"), " ", null))
                .isInstanceOf(AgentSuggestionService.Refused.class).hasMessageContaining("reason");
        assertThat(store.listUniverse(universeId)).isEmpty();
    }

    @Test
    void manySuggestionsOnOneSpotOnlyReorderTheQueue() {
        suggest("wf-1", "u1", "EditColumn", Map.of("columnName", "ACCT.ACCT_STAT_CD", "description", "a"));
        suggest("wf-2", "u2", "EditColumn", Map.of("columnName", "ACCT.ACCT_STAT_CD", "description", "b"));
        suggest("wf-3", "u3", "EditColumn", Map.of("columnName", "acct.acct_stat_cd", "description", "c"));
        suggest("wf-4", "u1", "EditTable", Map.of("tableName", "SALES", "description", "d"));

        List<SuggestionItemDto> bySpot = page(SuggestionReviewService.Sort.SAME_TARGET);
        List<SuggestionItemDto> byTime = page(SuggestionReviewService.Sort.RECENT);

        assertThat(bySpot).extracting(SuggestionItemDto::id)
                .containsExactlyInAnyOrderElementsOf(byTime.stream().map(SuggestionItemDto::id).toList());
        assertThat(bySpot.get(0).sameTargetCount()).isEqualTo(3);
        assertThat(bySpot.get(0).sameTargetUsers()).isEqualTo(3);
        assertThat(store.listUniverse(universeId)).allMatch(c -> c.status() == Status.PENDING);
    }

    @Test
    void dismissingNeedsNoReason_andADecisionIsMadeOnce() {
        Suggestion c = suggest("wf-d", "u1", "AddContext",
                Map.of("type", "memory", "name", "기간 용어", "content", "최근은 직전 3개월이다."));

        Suggestion other = suggest("wf-e", "u1", "AddContext",
                Map.of("type", "memory", "name", "환율 기준", "content", "환율은 매매기준율이다."));

        Suggestion dismissed = reviewService.resolve(universeId, other.id(), Status.DISMISSED, " ", "op", null);
        assertThat(dismissed.status()).isEqualTo(Status.DISMISSED);
        assertThat(dismissed.note()).isNull();
        reviewService.resolve(universeId, c.id(), Status.APPLIED, null, "op", "work/2026-10");

        Suggestion after = reviewService.require(universeId, c.id());
        assertThat(after.status()).isEqualTo(Status.APPLIED);
        assertThat(after.appliedBranch()).isEqualTo("work/2026-10");
        assertThatThrownBy(() -> reviewService.resolve(universeId, c.id(), Status.DISMISSED, "다시", "op", null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> reviewService.resolve(universeId, other.id(), Status.APPLIED, null, "op", "work/2026-10"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void anotherUniversesCandidateIsNotFound() {
        Suggestion c = suggest("wf-mine", "u1", "EditTable", Map.of("tableName", "SALES", "description", "x"));
        Long other = universeRepository.save(Universe.builder().name("남의 범위").build()).getUniverseId();

        assertThat(reviewService.list(other, new SuggestionReviewService.Filter(null, null, null, null, null),
                SuggestionReviewService.Grouping.ANY, SuggestionReviewService.Sort.RECENT, 0, 20).getContent())
                .isEmpty();
        assertThatThrownBy(() -> reviewService.resolve(other, c.id(), Status.DISMISSED, "남의 것", "op", null))
                .isInstanceOf(BusinessException.class);
        assertThat(reviewService.require(universeId, c.id()).status()).isEqualTo(Status.PENDING);
    }

    private Suggestion suggest(String workflowId, String userId, String tool, Map<String, Object> args) {
        return suggestionService.suggestEdit(workflowId, userId, "지난달 신규 계좌 수",
                List.of(new QuestionHistory.Answered("해지 계좌도 포함할까요?", "늘 빼 주세요")),
                tool, args, "사용자가 늘 그렇다고 했다", "늘 빼 주세요");
    }

    private List<SuggestionItemDto> page(SuggestionReviewService.Sort sort) {
        return reviewService.list(universeId,
                new SuggestionReviewService.Filter(Status.PENDING, null, null, null, null),
                SuggestionReviewService.Grouping.ANY, sort, 0, 20).getContent();
    }
}
