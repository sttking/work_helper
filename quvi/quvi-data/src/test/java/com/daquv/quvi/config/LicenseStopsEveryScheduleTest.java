package com.daquv.quvi.config;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import com.daquv.quvi.service.auth.DeploymentLicense;
import org.junit.jupiter.api.Test;
import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 요청 없이 도는 일은 License 가 서비스를 거절하는 동안 돌지 않는다. 모든 {@code @Scheduled} 가 도는 풀은
 *          실행마다 License 를 묻고, 그 풀 밖에서 일정을 여는 자리는 아래 목록뿐이다 — 모두 요청이 연 일의 감시(시간 상한·취소)이거나
 *          연결 유지이고, 스스로 새 일을 열지 않는다. 목록에 없는 자리가 생기면 이 시험이 깨진다.
 *
 * Rule: DEP-D23
 */
class LicenseStopsEveryScheduleTest {

    private static final Pattern OWN_SCHEDULER = Pattern.compile(
            "newSingleThreadScheduledExecutor|newScheduledThreadPool|new ScheduledThreadPoolExecutor|new Timer\\(");

    // 클래스 → 왜 License 를 묻지 않아도 되는가.
    private static final Map<String, String> OUTSIDE_THE_POOL = Map.ofEntries(
            Map.entry("DeploymentLicense", "License 자신의 매일 안내 — 만료된 뒤에도 돌아야 한다"),
            Map.entry("PinnedHttpsExchange", "나가는 HTTP 한 번의 시간 상한"),
            Map.entry("EndpointHealth", "나가는 주소의 생존 확인 — DB 를 쓰지 않는다"),
            Map.entry("McpEventStreams", "열린 SSE 의 heartbeat — 새 연결은 관문이 막는다"),
            Map.entry("FederationSubstrate", "실행 중인 문장의 시간 상한"),
            Map.entry("DocumentSqlRunner", "실행 중인 문장의 시간 상한"),
            Map.entry("DriftWatchRunner", "요청(켜기·가져오기·merge)이 연 재판정만 돈다 — 주기는 @Scheduled"),
            Map.entry("ConnectionPoolCache", "물러난 연결 풀 닫기"),
            Map.entry("SqlExecutor", "실행 중인 문장의 시간 상한"),
            Map.entry("McpServerStreamStore", "끝난 MCP stream 의 정리"));

    @Test
    void everySchedulerOutsideTheLicensedPoolIsListedWithItsReason() throws IOException {
        TreeSet<String> found = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src", "main", "java"))) {
            for (Path file : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                if (OWN_SCHEDULER.matcher(Files.readString(file)).find()) {
                    found.add(file.getFileName().toString().replace(".java", ""));
                }
            }
        }
        assertThat(found).isEqualTo(new TreeSet<>(OUTSIDE_THE_POOL.keySet()));
    }

    @Test
    void theScheduledPoolSkipsEveryRunWhileRefusedAndRunsAgainWhenServing() throws Exception {
        DeploymentLicense license = mock(DeploymentLicense.class);
        AtomicBoolean serving = new AtomicBoolean(false);
        when(license.serving()).thenAnswer(i -> serving.get());
        ThreadPoolTaskScheduler scheduler = new LicenseSchedulingConfig()
                .taskScheduler(new ThreadPoolTaskSchedulerBuilder().poolSize(1), license);
        scheduler.initialize();
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch ranAfterServing = new CountDownLatch(1);
        try {
            scheduler.scheduleAtFixedRate(() -> {
                runs.incrementAndGet();
                ranAfterServing.countDown();
            }, Duration.ofMillis(10));
            Thread.sleep(200);
            assertThat(runs.get()).isZero();

            serving.set(true);
            assertThat(ranAfterServing.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            scheduler.shutdown();
        }
    }
}
