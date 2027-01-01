package com.daquv.quvi.service.log;

import java.util.ArrayList;
import java.util.List;

import com.daquv.quvi.config.LogSourceProperties;
import com.daquv.quvi.config.LogSourceProperties.LogSourceEntry;
import com.daquv.quvi.config.LogSourceProperties.Transport;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — 조회 화면은 보이는 범위가 ring 잔량이라는 사실을 화면에 말한다. 그 전제를
 * 잠근다: 화면이 범위를 말하려면 <b>ring 에 있는 이벤트가 실제로 이벤트로 나와야</b> 하는데, 이
 * 투영은 logback 패턴 문자열에 의존해서 패턴이 바뀌면 예외 없이 조용히 0건이 된다 — 그러면
 * "이벤트 없음"과 "파서가 죽음"이 같은 화면이 된다.
 *
 * <p>같은 이유로 소스별 ring 줄 수를 함께 낸다 — 이벤트 0건은 "느린 것이 없었다"일 수도,
 * "그 소스의 로그가 한 줄도 오지 않았다"(push 가 꺼진 web_quvi)일 수도 있다.
 *
 * <p>"조회 표면은 신호를 저장하지 않는다"도 여기서 따라온다: 입력이 ring 뿐이라 이 테스트는
 * 저장소 없이 성립한다.
 *
 * Rule: OBS-C4, OBS-C5, OBS-I7, OBS-I9
 */
class SlowEventReaderTest {

    private static final String QUVI_LINE =
            "2026-08-25 14:03:11.481 WARN  [http-nio-8199-exec-7] [/no-agent] "
            + "c.d.q.c.f.SlowRequestFilter - SLOW REQUEST GET /api/users 3420ms status=200 "
            + "(db 210ms/3q max 180ms, acquire 5ms, async=false)";

    private static final String WEB_LINE =
            "2026-08-25 14:03:12.002 WARN  [http-nio-8010-exec-2] [3f0c-abcd] "
            + "c.d.w.c.f.SlowRequestFilter - SLOW REQUEST GET /admin/users 3100ms status=200 "
            + "(quvi 3000ms/1calls max 3000ms, async=false)";

    private static final String INTROSPECTION_LINE =
            "2026-09-30 10:12:01.300 WARN  [http-nio-8199-exec-3] [/no-agent] "
            + "c.d.q.s.InformationSchemaService - SLOW INTROSPECTION 482113ms tables connectionId=1 "
            + "schema=HR target=* rows=812";

    private static final String QUERY_LINE =
            "2026-08-25 14:03:10.900 WARN  [QuviDbExec-2] [sess-1/wf-9] "
            + "c.d.q.c.o.ObservedDataSource - SLOW QUERY 1200ms — SELECT id FROM quvi_user";

    private static final String NOISE_LINE =
            "2026-08-25 14:03:09.100 INFO  [main] [/no-agent] c.d.q.QuviApplication - Started QuviApplication";

    private final LogRingBuffer ring = new LogRingBuffer();

    @Test
    void parsesIntrospectionSignalWithItsElapsed() {
        SlowEventReader reader = readerOn("t-parse-introspection", INTROSPECTION_LINE);

        SlowEventReader.SlowEvent event = reader.recent(10).get(0);

        assertThat(event.kind()).isEqualTo("SLOW INTROSPECTION");
        assertThat(event.elapsedMs()).isEqualTo(482113L);
    }

    @Test
    void parsesQuviLineIntoFields() {
        SlowEventReader reader = readerOn("t-parse-quvi", QUVI_LINE);

        List<SlowEventReader.SlowEvent> events = reader.recent(10);

        assertThat(events).hasSize(1);
        SlowEventReader.SlowEvent event = events.get(0);
        assertThat(event.source()).isEqualTo("t-parse-quvi");
        assertThat(event.time()).isEqualTo("2026-08-25 14:03:11.481");
        assertThat(event.kind()).isEqualTo("SLOW REQUEST");
        assertThat(event.elapsedMs()).isEqualTo(3420L);
        assertThat(event.thread()).isEqualTo("http-nio-8199-exec-7");
        assertThat(event.trace()).isEqualTo("/no-agent");
        assertThat(event.message()).startsWith("SLOW REQUEST GET /api/users");
        assertThat(event.raw()).isEqualTo(QUVI_LINE);
    }

