package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.SettingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — LLM 설정·agent 설정·채점 기본값은 Semantic Layer version 의 값이다. active main 에서는 못 바꾸고,
 * branch 에서 바꾼 값은 그 branch 로 도는 질의·test 만 받으며 diff 에 서고 merge 로만 main 에 오르고, revert·항목
 * 되돌리기가 그 전 값으로 돌린다. 항목을 비우는 것도 같은 길을 간다 — 비운 항목은 제품 기본값으로 떨어진다.
 * Universe 설정에 있던 값은 기동이 요청 수신을 열기 전에 그 Universe 의 모든 version 으로 옮기고 Universe 설정에서 비운다.
 *
 * LLM 호출 재시도 override(실패 키별 횟수·간격)도 version 의 값이라 같은 길을 가고, 키 단위로 섞이며, 다시 할 수 없는 실패의
 * 키나 범위 밖 값은 거절된다. 옛 단일 횟수(llmRetryCount)와 걷어낸 DB 날짜 형식(promptFormatterDbDate)은 version 칸·반출 파일에 남아 있어도 읽지 않는다.
 * 읽을 수 없는 version 칸은 질의에는 제품 기본값으로 읽히지만, 항목 하나를 바꾸는 저장은 거절되고 칸은 그대로 남는다.
 * 거기서 딴 Branch 에도 그 칸이 저장된 그대로 복사된다.
 *
 * semantic schema 밖 참조를 거부할지도 version 의 값이고, 정하지 않으면 거부다. JSON import 는 그 값을 거부 쪽으로만
 * 옮긴다 — 거부하는 version 을 허용으로 바꾸는 것은 확인을 묻는 설정 화면뿐이다.
 *
 * Rule: SV-I18, UNI-A6, LLM-I13, SL-I69, UNI-I9
 */
