package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.KeyPlacement;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Paging;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.PagingKind;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.net.ssl.SSLSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — HTTP 원천은 일시 오류(연결 실패·429·5xx)를 실행 안에서 세 번째 시도까지 다시 부르고, 다른 오류는 바로 실패하며, 쪽 넘김은
 * 덜 찬 쪽에서 멈추고 쪽 상한에 닿으면 일부만 넘기지 않고 실패한다. 쪽 크기를 모르면(크기 칸을 보내지 않고 정의도 적지 않으면) 덜 찬
 * 쪽에서 멈추지 않는다. 범위 쪽 넘김은 쪽마다 첫·끝 레코드 위치를 주소에 채우고 크기만큼 나아간다. 한 원천을 나란히 부르는
 * 받기들은 정의의 최소 간격을 함께 지킨다. 응답이 말한 전체 건수보다 덜 받고 쪽 넘김이 끝나면 실패한다.
 * Rule: DP-I8
 */
class HttpSourceRetryTest {

    private static final RunVariables VARS = new RunVariables(LocalDate.of(2026, 12, 12), null);

    /** 정해 둔 응답을 차례로 돌려주는 egress — 받은 주소를 남긴다. */
    static final class ScriptedEgress extends EgressHttpClient {
        final Deque<Object> script = new ArrayDeque<>();
        final List<String> urls = new ArrayList<>();

        ScriptedEgress() {
            super(1000);
        }

        @Override
        public HttpResponse<byte[]> sendBytes(EgressTarget target, String method, String url, byte[] body,
                                              Map<String, String> headers, long readTimeoutMs) throws IOException {
            urls.add(url);
            Object next = script.removeFirst();
            if (next instanceof IOException e) throw e;
            Object[] r = (Object[]) next;
            return response((Integer) r[0], (String) r[1], r.length > 2 ? (String) r[2] : "application/json");
        }
    }

    private static HttpSourceFetcher fetcher(ScriptedEgress egress, int maxPages) {
        return new HttpSourceFetcher(egress, new ObjectMapper(), ms -> { }, maxPages, 1000, 1);
    }

    private static HttpSource source(Paging paging) {
        return source(paging, null);
    }

    private static HttpSource source(Paging paging, Integer minIntervalMs) {
        return new HttpSource("GET", "https://api.example.com/items", Map.of("date", "${date:yyyyMMdd:-1}"), null, null,
                KeyPlacement.QUERY, "serviceKey", null, "items", paging, minIntervalMs);
    }

    private static String items(int n) {
        StringBuilder sb = new StringBuilder("{\"items\":[");
        for (int i = 0; i < n; i++) sb.append(i == 0 ? "" : ",").append("{\"a\":").append(i).append('}');
        return sb.append("]}").toString();
    }

