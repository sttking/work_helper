package com.daquv.quvi.service.suggestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.Suggestion.Action;
import com.daquv.quvi.dto.suggestion.Suggestion.Kind;
import com.daquv.quvi.dto.suggestion.SuggestionCountsDto;
import com.daquv.quvi.dto.suggestion.SuggestionItemDto;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;

/**
 * Purpose: invariant — <b>큐는 종류와 동작(추가·수정·삭제)과 찾는 말로 걸러지고, 화면의 개수는 같은 조건(Batch 포함)으로 센 것이다 — 각 개수는 제 차원의 조건만 뺀다.</b>
 * 걸러도 순서만 바뀌지 집합은 줄지 않는다는 말은 거르는 쪽이 고른 것만 남긴다는 뜻이다. 동작은 도구 이름에서 유도되며 저장되지
 * 않는다.
 *
 * Rule: SG-C2
 */
class TheQueueIsFilteredByKindAndActionTest extends BaseIntegrationTest {

    @Autowired private AgentSuggestionService suggestionService;
    @Autowired private SuggestionReviewService reviewService;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;

    private Long universeId;

    @BeforeEach
    void seed() {
        universeId = universeRepository.save(Universe.builder().name("종류×동작 거르기용").build()).getUniverseId();
        User user = userRepository.findLive("sg-filter-op")
                .orElseGet(() -> UserFixtures.createUser("sg-filter-op"));
        user.assignUniverse(universeId);
        userRepository.save(user);

        suggestionService.suggestEvalCase(Suggestion.Source.MCP, "mcp-1", "sg-filter-op", null, null,
                Map.of("question", "지난달 신규 계좌 수", "goldSql", "SELECT 1"), "새 질문", null);
        suggestionService.suggestEvalCaseChange(Suggestion.Source.MCP, "mcp-1", "sg-filter-op",
                AgentSuggestionService.EVAL_CASE_EDIT_TOOL, "구분별 고객 수", Map.of("goldSql", "SELECT 2"), "해지 제외", null);
        suggestionService.suggestEvalCaseChange(Suggestion.Source.MCP, "mcp-1", "sg-filter-op",
                AgentSuggestionService.EVAL_CASE_DELETE_TOOL, "고객 수 (중복)", Map.of("caseGoldSql", "SELECT 3"), "중복", null);
        suggestionService.suggestEdit(suggestionTurn(), "EditColumn",
                Map.of("columnName", "ACCT.STAT_CD", "description", "해지(02)는 뺀다."), "코드 정의", "02 는 해지");
    }

    private AgentSuggestionService.SuggestionTurn suggestionTurn() {
        return new AgentSuggestionService.SuggestionTurn(Suggestion.Source.SQL_AGENT, universeId, "wf-f", "sg-filter-op",
                List.of());
    }

    private static SuggestionReviewService.Filter pending(Kind kind, Action action, Suggestion.Source source,
                                                          String query) {
        return new SuggestionReviewService.Filter(Suggestion.Status.PENDING, kind, action, source, query);
    }

    private List<String> places(Kind kind, Action action, String query) {
        return reviewService.list(universeId, pending(kind, action, null, query),
                SuggestionReviewService.Grouping.ANY, SuggestionReviewService.Sort.RECENT, 0, 50).getContent().stream()
                .map(SuggestionItemDto::place).toList();
    }

    @Test
    void theActionIsTheToolsVerb_andNarrowsTheListOnItsOwnOrWithAKind() {
        assertThat(places(null, null, null)).hasSize(4);
        assertThat(places(null, Action.DELETE, null)).containsExactly("고객 수 (중복)");
        assertThat(places(Kind.EVAL_CASE, Action.EDIT, null)).containsExactly("구분별 고객 수");
        assertThat(places(Kind.SEMANTIC_LAYER, Action.EDIT, null)).containsExactly("ACCT.STAT_CD");
        assertThat(places(Kind.EVAL_CASE, null, null)).hasSize(3);
        assertThat(places(Kind.CONTEXT, null, null)).isEmpty();
    }

    @Test
    void theSearchWordIsFoundInTheTargetTheRationaleOrWhatWasSaid_ignoringCase() {
        assertThat(places(null, null, "고객")).containsExactlyInAnyOrder("구분별 고객 수", "고객 수 (중복)");
        assertThat(places(null, null, "해지")).containsExactlyInAnyOrder("구분별 고객 수", "ACCT.STAT_CD");
        assertThat(places(null, null, "acct.stat")).containsExactly("ACCT.STAT_CD");
    }

    @Test
    void theCountsAreTheSameNumbersTheListHas() {
        SuggestionCountsDto counts = reviewService.counts(universeId, pending(null, null, null, null),
                SuggestionReviewService.Grouping.ANY);

        assertThat(counts.cells()).containsEntry("EVAL_CASE:ADD", 1).containsEntry("EVAL_CASE:EDIT", 1)
                .containsEntry("EVAL_CASE:DELETE", 1).containsEntry("SEMANTIC_LAYER:EDIT", 1).hasSize(4);
        assertThat(counts.byStatus()).containsEntry("PENDING", 4);
        assertThat(counts.bySource()).containsEntry("MCP", 3).containsEntry("SQL_AGENT", 1);
        assertThat(reviewService.counts(universeId, pending(null, null, Suggestion.Source.MCP, "해지"),
                SuggestionReviewService.Grouping.ANY).cells())
                .containsOnlyKeys("EVAL_CASE:EDIT");
    }

    @Test
    void narrowedToOneBatch_everyCountIsTakenInsideThatBatch() {
        SuggestionReviewService.Grouping batch = new SuggestionReviewService.Grouping("mcp-1", false);
        SuggestionCountsDto counts = reviewService.counts(universeId, pending(null, null, null, null), batch);
        long listed = reviewService.list(universeId, pending(null, null, null, null), batch,
                SuggestionReviewService.Sort.RECENT, 0, 50).getTotalElements();

        assertThat(counts.cells()).containsOnlyKeys("EVAL_CASE:ADD", "EVAL_CASE:EDIT", "EVAL_CASE:DELETE");
        assertThat(counts.cells().values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(listed);
        assertThat(counts.byStatus()).containsOnly(Map.entry("PENDING", 3));
        assertThat(counts.bySource()).containsOnly(Map.entry("MCP", 3));
    }

    @Test
    void eachCountLeavesOutOnlyItsOwnCondition() {
        SuggestionCountsDto byKindAndWord = reviewService.counts(universeId,
                pending(Kind.EVAL_CASE, Action.EDIT, null, "해지"), SuggestionReviewService.Grouping.ANY);
        assertThat(byKindAndWord.cells()).containsOnly(Map.entry("EVAL_CASE:EDIT", 1), Map.entry("SEMANTIC_LAYER:EDIT", 1));
        assertThat(byKindAndWord.byStatus()).containsOnly(Map.entry("PENDING", 1));
        assertThat(byKindAndWord.bySource()).containsOnly(Map.entry("MCP", 1));

        SuggestionCountsDto bySource = reviewService.counts(universeId,
                pending(null, null, Suggestion.Source.SQL_AGENT, null), SuggestionReviewService.Grouping.ANY);
        assertThat(bySource.bySource()).containsOnly(Map.entry("MCP", 3), Map.entry("SQL_AGENT", 1));
        assertThat(bySource.byStatus()).containsOnly(Map.entry("PENDING", 1));
        assertThat(bySource.cells()).containsOnly(Map.entry("SEMANTIC_LAYER:EDIT", 1));
    }
}