@DisplayName("LLM·agent·채점 기본값은 version 의 값이다 — branch 에서 고치고 merge 로 main 에 오른다")
class VersionSettingsOnVersionAxisTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private VersionSettingService versionSettingService;
    @Autowired private SettingService settingService;
    @Autowired private UniverseConfigRepository universeConfigRepository;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private LayerVersionRepository layerVersionRepository;
    @Autowired private SeedLoader seedLoader;

    private static final Integer DB_CONN_ID = 1;

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("semantic schema 밖 거부는 version 값이다 — 정하지 않으면 거부, branch 에서 끄면 그 branch 만 허용이다")
    void rejectOutsideSemanticSchema_isAVersionValue_thatDefaultsToReject() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "rej-" + suffix(), "s", "tester");

        assertThat(versionSettingService.rejectsOutsideSemanticSchema(mainVersionId)).as("정하지 않은 version").isTrue();
        assertThat(versionSettingService.rejectsOutsideSemanticSchema(null)).as("version 을 모름").isTrue();
        assertThat(SettingService.productDefaults().values()).containsEntry("rejectOutsideSemanticSchema", true);

        versionSettingService.patch(branch.getVersionId(), patch("rejectOutsideSemanticSchema", false));

        assertThat(versionSettingService.rejectsOutsideSemanticSchema(branch.getVersionId())).isFalse();
        assertThat(versionSettingService.rejectsOutsideSemanticSchema(mainVersionId)).isTrue();
        assertThat(settingService.loadSettingOfUniverse(universeId, branch.getVersionId())
                .getRejectOutsideSemanticSchema()).isFalse();
    }

    @Test
    @DisplayName("JSON import 는 거부하는 version 을 허용으로 바꾸지 못하고, 이미 허용인 version 은 허용으로 둔다")
    void importSettings_neverSwitchesARefusingVersionToAllow() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "ri-" + suffix(), "i", "tester");

        List<String> warnings = new ArrayList<>();
        versionSettingService.importSettings(branch.getVersionId(),
                Map.of("rejectOutsideSemanticSchema", false, "tableTopK", 9), warnings);

        assertThat(versionSettingService.rejectsOutsideSemanticSchema(branch.getVersionId())).isTrue();
        assertThat(versionSettingService.export(branch.getVersionId())).containsEntry("tableTopK", 9);
        assertThat(warnings).anyMatch(w -> w.contains("rejectOutsideSemanticSchema"));

        versionSettingService.patch(branch.getVersionId(), patch("rejectOutsideSemanticSchema", false));
        warnings.clear();
        versionSettingService.importSettings(branch.getVersionId(),
                Map.of("rejectOutsideSemanticSchema", false), warnings);
        assertThat(versionSettingService.rejectsOutsideSemanticSchema(branch.getVersionId())).isFalse();
        assertThat(warnings).isEmpty();

        versionSettingService.importSettings(branch.getVersionId(),
                Map.of("rejectOutsideSemanticSchema", true), warnings);
        assertThat(versionSettingService.rejectsOutsideSemanticSchema(branch.getVersionId())).isTrue();
    }

    @Test
    @DisplayName("main 에서 값을 바꾸면 거절, 같은 값을 다시 보내는 것은 통과한다")
    void mainRefusesAChange_butNotAnUnchangedValue() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();

        assertThatThrownBy(() -> versionSettingService.patch(mainVersionId, patch("expressionTopK", 7)))
                .isInstanceOf(BusinessException.class);
        assertThat(versionSettingService.patch(mainVersionId, patch("expressionTopK", null))).isFalse();
    }

    @Test
    @DisplayName("branch 에서 바꾼 값은 그 branch 만 보고, diff 에 서고, merge 뒤에 main 이 받고 revert 가 되돌린다")
    void branchEdit_isIsolated_thenMerged_thenReverted() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "set-" + suffix(), "s", "tester");

        versionSettingService.patch(branch.getVersionId(), patch("expressionTopK", 7));
        versionSettingService.patch(branch.getVersionId(), patch("evalGlobalTolerance", 0.5));

        assertThat(settingService.resolveExpressionTopK(mainVersionId))
                .isEqualTo(SettingService.SEMANTIC_RETRIEVAL_DEFAULT_TOP_K);
        assertThat(settingService.resolveExpressionTopK(branch.getVersionId())).isEqualTo(7);

        List<DiffEntry> settings = settingEntries(mainVersionId, branch.getVersionId());
        assertThat(settings).extracting(DiffEntry::getName)
                .containsExactlyInAnyOrder("expressionTopK", "evalGlobalTolerance");
        assertThat(settings).allSatisfy(e -> assertThat(e.getStatus()).isEqualTo(DiffStatus.ADDED));

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());
        assertThat(settingService.loadSettingOfUniverse(universeId).getEvalGlobalTolerance()).isEqualTo(0.5);
        assertThat(settingService.resolveExpressionTopK(newMain.getVersionId())).isEqualTo(7);

        versionService.revertMain("tester", mainVersionId);
        assertThat((Object) settingService.loadSettingOfUniverse(universeId).getEvalGlobalTolerance()).isNotEqualTo(0.5);
    }

    @Test
    @DisplayName("branch 에서 항목을 비우면 DELETED 로 서고, merge 뒤 main 은 제품 기본값으로 떨어진다")
    void clearingAValue_rides_asDeleted() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion setter = versionService.createBranchForUniverse(universeId, "a-" + suffix(), "a", "tester");
        versionSettingService.patch(setter.getVersionId(), patch("tableTopK", 9));
        LayerVersion withK = mergeService.merge("tester", setter.getVersionId());

        LayerVersion clearer = versionService.createBranchForUniverse(universeId, "b-" + suffix(), "b", "tester");
        versionSettingService.patch(clearer.getVersionId(), patch("tableTopK", null));
        assertThat(settingEntries(withK.getVersionId(), clearer.getVersionId()))
                .singleElement().satisfies(e -> assertThat(e.getStatus()).isEqualTo(DiffStatus.DELETED));

        LayerVersion cleared = mergeService.merge("tester", clearer.getVersionId());
        assertThat(settingService.resolveTableTopK(cleared.getVersionId()))
                .isEqualTo(SettingService.SEMANTIC_RETRIEVAL_DEFAULT_TABLE_TOP_K);
    }

    @Test
    @DisplayName("설정 항목 되돌리기는 그 항목을 main 의 값으로 돌리고 diff 에서 지운다")
    void discardingASettingEdit_restoresMainsValue() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        Integer mainTopK = settingService.loadSettingOfUniverse(universeId).getTableTopK();
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "dc-" + suffix(), "d", "tester");
        versionSettingService.patch(branch.getVersionId(), patch("tableTopK", Integer.valueOf(9).equals(mainTopK) ? 8 : 9));
        String key = settingEntries(mainVersionId, branch.getVersionId()).get(0).getEntryKey();

        versionService.discardBranchChanges("tester", branch.getVersionId(), List.of(key));

        assertThat(settingService.loadSettingOfUniverse(universeId, branch.getVersionId()).getTableTopK())
                .isEqualTo(mainTopK);
        assertThat(settingEntries(mainVersionId, branch.getVersionId())).isEmpty();
    }

    @Test
    @DisplayName("Universe 설정에 있던 값은 모든 version 으로 옮겨지고 Universe 설정에서 비워진다")
    void legacyUniverseValues_moveToEveryVersion() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "lg-" + suffix(), "l", "tester");
        UniverseConfig row = universeConfigRepository.findById(universeId)
                .orElseGet(() -> UniverseConfig.builder().universeId(universeId).build());
        row.setTableTopK(12);
        row.setExpressionTopK(11);
        row.setEvalRetentionMaxRuns(7);
        universeConfigRepository.saveAndFlush(row);

        versionSettingService.migrateLegacy(universeId);

        for (Long versionId : List.of(mainVersionId, branch.getVersionId())) {
            assertThat(settingService.loadSettingOfUniverse(universeId, versionId).getTableTopK()).isEqualTo(12);
            assertThat(settingService.resolveExpressionTopK(versionId)).isEqualTo(11);
        }
        UniverseConfig after = universeConfigRepository.findById(universeId).orElseThrow();
        assertThat(after.getTableTopK()).isNull();
        assertThat(after.getExpressionTopK()).isNull();
        assertThat(after.getEvalRetentionMaxRuns()).as("version 항목이 아닌 값은 Universe 에 남는다").isEqualTo(7);
    }

    @Test
    @DisplayName("Universe 설정의 칸 중 version 항목인 것은 하나도 빠짐없이 옮겨지고 비워진다")
    void everyLegacyUniverseValue_isMovedAndCleared() throws IllegalAccessException {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        UniverseConfig row = universeConfigRepository.findById(universeId)
                .orElseGet(() -> UniverseConfig.builder().universeId(universeId).build());
        // 이행 대상 표가 아니라 UniverseConfig 의 칸 이름에서 고른다 — 표에서 빠진 칸도 여기 잡힌다.
        Map<String, Object> set = new TreeMap<>();
        List<Field> fields = new ArrayList<>();
        for (Field field : UniverseConfig.class.getDeclaredFields()) {
            if (!VersionSettingService.KEYS.contains(field.getName())) continue;
            Object value = sampleOf(field.getType());
            field.setAccessible(true);
            field.set(row, value);
            set.put(field.getName(), value);
            fields.add(field);
        }
        assertThat(set).isNotEmpty();
        universeConfigRepository.saveAndFlush(row);

        versionSettingService.migrateLegacy(universeId);

        Map<String, String> moved = versionSettingService.snapshot(mainVersionId);
        assertThat(moved).containsOnlyKeys(set.keySet());
        set.forEach((key, value) -> assertThat(moved.get(key)).as(key).isEqualTo(String.valueOf(value)));
        UniverseConfig after = universeConfigRepository.findById(universeId).orElseThrow();
        for (Field field : fields) {
            assertThat(field.get(after)).as(field.getName()).isNull();
        }
        assertThat(versionSettingService.hasLegacy(universeId)).isFalse();
    }

    private static Object sampleOf(Class<?> type) {
        if (type == String.class) return "legacy";
        if (type == Integer.class) return 7;
        if (type == Long.class) return 7L;
        if (type == Double.class) return 0.5;
        if (type == Boolean.class) return true;
        throw new IllegalArgumentException("sample 없는 형: " + type);
    }

    @Test
    @DisplayName("Universe 설정의 값은 요청 수신이 열리기 전의 기동 이관(ApplicationRunner)이 옮긴다")
    void legacyUniverseValues_moveBeforeRequestsAreServed() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        UniverseConfig row = universeConfigRepository.findById(universeId)
                .orElseGet(() -> UniverseConfig.builder().universeId(universeId).build());
        row.setTableTopK(12);
        universeConfigRepository.saveAndFlush(row);

        // 요청 수신을 연 뒤의 맞추기 스레드가 아니라 readiness 앞의 runner 여야 한다.
        assertThat(seedLoader).isInstanceOf(ApplicationRunner.class);
        seedLoader.run(new DefaultApplicationArguments());

        assertThat(settingService.loadSettingOfUniverse(universeId, mainVersionId).getTableTopK()).isEqualTo(12);
        assertThat(universeConfigRepository.findById(universeId).orElseThrow().getTableTopK()).isNull();
    }

    @Test
    @DisplayName("옛 llmRetryCount·promptFormatterDbDate·llmModelName 은 version 칸에 남아 있어도, 반출 파일에 실려 와도 읽지 않는다")
    void retiredKeys_areNeitherReadNorImported() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "rl-" + suffix(), "r", "tester");
        layerVersionRepository.writeSettings(branch.getVersionId(),
                "{\"llmRetryCount\":0,\"promptFormatterDbDate\":\"yyyy-MM-dd\",\"llmModelName\":\"m\",\"expressionTopK\":7}");

        assertThat(versionSettingService.snapshot(branch.getVersionId())).containsOnlyKeys("expressionTopK");

        List<String> warnings = new ArrayList<>();
        versionSettingService.importSettings(branch.getVersionId(),
                Map.of("llmRetryCount", 0, "promptFormatterDbDate", "yyyy-MM-dd", "llmModelName", "m", "tableTopK", 9), warnings);
        assertThat(warnings).isEmpty();
        assertThat(versionSettingService.export(branch.getVersionId())).containsOnlyKeys("tableTopK");
    }

    @Test
    @DisplayName("읽을 수 없는 version 칸은 기본값으로 읽히지만, 항목 하나의 저장이 그 칸을 덮어쓰지 않는다")
    void unreadableCell_isReadAsDefaults_butNotOverwrittenByAPatch() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "ur-" + suffix(), "u", "tester");
        String broken = "{\"effortPresetDefault\":\"low\",\"expressionTopK\":";
        layerVersionRepository.writeSettings(branch.getVersionId(), broken);

        assertThat(versionSettingService.read(branch.getVersionId())).isEmpty();
        assertThatThrownBy(() -> versionSettingService.patch(branch.getVersionId(), patch("tableTopK", 9)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(layerVersionRepository.settingsOf(branch.getVersionId())).isEqualTo(broken);
    }

    @Test
    @DisplayName("읽을 수 없는 main 의 version 칸은 거기서 딴 Branch 에 그대로 복사된다 — 빈 칸으로 바뀌어 덮어쓰기 거절을 지나지 않는다")
    void unreadableCell_isForkedAsStored() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long mainVersionId = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        String broken = "{\"effortPresetDefault\":\"low\",\"expressionTopK\":";
        layerVersionRepository.writeSettings(mainVersionId, broken);

        LayerVersion branch = versionService.createBranchForUniverse(universeId, "uf-" + suffix(), "u", "tester");

        assertThat(layerVersionRepository.settingsOf(branch.getVersionId())).isEqualTo(broken);
        assertThatThrownBy(() -> versionSettingService.patch(branch.getVersionId(), patch("tableTopK", 9)))
                .isInstanceOf(IllegalStateException.class);
    }

    private List<DiffEntry> settingEntries(Long from, Long to) {
        return versionService.diffVersions(from, to).getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.SETTING)
                .toList();
    }

    private ObjectNode patch(String key, Object value) {
        ObjectNode node = objectMapper.createObjectNode();
        node.set(key, objectMapper.valueToTree(value));
        return node;
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId("tester").userPwd("x").userNm("tester").build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
