package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.http.HttpStatus;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

/** ReadIssues·ReadVersions 와 설정 영역의 view 가 함께 쓰는 응답 — view 의 인자 대조, 거절 사유, 긴 본문 자르기. */
final class ReadToolResponse {

    // 한 번에 싣는 응답 글자 수. diff 하나가 모델 문맥을 다 채우지 않게 자르고, offset 으로 이어 읽는다.
    static final int WINDOW = 12_000;

    private ReadToolResponse() {
    }

    /** 거절 응답을 든 채 handle 밖으로 나온다 — handle 이 잡아 그대로 돌려준다. */
    static final class Rejected extends RuntimeException {

        final String response;

        Rejected(String code, String reason) {
            super(reason, null, false, false);
            this.response = ToolResponse.error(code, reason);
        }
    }

    /** 설정 영역의 view·op 가 받은 칸을 그 인자 record 로 — 형이 틀린 칸은 도구가 인자를 읽지 못한 것과 같게 거절한다. */
    static <T> T bind(Map<String, Object> given, Class<T> type) {
        try {
            return JsonMappers.DEFAULT.convertValue(given == null ? Map.of() : given, type);
        } catch (IllegalArgumentException e) {
            throw new Rejected(ToolResponse.ARGS_PARSE_ERROR, "args parse failed: " + e.getMessage());
        }
    }

    static void rejectUntaken(String view, Map<String, Object> given, Set<String> taken) {
        Set<String> untaken = new TreeSet<>();
        given.forEach((name, value) -> {
            if (value != null && !taken.contains(name)) {
                untaken.add(name);
            }
        });
        if (!untaken.isEmpty()) {
            throw new Rejected(ToolResponse.INVALID_ARGUMENT, "view " + view + " does not take " + untaken
                    + (taken.isEmpty() ? "" : "; it takes " + new TreeSet<>(taken)));
        }
    }

    /** @return {@code allowed} 에 적힌 철자. value 가 null 이면 null */
    static String oneOf(String field, String value, List<String> allowed) {
        if (value == null) {
            return null;
        }
        for (String a : allowed) {
            if (a.equalsIgnoreCase(value.strip())) {
                return a;
            }
        }
        throw new Rejected(ToolResponse.INVALID_ARGUMENT, field + " `" + value + "` is not one of " + allowed);
    }

    static <T> T require(String view, String field, T value) {
        if (value == null) {
            throw new Rejected(ToolResponse.MISSING_ARGUMENT, "view " + view + " needs " + field);
        }
        return value;
    }

    static String read(String view, Integer offset, Supplier<Object> reader) {
        return read(view, offset, WINDOW, reader, new LinkedHashMap<>());
    }

    /** @param window 한 번에 싣는 글자 수 — 모델이 고르지 않는 읽기는 {@link #WINDOW} 다 */
    static String read(String view, Integer offset, int window, Supplier<Object> reader) {
        return read(view, offset, window, reader, new LinkedHashMap<>());
    }

    /** @param notes {@code reader} 가 채우는 칸 — body 곁에 그대로 실린다(창마다) */
    static String read(String view, Integer offset, Supplier<Object> reader, Map<String, Object> notes) {
        return read(view, offset, WINDOW, reader, notes);
    }

    static String read(String view, Integer offset, int window, Supplier<Object> reader, Map<String, Object> notes) {
        Object data;
        try {
            data = reader.get();
        } catch (BusinessException e) {
            HttpStatus status = e.getHttpStatus();
            if (status == null || status.is5xxServerError()) {
                throw e;
            }
            String code = status == HttpStatus.FORBIDDEN || status == HttpStatus.UNAUTHORIZED
                    ? ToolResponse.NOT_AUTHORIZED : ToolResponse.INVALID_ARGUMENT;
            return ToolResponse.error(code, view + ": " + e.getMessage());
        }
        String body;
        try {
            body = JsonMappers.DATE_AS_STRING.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            return ToolResponse.error(ToolResponse.INTERNAL_ERROR, view + ": the response could not be read");
        }
        int from = offset == null ? 0 : offset;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("view", view);
        out.putAll(notes);
        if (from == 0 && body.length() <= window) {
            out.put("body", data);
            return ToolResponse.success(out);
        }
        if (from < 0 || from >= body.length()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "offset " + from + " is outside the body of " + body.length() + " characters");
        }
        int to = Math.min(body.length(), from + window);
        out.put("totalChars", body.length());
        out.put("offset", from);
        out.put("nextOffset", to < body.length() ? to : null);
        out.put("bodyText", body.substring(from, to));
        return ToolResponse.success(out);
    }
}
