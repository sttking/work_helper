package com.daquv.quvi.dto.setting;

import com.daquv.quvi.entity.ChatSurface;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 한 사람에게 적용되는 설정 한 벌 — Universe 가 공유하는 값과 배포가 정하는 값을 이미 해소한 결과다.
 *
 * <p><b>표가 아니다.</b> 어디에도 영속되지 않는다 — 여기 값을 고쳐 저장해도 남지 않고, 쓰기는 Universe
 * 설정을 직접 고치는 경로로 간다. 조립할 때마다 새로 만들어지므로 두 호출자가 같은 객체를 나눠 갖지도 않는다.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class Setting {

    private String userId;

    /** 이 사람이 선 Universe. 배정도 배포 기본도 없으면 null — 좌표 없는 사람이다. */
    private Long universeId;

    /** Effort Preset 을 고를 수 있는가. null = 끔 — 끄면 node 설정만 걸린다. */
    @EqualsAndHashCode.Include
    private Boolean effortPresetEnabled;

    /** 요청이 Effort Preset 을 안 골랐을 때 쓰는 것. null = 없음 — node 설정만 걸린다. */
    @EqualsAndHashCode.Include
    private String effortPresetDefault;

    /** 쓰지 않으면 web UI 로그인이 끝나는 분. null = web_quvi 배포의 기본 시간. 저장 뒤 여는 로그인부터 선다. */
    @EqualsAndHashCode.Include
    private Integer loginIdleMinutes;

    /** 한 계정이 함께 쥘 수 있는 web UI 로그인 수. null = 제한 없음. */
    @EqualsAndHashCode.Include
    private Integer loginConcurrentLimit;

    // SearchWeb 의 검색 백엔드(gemini·claude·openai·mcp)와 그 모델, mcp 일 때 부를 MCP 도구 — Universe 마다. 백엔드가 비면 검색이
    // 꺼지고, 모델이 비면 언어모델 이름을 쓴다.
    @EqualsAndHashCode.Include
    private String webSearchBackend;
    @EqualsAndHashCode.Include
    private String webSearchModel;
    @EqualsAndHashCode.Include
    private String webSearchMcpTool;

    // 채팅 화면 문구 — 자리(빈 대화 머리말·입력칸 안내·입력칸 아래 안내)마다, 화면 언어마다 한 칸. null/빈 값 = 제품 문구(i18n)가 선다.
    @EqualsAndHashCode.Include
    private String chatEmptyHeadingKo;

    @EqualsAndHashCode.Include
    private String chatEmptyHeadingEn;

    @EqualsAndHashCode.Include
    private String chatInputPlaceholderKo;

    @EqualsAndHashCode.Include
    private String chatInputPlaceholderEn;

    @EqualsAndHashCode.Include
    private String chatFootnoteKo;

    @EqualsAndHashCode.Include
    private String chatFootnoteEn;

    // 개인 컨텍스트 토글 — 걸리는 대상은 user 소유뿐이고, universe 소유는 이 값을 보지 않는다.
    // 꺼져 있으면 user 소유는 실리지도 등록되지도 않는다(이미 등록된 행은 남는다).
    // null/false=꺼짐이 기본 — 이미 배포된 환경의 답이 업그레이드만으로 달라지면 안 된다.
    // 이름이 넓은 것은 흉터다: 컬럼·설정 키가 여러 표면에 걸려 있어 개명 파장이 이 domain 밖이다.
    @EqualsAndHashCode.Include
    private Boolean agentContextEnabled;

    // 콘솔 agent 임계값
    @EqualsAndHashCode.Include
    private Integer quviBotMaxOverflowRecovery;

    // null/0 이면 SettingService.SEMANTIC_RETRIEVAL_DEFAULT_TOP_K 로 fallback (두 축 공통).
    @EqualsAndHashCode.Include
    private Integer expressionTopK;

    @EqualsAndHashCode.Include
    private Integer tableTopK;

    // null = 제품 기본값(거부). 화면에서만 바꾼다 — 에이전트가 자기를 막는 장치를 끌 수 없어야 한다.
    @EqualsAndHashCode.Include
    private Boolean rejectOutsideSemanticSchema;

    @EqualsAndHashCode.Include
    private Double evalGlobalTolerance;

    @EqualsAndHashCode.Include
    private Boolean evalGlobalIgnoreRowOrder;

    @EqualsAndHashCode.Include
    private Boolean evalGlobalIgnoreColumnOrder;

    @EqualsAndHashCode.Include
    private Boolean evalGlobalAllowExtraColumn;

    @EqualsAndHashCode.Include
    private Boolean evalGlobalAllowWiderRange;

    @EqualsAndHashCode.Include
    private Boolean evalGlobalCodeLabelEquivalent;

    // per-test 값이 비어 있을 때 global default. null이면 해당 axis 검증 스킵.
    @EqualsAndHashCode.Include
    private Long evalGlobalMaxNl2sqlTimeMs;

    @EqualsAndHashCode.Include
    private Long evalGlobalMaxSqlExecTimeMs;

    @EqualsAndHashCode.Include
    private Integer evalGlobalMaxTotalToolCalls;

    // status != RUNNING 인 run에 대해서만 적용.
    @EqualsAndHashCode.Include
    private Integer evalRetentionDays;

    @EqualsAndHashCode.Include
    private Integer evalRetentionMaxRuns;

    // 고객 화면의 자리별 하한선 — 키는 ChatSurface.key(), 값은 ChatSurfaceFloor 의 이름.
    // 조립 시점에 <b>명시된 자리만</b> 실려 온다. 화면은 빈 자리를 자기 기본값으로 메우지 않는다
    // — 그 판정이 화면에 생기면 같은 기본값이 두 벌이 된다(ChatSurface.defaultFloor 가 정본).
    @EqualsAndHashCode.Include
    private Map<String, String> chatSurfaceFloors;

    /**
     * 설정이 아니다 — 이 version 의 node 가운데 하나라도 생각 수준을 정한 Effort Preset. 설정 화면과 Eval 화면이 단계 칸 곁에
     * 알리려고 읽는다. 저장·diff 에 들지 않고, 화면의 읽기에만 실린다(그 밖에서는 null).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private List<String> effortPresetsDefined;

    // raw JsonNode 사용 — Jackson POJO는 "키 부재"와 "키=null"을 구분 못함. 키 있으면 머지(null=clear), 없으면 보존.
    public void mergeScalarFields(JsonNode incoming) {
        mergeScalarFields(incoming, new ArrayList<>());
    }

    /** {@code incoming} 에서 칸의 형과 안 맞는 값을 든 키 — 아무것도 바꾸지 않고 물어보기만 한다. */
    public static List<String> malformedScalarKeys(JsonNode incoming) {
        List<String> malformed = new ArrayList<>();
        Setting.builder().build().mergeScalarFields(incoming, malformed);
        return malformed;
    }

    /**
     * 형이 안 맞는 값(숫자 칸의 "abc"·빈 문자열·객체, 참거짓 칸의 "yes" 같은 것)은 0·false 로 바꿔 저장하지 않고 <b>그 칸을 그대로 두며</b>
     * 그 키를 {@code malformed} 에 쌓는다 — 오타가 조용히 0 이 되어 한참 뒤 LLM 호출 실패로 나타나는 것을 막는다. 받는 자리가 거절할지
     * 건너뛸지 정한다.
     */
    public void mergeScalarFields(JsonNode incoming, List<String> malformed) {
        incoming = FormerSettingKeys.current(incoming);
        if (incoming == null || !incoming.isObject()) return;

        setBooleanIfPresent(incoming, "effortPresetEnabled", malformed, v -> this.effortPresetEnabled = v);
        setStringIfPresent(incoming, "effortPresetDefault", v -> this.effortPresetDefault = v);
        setIntegerIfPresent(incoming, "loginIdleMinutes", malformed, v -> this.loginIdleMinutes = v);
        setIntegerIfPresent(incoming, "loginConcurrentLimit", malformed, v -> this.loginConcurrentLimit = v);

        setStringIfPresent(incoming, "webSearchBackend", v -> this.webSearchBackend = v);
        setStringIfPresent(incoming, "webSearchModel", v -> this.webSearchModel = v);
        setStringIfPresent(incoming, "webSearchMcpTool", v -> this.webSearchMcpTool = v);
        setStringIfPresent(incoming, "chatEmptyHeadingKo", v -> this.chatEmptyHeadingKo = v);
        setStringIfPresent(incoming, "chatEmptyHeadingEn", v -> this.chatEmptyHeadingEn = v);
        setStringIfPresent(incoming, "chatInputPlaceholderKo", v -> this.chatInputPlaceholderKo = v);
        setStringIfPresent(incoming, "chatInputPlaceholderEn", v -> this.chatInputPlaceholderEn = v);
        setStringIfPresent(incoming, "chatFootnoteKo", v -> this.chatFootnoteKo = v);
        setStringIfPresent(incoming, "chatFootnoteEn", v -> this.chatFootnoteEn = v);

        setIntegerIfPresent(incoming, "quviBotMaxOverflowRecovery", malformed, v -> this.quviBotMaxOverflowRecovery = v);
        setIntegerIfPresent(incoming, "expressionTopK", malformed, v -> this.expressionTopK = v);
        setIntegerIfPresent(incoming, "tableTopK", malformed, v -> this.tableTopK = v);
        setBooleanIfPresent(incoming, "rejectOutsideSemanticSchema", malformed, v -> this.rejectOutsideSemanticSchema = v);

        setBooleanIfPresent(incoming, "agentContextEnabled",
                malformed, v -> this.agentContextEnabled = v);

        setDoubleIfPresent(incoming, "evalGlobalTolerance",
                malformed, v -> this.evalGlobalTolerance = v);
        setBooleanIfPresent(incoming, "evalGlobalIgnoreRowOrder",
                malformed, v -> this.evalGlobalIgnoreRowOrder = v);
        setBooleanIfPresent(incoming, "evalGlobalIgnoreColumnOrder",
                malformed, v -> this.evalGlobalIgnoreColumnOrder = v);
        setBooleanIfPresent(incoming, "evalGlobalAllowExtraColumn",
                malformed, v -> this.evalGlobalAllowExtraColumn = v);
        setBooleanIfPresent(incoming, "evalGlobalAllowWiderRange",
                malformed, v -> this.evalGlobalAllowWiderRange = v);
        setBooleanIfPresent(incoming, "evalGlobalCodeLabelEquivalent",
                malformed, v -> this.evalGlobalCodeLabelEquivalent = v);
        setLongIfPresent(incoming, "evalGlobalMaxNl2sqlTimeMs",
                malformed, v -> this.evalGlobalMaxNl2sqlTimeMs = v);
        setLongIfPresent(incoming, "evalGlobalMaxSqlExecTimeMs",
                malformed, v -> this.evalGlobalMaxSqlExecTimeMs = v);
        setIntegerIfPresent(incoming, "evalGlobalMaxTotalToolCalls",
                malformed, v -> this.evalGlobalMaxTotalToolCalls = v);
        setIntegerIfPresent(incoming, "evalRetentionDays",
                malformed, v -> this.evalRetentionDays = v);
        setIntegerIfPresent(incoming, "evalRetentionMaxRuns",
                malformed, v -> this.evalRetentionMaxRuns = v);

        setFloorMapIfPresent(incoming, "chatSurfaceFloors");
    }

    /**
     * 고객 화면 하한선 맵의 부분 병합. 스칼라와 달리 <b>키 단위</b>로 섞는다 — 맵을 통째로
     * 덮으면 한 자리를 고치려는 저장이 나머지 열넷을 함께 실어 보내야 하고, 그러면 그 사이에
     * 남이 바꾼 자리가 옛 값으로 되돌아간다.
     *
     * <p>계약: 안쪽 값이 {@code null} 이면 그 자리를 <b>지운다</b>(= 제품 기본값으로 되돌린다).
     * 바깥 키가 없으면 맵 전체를 보존하고, 바깥 값이 {@code null} 이면 전부 지운다.
     * 모르는 자리 이름은 담지 않는다 — 지운 자리의 값이 저장에 남아 다시 살아나지 않게 한다.
     */
    private void setFloorMapIfPresent(JsonNode n, String key) {
        if (!n.has(key)) return;
        JsonNode incoming = n.get(key);
        if (incoming.isNull()) {
            this.chatSurfaceFloors = null;
            return;
        }
        if (!incoming.isObject()) return;

        Map<String, String> merged = new LinkedHashMap<>();
        if (this.chatSurfaceFloors != null) {
            merged.putAll(this.chatSurfaceFloors);
        }
        incoming.fields().forEachRemaining(e -> {
            if (ChatSurface.byKey(e.getKey()) == null) return;
            if (e.getValue().isNull()) {
                merged.remove(e.getKey());
            } else {
                merged.put(e.getKey(), e.getValue().asText());
            }
        });
        this.chatSurfaceFloors = merged;
    }

    private static void setStringIfPresent(JsonNode n, String key, Consumer<String> set) {
        if (!n.has(key)) return;
        JsonNode v = n.get(key);
        set.accept(v.isNull() ? null : v.asText());
    }

    private static void setIntegerIfPresent(JsonNode n, String key, List<String> malformed, Consumer<Integer> set) {
        if (!n.has(key)) return;
        JsonNode v = n.get(key);
        if (v.isNull()) {
            set.accept(null);
        } else if (v.isIntegralNumber() && v.canConvertToInt()) {
            set.accept(v.asInt());
        } else if (v.isTextual() && parsesAs(v.asText(), Integer::parseInt)) {
            set.accept(Integer.parseInt(v.asText().trim()));
        } else {
            malformed.add(key);
        }
    }

    private static void setLongIfPresent(JsonNode n, String key, List<String> malformed, Consumer<Long> set) {
        if (!n.has(key)) return;
        JsonNode v = n.get(key);
        if (v.isNull()) {
            set.accept(null);
        } else if (v.isIntegralNumber() && v.canConvertToLong()) {
            set.accept(v.asLong());
        } else if (v.isTextual() && parsesAs(v.asText(), Long::parseLong)) {
            set.accept(Long.parseLong(v.asText().trim()));
        } else {
            malformed.add(key);
        }
    }

    private static void setDoubleIfPresent(JsonNode n, String key, List<String> malformed, Consumer<Double> set) {
        if (!n.has(key)) return;
        JsonNode v = n.get(key);
        if (v.isNull()) {
            set.accept(null);
        } else if (v.isNumber()) {
            set.accept(v.asDouble());
        } else if (v.isTextual() && parsesAs(v.asText(), Double::parseDouble)) {
            set.accept(Double.parseDouble(v.asText().trim()));
        } else {
            malformed.add(key);
        }
    }

    private static void setBooleanIfPresent(JsonNode n, String key, List<String> malformed, Consumer<Boolean> set) {
        if (!n.has(key)) return;
        JsonNode v = n.get(key);
        if (v.isNull()) {
            set.accept(null);
        } else if (v.isBoolean()) {
            set.accept(v.asBoolean());
        } else if (v.isTextual() && ("true".equalsIgnoreCase(v.asText().trim()) || "false".equalsIgnoreCase(v.asText().trim()))) {
            set.accept(Boolean.parseBoolean(v.asText().trim()));
        } else {
            malformed.add(key);
        }
    }

    private static boolean parsesAs(String text, Function<String, ?> parser) {
        try {
            parser.apply(text.trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
