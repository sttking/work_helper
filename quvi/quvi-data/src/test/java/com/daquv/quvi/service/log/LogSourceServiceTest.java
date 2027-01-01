package com.daquv.quvi.service.log;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.config.LogSourceProperties;
import com.daquv.quvi.config.LogSourceProperties.LogSourceEntry;
import com.daquv.quvi.config.LogSourceProperties.Transport;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 사전 등록된 source 만 logical name 으로 접근한다.
 * PUSH transport 로 등록된 source 만 ingest 를 수용하고 SELF/미등록 source 는 거부함을
 * 잠근다 — 외부 push 가 임의 source ring 을 오염시키지 못하게 하는 capability 경계.
 *
 * 한 번의 push 가 싣는 줄 수는 ring capacity 로 끊기고, 줄은 registry 의 철자로 쌓임도 잠근다.
 *
 * <p>읽기는 command 가 무엇을 골랐든 소스가 지금 든 항목 수를 함께 돌려준다 — grep 0건이 "빈 ring" 과 같아 보이지 않게.
 *
 * Rule: OBS-C6, OBS-I16, OBS-I8
 */
class LogSourceServiceTest {

    private LogSourceService service() {
        LogSourceProperties props = new LogSourceProperties(100, 2_000_000, List.of(
                new LogSourceEntry("quvi", Transport.SELF, "self"),
                new LogSourceEntry("web_quvi", Transport.PUSH, "push")
        ));
        return new LogSourceService(props, new InstanceIdProvider("test"), new LogRingBuffer());
    }

    @Test
    void ingest_accepts_only_push_transport_source() {
        LogSourceService svc = service();

        // Given/When/Then — PUSH source 는 적재 (수용 줄 수 반환)
        assertThat(svc.ingest("web_quvi", List.of("a", "b"))).isEqualTo(2);

        // SELF / 미등록 source 는 -1 (거부)
        assertThat(svc.ingest("quvi", List.of("x"))).isEqualTo(-1);
        assertThat(svc.ingest("unknown", List.of("x"))).isEqualTo(-1);
    }

    @Test
    void ingest_stores_under_the_registered_spelling_so_read_finds_it() {
        LogSourceProperties props = new LogSourceProperties(100, 2_000_000, List.of(
                new LogSourceEntry("ingest_canon_src", Transport.PUSH, "push")));
        LogRingBuffer ring = new LogRingBuffer();
        LogSourceService svc = new LogSourceService(props, new InstanceIdProvider("test"), ring);

        // 호출자가 철자를 달리 보내도 read 가 보는 ring(registry 철자)에 쌓인다.
        assertThat(svc.ingest("INGEST_CANON_SRC", List.of("line-1"))).isEqualTo(1);

        assertThat(ring.snapshot("ingest_canon_src")).containsExactly("line-1");
        assertThat(ring.snapshot("INGEST_CANON_SRC")).isEmpty();
    }

    @Test
    void ingest_keeps_only_the_newest_ring_capacity_lines_of_one_call() {
        LogSourceProperties props = new LogSourceProperties(3, 2_000_000, List.of(
                new LogSourceEntry("ingest_cap_src", Transport.PUSH, "push")));
        LogRingBuffer ring = new LogRingBuffer();
        LogSourceService svc = new LogSourceService(props, new InstanceIdProvider("test"), ring);

        int accepted = svc.ingest("ingest_cap_src", List.of("a", "b", "c", "d", "e"));

        assertThat(accepted).isEqualTo(3);
        assertThat(ring.snapshot("ingest_cap_src")).containsExactly("c", "d", "e");
    }

    @Test
    void read_tells_no_match_apart_from_an_empty_source() {
        LogSourceProperties props = new LogSourceProperties(100, 2_000_000, List.of(
                new LogSourceEntry("held_full_src", Transport.PUSH, "push"),
                new LogSourceEntry("held_empty_src", Transport.PUSH, "push")));
        LogSourceService svc = new LogSourceService(props, new InstanceIdProvider("test"), new LogRingBuffer());
        svc.ingest("held_full_src", List.of("INFO ok", "INFO fine"));

        LogSourceService.LogReadResult noMatch =
                svc.read(new LogSourceService.LogReadRequest("held_full_src", "grep 'SLOW '"), 10_000);
        LogSourceService.LogReadResult empty =
                svc.read(new LogSourceService.LogReadRequest("held_empty_src", "grep 'SLOW '"), 10_000);

        assertThat(noMatch.lineCount()).isZero();
        assertThat(noMatch.heldEvents()).isEqualTo(2);
        assertThat(empty.lineCount()).isZero();
        assertThat(empty.heldEvents()).isZero();
    }

    @Test
    void read_turns_a_regex_that_recurses_too_deep_into_an_error_result() throws InterruptedException {
        // 긴 한 줄에서 그룹 반복 정규식이 StackOverflowError(Error)를 내면 도구 호출이 아니라 agent 스레드가 끝난다.
        LogSourceProperties props = new LogSourceProperties(100, 2_000_000, List.of(
                new LogSourceEntry("read_deep_src", Transport.PUSH, "push")));
        LogSourceService svc = new LogSourceService(props, new InstanceIdProvider("test"), new LogRingBuffer());
        svc.ingest("read_deep_src", List.of("a".repeat(1_000_000)));

        // 넘칠지는 스레드의 스택 크기와 JIT 가 이 코드를 컴파일했는지에 달려 테스트 스레드에서는 가끔 넘치지 않는다 —
        // 작은 스택의 스레드에서 불러 늘 넘치게 한다.
        AtomicReference<LogSourceService.LogReadResult> read = new AtomicReference<>();
        Thread small = new Thread(null, () -> read.set(
                svc.read(new LogSourceService.LogReadRequest("read_deep_src", "grep -E '^(a|b)*$'"), 10_000)),
                "small-stack", 256 * 1024);
        small.start();
        small.join();
        LogSourceService.LogReadResult result = read.get();

        assertThat(result).isNotNull();
        assertThat(result.error()).contains("too deep");
        assertThat(result.output()).isNull();
    }
}
