package com.daquv.quvi.service.audit;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * agent tool 호출의 Audit Log 대상 — 인자에서 고친(읽은) 항목의 이름을 읽어 공통 입구의 줄과 같은 모양
 * ({@code table X}·{@code expression X}·{@code join X}·{@code column X}·{@code Branch X})으로 만든다.
 * Semantic Table 화면이 대상 조각으로 거를 때 사람이 화면에서 고친 줄과 agent 가 tool 로 고친 줄이 같은 조건에 걸리기 위해서다.
 *
 * <p>계약: 예외를 던지지 않고, 이름을 못 읽으면 빈 값 — 호출자가 다른 좌표(workflowId)로 남긴다.
 *
 * <p>함정: 인자 글자를 그대로 싣는다. 항목의 이름이 아닌 글자(physical 이름)도 받는 tool 은 핸들러가 풀린 이름을 먼저 준다
 * (ToolHandler#auditTarget) — 여기서는 저장소를 읽지 않는다.
 */
public final class ToolAuditTarget {

    // 질문·expr 는 한 줄 SQL 조각이라 길 수 있다. 대상 칸 폭 안에서 무엇인지 알아볼 만큼만 싣는다.
    private static final int MAX_LENGTH = 200;

    private ToolAuditTarget() {
    }

    public static Optional<String> of(String tool, Map<String, Object> arguments) {
        if (tool == null || arguments == null || arguments.isEmpty()) {
            return Optional.empty();
        }
        String name = tool.toLowerCase(Locale.ROOT);
        String value;
        if ((value = text(arguments, "tableName")) != null || (value = text(arguments, "tables")) != null) {
            return Optional.of("table " + value);
        }
        if ((value = text(arguments, "columnName")) != null || (value = text(arguments, "column")) != null) {
            return Optional.of("column " + value);
        }
        // testId·testIds — 옛 이름으로 도구를 부르는 client 의 인자다(저장된 줄의 "test case" 접두는 화면이 계속 읽는다).
        if ((value = text(arguments, "evalCaseId")) != null || (value = text(arguments, "evalCaseIds")) != null
                || (value = text(arguments, "testId")) != null || (value = text(arguments, "testIds")) != null
                || (value = text(arguments, "question")) != null) {
            return Optional.of("eval case " + value);
        }
        if ((value = text(arguments, "runId")) != null) {
            return Optional.of("eval run " + value);
        }
        if ((value = text(arguments, "path")) != null) {
            return Optional.of("file " + value);
        }
        if ((value = text(arguments, "sourceName")) != null) {
            return Optional.of("log " + value);
        }
        if ((value = text(arguments, "name")) != null) {
            String kind = kindOf(name);
            String type = text(arguments, "type");
            return Optional.of(kind.equals("context") && type != null ? "context " + type + " " + value
                    : kind.isEmpty() ? value : kind + " " + value);
        }
        if (name.endsWith("contexts") && (value = text(arguments, "type")) != null) {
            return Optional.of("context " + value);
        }
        if (name.equals("reviewsuggestion") && (value = text(arguments, "id")) != null) {
            return Optional.of("suggestion " + value);
        }
        // 발화 조회처럼 대상이 대화 좌표인 tool — 그 좌표를 그대로 둔다.
        if ((value = text(arguments, "workflowId")) != null) {
            return Optional.of("workflow " + value);
        }
        return Optional.empty();
    }

    /** {@code name} 인자가 가리키는 것의 종류 — tool 이름의 꼬리가 말한다. */
    private static String kindOf(String tool) {
        if (tool.endsWith("expression")) {
            return "expression";
        }
        if (tool.endsWith("join")) {
            return "join";
        }
        if (tool.endsWith("context")) {
            return "context";
        }
        if (tool.endsWith("file")) {
            return "file";
        }
        // 공통 입구(AuditTargetNamer#versionName)가 Branch 를 대문자로 부른다 — 같은 글자여야 한 Branch 의 줄이 한 모양이다.
        if (tool.endsWith("branch")) {
            return "Branch";
        }
        return "";
    }

    private static String text(Map<String, Object> arguments, String key) {
        Object raw = arguments.get(key);
        if (raw == null) {
            return null;
        }
        String joined = raw instanceof Collection<?> items
                ? items.stream().map(String::valueOf).collect(Collectors.joining(", "))
                : String.valueOf(raw);
        String oneLine = oneLine(joined);
        return oneLine.isEmpty() ? null : oneLine;
    }

    // 공통 입구(AuditTargetNamer)도 이것으로 접는다 — 두 문이 같은 이름을 다르게 접으면 대상 조각 거르기가 한쪽 줄을 놓친다.
    static String oneLine(String raw) {
        String oneLine = raw == null ? "" : raw.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= MAX_LENGTH ? oneLine : oneLine.substring(0, MAX_LENGTH) + "…";
    }
}
