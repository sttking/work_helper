package com.daquv.quviagent.adapter.claude;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Month;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quviagent.adapter.event.LimitKind;

/**
 * Claude 가 한 말에서 장애(한도·과부하·인증)를 가려낸다 — 판정은 이 한 곳이다. Claude 는 529 과부하·구독 한도를 예외가 아니라
 * 응답 글로 말하고 정상 종료하므로 글을 읽는 것이 유일한 길이고, 그래서 가장 큰 위험은 오탐이다: Claude 가 이 판정을 설명하며
 * 문구를 인용하면 그것이 다시 걸린다. 에러 자체와 에러에 대한 설명을 가르는 {@link #looksLikeProse}·{@link #isQuoted} 가 그 방어다.
 *
 * <p>계약: 한 줄씩 본다 — 첫 줄에서 잡히면 거기서 끝난다. 못 읽는 리셋 시각은 null 이다.
 */
final class ClaudeLimitJudge {

    /** @param resetAt 알 수 있을 때만 */
    record Judgement(LimitKind kind, Instant resetAt, boolean retryable) {
    }

    private record Needle(String text, LimitKind kind, boolean retryable) {
    }

    /** 순서가 우선순위다 — 구체적인 것이 앞. */
    private static final List<Needle> NEEDLES = List.of(
            new Needle("api error: 529", LimitKind.UNAVAILABLE, true),
            new Needle("overloaded_error", LimitKind.UNAVAILABLE, true),
            new Needle("usage limit reached", LimitKind.QUOTA, false),
            new Needle("api error: 429", LimitKind.RATE, true),
            new Needle("rate_limit_error", LimitKind.RATE, true),
            new Needle("api error: 401", LimitKind.AUTH, false),
            new Needle("authentication_error", LimitKind.AUTH, false),
            new Needle("not logged in", LimitKind.AUTH, false),
            new Needle("oauth token has expired", LimitKind.AUTH, false));

