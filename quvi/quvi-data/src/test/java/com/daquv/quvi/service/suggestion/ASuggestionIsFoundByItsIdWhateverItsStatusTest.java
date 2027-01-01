package com.daquv.quvi.service.suggestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.suggestion.Suggestion.Source;
import com.daquv.quvi.dto.suggestion.Suggestion.Status;
import com.daquv.quvi.dto.suggestion.SuggestionItemDto;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.suggestion.SuggestionReviewService.Filter;
import com.daquv.quvi.service.suggestion.SuggestionReviewService.Grouping;
import com.daquv.quvi.service.suggestion.SuggestionReviewService.Sort;

/**
 * Purpose: invariant — <b>Suggestion 하나를 가리키는 주소는 그 상태와 무관하게 그것 하나를 연다.</b> 판정된 것도 번호로
 * 찾아지고, 그 행은 목록의 행과 같다. 다른 Universe 의 것은 찾아지지 않는다.
 *
 * Rule: UX-I14
 */
class ASuggestionIsFoundByItsIdWhateverItsStatusTest extends BaseIntegrationTest {

    @Autowired private AgentSuggestionService suggestionService;
    @Autowired private SuggestionReviewService reviewService;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;

    private Long universeId;

    @BeforeEach
    void seed() {
        universeId = universeRepository.save(Universe.builder().name("주소 용").build()).getUniverseId();
        User user = userRepository.findLive("u1").orElseGet(() -> UserFixtures.createUser("u1"));
        user.assignUniverse(universeId);
        userRepository.save(user);
        add("첫째 질문");
        add("둘째 질문");
    }

    private void add(String question) {
        suggestionService.suggestEvalCase(Source.MCP, "mcp-a", "u1", null, null,
                Map.of("question", question, "goldSql", "SELECT 1"), "새 질문", null);
    }

    private SuggestionItemDto firstOf(Status status) {
        return reviewService.list(universeId, new Filter(status, null, null, null, null), Grouping.ANY, Sort.RECENT,
                0, 50).getContent().get(0);
    }

    @Test
    void aJudgedSuggestionIsStillFoundByItsId_asTheSameRowTheListShows() {
        String id = firstOf(Status.PENDING).id();
        reviewService.resolve(universeId, id, Status.DISMISSED, "중복", "op", null);

        SuggestionItemDto found = reviewService.item(universeId, id);

        assertThat(found.status()).isEqualTo(Status.DISMISSED);
        assertThat(found).isEqualTo(firstOf(Status.DISMISSED));
        // Batch 는 그 하나가 아니라 session 이 남긴 전체로 센다 — 목록에서와 같다.
        assertThat(found.batchId()).isEqualTo("mcp-a");
        assertThat(found.batchSize()).isEqualTo(2);
    }

    @Test
    void anotherUniversesSuggestionIsNotFound() {
        String id = firstOf(Status.PENDING).id();
        Long other = universeRepository.save(Universe.builder().name("다른 곳").build()).getUniverseId();

        assertThatThrownBy(() -> reviewService.item(other, id)).isInstanceOf(BusinessException.class);
    }
}
