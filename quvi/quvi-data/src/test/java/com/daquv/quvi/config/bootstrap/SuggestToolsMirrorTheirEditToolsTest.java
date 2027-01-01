package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.service.suggestion.AgentSuggestionService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 편집 Suggest 도구(SuggestEditColumn …)의 인자 schema 는 짝인 편집 도구의 것에서 확인 플래그(confirm)와
 * 권한 칸(Access Rule·Masking·key 이름)·화면 전용 칸(Schema·Database 덮어쓰기)·여럿을 한 번에 쓰는 목록 칸을 빼고 근거(reason)·사용자의 말(said)을 더한 것과 같다.
 *
 * <p>Suggestion 은 반영 때 그 편집 도구로 그대로 실행된다. 편집 도구에 인자가 늘거나 뜻이 바뀌었는데 Suggest 도구이 그대로면, 답하는
 * agent 는 옛 모양으로 제안하고 운영자는 실행할 수 없는 호출을 받는다 — 어긋남은 어느 쪽에서도 오류를 내지 않는다.
 *
 * Rule: SG-I13
 */
class SuggestToolsMirrorTheirEditToolsTest {

    private static final Set<String> NOT_CARRIED = Set.of("confirm");
    private static final Set<String> ADDED = Set.of("reason", "said");
    // 화면의 설정 영역을 얹은 편집 도구(SettingAreaMount)의 영역 인자 — 영역의 설정 읽기·카드로 가는 칸이라 Suggestion 이 들지 않는다.
    private static final Set<String> SETTING_AREA_ARGS = Set.of("area", "op", "id", "values", "test");

    @Test
    void everySuggestToolCarriesItsEditToolsArgumentsAndNothingElse() throws Exception {
        Map<String, String> params = SeedManifest.readSeededToolParameters();
        List<String> drift = new ArrayList<>();
        for (Map.Entry<String, String> pair : AgentSuggestionService.SUGGEST_TOOLS.entrySet()) {
            JsonNode suggest = JsonMappers.DEFAULT.readTree(params.get(pair.getKey()));
            JsonNode edit = JsonMappers.DEFAULT.readTree(params.get(pair.getValue()));

            JsonNode expectedProps = edit.path("properties").deepCopy();
            boolean hostsAreas = expectedProps.has("area");
            NOT_CARRIED.forEach(((ObjectNode) expectedProps)::remove);
            if (hostsAreas) {
                SETTING_AREA_ARGS.forEach(((ObjectNode) expectedProps)::remove);
            }
            AgentSuggestionService.PERMISSION_ARGS.forEach(((ObjectNode) expectedProps)::remove);
            AgentSuggestionService.SCREEN_ONLY_ARGS.forEach(((ObjectNode) expectedProps)::remove);
            AgentSuggestionService.LIST_ARGS.forEach(((ObjectNode) expectedProps)::remove);
            JsonNode actualProps = suggest.path("properties").deepCopy();
            ADDED.forEach(((ObjectNode) actualProps)::remove);
            if (!expectedProps.equals(actualProps)) {
                drift.add(pair.getKey() + " 의 인자가 " + pair.getValue() + " 와 다르다");
            }

            Set<String> expectedRequired = names(edit.path("required"));
            expectedRequired.removeAll(NOT_CARRIED);
            expectedRequired.add("reason");
            Set<String> actualRequired = names(suggest.path("required"));
            // 영역 호출은 본래 일의 필수 칸을 들지 않아 영역을 얹은 편집 도구는 그것을 required 로 적지 못한다 — 포함만 본다.
            // 목록 칸을 얹은 편집 도구도 같다 — 단건의 필수 칸(columnName)을 required 로 적지 못하니 Suggest 도구가 그것을 더 든다.
            boolean hostsLists = AgentSuggestionService.LIST_ARGS.stream().anyMatch(edit.path("properties")::has);
            boolean requiredDrifts = hostsAreas || hostsLists ? !actualRequired.containsAll(expectedRequired)
                    : !expectedRequired.equals(actualRequired);
            if (requiredDrifts) {
                drift.add(pair.getKey() + " 의 필수 인자가 " + pair.getValue() + " 와 다르다");
            }
        }
        assertThat(drift).as("Suggest 도구은 짝인 편집 도구의 schema 를 거울로 든다 — 편집 도구를 고쳤으면 Suggest 도구도 고친다")
                .isEmpty();
    }

    private static Set<String> names(JsonNode array) {
        Set<String> out = new TreeSet<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }
}
