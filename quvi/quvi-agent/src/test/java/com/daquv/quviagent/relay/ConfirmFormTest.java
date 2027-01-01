package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * boundary — 서버의 form 가운데 카드에 닿는 것: 보기의 제목·설명과 되돌리기 어렵다는 표시는 가고, 서버가 쓴 다른 낱말은 가지 않는다.
 * Rule: QAP-I7
 */
class ConfirmFormTest {

    @Test
    void aChoiceCarriesItsWordsAndItsWarningAndNothingElse() {
        Map<String, Object> schema = Map.of("required", List.of("outcome"), "properties", Map.of("outcome",
                Map.of("type", "string", "oneOf", List.of(
                        Map.of("const", "GO", "title", "Go", "description", "Now", "x-quring-danger", true, "x-other", "no"),
                        Map.of("const", "WAIT", "x-quring-danger", "yes")))));

        Map<String, Object> form = ConfirmForm.of(schema).orElseThrow();

        assertThat(form.get("properties")).isEqualTo(Map.of("outcome", Map.of("type", "string", "oneOf", List.of(
                Map.of("const", "GO", "title", "Go", "description", "Now", "x-quring-danger", true),
                Map.of("const", "WAIT")))));
        assertThat(ConfirmForm.answer(form, Map.of("outcome", "GO"))).isEqualTo(Map.of("outcome", "GO"));
        assertThat(ConfirmForm.answer(form, Map.of("outcome", "NO"))).isNull();
    }

    @Test
    void whatAChoiceDoesIsNeverCut_andOneTooLongIsNotAsked() {
        String does = "x".repeat(900) + " and it cannot be undone";

        assertThat(ConfirmForm.of(choice(does)).orElseThrow().toString()).contains(does);
        assertThat(ConfirmForm.of(choice("x".repeat(10_001)))).isEmpty();
    }

    private static Map<String, Object> choice(String description) {
        return Map.of("required", List.of("outcome"), "properties", Map.of("outcome", Map.of("type", "string", "oneOf",
                List.of(Map.of("const", "GO", "title", "Go", "description", description)))));
    }
}
