package com.daquv.quviagent.llm.claude;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Claude model id 로 요청 칸을 정한다 — 세대마다 받는 칸이 달라서다. 규칙은 계열과 버전의 하한으로 적는다: 같은 계열의 다음
 * 버전은 하한 위라 그대로 따라온다. 모르는 id(계열·버전을 못 읽음)는 옛 모델로 본다 — 옛 요청 꼴 그대로다.
 */
final class ClaudeModels {

    // claude-opus-5-5, claude-sonnet-4-20250514, anthropic.claude-opus-4-8, claude-opus-4-5@20251101 — 날짜(8자리)는 버전이 아니다.
    private static final Pattern ID = Pattern.compile("claude-(opus|sonnet|haiku|fable|mythos)(?:-(\\d{1,2})(?:-(\\d{1,2}))?)?(?![0-9])");

    private ClaudeModels() {
    }

    private record Version(String family, int major, int minor) {
        boolean atLeast(int maj, int min) {
            return major > maj || major == maj && minor >= min;
        }
    }

    private static Version parse(String modelName) {
        if (modelName == null) {
            return null;
        }
        Matcher m = ID.matcher(modelName.toLowerCase(Locale.ROOT));
        if (!m.find()) {
            return null;
        }
        String family = m.group(1);
        if (m.group(2) == null) {
            // Fable·Mythos 는 버전과 무관하게 같은 규칙이라 버전이 없어도 읽는다. 나머지는 버전을 못 읽은 id 라 옛 모델로 본다.
            return isAllVersions(family) ? new Version(family, Integer.MAX_VALUE, 0) : null;
        }
        int major = Integer.parseInt(m.group(2));
        int minor = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
        return new Version(family, major, minor);
    }

    private static boolean isAllVersions(String family) {
        return "fable".equals(family) || "mythos".equals(family);
    }

    /**
     * thinking 은 {@code adaptive} 로만 켠다 — {@code budget_tokens} 와 sampling 칸({@code temperature})은 400 이다.
     * Opus 4.7 부터, Sonnet 5 부터, Fable·Mythos 전부.
     */
    static boolean adaptiveOnly(String modelName) {
        Version v = parse(modelName);
        if (v == null) {
            return false;
        }
        return switch (v.family()) {
            case "fable", "mythos" -> true;
            case "opus" -> v.atLeast(4, 7);
            case "sonnet" -> v.atLeast(5, 0);
            default -> false;
        };
    }

    /**
     * {@code thinking} 을 싣지 않아도 생각하며 돈다 — Opus 5 부터, Sonnet 5 부터, Fable·Mythos 전부. Opus 4.7·4.8 은 싣지 않으면
     * 생각하지 않는다.
     */
    static boolean thinksByDefault(String modelName) {
        Version v = parse(modelName);
        if (v == null) {
            return false;
        }
        return switch (v.family()) {
            case "fable", "mythos" -> true;
            case "opus", "sonnet" -> v.atLeast(5, 0);
            default -> false;
        };
    }
}
