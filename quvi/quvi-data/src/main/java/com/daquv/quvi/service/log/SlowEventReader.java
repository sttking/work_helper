package com.daquv.quvi.service.log;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quvi.config.LogSourceProperties;
import com.daquv.quvi.config.LogSourceProperties.LogSourceEntry;
import com.daquv.quvi.config.LogSourceProperties.Transport;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 등록된 로그 소스 ring 에서 슬로우 신호 라인(또는 로그 수준이 ERROR 인 라인)만 골라 최근 것부터 돌려준다 — admin
 * "최근 slow 이벤트" 뷰의 유일한 재료다.
 *
 * <p>계약: <b>저장하지 않는다.</b> 읽는 것은 {@link LogRingBuffer} 뿐이라 보이는 범위는 소스별로 지금 ring 에
 * 남은 이벤트이고(건수·글자 수 상한 중 먼저 찬 쪽까지), 프로세스가 재시작되면 비어 있다. 사고 후 분석의 정본은 여전히
 * 컨테이너 stdout 이다 — 이 화면은 살아 있는 동안의 조회용.
 *
 * <p>함정: 파싱은 logback 패턴에 의존한다(두 앱 모두 {@code 시각 레벨 [스레드] [MDC] 로거 - 메시지}).
 * 패턴이 바뀌면 여기서 조용히 필드가 비는데, 그때도 {@code raw} 는 항상 채워 화면이 빈 표가 되지 않게
 * 한다 — 파싱 실패가 "이벤트 없음"으로 보이면 안 된다.
 */
@Service
public class SlowEventReader {

    public static final int DEFAULT_LIMIT = 200;

    public static final int MAX_LIMIT = 1000;

    /** 지연 신호가 아니라 로그 수준이 ERROR 인 줄. {@link #recentErrors} 로만 나온다. */
    public static final String ERROR_KIND = "ERROR";

    // 예외가 딸린 줄은 스택까지 한 덩어리다 — 표에는 첫 줄만, 원문은 이 상한까지만 싣는다.
    private static final int MAX_ERROR_RAW = 4000;

    /** 신호 종류를 가르는 표식. 메시지 맨 앞에 온다. */
    private static final List<String> MARKERS = List.of(
            "SLOW REQUEST", "SLOW QUERY", "SLOW ACQUIRE", "SLOW DELEGATION", "SLOW INTROSPECTION");

    private static final Pattern LINE = Pattern.compile(
            "^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3})\\s+\\S+\\s+"
                    + "\\[([^\\]]*)\\]\\s+\\[([^\\]]*)\\]\\s+(?:\\[[^\\]]*\\]\\s+)?\\S+\\s+-\\s+(.*)$");

    private static final Pattern ERROR_LINE = Pattern.compile(
            "^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3})\\s+ERROR\\s+"
                    + "\\[([^\\]]*)\\]\\s+\\[([^\\]]*)\\]\\s+(?:\\[[^\\]]*\\]\\s+)?\\S+\\s+-\\s+(.*)$",
            Pattern.DOTALL);

    /** 메시지의 첫 {@code <숫자>ms} = 그 신호의 대표 소요시간 (요청 총 시간 / 쿼리 시간 / 획득 대기). */
    private static final Pattern ELAPSED = Pattern.compile("\\b(\\d+)ms\\b");

    private final LogSourceProperties properties;
    private final LogRingBuffer ring;

    @Autowired
    public SlowEventReader(LogSourceProperties properties) {
        this(properties, LogRingBuffer.shared());
    }

    SlowEventReader(LogSourceProperties properties, LogRingBuffer ring) {
        this.properties = properties;
        this.ring = ring;
    }

    /**
     * @param time  로그 라인의 시각. 파싱 실패 시 null
     * @param kind  {@link #MARKERS} 중 하나, ERROR 줄이면 {@link #ERROR_KIND}
     * @param trace quvi-data 는 {@code sessionId/workflowId}, web_quvi 는 {@code requestId}
     * @param raw   원본 라인. 파싱이 어긋나도 화면이 보여줄 수 있는 마지막 보루
     */
    public record SlowEvent(String source, String time, String kind, Long elapsedMs,
                            String thread, String trace, String message, String raw) {
    }