    @Test
    void parsesQuviLineThatCarriesTheRequestIdInASecondBracket() {
        String line = "2026-08-25 14:03:11.481 WARN  [http-nio-8199-exec-7] [/no-agent] [9d1f2c4e-5a60-4b8e-8f0a-2f7c1c1d3a11] "
                + "c.d.q.c.f.SlowRequestFilter - SLOW REQUEST GET /api/users 3420ms status=200";
        SlowEventReader reader = readerOn("t-parse-quvi-request-id", line);

        SlowEventReader.SlowEvent event = reader.recent(10).get(0);

        assertThat(event.kind()).isEqualTo("SLOW REQUEST");
        assertThat(event.elapsedMs()).isEqualTo(3420L);
        assertThat(event.trace()).isEqualTo("/no-agent");
        assertThat(event.message()).startsWith("SLOW REQUEST GET /api/users");
    }

    @Test
    void errorLevelLinesComeOutOfTheSameRingWithTheFirstLineAsMessageAndTheStackCapped() {
        String error = "2026-10-22 09:00:01.100 ERROR [http-nio-8199-exec-2] [/no-agent] [req-1] "
                + "c.d.q.e.GlobalExceptionHandler - BusinessException [오류 ID: req-1]: [500 INTERNAL_SERVER_ERROR] boom\n"
                + "com.daquv.quvi.exception.BusinessException: boom\n\tat com.daquv.quvi.X.y(X.java:1)"
                + "\n\tat x.Y.z(Y.java:2)".repeat(400);
        SlowEventReader reader = readerOn("t-errors", QUVI_LINE, NOISE_LINE, error);

        List<SlowEventReader.SlowEvent> errors = reader.recentErrors(10);

        assertThat(errors).hasSize(1);
        SlowEventReader.SlowEvent event = errors.get(0);
        assertThat(event.kind()).isEqualTo("ERROR");
        assertThat(event.time()).isEqualTo("2026-10-22 09:00:01.100");
        assertThat(event.trace()).isEqualTo("/no-agent");
        assertThat(event.message()).startsWith("BusinessException [오류 ID: req-1]").doesNotContain("\n");
        assertThat(event.raw()).contains("at com.daquv.quvi.X.y").hasSize(4000);
        assertThat(reader.recent(10)).extracting(SlowEventReader.SlowEvent::kind).containsExactly("SLOW REQUEST");
    }

    @Test
    void parsesWebQuviLineWhoseTraceStampIsARequestId() {
        SlowEventReader reader = readerOn("t-parse-web", WEB_LINE);

        SlowEventReader.SlowEvent event = reader.recent(10).get(0);

        assertThat(event.kind()).isEqualTo("SLOW REQUEST");
        assertThat(event.elapsedMs()).isEqualTo(3100L);
        assertThat(event.trace()).isEqualTo("3f0c-abcd");
    }

    @Test
    void ignoresLinesThatAreNotSlowSignals() {
        SlowEventReader reader = readerOn("t-noise", NOISE_LINE, QUERY_LINE);

        List<SlowEventReader.SlowEvent> events = reader.recent(10);

        assertThat(events).hasSize(1);
        assertThat(events.get(0).kind()).isEqualTo("SLOW QUERY");
        assertThat(events.get(0).elapsedMs()).isEqualTo(1200L);
    }

