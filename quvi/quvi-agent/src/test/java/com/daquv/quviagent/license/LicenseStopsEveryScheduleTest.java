package com.daquv.quviagent.license;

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
            Map.entry("LicensedSockets", "만료된 뒤 열린 WebSocket 을 닫는다 — 만료된 뒤에도 돌아야 한다"),
            Map.entry("TriggerScheduler", "자기 스레드 — onlyWhile 로 tick 마다 License 를 묻는다"),
            Map.entry("SubSessionReports", "자기 스레드 — 기본 채팅에 결과를 전하기 전마다 License 를 묻는다"),
            Map.entry("SessionWaits", "자기 스레드 — 기다리는 것을 읽고 전하기 전마다 License 를 묻는다"),
            Map.entry("PhoneWatch", "자기 스레드 — 사람들의 새 소식을 보고 휴대폰을 울리기 전마다 License 를 묻는다"),
            Map.entry("PhoneLinks", "자기 스레드 — 연결된 휴대폰에 보내기 전마다 License 를 묻고, 거절하는 동안에는 연결도 놓는다"),
            Map.entry("PhoneCalls", "이미 한 부름을 화면이 답할 틈 뒤에 휴대폰에도 울린다 — 새 일을 열지 않는다"),
            Map.entry("PinnedHttpsExchange", "나가는 HTTP 한 번의 시간 상한"),
            Map.entry("EndpointHealth", "나가는 주소의 생존 확인 — DB 를 쓰지 않는다"),
            Map.entry("LlmHttpClient", "LLM stream 의 유휴 상한"),
            Map.entry("StallLimitedBody", "요청이 연 패키지 읽기 한 번의 시간 상한 — 멈춘 본문을 닫기만 하고 새 일을 열지 않는다"),
            Map.entry("DelegateTool", "실행 중인 하위 agent 의 시간 상한"),
            Map.entry("TurnPlace", "인스턴스가 둘일 때 연 턴의 자리를 놓고, 다른 쪽이 끊은 턴을 멈춘다 — 새 일을 열지 않는다"),
            Map.entry("SessionTail", "열린 대화 stream 의 따라잡기(읽기만) — 새 stream 은 관문이 막는다"),
            Map.entry("SessionListTail", "열린 대화 목록 stream 의 따라잡기(읽기만)"),
            Map.entry("StreamSocket", "열린 소켓이 첫 구독을 기다리는 시간 상한 — 요청이 연 일의 감시이고 새 일을 열지 않는다"),
            Map.entry("VoiceSocket", "열린 소켓이 첫 말을 기다리는 시간 상한 — 요청이 연 일의 감시이고 새 일을 열지 않는다"),
            Map.entry("NativeRelaySocket", "앱 링크 소켓의 첫 인사 시간 상한과 로그인 재확인 — 열린 링크를 닫기만 하고 새 일을 열지 않는다"),
            Map.entry("LinkDrain", "교체되는 인스턴스의 앱 링크에 알리고 닫기만 하고 새 일을 열지 않는다"),
            Map.entry("NativeLinks", "링크 위에서 요청이 연 연결의 열림 대기 시간 상한 — 요청이 연 일의 감시이고 새 일을 열지 않는다"));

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
