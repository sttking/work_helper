package com.daquv.quviagent.llmsetting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.group.EarlierModelLists;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.settings.DeploymentMarks;
import com.daquv.quviagent.settings.EarlierSettingStep;
import com.daquv.quviagent.support.Ids;

/**
 * invariant — what the earlier quvi let a person choose (their Universe's model and the models opened to the Universe or to
 * them by name) narrows what a model registration would otherwise open to everyone: each Universe's people end up
 * allowed exactly the models they could choose before, never fewer and never more. One list for the whole Universe sits
 * on its own Group; people whose lists differ go into one new Group per list, so that two lists never intersect on one
 * person. A Universe whose people could choose every registered model gets no list, people none of whose models could be
 * registered are left with the default model alone, a registration that cannot be read ends the step unfinished, a Group a person already gave a
 * model list is never touched, a Universe without its Group yet is tried again at the next start, and a second start
 * changes nothing.
 *
 * Rule: LLM-I27, PID-I31
 */
@Isolated
@SpringBootTest
class ModelListsImportTest {

    private static final List<String> TABLES = List.of("quring_llm_model", "quring_llm_provider",
            "quvi_chat_user_setting", "quvi_text_store", "quvi_layer_version", "quvi_user", "quvi_universe_config",
            "quvi_universe");

    @Autowired
    private LlmImport llm;
    @Autowired
    private ModelListsImport step;
    @Autowired
    private LlmRegistry registry;
    @Autowired
    private Memberships memberships;
    @Autowired
    private DeploymentMarks marks;
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private QuviLlmSettings old;
    @Autowired
    private EarlierModelLists groups;
    @Autowired
    private PlatformTransactionManager transactions;

    @TempDir
    Path dir;

    @BeforeEach
    void anEarlierDeploymentWhoseGroupsAreMade() throws IOException {
        clear();
        registry.forget();
        Files.writeString(dir.resolve("quvi_llm_key.json"), "{\"credentials\":{\"openai\":{\"type\":\"api_key\","
                + "\"api_key\":\"k\"},\"vllm\":{\"type\":\"none\"}}}");
        jdbc.update("INSERT INTO quvi_universe_config (universe_id, llm_json_key_file_path) VALUES (0, ?)",
                dir.resolve("quvi_llm_key.json").toString());
        universe(1, "Sales", "gpt", null, "gpt-5");
        universe(2, "Finance", "vllm", "https://llm.internal.example/v1/", "qwen3");
        person("ada", 1L);
        person("bob", 1L);
        person("dee", 1L);
        person("cy", 2L);
        jdbc.update("INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)"
                + " VALUES ('ALLOWED_LLM_MODELS', '1', 'body', 0, ?)",
                "[{\"modelType\":\"gpt\",\"modelName\":\"gpt-5-mini\",\"userIds\":[\"bob\"]},"
                        + "{\"modelType\":\"gpt\",\"modelName\":\"gpt-5-nano\"}]");
        assertThat(llm.run()).isTrue();
        marks.mark(EarlierSettingStep.markOf("llm"), "test");
    }

    @AfterEach
    void detach() {
        clear();
        registry.forget();
    }