    @Test
    void mergesSourcesNewestFirst() {
        ring.append("t-merge-a", QUERY_LINE);   // 14:03:10.900
        ring.append("t-merge-a", QUVI_LINE);    // 14:03:11.481
        ring.append("t-merge-b", WEB_LINE);     // 14:03:12.002

        SlowEventReader reader = new SlowEventReader(propertiesFor("t-merge-a", "t-merge-b"), ring);

        assertThat(reader.recent(10))
                .extracting(SlowEventReader.SlowEvent::time)
                .containsExactly("2026-08-25 14:03:12.002",
                                 "2026-08-25 14:03:11.481",
                                 "2026-08-25 14:03:10.900");
    }

    @Test
    void keepsUnparseableLinesInsteadOfDroppingThem() {
        // logback 패턴이 바뀐 상황을 흉내낸다 — 표식은 남아 있고 앞부분 형식만 어긋난다.
        String broken = "?? 형식이 바뀐 라인 SLOW QUERY 999ms — SELECT 1";
        SlowEventReader reader = readerOn("t-broken", broken);

        SlowEventReader.SlowEvent event = reader.recent(10).get(0);

        assertThat(event.kind()).isEqualTo("SLOW QUERY");
        assertThat(event.time()).isNull();
        assertThat(event.raw()).isEqualTo(broken);
        assertThat(event.message()).isEqualTo(broken);
    }

    @Test
    void limitTakesTheNewestAndIsClamped() {
        ring.append("t-limit", QUERY_LINE);
        ring.append("t-limit", QUVI_LINE);
        ring.append("t-limit", WEB_LINE);

        SlowEventReader reader = new SlowEventReader(propertiesFor("t-limit"), ring);

        assertThat(reader.recent(2))
                .extracting(SlowEventReader.SlowEvent::time)
                .containsExactly("2026-08-25 14:03:12.002", "2026-08-25 14:03:11.481");
        // 0 이하는 1건으로 올라붙는다 — 화면이 limit=0 을 보내도 빈 표가 되지 않는다.
        assertThat(reader.recent(0)).hasSize(1);
    }

    @Test
    void sourceWithEmptyRingIsToldApartFromSourceWithNoSlowEvents() {
        ring.append("t-state-quiet", NOISE_LINE);
        SlowEventReader reader = new SlowEventReader(propertiesFor("t-state-quiet", "t-state-unpushed"), ring);

        assertThat(reader.recent(10)).isEmpty();
        assertThat(reader.sources())
                .extracting(SlowEventReader.SourceState::name, SlowEventReader.SourceState::lines)
                .containsExactly(
                        tuple("t-state-quiet", 1),
                        tuple("t-state-unpushed", 0));
    }

    // ── helpers ──────────────────────────────────────────────────

    /** 한 소스를 읽는 조회는 그 소스의 줄 안에서 건수 상한이 걸린다 — 다른 소스의 새 줄이 이 소스의 줄을 밀어내지 않는다. */
    @Test
    void aSourcesListIsCappedWithinThatSource_notOutOfTheMergedOne() {
        ring.append("t-only-quvi", QUVI_LINE);
        ring.append("t-only-quvi", QUERY_LINE);
        ring.append("t-only-web", WEB_LINE);
        SlowEventReader reader = new SlowEventReader(propertiesFor("t-only-quvi", "t-only-web"), ring);

        assertThat(reader.recent(1)).extracting(SlowEventReader.SlowEvent::source).containsExactly("t-only-web");
        assertThat(reader.recent(1, "t-only-quvi")).extracting(SlowEventReader.SlowEvent::source)
                .containsExactly("t-only-quvi");
        assertThat(reader.recent(10, "t-only-quvi")).hasSize(2);
        assertThat(reader.recent(10, "no-such-source")).isEmpty();
    }

    private SlowEventReader readerOn(String source, String... lines) {
        for (String line : lines) {
            ring.append(source, line);
        }
        return new SlowEventReader(propertiesFor(source), ring);
    }

    private LogSourceProperties propertiesFor(String... sources) {
        List<LogSourceEntry> entries = new ArrayList<>();
        for (String name : sources) {
            entries.add(new LogSourceEntry(name, Transport.SELF, name));
        }
        return new LogSourceProperties(5000, 2_000_000, entries);
    }
}
