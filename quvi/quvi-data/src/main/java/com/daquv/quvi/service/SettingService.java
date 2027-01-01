package com.daquv.quvi.service;

import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.service.universe.UniverseConfigService;

import com.daquv.quvi.config.QuviSettingDefaults;
import com.daquv.quvi.dto.setting.SettingDefaults;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.setting.FormerSettingKeys;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 설정 읽기·쓰기의 단일 입구.
 *
 * <p>설정에는 <b>사람 축이 없다</b> — 값은 범위(Universe)와 배포가 나눠 갖고, 사람에게 남은 것은
 * "어느 범위에 서는가" 하나뿐이다. 그래서 여기 메서드가 {@code userId} 를 받는 것은 값을 사람마다
 * 두기 때문이 아니라 그 사람의 범위를 찾기 위해서다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettingService {

    /** web UI 로그인을 정하는 배포 항목 — 저장 뒤 여는 로그인부터 선다(AR-I27, AR-I28). */
    public static final String LOGIN_IDLE_MINUTES = "loginIdleMinutes";
    public static final String LOGIN_CONCURRENT_LIMIT = "loginConcurrentLimit";
    public static final Set<String> LOGIN_KEYS = Set.of(LOGIN_IDLE_MINUTES, LOGIN_CONCURRENT_LIMIT);
    public static final int LOGIN_IDLE_MINUTES_MIN = 5;
    public static final int LOGIN_IDLE_MINUTES_MAX = 1440;

    /** 배포 전체에 걸리는 항목 — 설정 화면의 저장도 확인 카드도 System Admin 만 바꾼다. */
    public static final Set<String> DEPLOYMENT_KEYS = Set.of(LOGIN_IDLE_MINUTES, LOGIN_CONCURRENT_LIMIT);

    private final UserRepository quviUserRepository;
    private final UniverseConfigService universeConfigService;
    private final VersionSettingService versionSettingService;

    /**
     * 배포 기본 범위 — 배정이 빈 사용자가 여기에 선다. 비어 있으면 그 사용자는 좌표 없이 남는다
     * (실패가 아니라 정상값이다 — {@link #universeIdOf}).
     */
    @Value("${quvi.default-universe-id:}")
    private Long defaultUniverseId;

    /**
     * 배포가 정한 기본 범위 — 배정이 빈 사용자가 서는 자리. 해체가 이 값을 물어보는 이유는 이 범위를
     * 지우면 배정 없는 사용자 전원이 갈 곳을 잃는데, 그 상실이 오류로 보이지 않기 때문이다(빈 결과).
     *
     * @return 배포가 안 정했으면 {@code null}
     */
    public Long deploymentDefaultUniverseId() {
        return defaultUniverseId;
    }

    /** 배정된 범위가 있으면 그것, 없으면 배포 기본 범위. 둘 다 없으면 {@code null}. */
    public Long effectiveUniverseId(Long assigned) {
        return assigned != null ? assigned : defaultUniverseId;
    }

    public Long effectiveUniverseId(Setting setting) {
        return effectiveUniverseId(setting == null ? null : setting.getUniverseId());
    }

    /**
     * 이 사용자에게 적용되는 설정 묶음.
     *
     * <p>계약: 반환값을 고쳐 저장해도 남지 않는다 — 쓰기는 {@link #updateSettingFields} 를 쓴다.
     * 배정만 바꾸려면 {@link #assignUniverse}.
     */
    @Transactional(readOnly = true)
    public Setting loadSetting(String userId) {
        return universeConfigService.assemble(userId, universeIdOf(userId));
    }

    /**
     * 같은 묶음이되 LLM·agent·채점 기본값은 그 version 의 값이다 — branch 에서 도는 질의·test 가 쓴다.
     *
     * @param versionId null 이면 {@link #loadSetting(String)} 과 같다(그 사람 범위의 active main)
     */
    @Transactional(readOnly = true)
    public Setting loadSetting(String userId, Long versionId) {
        return universeConfigService.assemble(userId, universeIdOf(userId), versionId);
    }

    /** 설정 화면이 읽는 한 벌 — {@link #loadSetting(String, Long)} 에 채팅 화면 문구를 얹은 것. */
    @Transactional(readOnly = true)
    public Setting loadSettingForEditor(String userId, Long versionId) {
        Long universeId = universeIdOf(userId);
        Setting setting = universeConfigService.assemble(userId, universeId, versionId);
        universeConfigService.overlayScreenTexts(setting, universeId);
        universeConfigService.overlayWebSearch(setting, universeId);
        return setting;
    }

    /** 이 사람의 Universe 에 정한 채팅 화면 문구 — "자리.화면 언어" → 문구. */
    @Transactional(readOnly = true)
    public Map<String, String> chatScreenTexts(String userId) {
        return universeConfigService.screenTexts(universeIdOf(userId));
    }

    /**
     * 그 범위에 적용되는 설정 묶음 — 사람 축 없이 범위만으로 해소한다.
     *
     * <p>{@link #loadSetting} 과의 차이는 기준이다: 저쪽은 "누가 보고 있는가"(그 사람의 범위), 여기는
     * "어느 범위를 보고 있는가". 화면이 지목한 범위의 값을 그려야 하는 읽기 경로가 쓴다 — 그 두 개가
     * 갈리면 한 화면이 두 범위의 값을 섞어 보인다.
     *
     * <p>계약: 반환값은 영속 상태가 아니다({@link #loadSetting} 과 동일).
     */
    @Transactional(readOnly = true)
    public Setting loadSettingOfUniverse(Long universeId) {
        return universeConfigService.assemble(null, universeId);
    }

    /** @param versionId null 이면 그 범위의 active main */
    @Transactional(readOnly = true)
    public Setting loadSettingOfUniverse(Long universeId, Long versionId) {
        return universeConfigService.assemble(null, universeId, versionId);
    }

    /** 이 사용자를 그 범위에 세운다. */
    @Transactional
    public void assignUniverse(String userId, Long universeId) {
        User user = quviUserRepository.findLive(userId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "사용자를 찾을 수 없습니다: " + userId));
        user.assignUniverse(universeId);
        quviUserRepository.save(user);
    }

    /**
     * 항목 patch. 값은 그 사용자의 범위에 쓰이므로 <b>같은 범위를 보는 사람 전원에게 적용된다.</b>
     * 배포 인프라 항목은 범위와 무관하게 배포 전체에 적용된다. LLM·agent·채점 기본값은 {@code versionId} 의
     * version 에 쓰인다 — 그 값을 바꾸는 patch 는 살아 있는 branch(ACTIVE) 에서만 된다.
     *
     * @param versionId null 이면 그 범위의 active main — version 항목을 바꾸지 않는 patch 만 통과한다
     */
    @Transactional
    public Setting updateSettingFields(String userId, JsonNode incoming, Long versionId) {
        Long universeId = universeIdOf(userId);
        if (versionId != null && !Objects.equals(versionSettingService.universeOf(versionId), universeId)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "그 version 은 이 Universe 의 것이 아닙니다.");
        }
        incoming = FormerSettingKeys.current(incoming);
        VersionSettingService.requireWellTyped(incoming);
        requireEvalLimits(incoming);
        requireEvalRunRetention(incoming);
        requireLoginLimits(incoming);
        Long target = versionId != null ? versionId : universeConfigService.mainOf(universeId);
        if (target != null) {
            versionSettingService.patch(target, incoming);
        }
        Setting resolved = universeConfigService.assemble(userId, universeId, target);
        resolved.mergeScalarFields(incoming);
        universeConfigService.writeRange(universeId, resolved);
        universeConfigService.writeDeployment(resolved);
        universeConfigService.writeScreenTexts(universeId, incoming);
        universeConfigService.overlayScreenTexts(resolved, universeId);
        universeConfigService.writeWebSearch(universeId, incoming);
        universeConfigService.overlayWebSearch(resolved, universeId);
        log.info("Setting 업데이트 완료: universeId={}", universeId);
        return resolved;
    }

    // 상한은 자기 값이 없는 Eval Case 전부의 fallback 이라, 0·음수가 저장되면 정답인 case 까지 모두 시간·호출 수 초과로 떨어진다.
    // 개별 Eval Case 화면의 같은 칸과 같이 1 이상만 받는다. 비우기(null)는 "검사하지 않음"이라 받는다.
    // 형 검사(requireWellTyped) 뒤에 불린다 — 값은 정수이거나 정수로 읽히는 글이다.
    static void requireEvalLimits(JsonNode incoming) {
        if (incoming == null) return;
        for (String key : List.of("evalGlobalMaxNl2sqlTimeMs", "evalGlobalMaxSqlExecTimeMs",
                "evalGlobalMaxTotalToolCalls")) {
            JsonNode v = incoming.get(key);
            if (v != null && !v.isNull() && v.asLong(0) < 1) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "Eval 의 시간·Tool 호출 수 상한은 1 이상이어야 합니다: " + key);
            }
        }
    }

    // 보존일수 0 이하는 기준 시각을 지금 이후로, 보존개수 0 은 남길 수를 0 으로 만들어, 다음 실행이 방금 끝난 run 까지 그 Universe 의
    // Eval Run 을 모두 지운다(되돌릴 수 없다). 다른 설정과 달리 0 이 "제한 없음"이 아니다. 비우기(null)는 기본값으로 돌아가 받는다.
    // 형 검사(requireWellTyped) 뒤에 불린다 — 값은 정수이거나 정수로 읽히는 글이다.
    static void requireEvalRunRetention(JsonNode incoming) {
        if (incoming == null) return;
        for (String key : List.of("evalRetentionDays", "evalRetentionMaxRuns")) {
            JsonNode v = incoming.get(key);
            if (v != null && !v.isNull() && v.asLong(0) < 1) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "Eval Run 보존일수·보존개수는 1 이상이어야 합니다: " + key);
            }
        }
    }

    // 5분보다 짧으면 질문을 쓰거나 답을 읽는 사이에 자동 로그아웃 안내가 끼어든다. 비우기(null)는 배포 기본 시간·제한 없음이라 받는다.
    // 형 검사(requireWellTyped) 뒤에 불린다 — 값은 정수이거나 정수로 읽히는 글이다.
    static void requireLoginLimits(JsonNode incoming) {
        if (incoming == null) return;
        JsonNode idle = incoming.get(LOGIN_IDLE_MINUTES);
        if (idle != null && !idle.isNull()
                && (idle.asLong(0) < LOGIN_IDLE_MINUTES_MIN || idle.asLong(0) > LOGIN_IDLE_MINUTES_MAX)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "로그인 자동 종료 시간은 "
                    + LOGIN_IDLE_MINUTES_MIN + "~" + LOGIN_IDLE_MINUTES_MAX + "분이어야 합니다.");
        }
        JsonNode limit = incoming.get(LOGIN_CONCURRENT_LIMIT);
        if (limit != null && !limit.isNull() && limit.asLong(0) < 1) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "계정당 동시 로그인 수는 1 이상이어야 합니다.");
        }
    }

    /**
     * 이 patch 가 web UI 로그인 항목을 바꾸면 그 바뀜을 이전 값과 함께 한 줄로 — Audit Log 의 변경 줄에 싣는다. 요청 본문에는 새 값뿐이다.
     *
     * @return 바꾸는 항목이 없으면 null
     */
    @Transactional(readOnly = true)
    public String loginChangeNote(JsonNode incoming) {
        if (incoming == null) return null;
        StringJoiner note = new StringJoiner(", ");
        noteChange(note, incoming, LOGIN_IDLE_MINUTES,
                universeConfigService.rangeValue(UniverseConfig.DEPLOYMENT_ROW_ID, UniverseConfig::getLoginIdleMinutes));
        noteChange(note, incoming, LOGIN_CONCURRENT_LIMIT,
                universeConfigService.rangeValue(UniverseConfig.DEPLOYMENT_ROW_ID, UniverseConfig::getLoginConcurrentLimit));
        return note.length() == 0 ? null : note.toString();
    }

    private static void noteChange(StringJoiner note, JsonNode incoming, String key, Integer before) {
        JsonNode v = incoming.get(key);
        if (v == null) return;
        String after = v.isNull() ? null : v.asText().trim();
        String was = before == null ? null : before.toString();
        if (!Objects.equals(was, after)) {
            note.add(key + " " + was + " -> " + after);
        }
    }

    /** Setting 이 top-K 를 안 들고 있을 때(null/0) expression retrieval 이 쓰는 상한. */
    public static final int SEMANTIC_RETRIEVAL_DEFAULT_TOP_K = 30;

    /**
     * semantic table retrieval 의 기본 상한. <b>이 값은 테이블 수가 아니라 seed 예산이다</b> — seed 를
     * 순위대로 확장하며 채우므로 이웃이 예산을 함께 먹고, 최종 집합은 {@code K + K/2} 까지 커진다
     * ({@code ClusterExpansion}). 그래서 expression 축(30)보다 높다.
     */
    public static final int SEMANTIC_RETRIEVAL_DEFAULT_TABLE_TOP_K = 50;

    /** 그 version 의 expression top-K — retrieval 을 흉내 내는 도구가 운영과 같은 K 를 쓰도록 같은 자리에서 읽는다. */
    @Transactional(readOnly = true)
    public int resolveExpressionTopK(Long versionId) {
        return resolveTopK(versionId, "expressionTopK", SEMANTIC_RETRIEVAL_DEFAULT_TOP_K);
    }

    @Transactional(readOnly = true)
    public int resolveTableTopK(Long versionId) {
        return resolveTopK(versionId, "tableTopK", SEMANTIC_RETRIEVAL_DEFAULT_TABLE_TOP_K);
    }

    private int resolveTopK(Long versionId, String key, int fallback) {
        int configured = versionId == null ? 0 : versionSettingService.read(versionId).path(key).asInt(0);
        return configured > 0 ? configured : fallback;
    }

    /**
     * 화면이 미지정 칸 옆에 보여 줄 값. 값을 여기서 짓지 않고 런타임이 실제로 읽는 자리
     * ({@link QuviSettingDefaults}·{@link EvalOptions} 의 builder 기본값·top-k 상수)에서 가져온다 —
     * 화면에 따로 적으면 제품 기본값을 고쳐도 화면만 옛 값을 말한다.
     */
    public static SettingDefaults productDefaults() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("effortPresetEnabled", false);
        values.put("quviBotMaxOverflowRecovery", QuviSettingDefaults.QUVI_BOT_MAX_OVERFLOW_RECOVERY);
        values.put("expressionTopK", SEMANTIC_RETRIEVAL_DEFAULT_TOP_K);
        values.put("tableTopK", SEMANTIC_RETRIEVAL_DEFAULT_TABLE_TOP_K);
        values.put(VersionSettingService.REJECT_OUTSIDE_SEMANTIC_SCHEMA, QuviSettingDefaults.REJECT_OUTSIDE_SEMANTIC_SCHEMA);
        values.put("agentContextEnabled", QuviSettingDefaults.AGENT_CONTEXT_ENABLED);
        EvalOptions eval = EvalOptions.builder().build();
        // evalGlobalTolerance 는 숫자 하나가 아니다 — gold 의 열 종류가 정해서(SE-I4) 화면은 설명 문구로 말한다.
        values.put("evalGlobalIgnoreRowOrder", eval.isIgnoreRowOrder());
        values.put("evalGlobalIgnoreColumnOrder", eval.isIgnoreColumnOrder());
        values.put("evalGlobalAllowExtraColumn", eval.isAllowExtraColumn());
        values.put("evalGlobalCodeLabelEquivalent", EvalOptions.DEFAULT_CODE_LABEL_EQUIVALENT);
        // 시간·호출 수 상한은 비면 그 축을 검사하지 않는다(AxisEvaluator) — 대신 설 숫자가 없다.
        // loginIdleMinutes 는 싣지 않는다 — 비면 서는 시간은 web_quvi 배포의 것이라 quvi-data 가 모른다.
        List<String> noLimit = List.of("evalGlobalMaxNl2sqlTimeMs",
                "evalGlobalMaxSqlExecTimeMs", "evalGlobalMaxTotalToolCalls", LOGIN_CONCURRENT_LIMIT);
        return new SettingDefaults(values, noLimit);
    }

    /**
     * 이 사람에게 <b>실제로 배정된</b> 범위. 기본 범위로 메우지 않는다 — 배정이 비었다는 것과
     * 기본 범위에 서 있다는 것은 다른 상태이고, "아직 아무도 이 사람의 범위를 정하지 않았다" 를
     * 물어야 하는 자리는 그 둘을 구분해야 한다.
     *
     * @return 배정이 없으면 {@code null}
     */
    @Transactional(readOnly = true)
    public Long assignedUniverseIdOf(String userId) {
        if (userId == null) {
            return null;
        }
        return quviUserRepository.findLive(userId).map(User::getUniverseId).orElse(null);
    }

    /**
     * 이 사용자가 쓰는 Universe. 범위 축의 해소는 전부 여기를 지난다 — 사용자 산출물(Saved SQL·리포트·
     * 대시보드·session)이 어느 Universe 것인지를 정하는 자리가 하나여야 규칙을 바꿀 때 한 곳만 고친다.
     *
     * <p>계약: <b>{@code null} 을 반환할 수 있다</b> — 배정도 배포 기본 범위도 없는 사용자다. 매핑을
     * 해제한 상태도 여기에 포함되므로(DbSource 를 갈아타는 중) 실패가 아니라 정상값이다. 던지지 않는 것은
     * 쓰기 경로가 그것 때문에 막히면 안 되기 때문이고, 대신 그 행은 축 없이 태어난다.
     */
    @Transactional(readOnly = true)
    public Long universeIdOf(String userId) {
        return effectiveUniverseId(assignedUniverseIdOf(userId));
    }

    /**
     * 같은 해소지만 축 없는 답을 거절한다 — Universe 없이는 할 수 없는 요청의 입구가 쓰고, 읽기도 그중 하나다.
     *
     * <p>사용자 산출물을 만드는 자리는 특히 그렇다: 축 없이 저장된 행은 저장만 되고 쓸 수가 없다: 실행 좌표가 유도되지 않아 돌릴 수 없고,
     * 그 사용자가 나중에 범위를 고르는 순간 목록 조회가 concrete id 로만 훑어 영영 안 보이며,
     * 그때는 지우는 경로도 그 행을 못 잡는다. 저장 성공을 돌려주고 되살릴 수 없는 것을 만드는
     * 것보다 입구에서 거절하는 편이 낫다.
     */
    @Transactional(readOnly = true)
    public Long requireUniverseIdOf(String userId) {
        Long universeId = universeIdOf(userId);
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Universe 를 먼저 선택해야 합니다.");
        }
        return universeId;
    }
}