    @Test
    void transientFailuresAreRetriedUpToTheThirdAttempt() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new IOException("reset"));
        egress.script.add(new Object[]{503, "busy"});
        egress.script.add(new Object[]{200, "{\"items\":[{\"a\":1}]}"});
        List<String> pages = new ArrayList<>();

        int n = fetcher(egress, 10).fetch(source(null), "k", VARS, (p, body) -> pages.add(body));

        assertThat(n).isEqualTo(1);
        assertThat(pages).containsExactly("{\"items\":[{\"a\":1}]}");
        assertThat(egress.urls).hasSize(3).allMatch(u -> u.contains("date=20261211") && u.contains("serviceKey=k"));
    }

    @Test
    void theThirdTransientFailureFailsTheRun() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{429, "slow down"});
        egress.script.add(new Object[]{500, "oops"});
        egress.script.add(new Object[]{502, "gateway"});

        assertThatThrownBy(() -> fetcher(egress, 10).fetch(source(null), "k", VARS, (p, b) -> { }))
                .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("502");
        assertThat(egress.urls).hasSize(3);
    }

    @Test
    void anotherErrorStatusFailsAtOnce() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{401, "bad key"});

        assertThatThrownBy(() -> fetcher(egress, 10).fetch(source(null), "k", VARS, (p, b) -> { }))
                .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("401");
        assertThat(egress.urls).hasSize(1);
    }

    @Test
    void aTransientFailureWithANonTextBodyIsStillRetried() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{503, "<error>busy</error>", "application/xml"});
        egress.script.add(new Object[]{429, "\u0000\u0001", "application/octet-stream"});
        egress.script.add(new Object[]{200, "{\"items\":[{\"a\":1}]}"});

        assertThat(fetcher(egress, 10).fetch(source(null), "k", VARS, (p, b) -> { })).isEqualTo(1);
        assertThat(egress.urls).hasSize(3);
    }

    @Test
    void anotherErrorStatusWithANonTextBodyFailsWithItsStatusAndHead() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{400, "<problem>bad date</problem>", "application/problem+xml"});

        assertThatThrownBy(() -> fetcher(egress, 10).fetch(source(null), "k", VARS, (p, b) -> { }))
                .isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("400").hasMessageContaining("bad date");
        assertThat(egress.urls).hasSize(1);
    }

    @Test
    void pagingStopsAtAShortPageAndFailsAtThePageLimit() {
        Paging paging = new Paging(PagingKind.PAGE, "pageNo", 1, "numOfRows", 2, null, null);
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, "{\"items\":[{\"a\":1},{\"a\":2}]}"});
        egress.script.add(new Object[]{200, "{\"items\":[{\"a\":3}]}"});

        assertThat(fetcher(egress, 10).fetch(source(paging), "k", VARS, (p, b) -> { })).isEqualTo(2);
        assertThat(egress.urls.get(1)).contains("pageNo=2");

        ScriptedEgress full = new ScriptedEgress();
        full.script.add(new Object[]{200, "{\"items\":[{\"a\":1},{\"a\":2}]}"});
        full.script.add(new Object[]{200, "{\"items\":[{\"a\":3},{\"a\":4}]}"});
        assertThatThrownBy(() -> fetcher(full, 2).fetch(source(paging), "k", VARS, (p, b) -> { }))
                .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("쪽 상한");
    }

    @Test
    void aShortPageDoesNotStopPagingWhenThePageSizeIsTheSourcesOwn() {
        Paging paging = new Paging(PagingKind.PAGE, "pageNo", 1, null, null, null, null);
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, items(10)});
        egress.script.add(new Object[]{200, items(10)});
        egress.script.add(new Object[]{200, items(0)});

        assertThat(fetcher(egress, 10).fetch(source(paging), "k", VARS, (p, b) -> { })).isEqualTo(3);
        assertThat(egress.urls).hasSize(3).noneMatch(u -> u.contains("100"));
    }

    @Test
    void aSizeTheDefinitionStatesStopsPagingAtAShortPageEvenWhenNotSent() {
        Paging paging = new Paging(PagingKind.OFFSET, "offset", 0, null, 10, null, null);
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, items(10)});
        egress.script.add(new Object[]{200, items(4)});

        assertThat(fetcher(egress, 10).fetch(source(paging), "k", VARS, (p, b) -> { })).isEqualTo(2);
        assertThat(egress.urls.get(1)).contains("offset=10");
    }

    @Test
    void rangePagingFillsEachPagesFirstAndLastPositionsUntilTheTotal() {
        Paging range = new Paging(PagingKind.RANGE, null, null, null, 2, "svc.list_total_count", null);
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, "{\"svc\":{\"list_total_count\":4,\"row\":[{\"a\":1},{\"a\":2}]}}"});
        egress.script.add(new Object[]{200, "{\"svc\":{\"list_total_count\":4,\"row\":[{\"a\":3},{\"a\":4}]}}"});
        HttpSource src = new HttpSource("GET", "https://api.example.com/${key}/json/svc/${page.start}/${page.end}/",
                null, null, null, KeyPlacement.PATH, null, null, "svc.row", range, null);

        assertThat(fetcher(egress, 10).fetch(src, "k", VARS, (p, b) -> { })).isEqualTo(2);
        assertThat(egress.urls).containsExactly("https://api.example.com/k/json/svc/1/2/",
                "https://api.example.com/k/json/svc/3/4/");
    }

    @Test
    void parallelFetchesOfOneSourceKeepItsMinimumIntervalBetweenEveryCall() throws Exception {
        Paging paging = new Paging(PagingKind.PAGE, "pageNo", 1, "numOfRows", 2, null, null);
        CallPacer pacer = new CallPacer(() -> 0L);
        List<Long> waits = Collections.synchronizedList(new ArrayList<>());
        List<Thread> threads = new ArrayList<>();
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        for (int t = 0; t < 2; t++) {
            ScriptedEgress egress = new ScriptedEgress();
            egress.script.add(new Object[]{200, items(2)});
            egress.script.add(new Object[]{200, items(2)});
            egress.script.add(new Object[]{200, items(1)});
            HttpSourceFetcher f = new HttpSourceFetcher(egress, new ObjectMapper(), waits::add, 10, 1000, 1, pacer);
            threads.add(new Thread(() -> {
                try {
                    f.fetch(source(paging, 1000), "k", VARS, (p, b) -> { });
                } catch (Throwable e) {
                    failures.add(e);
                }
            }));
        }
        for (Thread t : threads) t.start();
        for (Thread t : threads) t.join(10_000);

        assertThat(failures).isEmpty();
        // 시계가 서 있으니 부름 여섯이 받은 자리는 0, 1000, …, 5000 이어야 한다 — 겹친 자리가 있으면 그 둘은 몰려 나갔다.
        assertThat(waits.stream().sorted().toList()).containsExactly(1000L, 2000L, 3000L, 4000L, 5000L);
    }

    static HttpResponse<byte[]> response(int status, String body, String contentType) {
        return new HttpResponse<>() {
            public int statusCode() { return status; }
            public HttpRequest request() { return null; }
            public Optional<HttpResponse<byte[]>> previousResponse() { return Optional.empty(); }
            public HttpHeaders headers() {
                return HttpHeaders.of(Map.of("Content-Type", List.of(contentType)), (a, b) -> true);
            }
            public byte[] body() { return body.getBytes(StandardCharsets.UTF_8); }
            public Optional<SSLSession> sslSession() { return Optional.empty(); }
            public URI uri() { return URI.create("https://api.example.com/items"); }
            public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        };
    }

    private static Object[] counted(int n, int total) {
        return new Object[]{200, "{\"total\":\"" + total + "\"," + items(n).substring(1)};
    }

    private static Paging counting(PagingKind kind, String cursorPath) {
        return new Paging(kind, "p", null, "n", 3, "total", cursorPath);
    }

    @Test
    void pagingThatEndsBelowTheTotalTheSourceGaveFailsInsteadOfLoadingAPart() {
        for (Paging paging : List.of(counting(PagingKind.PAGE, null), counting(PagingKind.OFFSET, null),
                counting(PagingKind.CURSOR, "next"))) {
            ScriptedEgress egress = new ScriptedEgress();
            egress.script.add(counted(paging.kind() == PagingKind.CURSOR ? 2 : 3, 8));
            egress.script.add(counted(2, 8));
            assertThatThrownBy(() -> fetcher(egress, 10).fetch(source(paging), "k", VARS, (p, b) -> { }))
                    .as(paging.kind().name()).isInstanceOf(PipelineRunFailure.class)
                    .hasMessageContaining("전체 8건").hasMessageContaining(paging.kind() == PagingKind.CURSOR ? "2건만" : "5건만");
        }
        ScriptedEgress empty = new ScriptedEgress();
        empty.script.add(counted(0, 8));
        assertThatThrownBy(() -> fetcher(empty, 10).fetch(source(counting(PagingKind.PAGE, null)), "k", VARS, (p, b) -> { }))
                .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("0건만");
    }

    @Test
    void aLastPageWithoutTheTotalIsHeldToTheTotalAnEarlierPageGave() {
        for (Object[] last : List.of(new Object[]{200, items(0)}, new Object[]{200, items(2)})) {
            ScriptedEgress egress = new ScriptedEgress();
            egress.script.add(counted(3, 8));
            egress.script.add(last);
            assertThatThrownBy(() -> fetcher(egress, 10).fetch(source(counting(PagingKind.PAGE, null)), "k", VARS, (p, b) -> { }))
                    .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("전체 8건");
        }
        ScriptedEgress met = new ScriptedEgress();
        met.script.add(counted(3, 5));
        met.script.add(new Object[]{200, items(2)});
        assertThat(fetcher(met, 10).fetch(source(counting(PagingKind.PAGE, null)), "k", VARS, (p, b) -> { })).isEqualTo(2);
    }

    @Test
    void aTotalThatIsMetOrThatTheSourceDoesNotGiveEndsPagingAsBefore() {
        ScriptedEgress met = new ScriptedEgress();
        met.script.add(counted(3, 5));
        met.script.add(counted(2, 5));
        assertThat(fetcher(met, 10).fetch(source(counting(PagingKind.PAGE, null)), "k", VARS, (p, b) -> { })).isEqualTo(2);

        ScriptedEgress none = new ScriptedEgress();
        none.script.add(counted(0, 0));
        assertThat(fetcher(none, 10).fetch(source(counting(PagingKind.PAGE, null)), "k", VARS, (p, b) -> { })).isEqualTo(1);

        ScriptedEgress untold = new ScriptedEgress();
        untold.script.add(new Object[]{200, items(2)});
        assertThat(fetcher(untold, 10).fetch(source(counting(PagingKind.PAGE, null)), "k", VARS, (p, b) -> { })).isEqualTo(1);
    }
}
