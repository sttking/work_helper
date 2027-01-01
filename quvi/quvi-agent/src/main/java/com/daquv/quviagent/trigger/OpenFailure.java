package com.daquv.quviagent.trigger;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

import com.daquv.quviagent.llm.common.LlmFailures;

/** 대화를 열거나 출처를 읽지 못한 예외를 주인이 읽을 까닭 한 줄로 옮긴다 — 원인의 사슬을 따라 무엇이 왜 실패했는지, 비밀값과 서버의 경로 없이. */
final class OpenFailure {

    private static final int MAX_CAUSES = 5;
    private static final int MAX_CHARS_EACH = 200;
    private static final Pattern AUTH_SCHEME = Pattern.compile("(?i)\\b(bearer|basic)\\s+[^\\s\"',;]+");
    private static final Pattern NAMED_SECRET = Pattern.compile("(?i)([\\w-]*(?:token|secret|password|passwd|pwd|api[_-]?key"
            + "|access[_-]?key|authorization|credential)[\\w-]*[\"']?\\s*[=:]\\s*)(?:\"[^\"]*\"|'[^']*'|[^\\s\"',;&)}]+)");
    private static final Pattern USER_INFO = Pattern.compile("(?i)([a-z][a-z0-9+.-]*://)[^\\s/@]+@");
    // 이름 없이 적힌 열쇠 — 알려진 앞머리와 JWT.
    private static final Pattern BARE_SECRET = Pattern.compile("\\b(?:sk-|gh[a-z]_|github_pat_|xox[a-z]-|AKIA|AIza)[\\w-]{8,}"
            + "|\\beyJ[\\w-]+\\.[\\w-]+(?:\\.[\\w-]*)?");

    private OpenFailure() {
    }

    static String reason(Throwable failure) {
        Set<String> causes = new LinkedHashSet<>();
        Throwable t = failure;
        for (int i = 0; t != null && i < MAX_CAUSES; i++) {
            String message = t.getMessage() == null ? "" : redact(t.getMessage().strip().lines().findFirst().orElse(""));
            causes.add(t.getClass().getSimpleName() + (message.isEmpty() ? ""
                    : ": " + TriggerRecords.cut(message, MAX_CHARS_EACH)));
            t = t.getCause();
        }
        return String.join(" <- ", causes);
    }

    static String redact(String text) {
        String out = USER_INFO.matcher(text).replaceAll("$1***@");
        out = AUTH_SCHEME.matcher(out).replaceAll("$1 ***");
        out = NAMED_SECRET.matcher(out).replaceAll("$1***");
        out = BARE_SECRET.matcher(out).replaceAll("***");
        return LlmFailures.redactPaths(LlmFailures.redactKeys(out)).strip();
    }
}
