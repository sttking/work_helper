package com.daquv.quvi.service.nl2sql;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;


import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.util.Hashes;
import com.fasterxml.jackson.databind.JsonNode;


/**
 * 답변 SQL 에 붙은 분석 근거를 turn(WORKFLOW) 의 text_store 에 한 벌 더 적어, Semantic Layer 항목 기준으로
 * "누가 언제 이 Semantic Table·Expression·Join 을 후보로 받고 썼나" 를 모아 볼 수 있게 한다. 대화 기록 안의 분석 근거는
 * message 본문 JSON 에 묻혀 있어 항목으로 걸러 낼 수 없다.
 *
 * <p>{@value #FIELD} 는 그 turn 의 항목별 분석 근거 JSON(기록 시점 모습, 다시 계산하지 않는다)이고, 거르는 쪽이 쓰는
 * tag 는 turn·tag 마다 한 행이다({@link AnalysisEvidenceStore}). tag 의 항목 키는 이름·본문의 해시다 — Expression 본문은
 * 길이에 끝이 없어 원문으로는 tag 칸에 들지 않는다.
 *
 * <p>{@value #FIELD} 에는 turn 의 모양({@code shape} — 질의 유형과 같은 질문끼리 묶는 키, {@link QuestionShape})도
 * 함께 적고, 유형은 tag 로도 둔다. 이 필드가 생기기 전의 기록에는 없다 — 읽는 쪽이 "기록 이전" 으로 센다.
 */
public final class AnalysisEvidenceRecorder {

    private AnalysisEvidenceRecorder() {}

    public static final String FIELD = "analysisEvidence";

    /** 대화(session)에서 온 turn 의 channel 값. 그 밖은 Workflow 의 workflowType 그대로다. */
    public static final String CHANNEL_CHAT = "CHAT";

    private static final String UNIVERSE_TAG_PREFIX = "U:";

    public static final String KIND_TABLE = "M";
    public static final String KIND_EXPRESSION = "E";
    public static final String KIND_JOIN = "J";
    public static final String FLAG_LOOKED_UP = "looked_up";
    public static final String FLAG_SELECTED = "selected";
    public static final String FLAG_USED = "used";

    static Set<String> usedTables(JsonNode evidence) {
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode m : evidence.path("tables")) {
            if (m.path(FLAG_USED).asBoolean(false)) {
                names.add(m.path("name").asText());
            }
        }
        return names;
    }

    public static String typeTag(String type) {
        return "T:" + type;
    }

    /** 질문 묶음 — Trace 가 모아 보기의 한 묶음을 그대로 거를 수 있게 둔다. 키가 없는(분해가 없는) turn 엔 없다. */
    public static String groupTag(String key) {
        return "G:" + key;
    }

    /** 항목마다 tag 하나, 그 turn 에서 성립한 단계마다 {@code <tag>:<flag>} 하나 더. 여러 항목의 것은 합집합. */
    static void collectTags(JsonNode evidence, Set<String> into) {
        for (JsonNode m : evidence.path("tables")) {
            String tag = modelTag(m.path("name").asText());
            into.add(tag);
            if (m.path(FLAG_LOOKED_UP).asBoolean(false)) {
                into.add(tag + ":" + FLAG_LOOKED_UP);
            }
            if (m.path(FLAG_SELECTED).asBoolean(false)) {
                into.add(tag + ":" + FLAG_SELECTED);
            }
            if (m.path(FLAG_USED).asBoolean(false)) {
                into.add(tag + ":" + FLAG_USED);
            }
        }
        collectFragmentTags(evidence.path("expressions"), KIND_EXPRESSION, into);
        collectFragmentTags(evidence.path("joins"), KIND_JOIN, into);
    }

    private static void collectFragmentTags(JsonNode fragments, String kind, Set<String> into) {
        for (JsonNode f : fragments) {
            String tag = fragmentTag(kind, f.path("expr").asText());
            into.add(tag);
            if (f.path(FLAG_USED).asBoolean(false)) {
                into.add(tag + ":" + FLAG_USED);
            }
        }
    }

    public static String universeTag(Long universeId) {
        return UNIVERSE_TAG_PREFIX + universeId;
    }

    /** 어느 Universe tag 에든 걸리는 LIKE 패턴. */
    public static String anyUniverseTagPattern() {
        return UNIVERSE_TAG_PREFIX + "%";
    }

    /**
     * tag 에 적힌 Universe — 그 turn 이 답한 Universe 다. 없거나 못 읽으면 null.
     * 발화 행에 Universe 가 적히기 전(v2.16.0 이전)의 sessionless turn 을 풀 때 쓴다.
     */
    public static Long universeOf(Collection<String> tags) {
        for (String tag : tags) {
            if (tag.startsWith(UNIVERSE_TAG_PREFIX)) {
                try {
                    return Long.valueOf(tag.substring(UNIVERSE_TAG_PREFIX.length()).trim());
                } catch (NumberFormatException e) {
                    return null;
                }
            }
        }
        return null;
    }

    public static String channelTag(String channel) {
        return "C:" + channel;
    }

    /** Semantic Table 은 이름으로 — 분석 근거의 이름 대조와 같이 대소문자를 접는다. */
    public static String modelTag(String modelName) {
        return KIND_TABLE + ":" + digest(modelName == null ? "" : modelName.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * Expression·Join 은 본문의 비교 키({@link ExprComments#keyOf} — 인용 괄호만 벗긴 expr, 앞뒤 공백 접음)로 짚는다.
     * 기록에 적히는 본문은 NL2SQL agent 표면이 받은 괄호 벗긴 글이라, 등록 본문(인용 원문)으로 찾아도 같은 tag 가
     * 나와야 한다.
     */
    public static String fragmentTag(String kind, String expr) {
        return kind + ":" + digest(fragmentKey(expr));
    }

    /** {@link #fragmentTag} 와 같은 키 — 기록 안의 본문과 넘겨받은 본문을 대조할 때 쓴다. */
    public static String fragmentKey(String expr) {
        return expr == null ? "" : ExprComments.keyOf(expr).trim();
    }

    /** 항목·질문 묶음 키 — SHA-256 의 앞 8 byte. tag 와 {@link QuestionShape} 가 같은 것을 쓴다. */
    static String digest(String text) {
        return Hashes.sha256Hex(text, 8);
    }
}