    /**
     * @param lines 지금 ring 에 있는 항목(로그 이벤트) 수, 신호가 아닌 것 포함 — 화면이 보이는 범위로 말하는 값이다.
     *              0 이면 이 소스는 볼 로그가 없다 — PUSH 소스라면 재시작 뒤 push 가 한 번도 닿지 않았다는 뜻이다
     */
    public record SourceState(String name, Transport transport, int lines) {
    }

    public List<SlowEvent> recent(int limit) {
        return collect(limit, false, null);
    }

    // 지연 신호와 따로 읽는다 — 한 목록에 섞으면 건수 상한 안에서 서로를 밀어낸다.
    public List<SlowEvent> recentErrors(int limit) {
        return collect(limit, true, null);
    }

    /** 한 소스의 것만 — 건수 상한은 그 소스 안에서 걸린다(다른 소스의 새 줄이 이 소스의 줄을 밀어내지 않는다). */
    public List<SlowEvent> recent(int limit, String source) {
        return collect(limit, false, source);
    }

    public List<SlowEvent> recentErrors(int limit, String source) {
        return collect(limit, true, source);
    }

    private List<SlowEvent> collect(int limit, boolean errors, String onlySource) {
        List<SlowEvent> events = new ArrayList<>();
        for (LogSourceEntry entry : properties.sources()) {
            if (onlySource != null && !onlySource.equals(entry.name())) {
                continue;
            }
            for (String line : LogSecretMasker.mask(ring.snapshot(entry.name()))) {
                SlowEvent event = errors ? parseError(entry.name(), line) : parse(entry.name(), line);
                if (event != null) {
                    events.add(event);
                }
            }
        }
        // 소스가 둘이라 ring 순서만으로는 시간순이 아니다 (web_quvi 는 배치로 push 된다).
        // 형식이 고정폭이라 문자열 비교가 곧 시간 비교다.
        events.sort(Comparator.comparing(SlowEvent::time,
                Comparator.nullsFirst(Comparator.<String>naturalOrder())).reversed());

        int capped = Math.min(Math.max(limit, 1), MAX_LIMIT);
        return events.size() <= capped ? events : List.copyOf(events.subList(0, capped));
    }

    // 이벤트 0건만으로는 "느린 것이 없었다"와 "이 소스의 로그가 오지 않는다"를 가를 수 없다 —
    // web_quvi 는 push 가 꺼진 기본 배포에서 ring 이 영영 비어 있다.
    public List<SourceState> sources() {
        return properties.sources().stream()
                .map(e -> new SourceState(e.name(), e.transport(), ring.size(e.name())))
                .toList();
    }

    private SlowEvent parseError(String source, String raw) {
        Matcher matcher = ERROR_LINE.matcher(raw);
        if (!matcher.matches()) {
            return null;
        }
        String message = matcher.group(4);
        int firstLineEnd = message.indexOf('\n');
        String firstLine = firstLineEnd < 0 ? message : message.substring(0, firstLineEnd);
        String capped = raw.length() > MAX_ERROR_RAW ? raw.substring(0, MAX_ERROR_RAW) : raw;
        return new SlowEvent(source, matcher.group(1), ERROR_KIND, null, matcher.group(2), matcher.group(3),
                firstLine.stripTrailing(), capped);
    }

    private SlowEvent parse(String source, String raw) {
        Matcher matcher = LINE.matcher(raw);
        if (!matcher.matches()) {
            // 패턴이 안 맞아도 표식이 있으면 버리지 않는다 — raw 만 채워 내보낸다.
            String kind = markerOf(raw, false);
            return kind == null ? null : new SlowEvent(source, null, kind, null, null, null, raw, raw);
        }
        String message = matcher.group(4);
        String kind = markerOf(message, true);
        if (kind == null) {
            return null;
        }
        return new SlowEvent(source, matcher.group(1), kind, elapsedMs(message),
                matcher.group(2), matcher.group(3), message, raw);
    }

    private static String markerOf(String text, boolean atStart) {
        for (String marker : MARKERS) {
            if (atStart ? text.startsWith(marker) : text.contains(marker)) {
                return marker;
            }
        }
        return null;
    }

    private static Long elapsedMs(String message) {
        Matcher matcher = ELAPSED.matcher(message);
        if (!matcher.find()) {
            return null;
        }
        try {
            return Long.parseLong(matcher.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
