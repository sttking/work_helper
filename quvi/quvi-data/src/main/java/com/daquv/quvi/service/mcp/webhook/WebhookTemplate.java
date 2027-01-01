package com.daquv.quvi.service.mcp.webhook;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.ProductZone;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectReader;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Webhook 본문 템플릿 — JSON 안의 {@code {{자리}}} 를 값으로 채운다.
 *
 * <p>invariant: 채운 결과는 값이 무엇이든 JSON 이 깨지지 않는다. 자리가 JSON 문자열 <b>안</b>에 있으면 값을 문자열
 * 내용으로 escape 해 넣고, <b>밖</b>에 있으면 JSON 값(문자열은 따옴표째, 행 수는 숫자, 행은 배열)으로 넣는다.
 * 그래서 저장 때 가짜 값으로 한 번 채워 JSON 인지 보면 어떤 값으로 채워도 JSON 이다.
 */
public final class WebhookTemplate {

    public static final String EVENT_NAME = "event.name";
    public static final String SUBSCRIPTION_ID = "subscription.id";
    public static final String FIRED_AT = "fired_at";
    public static final String ROWS_COUNT = "rows.count";
    public static final String ROWS_JSON = "rows.json";
    public static final String NOTIFICATION_SUBJECT = "notification.subject";
    public static final String NOTIFICATION_TEXT = "notification.text";
    public static final List<String> PLACEHOLDERS = List.of(EVENT_NAME, SUBSCRIPTION_ID, FIRED_AT, ROWS_COUNT, ROWS_JSON,
            NOTIFICATION_SUBJECT, NOTIFICATION_TEXT);

    /** {@code {{rows.json}}} 에 싣는 행의 상한. 넘는 행은 버린다 — 행 수는 {@code {{rows.count}}} 가 말한다. */
    public static final int MAX_ROWS = 50;

    // 이름 꼴인 것만 자리로 본다 — 객체가 겹친 JSON({@code [{{"a":1}}]})은 글자 그대로다.
    private static final Pattern PLACEHOLDER = Pattern.compile("^\\s*[A-Za-z0-9_.-]+\\s*$");
    private static final ZoneId KST = ProductZone.ZONE;
    private static final ObjectReader STRICT = JsonMappers.DEFAULT.reader()
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private WebhookTemplate() {}

    /** 저장 전 검사 — 모르는 자리가 있거나 가짜 값으로 채운 꼴이 JSON 이 아니면 {@link BusinessException}(INVALID_INPUT). */
    public static void requireValid(String template) {
        String filled = fill(template, WebhookVariables.sample());
        try {
            STRICT.readTree(filled);
        } catch (JsonProcessingException e) {
            throw invalid("본문 템플릿을 채운 꼴이 JSON 이 아닙니다: " + e.getOriginalMessage());
        }
    }

    /** 저장 전 미리보기 — 가짜 값으로 채운 본문, 틀렸으면 {@code error} 만 있다. */
    public record Preview(String error, String body) {}

    public static Preview preview(String template) {
        if (template == null || template.isBlank()) return new Preview("본문 템플릿이 비었습니다", null);
        try {
            requireValid(template);
            String filled = fill(template, WebhookVariables.sample());
            return new Preview(null, JsonMappers.DEFAULT.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(STRICT.readTree(filled)));
        } catch (BusinessException e) {
            return new Preview(e.getMessage(), null);
        } catch (JsonProcessingException e) {
            return new Preview(e.getOriginalMessage(), null);
        }
    }

    /** 모르는 자리는 {@link BusinessException}(INVALID_INPUT). 이름 꼴이 아니거나 닫히지 않은 중괄호 둘은 글자 그대로 둔다. */
    public static String fill(String template, WebhookVariables vars) {
        StringBuilder out = new StringBuilder(template.length() + 64);
        boolean inString = false;
        int i = 0;
        while (i < template.length()) {
            char c = template.charAt(i);
            if (c == '{' && template.startsWith("{{", i)) {
                int end = template.indexOf("}}", i + 2);
                if (end > 0 && PLACEHOLDER.matcher(template.substring(i + 2, end)).matches()) {
                    String name = template.substring(i + 2, end).trim();
                    out.append(render(name, vars, inString));
                    i = end + 2;
                    continue;
                }
            }
            out.append(c);
            if (inString && c == '\\' && i + 1 < template.length()) {
                out.append(template.charAt(i + 1));
                i += 2;
                continue;
            }
            if (c == '"') inString = !inString;
            i++;
        }
        return out.toString();
    }

    private static String render(String name, WebhookVariables vars, boolean inString) {
        return switch (name) {
            case EVENT_NAME -> string(vars.eventName(), inString);
            case SUBSCRIPTION_ID -> string(vars.subscriptionId(), inString);
            case FIRED_AT -> string(vars.firedAt() == null ? null
                    : DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(vars.firedAt().atZone(KST)), inString);
            case ROWS_COUNT -> String.valueOf(vars.rowCount());
            case NOTIFICATION_SUBJECT -> string(vars.subject(), inString);
            case NOTIFICATION_TEXT -> string(vars.text(), inString);
            case ROWS_JSON -> {
                String json = json(rows(vars));
                yield inString ? escaped(json) : json;
            }
            default -> throw invalid("모르는 자리표시자입니다: {{" + name + "}}. 넣을 수 있는 것: " + PLACEHOLDERS);
        };
    }

    private static List<Map<String, Object>> rows(WebhookVariables vars) {
        List<Map<String, Object>> rows = vars.rows() == null ? List.of() : vars.rows();
        return rows.size() > MAX_ROWS ? rows.subList(0, MAX_ROWS) : rows;
    }

    private static String string(String value, boolean inString) {
        // 없는 값(이벤트 없는 Notification 의 subscription.id 등)은 빈 문자열이다 — 밖에서 null 이면 받는 쪽 타입이 바뀐다.
        if (value == null) return inString ? "" : "\"\"";
        return inString ? escaped(value) : json(value);
    }

    // 따옴표째 JSON 문자열을 만들고 양끝 따옴표를 뗀다 — 문자열 안에 그대로 끼울 수 있는 내용이다.
    private static String escaped(String value) {
        String quoted = json(value);
        return quoted.substring(1, quoted.length() - 1);
    }

    // 행 값에 날짜가 섞여 온다 — 숫자 timestamp 가 아니라 ISO 문자열로 낸다.
    private static String json(Object value) {
        try {
            return JsonMappers.DATE_AS_STRING.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Webhook 본문 값을 JSON 으로 쓰지 못했습니다", e);
        }
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, detail);
    }
}