    @Test
    void eachPersonEndsUpAllowedExactlyTheModelsTheyCouldChooseBefore() {
        groupsAreMade();

        assertThat(step.run()).isTrue();

        assertThat(allowed("ada", 1L)).containsExactlyInAnyOrder("gpt-5", "gpt-5-nano");
        assertThat(allowed("dee", 1L)).containsExactlyInAnyOrder("gpt-5", "gpt-5-nano");
        assertThat(allowed("bob", 1L)).containsExactlyInAnyOrder("gpt-5", "gpt-5-nano", "gpt-5-mini");
        assertThat(allowed("cy", 2L)).containsExactly("qwen3");
        // 같은 목록을 가진 사람끼리 Group 하나 — Sales 는 둘, Finance 는 자기 Group 에 둔다.
        assertThat(jdbc.queryForList("SELECT group_nm FROM quring_group WHERE made_for_universe_id IS NULL"
                + " ORDER BY group_nm", String.class)).containsExactly("Sales · models 1", "Sales · models 2");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_group_restriction r JOIN quring_group g"
                + " ON g.group_id = r.group_id WHERE g.made_for_universe_id = 1", Integer.class)).isZero();
    }

    @Test
    void aSecondStartChangesNothing() {
        groupsAreMade();
        step.run();
        int groups = jdbc.queryForObject("SELECT COUNT(*) FROM quring_group", Integer.class);
        int rows = jdbc.queryForObject("SELECT COUNT(*) FROM quring_group_restriction", Integer.class);

        assertThat(step.run()).isTrue();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_group", Integer.class)).isEqualTo(groups);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_group_restriction", Integer.class))
                .isEqualTo(rows);
    }

    @Test
    void aUniverseWhosePeopleCouldChooseEveryRegisteredModelGetsNoList() {
        groupsAreMade();
        jdbc.update("UPDATE quvi_text_store SET content = ? WHERE entity_type = 'ALLOWED_LLM_MODELS'",
                "[{\"modelType\":\"gpt\",\"modelName\":\"gpt-5-mini\"},{\"modelType\":\"gpt\",\"modelName\":\"gpt-5-nano\"},"
                        + "{\"modelType\":\"vllm\",\"url\":\"https://llm.internal.example/v1/\",\"modelName\":\"qwen3\"}]");
        // 목록을 바꿨으니 등록도 새로 — 옛 목록이 세 모델을 모두 열었다.
        clearRegistration();
        assertThat(llm.run()).isTrue();

        assertThat(step.run()).isTrue();

        assertThat(allowed("ada", 1L)).hasSize(4);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_group WHERE made_for_universe_id IS NULL",
                Integer.class)).isZero();
    }

    @Test
    void peopleNoneOfWhoseModelsCouldBeRegisteredChooseTheDefaultModelAlone() {
        // http:// 가 없는 주소는 등록이 거절한다.
        jdbc.update("UPDATE quvi_universe_config SET llm_url = 'llm.internal.example/v1' WHERE universe_id = 2");
        clearRegistration();
        assertThat(llm.run()).isTrue();
        marks.mark(EarlierSettingStep.markOf("llm"), "test");
        groupsAreMade();

        assertThat(step.run()).isTrue();

        assertThat(registry.current().models()).extracting(RegisteredModel::modelName)
                .containsExactlyInAnyOrder("gpt-5", "gpt-5-mini", "gpt-5-nano");
        assertThat(allowed("cy", 2L)).containsExactly("gpt-5");
        assertThat(allowed("ada", 1L)).containsExactlyInAnyOrder("gpt-5", "gpt-5-nano");
    }

    @Test
    void aRegistrationThatCannotBeReadLeavesTheListsForTheNextStart() {
        groupsAreMade();
        LlmProviderRepository unreadable = mock(LlmProviderRepository.class);
        when(unreadable.findAllByOrderByCreatedAtAscProviderIdAsc())
                .thenThrow(new DataAccessResourceFailureException("down"));
        ModelListsImport failing = new ModelListsImport(old,
                new LlmRegistry(unreadable, null, null, null, null, transactions), groups, marks);

        assertThatThrownBy(failing::run).isInstanceOf(DataAccessException.class);

        assertThat(step.run()).isTrue();
        assertThat(allowed("cy", 2L)).containsExactly("qwen3");
    }

    @Test
    void aGroupAPersonGaveAModelListIsNeverTouched() {
        groupsAreMade();
        long finance = jdbc.queryForObject("SELECT group_id FROM quring_group WHERE made_for_universe_id = 2",
                Long.class);
        String mini = idOf("gpt-5-mini");
        GroupRows.restrict(jdbc, finance, "MODEL_ALLOWED", mini);

        assertThat(step.run()).isTrue();

        assertThat(jdbc.queryForList("SELECT restriction_value FROM quring_group_restriction WHERE group_id = ?",
                String.class, finance)).containsExactly(mini);
    }

    @Test
    void aUniverseWithoutItsGroupYetWaitsForTheNextStart() {
        // 첫 기동의 Group 이 아직 서지 않았다.
        assertThat(step.run()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_group_restriction", Integer.class)).isZero();

        groupsAreMade();
        assertThat(step.run()).isTrue();
        assertThat(allowed("cy", 2L)).containsExactly("qwen3");
    }

    @Test
    void nothingIsDoneUntilTheLlmModelsAreRegistered() {
        groupsAreMade();
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key IN (?, ?)",
                EarlierSettingStep.markOf("llm"), LlmImport.MODELS_MARK);

        assertThat(step.run()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_group_restriction", Integer.class)).isZero();
    }

    // ===== 도우미 =====

    private Set<String> allowed(String user, Long universe) {
        Map<String, String> names = registry.current().models().stream()
                .collect(Collectors.toMap(RegisteredModel::id, RegisteredModel::modelName));
        Optional<Set<String>> ids = memberships.restrictions(user, universe).models();
        return ids.map(s -> s.stream().map(names::get).collect(Collectors.toSet()))
                .orElse(Set.copyOf(names.values()));
    }

    private String idOf(String name) {
        return registry.current().models().stream().filter(m -> m.modelName().equals(name)).findFirst().orElseThrow()
                .id();
    }

    // 첫 기동의 Group — Universe 마다 하나, 그 Universe 에 닿고 그 Universe 의 사람이 구성원이다.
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

    private void clearRegistration() {
        jdbc.update("DELETE FROM quring_llm_model");
        jdbc.update("DELETE FROM quring_llm_provider");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('llmProvider', 'llmCallPolicy')");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'llm.%' OR setting_key = ?",
                LlmImport.MODELS_MARK);
        registry.forget();
    }

    private void clear() {
        GroupRows.clear(jdbc);
        TABLES.forEach(t -> jdbc.update("DELETE FROM " + t));
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('llmProvider', 'llmCallPolicy')");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'llm.%'"
                + " OR setting_key LIKE 'webSearch.%' OR setting_key = 'dictation.model' OR setting_key = 'group.firstStart'"
                + " OR setting_key LIKE 'settings.firstImport%'");
        jdbc.update("DELETE FROM quring_audit_log");
    }
}
