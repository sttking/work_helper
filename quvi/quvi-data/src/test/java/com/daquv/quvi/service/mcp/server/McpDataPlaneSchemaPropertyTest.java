package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.mock.env.MockEnvironment;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 데이터 표면이 정의하는 도구의 inputSchema 에 <b>신원을 닮은 property 가 0개</b>다.
 *
 * <p>호출자 안의 model 이 인자를 만든다. 인자에 신원(sender·userId·email 류)이 있으면 그 값은 model
 * 출력이 되고, 도구 시그니처는 외부 계약이라 한 번 들어가면 되돌리기 어렵다. 신원은 사람이 동의해 내준 access
 * token 에서만 온다.
 *
 * Rule: MSF-ID2, MSF-SC2, UX-I4
 */
class McpDataPlaneSchemaPropertyTest {

    private static final List<String> IDENTITY_LIKE = List.of(
            "user", "sender", "email", "actor", "principal", "subject", "identity", "role", "universe");

    // 신원이 아닌데 낱말이 겹치는 인자 — 알림의 subject 는 메일 제목이다. 인자 이름이 밖의 계약이라 바꾸지 않고 이름으로 뺀다.
    private static final Map<String, Set<String>> NOT_IDENTITY = Map.of(
            McpNotificationCatalog.TOOL_SEND_NOTIFICATION, Set.of(McpNotificationCatalog.ARG_SUBJECT));

    @Test
    void everyToolTheSurfaceListsHasNoIdentityLikeProperty() throws Exception {
        Map<String, JsonNode> schemas = new LinkedHashMap<>();
        schemas.put(McpDataPlaneService.TOOL_LIST_TABLES, McpDataPlaneService.listTablesInputSchema());
        schemas.put(McpDataResponseTool.TOOL, new McpDataResponseTool(null, null, JsonMappers.DEFAULT, 1)
                .definition().path("inputSchema"));
        // 질의 agent 자리의 도구는 seed 의 parameters 를 그대로 inputSchema 로 낸다.
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("seed/tools.yaml")) {
            for (JsonNode tool : JsonMappers.YAML.readTree(in).path("tools")) {
                String name = tool.path("name").asText();
                if (McpDataPlaneService.DIRECT_TOOLS.contains(name)) {
                    schemas.put(name, JsonMappers.DEFAULT.readTree(tool.path("parameters").asText()));
                }
            }
        }
        McpDataEndpointCatalog.listTools().path("tools")
                .forEach(tool -> schemas.put(tool.path("name").asText(), tool.path("inputSchema")));
        NotificationSettings.Recipient recipient = new NotificationSettings.Recipient();
        recipient.setName("team1");
        McpNotificationCatalog.listTools(List.of(recipient)).path("tools")
                .forEach(tool -> schemas.put(tool.path("name").asText(), tool.path("inputSchema")));

        schemas.put(McpVocCatalog.TOOL_REGISTER_VOC, McpVocCatalog.tool().path("inputSchema"));

        // 표면이 새 도구를 내면서 여기 schema 를 더하지 않으면 잠금 밖으로 샌다 — 그래서 목록 전체를 요구한다.
        assertThat(schemas.keySet()).containsAll(McpDataPlaneService.catalogInOrder());
        schemas.forEach((tool, schema) -> assertNoIdentityLike(schema, tool));
    }

    // 화면 도구는 모델이 채우지는 않지만 신원 인자를 두지 않는 규칙은 같다 — 새 화면 도구가 이 잠금 밖으로 새지 않게 클래스를 훑는다.
    @Test
    void everyScreenToolHasNoIdentityLikeProperty() throws Exception {
        // 훑기도 @ConditionalOnProperty 를 잰다 — MCP 서버를 켠 환경을 주지 않으면 화면 도구가 하나도 잡히지 않는다.
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false,
                new MockEnvironment().withProperty(McpServer.PROPERTY_ENABLED, "true"));
        scanner.addIncludeFilter(new AssignableTypeFilter(McpScreenTool.class));
        List<String> checked = new ArrayList<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents(McpScreenTool.class.getPackageName())) {
            Class<?> type = Class.forName(candidate.getBeanClassName());
            Constructor<?> constructor = type.getDeclaredConstructors()[0];
            Object[] collaborators = Arrays.stream(constructor.getParameterTypes()).map(Mockito::mock).toArray();
            McpScreenTool tool = (McpScreenTool) constructor.newInstance(collaborators);
            assertNoIdentityLike(tool.inputSchema(), tool.name());
            checked.add(tool.name());
        }
        assertThat(checked).containsExactlyInAnyOrderElementsOf(McpScreenToolCatalog.names());
    }

    @Test
    void ownToolsHaveNoIdentityLikeProperty() {
        assertNoIdentityLike(McpDataPlaneService.listTablesInputSchema(), McpDataPlaneService.TOOL_LIST_TABLES);
        assertNoIdentityLike(new McpDataResponseTool(null, null, JsonMappers.DEFAULT, 1).definition()
                .path("inputSchema"), McpDataResponseTool.TOOL);
    }

    private static void assertNoIdentityLike(JsonNode schema, String tool) {
        JsonNode props = schema.path("properties");
        List<String> offending = new ArrayList<>();
        Set<String> exempt = NOT_IDENTITY.getOrDefault(tool, Set.of());
        props.fieldNames().forEachRemaining(name -> {
            if (exempt.contains(name)) {
                return;
            }
            // 낱말 단위로 본다 — "factors" 의 "actor" 처럼 낱말 안에 우연히 든 글자는 신원이 아니다.
            for (String word : name.split("(?=[A-Z])|_")) {
                String lower = word.toLowerCase(Locale.ROOT);
                if (IDENTITY_LIKE.stream().anyMatch(lower::startsWith)) {
                    offending.add(name);
                    break;
                }
            }
        });
        assertThat(offending)
                .as("%s inputSchema 에 신원을 닮은 인자가 있다 — 신원은 access token 에서만 온다", tool)
                .isEmpty();
    }
}
