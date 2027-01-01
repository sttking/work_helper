package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.llmsetting.LlmRegistry;
import com.daquv.quviagent.llmsetting.RegisteredModel;
import com.daquv.quviagent.llmsetting.RegisteredProvider;
import com.daquv.quviagent.llmsetting.TestRegistry;
import com.daquv.quviagent.mcpregistry.OutsideMcpServers;
import com.daquv.quviagent.support.Ids;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * invariant — started over a database where only an earlier quvi ran, quring moves every earlier setting in one start:
 * the LLM registrations with their credentials sealed, the model lists as Group lists, the MCP Servers and the chat
 * screen words; a second start changes nothing; a start that stops halfway (a server not reached) is finished by the
 * next without touching what is moved; what a person already set on quring is not overwritten; a missing key file
 * leaves the providers for a person to fill; an unreadable one still leaves nobody more models than before; and no secret reaches a log line or an Audit Log record.
 *
 * Rule: LLM-I27
 */
// 로그를 붙잡는다 — 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
@SpringBootTest
@Import(OutsideMcpServers.class)
class EarlierQuviFirstStartTest {

    private static final String SECRET = "sk-live-first-start-e2e-4b19";
    private static final String HEADER_SECRET = "tenant-first-start-e2e-8c02";
    private static final List<String> QUVI_TABLES = List.of("quvi_chat_user_setting", "quvi_text_store",
            "quvi_layer_version", "quvi_user", "quvi_universe_config", "quvi_universe", "quvi_mcp_server");

    @Autowired
    private EarlierSettingsFirstStart start;
    @Autowired
    private LlmRegistry registry;
    @Autowired
    private Memberships memberships;
    @Autowired
    private DeploymentMarks marks;
    @Autowired
    private OutsideMcpServers.Handle outside;
    @Autowired
    private JdbcTemplate jdbc;

    @TempDir
    Path dir;

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Logger root;

    @BeforeEach
    void onlyQuviEverRan() throws IOException {
        clear();
        TestRegistry.forget(registry);
        outside.reachEverything();
        Path key = dir.resolve("quvi_llm_key.json");
        Files.writeString(key, "{\"credentials\":{\"openai\":{\"type\":\"api_key\",\"api_key\":\"" + SECRET + "\"},"
                + "\"vllm\":{\"type\":\"none\",\"headers\":{\"X-Tenant-Id\":\"" + HEADER_SECRET + "\"}}}}");
        jdbc.update("INSERT INTO quvi_universe_config (universe_id, llm_json_key_file_path) VALUES (0, ?)",
                key.toString());
        universe(1, "Sales", "gpt", null, "gpt-5");
        universe(2, "Finance", "vllm", "https://llm.internal.example/v1/", "qwen3");
        jdbc.update("UPDATE quvi_universe_config SET chat_empty_heading_en = 'Ask Sales', prospector_enabled = TRUE,"
                + " chat_surface_floors = '{\"sqlEditor\":\"NONE\"}' WHERE universe_id = 1");
        person("ada", 1L);
        person("bob", 1L);
        person("cy", 2L);
        jdbc.update("INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)"
                + " VALUES ('ALLOWED_LLM_MODELS', '1', 'body', 0, ?)",
                "[{\"modelType\":\"gpt\",\"modelName\":\"gpt-5-mini\",\"userIds\":[\"bob\"]}]");
        jdbc.update("INSERT INTO quvi_mcp_server (id, alias, transport, endpoint, enabled) VALUES (1, 'erp', 'HTTP',"
                + " 'https://mcp.example.com/erp', TRUE)");
        jdbc.update("INSERT INTO quvi_mcp_server (id, alias, transport, endpoint, enabled) VALUES (2, 'hook',"
                + " 'WEBHOOK', 'https://hook.example.com/in', TRUE)");
        groupsAreMade();

        logs.start();
        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        root.addAppender(logs);
    }

    @AfterEach
    void detach() {
        root.detachAppender(logs);
        clear();
        TestRegistry.forget(registry);
    }

