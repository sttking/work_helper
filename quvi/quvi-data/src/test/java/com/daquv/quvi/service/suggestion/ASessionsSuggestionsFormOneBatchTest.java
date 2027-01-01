package com.daquv.quvi.service.suggestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.Suggestion.Source;
import com.daquv.quvi.dto.suggestion.Suggestion.Status;
import com.daquv.quvi.dto.suggestion.SuggestionBatchDto;
import com.daquv.quvi.dto.suggestion.SuggestionBatchesDto;
import com.daquv.quvi.dto.suggestion.SuggestionItemDto;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.suggestion.SuggestionReviewService.Filter;
import com.daquv.quvi.service.suggestion.SuggestionReviewService.Grouping;
import com.daquv.quvi.service.suggestion.SuggestionReviewService.Sort;

/**
 * Purpose: invariant — <b>한 MCP session 이 남긴 Suggestion 둘 이상이 한 Batch 가다. Batch 는 목록에서 유도하며 저장하지 않고,
 * 일부를 판정해도 남은 것은 같은 Batch 에 있다.</b> 답하는 agent·Prospector 의 것과 session 에 하나뿐인 것은 낱개다.
 *
 * Rule: SG-C2, SG-A9
 */
class ASessionsSuggestionsFormOneBatchTest extends BaseIntegrationTest {

    @Autowired private AgentSuggestionService suggestionService;
    @Autowired private SuggestionReviewService reviewService;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;

    private Long universeId;

    @BeforeEach
    void seed() {
        universeId = universeRepository.save(Universe.builder().name("Batch 용").build()).getUniverseId();
        User user = userRepository.findLive("u1").orElseGet(() -> UserFixtures.createUser("u1"));
        user.assignUniverse(universeId);
        userRepository.save(user);
        add("mcp-a", "첫째 질문");
        add("mcp-a", "둘째 질문");
        suggestionService.suggestEvalCaseChange(Source.MCP, "mcp-a", "u1",
                AgentSuggestionService.EVAL_CASE_DELETE_TOOL, "지울 질문", Map.of("caseGoldSql", "SELECT 3"), "중복", null);
        add("mcp-b", "혼자 온 질문");
        add("mcp-c", "다른 session 첫째");
        add("mcp-c", "다른 session 둘째");
        // 같은 workflowId 라도 MCP 가 아니면 Batch 가 아니다.
        suggestionService.suggestEdit(new AgentSuggestionService.SuggestionTurn(Source.SQL_AGENT, universeId, "wf-1", "u1",
                List.of()), "EditColumn", Map.of("columnName", "T.C", "description", "d"), "r", null);
        suggestionService.suggestEdit(new AgentSuggestionService.SuggestionTurn(Source.SQL_AGENT, universeId, "wf-1", "u1",
                List.of()), "EditColumn", Map.of("columnName", "T.D", "description", "d"), "r", null);
    }

    private void add(String session, String question) {
        suggestionService.suggestEvalCase(Source.MCP, session, "u1", null, null,
                Map.of("question", question, "goldSql", "SELECT 1"), "새 질문", null);
    }

    private static Filter pending() {
        return new Filter(Status.PENDING, null, null, null, null);
    }

    private SuggestionBatchesDto batches(Status status) {
        return reviewService.batches(universeId, new Filter(status, null, null, null, null), 0, 10);
    }

    @Test
    void anMcpSessionWithTwoOrMoreIsABatch_aLoneOneAndTheOtherSourcesAreLoose() {
        SuggestionBatchesDto page = batches(Status.PENDING);

        assertThat(page.batches().getContent()).extracting(SuggestionBatchDto::id)
                .containsExactlyInAnyOrder("mcp-a", "mcp-c");
        assertThat(page.looseTotal()).isEqualTo(3); // mcp-b 1건 + SQL_AGENT 2건
        SuggestionBatchDto a = page.batches().getContent().stream().filter(b -> b.id().equals("mcp-a")).findFirst()
                .orElseThrow();
        assertThat(a.count()).isEqualTo(3);
        assertThat(a.actions()).containsEntry("ADD", 2).containsEntry("DELETE", 1);
        assertThat(a.applicableEvalCases()).isEqualTo(3);
    }

    @Test
    void theListNarrowsToOneBatchOrToTheLooseOnes_andEachRowSaysWhichBatchItIsIn() {
        List<SuggestionItemDto> inA = reviewService.list(universeId, pending(),
                new Grouping("mcp-a", false), Sort.RECENT, 0, 50).getContent();
        List<SuggestionItemDto> loose = reviewService.list(universeId, pending(),
                new Grouping(null, true), Sort.RECENT, 0, 50).getContent();

        assertThat(inA).hasSize(3).allSatisfy(i -> {
            assertThat(i.batchId()).isEqualTo("mcp-a");
            assertThat(i.batchSize()).isEqualTo(3);
        });
        assertThat(loose).hasSize(3).allSatisfy(i -> assertThat(i.batchId()).isNull());
        // 한 쪽에 안 들어가는 Batch 는 자기 쪽으로 나뉜다.
        assertThat(reviewService.list(universeId, pending(),
                new Grouping("mcp-a", false), Sort.RECENT, 1, 2).getContent()).hasSize(1);
    }

    @Test
    void judgingSomeOfABatchLeavesTheRestInIt_andTheCountsFollowTheFilter() {
        SuggestionItemDto first = reviewService.list(universeId, pending(),
                new Grouping("mcp-a", false), Sort.RECENT, 0, 50).getContent().get(0);
        reviewService.resolve(universeId, first.id(), Status.DISMISSED, "중복", "op", null);

        SuggestionBatchDto a = batches(Status.PENDING).batches().getContent().stream()
                .filter(b -> b.id().equals("mcp-a")).findFirst().orElseThrow();
        assertThat(a.count()).isEqualTo(2);
        assertThat(a.applicableEvalCases()).isEqualTo(2);
        assertThat(batches(Status.DISMISSED).batches().getContent()).extracting(SuggestionBatchDto::id)
                .containsExactly("mcp-a");
        assertThat(reviewService.list(universeId, pending(),
                new Grouping("mcp-a", false), Sort.RECENT, 0, 50).getContent())
                .allSatisfy(i -> assertThat(i.batchId()).isEqualTo("mcp-a"));
    }

    @Test
    void thePagesOfBatchesAreCutByBatch_notByRow() {
        SuggestionBatchesDto first = reviewService.batches(universeId, pending(), 0, 1);

        assertThat(first.batches().getContent()).hasSize(1);
        assertThat(first.batches().getTotalElements()).isEqualTo(2);
        assertThat(first.batches().getTotalPages()).isEqualTo(2);
    }

    @Test
    void aSuggestionStaysAJudgmentOfItsOwn() {
        Suggestion any = Suggestion.class.cast(reviewService.list(universeId, pending(),
                new Grouping("mcp-c", false), Sort.RECENT, 0, 5).getContent().stream().findFirst().map(i ->
                        reviewService.require(universeId, i.id())).orElseThrow());

        assertThat(any.status()).isEqualTo(Status.PENDING);
        assertThat(any.workflowId()).isEqualTo("mcp-c");
    }
}
