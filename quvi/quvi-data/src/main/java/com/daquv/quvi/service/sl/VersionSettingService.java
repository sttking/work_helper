package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.config.QuviSettingDefaults;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.dto.setting.FormerSettingKeys;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.migration.boot.StartupCorrections;
import com.daquv.quvi.migration.boot.VersionSettingColumnMigration;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.agent.NodeOverrideChoices;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Semantic Layer version 에 사는 설정 — agent 설정·채점 기본값. 바꿔 가며 test 로 견주는 값이라 branch 에서
 * 고치고 PR 로 main 에 오른다. 같은 Universe 의 나머지 설정(운영 값·권한·배포 인프라)은 {@link UniverseConfigService} 에 있다.
 *
 * <p>version 행의 컬럼 하나에 정한 항목만 담은 JSON 으로 둔다 — 없는 항목은 제품 기본값으로 떨어진다.
 * diff 항목 하나는 설정 항목 하나다(이름 = {@link #KEYS} 의 키).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VersionSettingService {

    // 옛 text_store(VERSION_SETTING) 칸의 fieldName — 옮기기 전 배포에 남은 키라 바꾸지 않는다.
    public static final String LEGACY_FIELD = "body";
    // 칸(VARCHAR(4000))은 byte 로 잰다 — 바이트 길이 의미의 DBMS 에서 한글은 한 글자에 3바이트다.
    public static final int MAX_JSON_BYTES = 4000;
    public static final String REJECT_OUTSIDE_SEMANTIC_SCHEMA = "rejectOutsideSemanticSchema";
    /** diff 항목의 유일한 칸. */
    public static final String VALUE = "value";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    // 순서가 diff 화면과 반출 양식의 순서다. 키는 Setting 의 JSON 이름이라 화면·patch·반출이 같은 이름을 쓴다.
    private static final Map<String, Function<Setting, Object>> FIELDS = new LinkedHashMap<>();

    static {
        FIELDS.put("effortPresetEnabled", Setting::getEffortPresetEnabled);
        FIELDS.put("effortPresetDefault", Setting::getEffortPresetDefault);
        FIELDS.put("agentContextEnabled", Setting::getAgentContextEnabled);
        FIELDS.put("quviBotMaxOverflowRecovery", Setting::getQuviBotMaxOverflowRecovery);
        FIELDS.put("expressionTopK", Setting::getExpressionTopK);
        FIELDS.put("tableTopK", Setting::getTableTopK);
        FIELDS.put(REJECT_OUTSIDE_SEMANTIC_SCHEMA, Setting::getRejectOutsideSemanticSchema);
        FIELDS.put("evalGlobalTolerance", Setting::getEvalGlobalTolerance);
        FIELDS.put("evalGlobalIgnoreRowOrder", Setting::getEvalGlobalIgnoreRowOrder);
        FIELDS.put("evalGlobalIgnoreColumnOrder", Setting::getEvalGlobalIgnoreColumnOrder);
        FIELDS.put("evalGlobalAllowExtraColumn", Setting::getEvalGlobalAllowExtraColumn);
        FIELDS.put("evalGlobalAllowWiderRange", Setting::getEvalGlobalAllowWiderRange);
        FIELDS.put("evalGlobalCodeLabelEquivalent", Setting::getEvalGlobalCodeLabelEquivalent);
        FIELDS.put("evalGlobalMaxNl2sqlTimeMs", Setting::getEvalGlobalMaxNl2sqlTimeMs);
        FIELDS.put("evalGlobalMaxSqlExecTimeMs", Setting::getEvalGlobalMaxSqlExecTimeMs);
        FIELDS.put("evalGlobalMaxTotalToolCalls", Setting::getEvalGlobalMaxTotalToolCalls);
    }

    public static final Set<String> KEYS = FIELDS.keySet();

    // 더 읽지 않는 옛 항목 — 저장된 칸·반출 파일에 남아 있어도 조용히 버린다. 모델 호출 설정은 quvi-data 가 모델을 부르지 않아
    // 읽는 자리가 없고, promptFormatterDbDate·nl2sqlEvalMaxBatch(옛 nl2sqlTestMaxBatch)도 읽는 자리가 없어 걷어냈다.
    private static final Set<String> RETIRED_KEYS = Set.of("llmRetryCount", "promptFormatterDbDate",
            "llmModelType", "llmModelName", "llmUrl", "llmTemperature", "llmMaxTokens", "llmTopP", "llmTopK",
            "llmThinkingBudget", "llmVerbosity", "llmEffort", "llmParallelToolCalls", "llmRetries", "llmRetryBaseDelayMs",
            "llmRetryMaxDelayMs", "nl2sqlEvalMaxBatch", "nl2sqlTestMaxBatch");

    private final TextStoreService textStoreService;
    private final LayerVersionRepository layerVersionRepository;
    private final UniverseConfigRepository universeConfigRepository;
    private final VersionWriteGuard versionWriteGuard;
    private final StartupCorrections startupCorrections;

    // ===== 읽기 =====

    /**
     * {@code setting} 의 version 항목을 그 version 의 값으로 갈아 끼운다 — 그 version 이 정하지 않은 항목은 비운다(제품
     * 기본값으로 떨어진다). 나머지 항목은 건드리지 않는다.
     *
     * @param versionId null 이면 version 항목을 전부 비운다 — version 이 없는 Universe 는 없으므로(I7) 호출자 실수다
     */
    @Transactional(readOnly = true)
    public void overlay(Setting setting, Long versionId) {
        ObjectNode cleared = MAPPER.createObjectNode();
        KEYS.forEach(cleared::putNull);
        setting.mergeScalarFields(cleared);
        if (versionId != null) {
            setting.mergeScalarFields(read(versionId));
        }
    }

    /** 그 version 이 정한 항목만. 없으면 빈 객체. */
    @Transactional(readOnly = true)
    public ObjectNode read(Long versionId) {
        return read(versionId, false);
    }

    /** 계약: {@code forWrite} 면 읽을 수 없는 칸에서 던진다 — 쓰기는 읽은 객체 전체를 다시 쓴다. */
    private ObjectNode read(Long versionId, boolean forWrite) {
        String json = layerVersionRepository.settingsOf(versionId);
        if (json == null || json.isBlank()) {
            return MAPPER.createObjectNode();
        }
        Exception cause = null;
        try {
            if (MAPPER.readTree(json) instanceof ObjectNode object) return normalized(FormerSettingKeys.currentObject(object));
        } catch (Exception e) {
            cause = e;
        }
        // 빈 객체에 항목 하나를 더해 쓰면 그 version 의 나머지 설정이 제품 기본값으로 지워진다.
        if (forWrite) {
            throw new IllegalStateException(
                    "stored version settings are unreadable; refusing to overwrite them: versionId=" + versionId, cause);
        }
        // 한 칸이 깨졌다고 그 version 으로 도는 질의 전체가 서면 안 된다 — 제품 기본값으로 돈다.
        log.warn("[VersionSetting] versionId={} 를 읽지 못해 제품 기본값으로 떨어진다: {}", versionId,
                cause == null ? "not a JSON object" : cause.getMessage());
        return MAPPER.createObjectNode();
    }

    /**
     * 그 version 이 semantic schema 밖을 짚은 문장을 거부하는가. 정하지 않았거나 version 을 모르면 제품 기본값(거부)이다 —
     * 끄는 쪽만 명시적이어야 한다.
     */
    @Transactional(readOnly = true)
    public boolean rejectsOutsideSemanticSchema(Long versionId) {
        if (versionId == null) {
            return QuviSettingDefaults.REJECT_OUTSIDE_SEMANTIC_SCHEMA;
        }
        JsonNode value = read(versionId).get(REJECT_OUTSIDE_SEMANTIC_SCHEMA);
        return value == null || !value.isBoolean() ? QuviSettingDefaults.REJECT_OUTSIDE_SEMANTIC_SCHEMA : value.asBoolean();
    }

    /** 그 version 이 속한 Universe. 없는 version 이면 null. */
    @Transactional(readOnly = true)
    public Long universeOf(Long versionId) {
        return versionId == null ? null
                : layerVersionRepository.findById(versionId).map(LayerVersion::getUniverseId).orElse(null);
    }

    // ===== 쓰기 =====

    /**
     * {@code incoming} 의 version 항목을 그 version 에 쓴다(키가 있고 값이 null 이면 그 항목을 지운다). 다른 항목은 무시한다.
     * 값이 지금과 같으면 쓰지 않고 게이트도 타지 않는다 — 화면이 바꾸지 않은 칸까지 함께 보내도 main 에서 저장이 된다.
     *
     * @return 바뀐 것이 있었나
     */
    @Transactional
    public boolean patch(Long versionId, JsonNode incoming) {
        if (incoming == null || !incoming.isObject()) return false;
        ObjectNode mine = MAPPER.createObjectNode();
        incoming.fields().forEachRemaining(e -> {
            if (KEYS.contains(e.getKey())) mine.set(e.getKey(), e.getValue());
        });
        if (mine.isEmpty()) return false;
        requireWellTyped(mine);
        // 모르는 Effort Preset 을 기본으로 두면 그 version 으로 도는 질문마다 아무 Effort Preset 도 걸리지 않는데 화면은 걸린 것으로 말한다.
        JsonNode preset = mine.get("effortPresetDefault");
        if (preset != null && preset.isTextual() && !preset.asText().isEmpty()
                && !NodeOverrideChoices.EFFORT_PRESETS.contains(preset.asText())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "effortPresetDefault must be one of " + String.join(", ", NodeOverrideChoices.EFFORT_PRESETS));
        }
        ObjectNode current = read(versionId, true);
        Setting next = Setting.builder().build();
        next.mergeScalarFields(current);
        next.mergeScalarFields(mine);
        ObjectNode values = valuesOf(next);
        if (values.equals(current)) return false;
        versionWriteGuard.rejectIfNotWritable(versionId);
        write(versionId, values);
        return true;
    }

    /** 칸의 형과 안 맞는 값을 든 patch 는 받지 않는다 — 0·false 로 바뀌어 저장되면 한참 뒤 호출 실패로 드러난다. */
    public static void requireWellTyped(JsonNode incoming) {
        List<String> malformed = Setting.malformedScalarKeys(incoming);
        if (!malformed.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "값의 형식이 올바르지 않습니다: " + String.join(", ", malformed));
        }
    }

    /**
     * 설치 흐름이 쓴다 — 게이트는 호출자가 이미 탔다(설치 branch). {@code setting} 의 version 항목 전부를 그 version 의 값으로 둔다.
     */
    @Transactional
    public void replace(Long versionId, Setting setting) {
        write(versionId, valuesOf(setting));
    }

    private void write(Long versionId, ObjectNode values) {
        if (values.isEmpty()) {
            layerVersionRepository.writeSettings(versionId, null);
            return;
        }
        String json;
        try {
            json = MAPPER.writeValueAsString(values);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("version 설정 직렬화 실패: versionId=" + versionId, e);
        }
        if (Utf8Text.exceedsBytes(json, MAX_JSON_BYTES)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Version 설정이 너무 깁니다. LLM URL·모델 이름 같은 긴 값을 줄여 주세요.");
        }
        layerVersionRepository.writeSettings(versionId, json);
    }

    // ===== version lifecycle =====

    @Transactional
    public void forkToScope(Long fromVersionId, Long toVersionId) {
        // 읽어서 다시 쓰지 않고 저장된 칸 그대로 복사한다 — 읽기는 읽을 수 없는 칸을 빈 객체로 돌려주므로, 다시 쓰면 그 칸이
        // 새 version 에서 지워지고 그 뒤 merge 의 쓰기 거절도 빈 칸을 읽을 수 있는 칸으로 보고 지나간다.
        layerVersionRepository.writeSettings(toVersionId, layerVersionRepository.settingsOf(fromVersionId));
    }

    /** 행과 함께 가는 컬럼 말고, 칸보다 길어 옮기지 못하고 남은 옛 text_store 칸을 지운다. */
    @Transactional
    public void deleteByScope(Long versionId) {
        layerVersionRepository.writeSettings(versionId, null);
        textStoreService.deleteByEntity(TextStoreEntityType.VERSION_SETTING, String.valueOf(versionId));
    }

    // ===== diff =====

    /** 그 version 이 정한 항목 — 키 → 화면에 보일 값. */
    @Transactional(readOnly = true)
    public Map<String, String> snapshot(Long versionId) {
        Map<String, String> out = new TreeMap<>();
        read(versionId).fields().forEachRemaining(e -> out.put(e.getKey(),
                e.getValue().isValueNode() ? e.getValue().asText() : e.getValue().toString()));
        return out;
    }

    /**
     * merge·되돌리기·rebase 가 대상 version 에 직접 쓴다 — 값은 diff 의 문자열이 아니라 {@code sourceVersionId} 의 같은
     * 항목에서 읽는다. rebase 에서 ours 를 고른 항목은 변경 목록이 비어 온다.
     */
    @Transactional
    public void applyDiff(DiffEntry entry, Long targetVersionId, Long sourceVersionId) {
        String key = entry.getName();
        ObjectNode target = read(targetVersionId, true);
        if (entry.getStatus() == DiffStatus.DELETED) {
            target.remove(key);
        } else {
            if (entry.getChanges() == null || entry.getChanges().stream().noneMatch(c -> VALUE.equals(c.getField()))) {
                return;
            }
            JsonNode value = sourceVersionId == null ? null : read(sourceVersionId).get(key);
            if (value == null) {
                log.warn("[VersionSetting] diff 원본이 없다 — 건너뛴다: key={}, sourceVersionId={}", key, sourceVersionId);
                return;
            }
            target.set(key, value);
        }
        write(targetVersionId, target);
    }

    // ===== export / import =====

    /** SL export 의 {@code settings} 블록. */
    @Transactional(readOnly = true)
    public Map<String, Object> export(Long versionId) {
        return MAPPER.convertValue(read(versionId), new TypeReference<LinkedHashMap<String, Object>>() {});
    }

    /**
     * {@link #export} 의 모양으로 그 version 의 설정을 통째로 바꾼다 — 블록에 없는 항목은 제품 기본값으로 돌아간다. 모르는
     * 키는 건너뛰고 {@code warnings} 에 적는다. 쓰기 게이트는 호출자(import)가 이미 탔다.
     *
     * @return 바뀐 항목 수
     */
    @Transactional
    public int importSettings(Long versionId, Map<String, Object> block, List<String> warnings) {
        ObjectNode incoming = MAPPER.createObjectNode();
        block.forEach((former, value) -> {
            // 옛 키(agentTest…)로 내보낸 파일도 읽는다 — 새 키가 함께 있으면 새 키가 이긴다.
            String key = FormerSettingKeys.current(former);
            if (KEYS.contains(key)) {
                if (key.equals(former) || !block.containsKey(key)) {
                    incoming.set(key, MAPPER.valueToTree(value));
                }
            } else if (!RETIRED_KEYS.contains(key)) {
                warnings.add("settings: 모르는 항목 '" + key + "' — 건너뜀");
            }
        });
        // 칸의 형과 안 맞는 값은 0·false 로 바꿔 쓰지 않고 그 항목만 건너뛴다 — 한 칸의 오타가 파일 전체를 버리지 않는다.
        for (String key : Setting.malformedScalarKeys(incoming)) {
            warnings.add("settings: '" + key + "' 의 값 형식이 맞지 않음 — 건너뜀");
            incoming.remove(key);
        }
        ObjectNode current = read(versionId);
        // 허용으로 바꾸는 것은 경고를 보이고 확인을 받는 설정 화면과 확인 카드만 한다 — 파일은 거부 쪽으로만 옮기고, 허용은
        // 그 version 이 이미 허용일 때만 남는다.
        JsonNode reject = incoming.get(REJECT_OUTSIDE_SEMANTIC_SCHEMA);
        JsonNode currentReject = current.path(REJECT_OUTSIDE_SEMANTIC_SCHEMA);
        boolean currentlyAllows = currentReject.isBoolean() && !currentReject.asBoolean();
        if (reject != null && reject.isBoolean() && !reject.asBoolean() && !currentlyAllows) {
            warnings.add("settings: '" + REJECT_OUTSIDE_SEMANTIC_SCHEMA
                    + "' 의 허용은 설정 화면이나 확인 카드에서만 바꿀 수 있음 — 거부로 둠");
            if (currentReject.isBoolean()) {
                incoming.set(REJECT_OUTSIDE_SEMANTIC_SCHEMA, currentReject);
            } else {
                incoming.remove(REJECT_OUTSIDE_SEMANTIC_SCHEMA);
            }
        }
        Setting next = Setting.builder().build();
        next.mergeScalarFields(incoming);
        ObjectNode values = valuesOf(next);
        Set<String> touched = new HashSet<>();
        current.fieldNames().forEachRemaining(touched::add);
        values.fieldNames().forEachRemaining(touched::add);
        int changed = (int) touched.stream().filter(k -> !Objects.equals(current.get(k), values.get(k))).count();
        if (changed > 0) write(versionId, values);
        return changed;
    }

    // ===== 이행 =====

    /** Universe 설정에 옮길 version 항목이 남았는가 — version 이 아직 없어도 참이다(그때 {@link #migrateLegacy} 는 옮기지 않는다). */
    @Transactional(readOnly = true)
    public boolean hasLegacy(Long universeId) {
        return universeConfigRepository.findById(universeId)
                .map(row -> !legacyOf(row).isEmpty())
                .orElse(false);
    }

    /**
     * Universe 설정에 있던 version 항목을 그 Universe 의 <b>모든</b> version(지난 main 커밋 포함 — revert 의 대상이다)으로
     * 옮기고 Universe 설정에서 비운다. 이미 자기 칸이 있는 version 은 건너뛴다. version 이 아직 없으면 옮기지 않는다. 멱등.
     *
     * <p>함정: version 설정을 text_store 에서 version 행으로 옮기는 기동 보정이 끝나기 전에는 돌지 않는다 — 그 전에는 모든 version 의
     * 칸이 비어 보여 옛 설정 위에 Universe 설정을 쓰고, 쓴 칸이 서면 그 보정이 그 version 을 건너뛴다.
     */
    @Transactional
    public void migrateLegacy(Long universeId) {
        if (!startupCorrections.done(VersionSettingColumnMigration.MARKER_ID)) {
            log.warn("[VersionSetting] version 설정을 아직 version 행으로 옮기지 못해 Universe 설정의 이행을 미룬다 (universeId={})",
                    universeId);
            return;
        }
        UniverseConfig row = universeConfigRepository.findById(universeId).orElse(null);
        if (row == null) return;
        ObjectNode legacy = legacyOf(row);
        if (legacy.isEmpty()) return;
        List<LayerVersion> versions = layerVersionRepository.findByUniverseIdOrderByVersionDesc(universeId);
        if (versions.isEmpty()) return;
        for (LayerVersion v : versions) {
            if (layerVersionRepository.settingsOf(v.getVersionId()) == null) {
                write(v.getVersionId(), legacy);
            }
        }
        clearLegacy(row);
        universeConfigRepository.save(row);
        log.info("[VersionSetting] Universe 설정 {}항목을 version {}개로 옮겼다 (universeId={})",
                legacy.size(), versions.size(), universeId);
    }

    // Universe 설정에서 옮겨 올 칸 — FIELDS 의 부분집합이다(재시도 override·semantic schema 밖 거부는 version 에만 있다).
    // 읽기와 비우기가 한 줄에 있어 한쪽만 고칠 수 없다. UniverseConfig 의 이 칸들을 걷어내는 changeset 과 함께 이 표와
    // hasLegacy·migrateLegacy 를 지운다.
    private static final Map<String, LegacyField> LEGACY = new LinkedHashMap<>();

    static {
        legacy("agentContextEnabled", UniverseConfig::getAgentContextEnabled, UniverseConfig::setAgentContextEnabled);
        legacy("quviBotMaxOverflowRecovery",
                UniverseConfig::getQuviBotMaxOverflowRecovery, UniverseConfig::setQuviBotMaxOverflowRecovery);
        legacy("expressionTopK", UniverseConfig::getExpressionTopK, UniverseConfig::setExpressionTopK);
        legacy("tableTopK", UniverseConfig::getTableTopK, UniverseConfig::setTableTopK);
        legacy("evalGlobalTolerance",
                UniverseConfig::getEvalGlobalTolerance, UniverseConfig::setEvalGlobalTolerance);
        legacy("evalGlobalIgnoreRowOrder",
                UniverseConfig::getEvalGlobalIgnoreRowOrder, UniverseConfig::setEvalGlobalIgnoreRowOrder);
        legacy("evalGlobalIgnoreColumnOrder",
                UniverseConfig::getEvalGlobalIgnoreColumnOrder, UniverseConfig::setEvalGlobalIgnoreColumnOrder);
        legacy("evalGlobalAllowExtraColumn",
                UniverseConfig::getEvalGlobalAllowExtraColumn, UniverseConfig::setEvalGlobalAllowExtraColumn);
        legacy("evalGlobalAllowWiderRange",
                UniverseConfig::getEvalGlobalAllowWiderRange, UniverseConfig::setEvalGlobalAllowWiderRange);
        legacy("evalGlobalCodeLabelEquivalent",
                UniverseConfig::getEvalGlobalCodeLabelEquivalent, UniverseConfig::setEvalGlobalCodeLabelEquivalent);
        legacy("evalGlobalMaxNl2sqlTimeMs",
                UniverseConfig::getEvalGlobalMaxNl2sqlTimeMs, UniverseConfig::setEvalGlobalMaxNl2sqlTimeMs);
        legacy("evalGlobalMaxSqlExecTimeMs",
                UniverseConfig::getEvalGlobalMaxSqlExecTimeMs, UniverseConfig::setEvalGlobalMaxSqlExecTimeMs);
        legacy("evalGlobalMaxTotalToolCalls",
                UniverseConfig::getEvalGlobalMaxTotalToolCalls, UniverseConfig::setEvalGlobalMaxTotalToolCalls);
    }

    private record LegacyField(Function<UniverseConfig, ?> getter, Consumer<UniverseConfig> clear) {}

    private static <T> void legacy(String key, Function<UniverseConfig, T> getter, BiConsumer<UniverseConfig, T> setter) {
        if (!FIELDS.containsKey(key)) throw new IllegalStateException("version 항목이 아닌 이행 대상: " + key);
        LEGACY.put(key, new LegacyField(getter, row -> setter.accept(row, null)));
    }

    private static ObjectNode legacyOf(UniverseConfig row) {
        ObjectNode raw = MAPPER.createObjectNode();
        LEGACY.forEach((key, field) -> {
            Object value = field.getter().apply(row);
            if (value != null) raw.set(key, MAPPER.valueToTree(value));
        });
        return normalized(raw);
    }

    private static void clearLegacy(UniverseConfig row) {
        LEGACY.values().forEach(field -> field.clear().accept(row));
    }

    // ===== 모양 =====

    /** 정한 항목만, Setting 의 type 그대로 — 같은 값이 저장 경로에 따라 다른 JSON 이 되지 않게 한 모양으로 모은다. */
    private static ObjectNode valuesOf(Setting setting) {
        ObjectNode out = MAPPER.createObjectNode();
        FIELDS.forEach((key, getter) -> {
            Object value = getter.apply(setting);
            if (value != null) out.set(key, MAPPER.valueToTree(value));
        });
        return out;
    }

    private static ObjectNode normalized(ObjectNode stored) {
        Setting s = Setting.builder().build();
        s.mergeScalarFields(stored);
        return valuesOf(s);
    }
}