    @Test
    void everythingTheEarlierQuviKeptIsMovedInOneStartAndASecondStartChangesNothing() {
        assertThat(start.startOnce()).isZero();

        assertThat(registry.current().models()).extracting(RegisteredModel::modelName)
                .containsExactlyInAnyOrder("gpt-5", "gpt-5-mini", "qwen3");
        assertThat(registry.current().models().stream().filter(m -> m.modelName().equals("gpt-5")).findFirst()
                .orElseThrow().provider().credentials()).containsEntry("api_key", SECRET);
        assertThat(allowed("ada", 1L)).containsExactly("gpt-5");
        assertThat(allowed("bob", 1L)).containsExactlyInAnyOrder("gpt-5", "gpt-5-mini");
        assertThat(allowed("cy", 2L)).containsExactly("qwen3");
        assertThat(jdbc.queryForList("SELECT server_nm FROM quring_mcp_server", String.class)).containsExactly("erp");
        assertThat(jdbc.queryForList("SELECT text_value FROM quring_universe_screen_text", String.class))
                .containsExactly("Ask Sales");
        assertThat(marks.has("settings.firstImport")).isTrue();

        Map<String, Integer> before = counts();
        assertThat(start.startOnce()).isZero();
        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void aStartThatStopsHalfwayIsFinishedByTheNextWithoutTouchingWhatIsMoved() {
        outside.reaching(host -> false);

        assertThat(start.startOnce()).as("the MCP step could not reach its server").isEqualTo(1);

        assertThat(registry.current().models()).hasSize(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_mcp_server", Integer.class)).isZero();
        assertThat(marks.has("settings.firstImport")).isFalse();
        assertThat(marks.has(EarlierSettingStep.markOf("mcp"))).isFalse();
        assertThat(marks.has(EarlierSettingStep.markOf("llm"))).isTrue();
        Set<String> models = registry.current().models().stream().map(RegisteredModel::id).collect(Collectors.toSet());
        int groups = jdbc.queryForObject("SELECT COUNT(*) FROM quring_group", Integer.class);

        outside.reachEverything();
        assertThat(start.startOnce()).isZero();

        assertThat(jdbc.queryForList("SELECT server_nm FROM quring_mcp_server", String.class)).containsExactly("erp");
        assertThat(registry.current().models().stream().map(RegisteredModel::id).collect(Collectors.toSet()))
                .isEqualTo(models);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_group", Integer.class)).isEqualTo(groups);
        assertThat(marks.has("settings.firstImport")).isTrue();
    }

    @Test
    void whatAPersonAlreadySetOnQuringIsNotOverwritten() {
        jdbc.update("INSERT INTO quring_universe_screen_text (universe_id, spot, lang, text_value, updated_by,"
                + " updated_at) VALUES (1, 'emptyHeading', 'en', 'Mine', 'sam', CURRENT_TIMESTAMP)");
        long finance = jdbc.queryForObject("SELECT group_id FROM quring_group WHERE made_for_universe_id = 2",
                Long.class);
        GroupRows.restrict(jdbc, finance, "TOOL_OFF", "some-tool");

        assertThat(start.startOnce()).isZero();

        assertThat(jdbc.queryForList("SELECT text_value FROM quring_universe_screen_text", String.class))
                .containsExactly("Mine");
        // 사람이 정한 좁힘(도구)은 그대로이고, 모델 목록은 아직 정해진 적이 없어 옮겨진다.
        assertThat(jdbc.queryForList("SELECT restriction_value FROM quring_group_restriction WHERE group_id = ?"
                + " AND kind_cd = 'TOOL_OFF'", String.class, finance)).containsExactly("some-tool");
    }

    @Test
    void withoutTheKeyFileQuringStillStartsAndAPersonRegistersTheKeysOnTheScreen() throws IOException {
        Files.delete(dir.resolve("quvi_llm_key.json"));

        assertThat(start.startOnce()).isZero();

        assertThat(registry.current().providers()).isNotEmpty().allMatch(p -> p.credentials() == null);
        assertThat(registry.current().models()).hasSize(3);
        assertThat(marks.has("settings.firstImport")).isTrue();
    }

    @Test
    void anUnreadableKeyFileStillNarrowsTheModelsAndAPersonGivingTheKeyLosesNoneOfIt() throws IOException {
        Files.writeString(dir.resolve("quvi_llm_key.json"), "{not json");

        assertThat(start.startOnce()).as("only the credentials are left").isEqualTo(1);

        assertThat(marks.has(EarlierSettingStep.markOf("llm"))).isFalse();
        assertEachPersonHasTheModelsTheyHadBefore();

        RegisteredProvider gpt = registry.current().providers().stream().filter(p -> p.modelType().equals("gpt"))
                .findFirst().orElseThrow();
        registry.updateProvider("root", gpt.id(), new LlmRegistry.ProviderDraft(gpt.name(), gpt.modelType(), gpt.url()),
                LlmRegistry.CredentialsChange.replaceWith(Map.of("type", "api_key", "api_key", "typed-by-a-person")));

        assertThat(start.startOnce()).isZero();
        assertEachPersonHasTheModelsTheyHadBefore();
    }

    @Test
    void noSecretReachesALogLineOrTheAuditLog() {
        start.startOnce();

        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(m -> m.contains(SECRET) || m.contains(HEADER_SECRET));
        assertThat(jdbc.queryForList("SELECT CONCAT(COALESCE(target, ''), COALESCE(reason, '')) FROM quring_audit_log",
                String.class)).noneMatch(l -> l.contains(SECRET) || l.contains(HEADER_SECRET));
    }

    // ===== 도우미 =====

    private void assertEachPersonHasTheModelsTheyHadBefore() {
        assertThat(registry.current().models()).hasSize(3);
        assertThat(allowed("ada", 1L)).containsExactly("gpt-5");
        assertThat(allowed("bob", 1L)).containsExactlyInAnyOrder("gpt-5", "gpt-5-mini");
        assertThat(allowed("cy", 2L)).containsExactly("qwen3");
    }

    private Set<String> allowed(String user, Long universe) {
        Map<String, String> names = registry.current().models().stream()
                .collect(Collectors.toMap(RegisteredModel::id, RegisteredModel::modelName));
        return memberships.restrictions(user, universe).models()
                .map(ids -> ids.stream().map(names::get).collect(Collectors.toSet()))
                .orElse(Set.copyOf(names.values()));
    }

    private Map<String, Integer> counts() {
        Map<String, Integer> out = new TreeMap<>();
        for (String table : List.of("quring_llm_provider", "quring_llm_model", "quring_group", "quring_group_member",
                "quring_group_restriction", "quring_mcp_server", "quring_universe_screen_text", "quring_audit_log",
                "quvi_mcp_server", "quvi_universe_config", "quvi_user")) {
            out.put(table, jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class));
        }
        return out;
    }

    private void groupsAreMade() {
        for (Map<String, Object> u : jdbc.queryForList("SELECT universe_id, name FROM quvi_universe ORDER BY 1")) {
            long universe = ((Number) u.get("UNIVERSE_ID")).longValue();
            long id = Ids.newLong();
            jdbc.update("INSERT INTO quring_group (group_id, group_nm, source_cd, made_for_universe_id, created_by,"
                    + " created_at, updated_by, updated_at) VALUES (?, ?, 'QURING', ?, 'first-start',"
                    + " CURRENT_TIMESTAMP, 'first-start', CURRENT_TIMESTAMP)", id, u.get("NAME"), universe);
            jdbc.update("INSERT INTO quring_group_universe (group_id, universe_id) VALUES (?, ?)", id, universe);
            for (String user : jdbc.queryForList("SELECT user_id FROM quvi_user WHERE universe_id = ?", String.class,
                    universe)) {
                GroupRows.member(jdbc, id, user);
            }
        }
        marks.mark("group.firstStart", "test");
    }

    private void universe(long id, String name, String type, String url, String model) {
        jdbc.update("INSERT INTO quvi_universe (universe_id, name) VALUES (?, ?)", id, name);
        jdbc.update("INSERT INTO quvi_universe_config (universe_id, llm_model_type, llm_url, llm_model_name)"
                + " VALUES (?, ?, ?, ?)", id, type, url, model);
    }

    private void person(String id, Long universe) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_nm, universe_id) VALUES (?, ?, ?)", id, id, universe);
    }

    private void clear() {
        GroupRows.clear(jdbc);
        QUVI_TABLES.forEach(t -> jdbc.update("DELETE FROM " + t));
        for (String table : List.of("quring_llm_model", "quring_llm_provider", "quring_mcp_server_scope",
                "quring_mcp_server", "quring_universe_screen_text", "quring_audit_log")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('llmProvider', 'llmCallPolicy')");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'llm.%'"
                + " OR setting_key LIKE 'webSearch.%' OR setting_key = 'dictation.model'"
                + " OR setting_key = 'group.firstStart' OR setting_key LIKE 'settings.firstImport%'");
    }
}