    /** "You've hit your weekly limit · resets …" — 창 이름(session·weekly·5-hour…)은 계속 새로 생긴다. */
    private static final Pattern ANY_LIMIT = Pattern.compile("hit your ([a-z0-9-]+(?: [a-z0-9-]+)?) limit");
    /** 5시간 창의 이름들 — 이 창의 리셋은 늘 다섯 시간 안이다. */
    private static final Pattern SESSION_WINDOW = Pattern.compile("session|5[- ]?hour");
    private static final Duration SESSION_LENGTH = Duration.ofHours(5);
    private static final Pattern API_5XX = Pattern.compile("api error: 5\\d\\d");
    private static final Pattern RESET = Pattern.compile("resets?(?: at| in)?\\s+([^\\n]*?)(?:\\s*[.·]\\s*$|$)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HANGUL = Pattern.compile("[가-힣ㄱ-ㆎ]");
    private static final Pattern ZONE = Pattern.compile("\\(([A-Za-z_]+(?:/[A-Za-z_+\\-0-9]+)*)\\)\\s*$");
    private static final Pattern ABSOLUTE = Pattern.compile(
            "^(?:([A-Za-z]{3,9})\\s+(\\d{1,2}),?\\s+)?(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)", Pattern.CASE_INSENSITIVE);
    private static final Pattern RELATIVE = Pattern.compile("^(\\d+)\\s*(minute|hour|day)s?\\b", Pattern.CASE_INSENSITIVE);

    private ClaudeLimitJudge() {
    }

    /**
     * @param text      Claude 가 한 말(여러 줄 가능)
     * @param apiStatus 결과가 알려 준 HTTP 상태. 모르면 null — 글에서 못 잡았을 때만 쓴다
     */
    static Optional<Judgement> judge(String text, Integer apiStatus, Instant now) {
        if (text != null && !text.isBlank()) {
            for (String line : text.split("\n")) {
                Optional<Judgement> hit = judgeLine(line, now);
                if (hit.isPresent()) {
                    return hit;
                }
            }
        }
        return byStatus(apiStatus);
    }

    private static Optional<Judgement> byStatus(Integer status) {
        if (status == null) {
            return Optional.empty();
        }
        if (status == 429) {
            return Optional.of(new Judgement(LimitKind.RATE, null, true));
        }
        if (status == 401) {
            return Optional.of(new Judgement(LimitKind.AUTH, null, false));
        }
        return status >= 500 && status <= 599 ? Optional.of(new Judgement(LimitKind.UNAVAILABLE, null, true))
                : Optional.empty();
    }

    private static Optional<Judgement> judgeLine(String line, Instant now) {
        if (line.isBlank() || looksLikeProse(line)) {
            return Optional.empty();
        }
        String lower = line.toLowerCase(Locale.ROOT);
        LimitKind kind = null;
        boolean retryable = false;
        for (Needle n : NEEDLES) {
            int at = lower.indexOf(n.text());
            if (at >= 0 && !isQuoted(lower, at, n.text().length())) {
                kind = n.kind();
                retryable = n.retryable();
                break;
            }
        }
        if (kind == null) {
            Matcher m = ANY_LIMIT.matcher(lower);
            if (m.find() && !isQuoted(lower, m.start(), m.end() - m.start())) {
                kind = LimitKind.QUOTA;
            }
        }
        if (kind == null) {
            Matcher m = API_5XX.matcher(lower);
            if (m.find() && !isQuoted(lower, m.start(), m.end() - m.start())) {
                kind = LimitKind.UNAVAILABLE;
                retryable = true;
            }
        }
        return kind == null ? Optional.empty()
                : Optional.of(new Judgement(kind, resetAt(line, now, namesSessionWindow(lower)), retryable));
    }

    /** 에러가 아니라 에러를 설명하는 글인가. 느슨하게 두는 쪽이 안전하다 — 놓친 장애는 다음에 또 잡히고 오탐은 그때마다 사람을 부른다. */
    private static boolean looksLikeProse(String line) {
        if (HANGUL.matcher(line).find()) {
            return true;
        }
        String t = line.stripLeading();
        return line.contains("**") || t.startsWith("- ") || t.startsWith("* ") || t.startsWith("#");
    }

    /** 백틱·큰따옴표 인용 부호로 감싼 매칭은 그 문구를 가리키는 글이다. 따옴표는 일부러 뺀다 — 진짜 에러의 JSON 본문이 토큰을 따옴표로 감싼다. */
    private static boolean isQuoted(String line, int start, int len) {
        char before = start > 0 ? line.charAt(start - 1) : ' ';
        int end = start + len;
        char after = end < line.length() ? line.charAt(end) : ' ';
        return isQuote(before) || isQuote(after);
    }

    private static boolean isQuote(char c) {
        return c == '`' || c == '“' || c == '”';
    }

    private static boolean namesSessionWindow(String lower) {
        Matcher m = ANY_LIMIT.matcher(lower);
        return m.find() && SESSION_WINDOW.matcher(m.group(1)).matches();
    }

    private static Instant resetAt(String line, Instant now, boolean sessionWindow) {
        Matcher m = RESET.matcher(line);
        if (!m.find()) {
            return null;
        }
        return parseReset(m.group(1).trim(), now, sessionWindow);
    }

    /** "Dec 20, 10pm (Asia/Seoul)" · "3pm (Asia/Seoul)" · "2 hours". 시간대 없는 절대 시각, 못 읽는 글, 이미 끝난 5시간 창은 null. */
    private static Instant parseReset(String raw, Instant now, boolean sessionWindow) {
        Matcher rel = RELATIVE.matcher(raw);
        if (rel.find()) {
            long n = Long.parseLong(rel.group(1));
            String unit = rel.group(2).toLowerCase(Locale.ROOT);
            return now.plusSeconds(n * switch (unit) {
                case "minute" -> 60L;
                case "hour" -> 3600L;
                default -> 86_400L;
            });
        }
        Matcher zone = ZONE.matcher(raw);
        if (!zone.find()) {
            return null;
        }
        try {
            ZoneId zoneId = ZoneId.of(zone.group(1));
            Matcher abs = ABSOLUTE.matcher(raw.substring(0, zone.start()).trim());
            if (!abs.find()) {
                return null;
            }
            int hour = Integer.parseInt(abs.group(3)) % 12 + (abs.group(5).equalsIgnoreCase("pm") ? 12 : 0);
            int minute = abs.group(4) == null ? 0 : Integer.parseInt(abs.group(4));
            ZonedDateTime local = now.atZone(zoneId);
            LocalDate date;
            if (abs.group(1) == null) {
                date = local.toLocalDate();
                if (sessionWindow) {
                    return sessionReset(LocalDateTime.of(date, LocalTime.of(hour, minute)).atZone(zoneId), now);
                }
                if (!LocalDateTime.of(date, LocalTime.of(hour, minute)).atZone(zoneId).toInstant().isAfter(now)) {
                    date = date.plusDays(1);
                }
            } else {
                Month month = month(abs.group(1));
                if (month == null) {
                    return null;
                }
                date = LocalDate.of(local.getYear(), month, Integer.parseInt(abs.group(2)));
                if (LocalDateTime.of(date, LocalTime.of(hour, minute)).atZone(zoneId).toInstant().isBefore(now.minusSeconds(86_400))) {
                    date = date.plusYears(1);
                }
            }
            return LocalDateTime.of(date, LocalTime.of(hour, minute)).atZone(zoneId).toInstant();
        } catch (DateTimeException | NumberFormatException e) {
            return null;
        }
    }

    // 방금 지난 시각을 내일로 읽으면 끝난 한도가 계정을 하루 빼 둔다 — 내일의 그 시각이 다섯 시간 안일 때만 내일이다.
    private static Instant sessionReset(ZonedDateTime today, Instant now) {
        Instant latest = now.plus(SESSION_LENGTH);
        if (today.toInstant().isAfter(now)) {
            return today.toInstant().isAfter(latest) ? latest : today.toInstant();
        }
        Instant tomorrow = today.plusDays(1).toInstant();
        return tomorrow.isAfter(latest) ? null : tomorrow;
    }

    private static Month month(String name) {
        String prefix = name.substring(0, 3).toLowerCase(Locale.ROOT);
        for (Month m : Month.values()) {
            if (m.name().substring(0, 3).toLowerCase(Locale.ROOT).equals(prefix)) {
                return m;
            }
        }
        return null;
    }
}
