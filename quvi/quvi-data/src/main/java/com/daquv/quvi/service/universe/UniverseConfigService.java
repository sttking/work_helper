package com.daquv.quvi.service.universe;

import com.daquv.quvi.service.sl.VersionSettingService;

import com.daquv.quvi.entity.ChatSurface;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * 범위가 공유하는 설정 묶음의 읽기·쓰기.
 *
 * <p>값은 세 자리에서 온다: 그 범위의 Semantic Layer version({@link VersionSettingService} — LLM·agent·채점 기본값),
 * 그 범위의 행, 배포 전체가 하나만 갖는 행. 어느 항목이 어느 쪽에 사는지는 아래 조립이 정본이다 — 루프 상한은
 * <b>여기 없다</b>(node 종류가 정한다).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UniverseConfigService {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final UniverseConfigRepository universeConfigRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final VersionSettingService versionSettingService;

    private static <T> T of(UniverseConfig row, Function<UniverseConfig, T> field) {
        return row == null ? null : field.apply(row);
    }

    /**
     * 저장된 JSON 한 칸을 <b>모든 자리가 채워진</b> 맵으로 읽는다 — 안 정한 자리는 제품 기본값이고,
     * 모르는 자리 이름은 버려진다(지운 자리의 값이 저장에 남아 있을 수 있다). 둘 다
     * {@link ChatSurface#resolveAll} 소관이다.
     *
     * <p>못 읽으면 전부 기본값이다 — 한 글자가 깨졌다고 그 범위의 설정 전체가 기동을 막으면 안 된다.
     */
    private static Map<String, String> readFloors(String json) {
        if (json == null || json.isBlank()) {
            return ChatSurface.resolveAll(Map.of());
        }
        try {
            return ChatSurface.resolveAll(
                    MAPPER.readValue(json, new TypeReference<Map<String, String>>() {}));
        } catch (Exception e) {
            log.warn("chat_surface_floors 를 읽지 못해 기본값으로 떨어진다: {}", e.getMessage());
            return ChatSurface.resolveAll(Map.of());
        }
    }

    /**
     * 기본값과 다른 자리만 남겨 적는다 — 전부 적으면 저장 한 번에 지금 값이 굳어, 제품 기본값을
     * 고쳐도 그 배포는 안 따라온다. <b>이 표의 아무 값이나 저장해도 이 칸이 함께 쓰이므로</b>
     * (writeRange 는 행 전체를 쓴다) 굳는 순간이 금방 온다.
     *
     * <p>남길 것이 없으면 컬럼도 비운다 — "아무것도 안 정했다" 와 "빈 객체를 정했다" 를 갈라 둘
     * 이유가 없다.
     */
    private static String writeFloors(Map<String, String> resolved) {
        Map<String, String> sparse = ChatSurface.withoutDefaults(resolved);
        if (sparse.isEmpty()) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(sparse);
        } catch (Exception e) {
            throw new IllegalStateException("chat_surface_floors 직렬화 실패", e);
        }
    }

    /** 채팅 화면 문구 한 칸 — 설정 키, 화면이 읽는 이름("자리.화면 언어"), 설정 화면의 칸 이름, 설정 행의 컬럼, 설정 화면 응답에 싣는 자리. */
    private record ScreenText(String key, String field, String label, Function<UniverseConfig, String> column,
                              BiConsumer<UniverseConfig, String> write, BiConsumer<Setting, String> setter) {}

    private static final List<ScreenText> SCREEN_TEXTS = List.of(
            new ScreenText("chatEmptyHeadingKo", "emptyHeading.ko", "빈 대화 머리말 (한국어)",
                    UniverseConfig::getChatEmptyHeadingKo, UniverseConfig::setChatEmptyHeadingKo, Setting::setChatEmptyHeadingKo),
            new ScreenText("chatEmptyHeadingEn", "emptyHeading.en", "빈 대화 머리말 (영어)",
                    UniverseConfig::getChatEmptyHeadingEn, UniverseConfig::setChatEmptyHeadingEn, Setting::setChatEmptyHeadingEn),
            new ScreenText("chatInputPlaceholderKo", "inputPlaceholder.ko", "입력창 안의 안내 (한국어)",
                    UniverseConfig::getChatInputPlaceholderKo, UniverseConfig::setChatInputPlaceholderKo,
                    Setting::setChatInputPlaceholderKo),
            new ScreenText("chatInputPlaceholderEn", "inputPlaceholder.en", "입력창 안의 안내 (영어)",
                    UniverseConfig::getChatInputPlaceholderEn, UniverseConfig::setChatInputPlaceholderEn,
                    Setting::setChatInputPlaceholderEn),
            new ScreenText("chatFootnoteKo", "footnote.ko", "입력창 아래 안내 (한국어)",
                    UniverseConfig::getChatFootnoteKo, UniverseConfig::setChatFootnoteKo, Setting::setChatFootnoteKo),
            new ScreenText("chatFootnoteEn", "footnote.en", "입력창 아래 안내 (영어)",
                    UniverseConfig::getChatFootnoteEn, UniverseConfig::setChatFootnoteEn, Setting::setChatFootnoteEn));

    // 저장 칸의 크기 — DBMS 에 따라 byte 로 센다.
    public static final int SCREEN_TEXT_MAX_BYTES = 500;

    /**
     * 그 범위의 채팅 화면 문구 — "자리.화면 언어" → 문구, 정한 칸만 실린다.
     *
     * <p>{@link #assemble} 에 넣지 않는 이유: 조립은 질문·Eval 실행마다 돌고, 문구를 읽는 곳은 설정 화면과 채팅 화면뿐이다.
     */
    @Transactional(readOnly = true)
    public Map<String, String> screenTexts(Long universeId) {
        UniverseConfig row = universeId == null ? null : universeConfigRepository.findById(universeId).orElse(null);
        if (row == null) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (ScreenText t : SCREEN_TEXTS) {
            String text = blankToNull(t.column().apply(row));
            if (text != null) out.put(t.field(), text);
        }
        return out;
    }

    /** {@code setting} 에 그 범위의 화면 문구를 싣는다 — 설정 화면이 읽는 응답에만. */
    public void overlayScreenTexts(Setting setting, Long universeId) {
        Map<String, String> texts = screenTexts(universeId);
        SCREEN_TEXTS.forEach(t -> t.setter().accept(setting, texts.get(t.field())));
    }

    /**
     * patch 에 실린 화면 문구 키만 쓴다. 조립이 문구를 싣지 않으므로 해소값을 통째로 쓰면 안 건드린 문구가 지워진다.
     * 빈 값·null 은 그 칸을 지운다(제품 문구로 돌아간다). 칸보다 긴 문구는 쓰기 전에 거절한다.
     */
    @Transactional
    public void writeScreenTexts(Long universeId, JsonNode patch) {
        if (universeId == null || patch == null || !patch.isObject()) {
            return;
        }
        Map<ScreenText, String> texts = new LinkedHashMap<>();
        for (ScreenText t : SCREEN_TEXTS) {
            if (!patch.has(t.key())) continue;
            JsonNode v = patch.get(t.key());
            String text = v.isNull() ? "" : v.asText().strip();
            if (Utf8Text.exceedsBytes(text, SCREEN_TEXT_MAX_BYTES)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "'" + t.label() + "' 문구가 너무 깁니다. 문구를 줄여 주세요.");
            }
            texts.put(t, text.isEmpty() ? null : text);
        }
        if (texts.isEmpty()) {
            return;
        }
        universeConfigRepository.editRow(universeId, row -> texts.forEach((t, text) -> t.write().accept(row, text)));
    }

    /**
     * 그 범위가 정한 웹 검색 — backend 가 null 이면 꺼짐, model 이 null 이면 언어모델 이름. mcpTool 은 backend 가 mcp 일 때 부를
     * MCP 도구의 namespaced 이름이다.
     */
    public record WebSearchChoice(Long universeId, String backend, String model, String mcpTool) {
        public static final WebSearchChoice OFF = new WebSearchChoice(null, null, null, null);
    }

    // 저장 칸의 크기 — DBMS 에 따라 byte 로 센다.
    private static final int WEB_SEARCH_BACKEND_MAX_BYTES = 50;
    private static final int WEB_SEARCH_NAME_MAX_BYTES = 255;

    /**
     * version 이 속한 범위의 웹 검색 선택. {@link #assemble} 에 넣지 않는 이유는 화면 문구와 같다 — 읽는 곳이 SearchWeb 을 배선한
     * turn 조립과 설정 화면뿐이다.
     */
    @Transactional(readOnly = true)
    public WebSearchChoice webSearchOfVersion(Long versionId) {
        Long universeId = versionId == null ? null
                : layerVersionRepository.findById(versionId).map(LayerVersion::getUniverseId).orElse(null);
        return webSearch(universeId);
    }

    @Transactional(readOnly = true)
    public WebSearchChoice webSearch(Long universeId) {
        UniverseConfig row = universeId == null ? null : universeConfigRepository.findById(universeId).orElse(null);
        if (row == null) {
            return universeId == null ? WebSearchChoice.OFF : new WebSearchChoice(universeId, null, null, null);
        }
        return new WebSearchChoice(universeId, blankToNull(row.getWebSearchBackend()),
                blankToNull(row.getWebSearchModel()), blankToNull(row.getWebSearchMcpTool()));
    }

    /** {@code setting} 에 그 범위의 웹 검색 선택을 싣는다 — 설정 화면이 읽는 응답에만. */
    public void overlayWebSearch(Setting setting, Long universeId) {
        WebSearchChoice choice = webSearch(universeId);
        setting.setWebSearchBackend(choice.backend());
        setting.setWebSearchModel(choice.model());
        setting.setWebSearchMcpTool(choice.mcpTool());
    }

    /** patch 에 실린 키만 쓴다. 빈 값·null 은 그 칸을 지운다. */
    @Transactional
    public void writeWebSearch(Long universeId, JsonNode patch) {
        if (universeId == null || patch == null || !patch.isObject()) {
            return;
        }
        String backend = webSearchValue(patch, "webSearchBackend", WEB_SEARCH_BACKEND_MAX_BYTES);
        String model = webSearchValue(patch, "webSearchModel", WEB_SEARCH_NAME_MAX_BYTES);
        String mcpTool = webSearchValue(patch, "webSearchMcpTool", WEB_SEARCH_NAME_MAX_BYTES);
        if (!patch.has("webSearchBackend") && !patch.has("webSearchModel") && !patch.has("webSearchMcpTool")) {
            return;
        }
        universeConfigRepository.editRow(universeId, row -> {
            if (patch.has("webSearchBackend")) row.setWebSearchBackend(backend);
            if (patch.has("webSearchModel")) row.setWebSearchModel(model);
            if (patch.has("webSearchMcpTool")) row.setWebSearchMcpTool(mcpTool);
        });
    }

    private static String webSearchValue(JsonNode patch, String key, int maxBytes) {
        if (!patch.has(key)) {
            return null;
        }
        JsonNode v = patch.get(key);
        String text = v.isNull() ? "" : v.asText().strip();
        if (text.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, key + " 는 " + maxBytes + " byte 를 넘을 수 없습니다.");
        }
        return text.isEmpty() ? null : text;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    /** {@link #assemble(String, Long, Long)} 의 version 이 그 범위의 active main 인 것. */
    @Transactional(readOnly = true)
    public Setting assemble(String userId, Long universeId) {
        return assemble(userId, universeId, null);
    }

    /**
     * 이 사람에게 적용되는 설정 한 벌.
     *
     * <p>계약: 반환값은 <b>영속 상태가 아니다</b> — 여기에 값을 넣고 저장해도 아무 데도 안 남는다.
     * 쓰기는 {@link #writeRange}·{@link #writeDeployment}·{@link VersionSettingService#patch} 로 간다.
     *
     * @param versionId version 항목을 읽을 version. null 이면 그 범위의 active main
     */
    @Transactional(readOnly = true)
    public Setting assemble(String userId, Long universeId, Long versionId) {
        UniverseConfig range = universeId == null ? null
                : universeConfigRepository.findById(universeId).orElse(null);
        UniverseConfig deployment = universeConfigRepository
                .findById(UniverseConfig.DEPLOYMENT_ROW_ID).orElse(null);
        Setting setting = Setting.builder()
                .userId(userId)
                .universeId(universeId)
                .evalRetentionDays(of(range, UniverseConfig::getEvalRetentionDays))
                .evalRetentionMaxRuns(of(range, UniverseConfig::getEvalRetentionMaxRuns))
                // 고객 화면의 하한선은 <b>모든 자리가 채워진 채</b> 나간다 — 화면이 받은 값을
                // 그대로 그리므로 빈 자리를 주면 선택 없는 select 가 되고, 브라우저가 그것을 첫
                // 옵션으로 보여 준다(보이는 값 ≠ 먹는 값). 저장은 반대로 드문드문하다(writeFloors).
                .chatSurfaceFloors(readFloors(of(range, UniverseConfig::getChatSurfaceFloors)))
                .loginIdleMinutes(of(deployment, UniverseConfig::getLoginIdleMinutes))
                .loginConcurrentLimit(of(deployment, UniverseConfig::getLoginConcurrentLimit))
                .build();
        versionSettingService.overlay(setting, versionId != null ? versionId : mainOf(universeId));
        return setting;
    }

    /** 그 범위의 active main. 범위가 없으면 null — version 항목은 제품 기본값으로 떨어진다. */
    public Long mainOf(Long universeId) {
        return universeId == null ? null
                : layerVersionRepository.findByUniverseIdAndBranchNameAndStatus(
                                universeId, LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE)
                        .map(LayerVersion::getVersionId).orElse(null);
    }

    /** 그 범위 행이 직접 들고 있는 값. 행이 없거나 항목이 비면 null. */
    @Transactional(readOnly = true)
    public <T> T rangeValue(Long universeId, Function<UniverseConfig, T> field) {
        return universeId == null ? null
                : universeConfigRepository.findById(universeId).map(field).orElse(null);
    }

    /** 해소된 값 전체를 그 범위 행에 기록한다. 행이 없으면 만든다. */
    @Transactional
    public void writeRange(Long universeId, Setting resolved) {
        if (universeId == null || resolved == null) {
            return;
        }
        UniverseConfig row = universeConfigRepository.findById(universeId)
                .orElseGet(() -> UniverseConfig.builder().universeId(universeId).build());
        row.setEvalRetentionDays(resolved.getEvalRetentionDays());
        row.setEvalRetentionMaxRuns(resolved.getEvalRetentionMaxRuns());
        row.setChatSurfaceFloors(writeFloors(resolved.getChatSurfaceFloors()));
        universeConfigRepository.save(row);
    }

    /** 그 범위 행의 알림 메일 서식 JSON 한 칸만 기록한다. null 이면 비운다. 행이 없으면 만든다. */
    @Transactional
    public void writeNotificationMailStyle(Long universeId, String json) {
        if (universeId == null) {
            return;
        }
        UniverseConfig row = universeConfigRepository.findById(universeId)
                .orElseGet(() -> UniverseConfig.builder().universeId(universeId).build());
        row.setNotificationMailStyle(json);
        universeConfigRepository.save(row);
    }

    /** 배포 전체의 항목(web UI 로그인)을 배포 행에 기록한다. */
    @Transactional
    public void writeDeployment(Setting resolved) {
        if (resolved == null) {
            return;
        }
        UniverseConfig row = universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID)
                .orElseGet(() -> UniverseConfig.builder()
                        .universeId(UniverseConfig.DEPLOYMENT_ROW_ID).build());
        row.setLoginIdleMinutes(resolved.getLoginIdleMinutes());
        row.setLoginConcurrentLimit(resolved.getLoginConcurrentLimit());
        universeConfigRepository.save(row);
    }
}
