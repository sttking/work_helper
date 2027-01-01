package com.daquv.quvi.service.mcp.webhook;

import com.daquv.quvi.exception.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Webhook 본문 템플릿을 채운 결과는 값이 무엇이든 JSON 이다. 자리가 문자열 안이면 값이 문자열
 * 내용으로, 밖이면 JSON 값으로 들어가므로 따옴표·역슬래시·줄바꿈·중괄호가 섞인 값도 본문을 깨지 않고 그대로 돌아온다.
 * 값이 없는 문자열 자리는 안에서나 밖에서나 빈 문자열이다(JSON null 이 아니다).
 * 저장 때는 모르는 자리와 JSON 이 아닌 템플릿을 거절하고, {{rows.json}} 은 50행까지만 싣는다.
 *
 * Rule: MC-C8, MC-C7
 */
class WebhookTemplateJsonSafetyTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(strings = {"plain", "quote \" inside", "back\\slash", "new\nline\ttab", "}} {{rows.json}} {", "\u0000ctl", "한글 🙂"})
    void anyValueKeepsTheBodyJsonAndComesBackUnchanged(String nasty) throws Exception {
        String template = "{\"inString\": \"<{{event.name}}>\", \"bare\": {{subscription.id}},"
                + " \"rowsInString\": \"{{rows.json}}\", \"rows\": {{rows.json}}, \"n\": {{rows.count}}}";
        Map<String, Object> row = Map.of("v", nasty);
        String filled = WebhookTemplate.fill(template,
                new WebhookVariables(nasty, nasty, Instant.EPOCH, 3, List.of(row)));

        JsonNode body = mapper.readTree(filled);
        assertThat(body.get("inString").asText()).isEqualTo("<" + nasty + ">");
        assertThat(body.get("bare").asText()).isEqualTo(nasty);
        assertThat(mapper.readTree(body.get("rowsInString").asText()).get(0).get("v").asText()).isEqualTo(nasty);
        assertThat(body.get("rows").get(0).get("v").asText()).isEqualTo(nasty);
        assertThat(body.get("n").asInt()).isEqualTo(3);
    }

    @Test
    void anAbsentStringValueIsAnEmptyStringInsideAndOutsideAString() throws Exception {
        String template = "{\"bareId\": {{subscription.id}}, \"inId\": \"<{{subscription.id}}>\","
                + " \"subject\": {{notification.subject}}, \"text\": {{notification.text}}}";
        String filled = WebhookTemplate.fill(template,
                new WebhookVariables("notification", null, Instant.EPOCH, 0, null));

        JsonNode body = mapper.readTree(filled);
        for (String field : List.of("bareId", "subject", "text")) {
            assertThat(body.get(field).isTextual()).as(field).isTrue();
            assertThat(body.get(field).asText()).as(field).isEmpty();
        }
        assertThat(body.get("inId").asText()).isEqualTo("<>");
    }

    @Test
    void rowsJsonCarriesAtMostFiftyRows() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 80; i++) rows.add(Map.of("i", i));
        String filled = WebhookTemplate.fill("{{rows.json}}", new WebhookVariables("e", "s", Instant.EPOCH, 80, rows));

        assertThat(mapper.readTree(filled)).hasSize(WebhookTemplate.MAX_ROWS);
    }

    @Test
    void saveRefusesUnknownPlaceholdersAndNonJson() {
        assertThatThrownBy(() -> WebhookTemplate.requireValid("{\"a\": \"{{event.title}}\"}"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> WebhookTemplate.requireValid("{\"a\": {{event.name}"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> WebhookTemplate.requireValid("{\"a\": 1} trailing"))
                .isInstanceOf(BusinessException.class);
    }
}
