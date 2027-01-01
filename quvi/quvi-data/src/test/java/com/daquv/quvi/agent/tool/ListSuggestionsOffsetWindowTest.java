package com.daquv.quvi.agent.tool;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.nl2sql.prompt.QuestionHistory;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.suggestion.Suggestion.Status;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;
import com.daquv.quvi.service.suggestion.SuggestionReviewService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — ListSuggestions 는 받은 offset 부터 limit 건을 정확히 돌려준다(offset 이 limit 의 배수가 아니어도
 * 겹치지 않는다). 미판정 목록을 닫아 가며 훑을 때 처음부터 다시 읽으면 남은 것이 빠짐없이 나온다.
 *
 * Rule: SG-C2
 */
class ListSuggestionsOffsetWindowTest extends BaseIntegrationTest {

    private static final String USER = "sugg-window-user";

    @Autowired private AgentSuggestionService suggestionService;
    @Autowired private SuggestionReviewService reviewService;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;

    private final ObjectMapper json = new ObjectMapper();
    private ListSuggestionsHandler handler;
    private Long universeId;

    @BeforeEach
    void seed() {
        universeId = universeRepository.save(Universe.builder().name("Suggestion 쪽 읽기").build()).getUniverseId();
        User user = userRepository.findLive(USER).orElseGet(() -> UserFixtures.createUser(USER));
        user.assignUniverse(universeId);
        userRepository.save(user);
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(universeId);
        handler = new ListSuggestionsHandler(reviewService, settings);
        QuviUserDetails details = new QuviUserDetails(user, Set.of(QuviRole.SL_EDITOR));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void offset_이_limit_의_배수가_아니어도_겹치지_않고_이어진다() throws Exception {
        suggestMany(50);

        List<String> first = ids(call(Map.of("limit", 25, "offset", 0)));
        List<String> next = ids(call(Map.of("limit", 20, "offset", 25)));

        assertThat(first).hasSize(25);
        assertThat(next).hasSize(20).doesNotContainAnyElementsOf(first);
        List<String> all = ids(call(Map.of("limit", 100, "offset", 0)));
        assertThat(next).containsExactlyElementsOf(all.subList(25, 45));
    }

    @Test
    void 앞_20건을_닫은_뒤_처음부터_다시_읽으면_남은_5건이_다_나온다() throws Exception {
        suggestMany(25);
        List<String> before = ids(call(Map.of("limit", 100, "offset", 0)));

        JsonNode firstPage = call(Map.of("limit", 20, "offset", 0));
        for (String id : ids(firstPage)) {
            reviewService.resolve(universeId, id, Status.DISMISSED, "다른 자리에서 고쳤다", "op", null);
        }
        JsonNode rest = call(Map.of("limit", 20, "offset", 0));

        assertThat(ids(rest)).containsExactlyElementsOf(before.subList(20, 25));
        assertThat(rest.path("data").path("total").asInt()).isEqualTo(5);
        assertThat(rest.path("data").path("truncated").asBoolean()).isFalse();
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        AgentState state = new AgentState();
        state.setUserId(USER);
        JsonNode out = json.readTree(whenSuccess("ListSuggestions", handler.execute(state, "ListSuggestions", args)));
        assertThat(out.path("success").asBoolean()).as(out.toString()).isTrue();
        return out;
    }

    private static List<String> ids(JsonNode out) {
        List<String> ids = new ArrayList<>();
        out.path("data").path("items").forEach(i -> ids.add(i.path("id").asText()));
        Set<String> unique = new HashSet<>(ids);
        assertThat(unique).hasSameSizeAs(ids);
        return ids;
    }

    private void suggestMany(int n) {
        for (int i = 1; i <= n; i++) {
            suggestionService.suggestEdit("wf-window-" + i, USER, "지난달 신규 계좌 수",
                    List.of(new QuestionHistory.Answered("해지 계좌도 포함할까요?", "늘 빼 주세요")),
                    "EditTable", Map.of("tableName", String.format("T%02d", i), "description", "d" + i),
                    "사용자가 늘 그렇다고 했다", "늘 빼 주세요");
        }
    }
}
