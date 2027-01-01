package com.daquv.quviagent.llm.egress;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.Socket;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import lombok.extern.slf4j.Slf4j;

/**
 * 이중화 후보 중 살아 있는 서버를 고르는 단일 자리 — 고객 인프라에 LB 가 없어도 호출하는 쪽이 스스로 판단한다.
 * LLM 주소·SQL Proxy 주소·그 밖의 외부 HTTP endpoint 가 같은 판단을 공유한다.
 *
 * <p>불변: 후보가 둘 이상인 주소만 등록·점검한다 — 하나만 적은 주소는 상태를 만들지 않고 동작도 그대로다. 모두 죽었다고 판단해도
 * 호출을 막지 않고 첫 후보로 보낸다(판단이 틀렸을 때 서비스가 멈추지 않게). 등록되지 않은 주소의 보고는 무시한다.
 *
 * <p>비-Spring 정적 컨텍스트(LLM 설정 생성)에서도 읽어야 해서 {@link EgressTls} 와 같이 정적 한 벌이고, 설정은 기동 시
 * {@link #configure} 가 한 번 싣는다.
 */
@Slf4j
public final class EndpointHealth {

    /**
     * {@code HTTP}: 5xx 가 아닌 답이 오면 산다 — health 경로가 없는 서버(LLM provider·MCP server·고객이 만든 gateway)는 404·401 로
     * 답하므로 "답한다"가 곧 살아 있다는 뜻이다. {@code STRICT}: 200 만 산다(health 경로를 가진 서버용). {@code TCP}: 연결만 본다.
     */
    public enum ProbeMode { HTTP, STRICT, TCP }

    public record Settings(long intervalMs, long timeoutMs, String path, ProbeMode mode) {
        public static final Settings DEFAULT = new Settings(10_000, 2_000, "/health", ProbeMode.HTTP);
    }

    /** 한 후보 서버를 점검해 살아 있으면 true. {@code target} 은 그 서버로 가는 실제 호출이 고른 대상 종류다. */
    @FunctionalInterface
    interface Prober {
        boolean probe(String origin, EgressTarget target, Settings settings);
    }

    /** HTTP 가 아닌 서버를 후보로 적는 접두 — 연결만 점검한다. */
    public static final String TCP_SCHEME = "tcp://";

    private static final long IDLE_EVICT_MS = Duration.ofHours(1).toMillis();
    private static final int PROBE_THREADS = 4;

    private static final EndpointHealth SHARED = new EndpointHealth(Settings.DEFAULT, EndpointHealth::probeOverNetwork,
            System::currentTimeMillis, true);

    private static final class Entry {
        volatile boolean up = true;
        volatile long lastRequestedAt;
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final Map<String, EgressTarget> declaredTargets = new ConcurrentHashMap<>();
    private final Prober prober;
    private final LongSupplier clock;
    private final boolean scheduled;
    private volatile Settings settings;
    private ScheduledExecutorService scheduler;
    private ExecutorService probePool;

    EndpointHealth(Settings settings, Prober prober, LongSupplier clock, boolean scheduled) {
        this.settings = settings;
        this.prober = prober;
        this.clock = clock;
        this.scheduled = scheduled;
    }

    public static EndpointHealth shared() {
        return SHARED;
    }

    /** 계약: 기동 시 한 번. 이미 도는 점검 주기는 다음 회차부터 새 값을 따른다. */
    public static synchronized void configure(Settings settings, EgressHttpClient egress) {
        SHARED.settings = settings;
        transport = egress;
    }

    /**
     * 이 후보들로 가는 실제 호출이 고른 대상 종류를 점검에 알린다 — 점검이 그 호출과 같은 검증 skip 판단을 받는다. 계약: 실제 호출마다
     * 그 호출이 egress 에 넘기는 값으로 부른다. 알리지 않은 서버는 검증하고, 한 서버에 둘이 갈리면 검증하는 쪽이 남는다.
     */
    public void declare(List<String> candidates, EgressTarget target) {
        if (candidates == null || candidates.size() < 2 || target == null) {
            return;
        }
        for (String candidate : candidates) {
            String origin = EndpointCandidates.originOf(candidate);
            if (origin != null) {
                declaredTargets.merge(origin, target, (declared, next) -> declared == EgressTarget.PUBLIC ? declared : next);
            }
        }
    }

    /**
     * 호출 하나가 쓸 주소 — 적은 순서에서 살아 있다고 판단한 첫 후보. 후보가 하나뿐이거나 모두 죽었다고 판단하면 첫 후보다.
     *
     * @return 후보가 없으면 {@code null}
     */
    public String resolve(List<String> candidates) {
        List<String> ordered = order(candidates);
        return ordered.isEmpty() ? null : ordered.get(0);
    }

    /**
     * 시도할 순서 — 살아 있다고 판단한 후보를 적은 순서대로, 그 뒤에 죽었다고 판단한 후보를 적은 순서대로. 모든 후보가 들어 있다:
     * 호출하는 쪽이 앞에서부터 시도해 판단이 틀려도 닿는 서버를 찾는다. 후보가 하나뿐이면 상태를 만들지 않고 그대로 돌려준다.
     */
    public List<String> order(List<String> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        if (candidates.size() == 1) {
            return candidates;
        }
        long now = clock.getAsLong();
        List<String> alive = new ArrayList<>();
        List<String> dead = new ArrayList<>();
        for (String candidate : candidates) {
            String origin = EndpointCandidates.originOf(candidate);
            if (origin == null) {
                alive.add(candidate);
                continue;
            }
            Entry entry = entries.computeIfAbsent(origin, o -> new Entry());
            entry.lastRequestedAt = now;
            (entry.up ? alive : dead).add(candidate);
        }
        startScheduler();
        alive.addAll(dead);
        return alive;
    }

    /**
     * {@code url} 로 가던 호출이 서버에 닿지 못했을 때 같은 호출 안에서 이어 보낼 주소 — {@code candidates} 의 나머지 후보를 시도할
     * 순서대로, {@code url} 이 후보 뒤에 이어 붙인 경로는 그대로 붙여서. 호출하는 쪽이 후보 주소에 경로를 이어 붙여 부르는 경우(LLM 주소)를
     * 위한 것이다.
     *
     * <p>계약: {@code candidates} 는 그 호출의 설정에 적힌 목록이어야 한다 — 다른 설정의 서버로는 요청(과 그 인증 header)을 보내지 않는다.
     *
     * @return 후보가 하나뿐이거나 {@code url} 이 어느 후보로도 시작하지 않으면 빈 목록
     */
    public List<String> alternativesOf(List<String> candidates, String url) {
        if (url == null || candidates == null || candidates.size() < 2) {
            return List.of();
        }
        String chosen = null;
        for (String candidate : candidates) {
            String base = stripTrailingSlash(candidate);
            if (startsAtBoundary(url, base) && (chosen == null || base.length() > stripTrailingSlash(chosen).length())) {
                chosen = candidate;
            }
        }
        if (chosen == null) {
            return List.of();
        }
        String rest = url.substring(stripTrailingSlash(chosen).length());
        List<String> out = new ArrayList<>();
        for (String candidate : order(candidates)) {
            if (!candidate.equals(chosen)) {
                out.add(stripTrailingSlash(candidate) + rest);
            }
        }
        return out;
    }

    /**
     * {@link #alternativesOf(List, String)} 에 후보 주소를 실제 endpoint 로 바꾸는 규칙({@code urlModes}, 예: LLM URL 정규화)을 얹은 것 —
     * {@code url} 이 어느 후보에 한 규칙을 적용한 값(뒤의 query 는 무관)이면 나머지 후보에도 같은 규칙을 적용한다. 맞는 규칙이 없으면
     * 경로를 이어 붙인다.
     */
    public List<String> alternativesOf(List<String> candidates, String url, List<UnaryOperator<String>> urlModes) {
        if (url == null || candidates == null || candidates.size() < 2) {
            return List.of();
        }
        // 이어 붙이기만 하면 후보마다 적은 형태(bare host·…/v1·풀 endpoint)가 다를 때 첫 후보의 남은 경로가 다른 후보에 잘못 붙는다.
        for (UnaryOperator<String> mode : urlModes) {
            List<String> endpoints = candidates.stream().map(mode).toList();
            for (String endpoint : endpoints) {
                if (endpoint != null && url.startsWith(endpoint)
                        && (url.length() == endpoint.length() || url.charAt(endpoint.length()) == '?'
                                || url.charAt(endpoint.length()) == '#')) {
                    return alternativesOf(endpoints, url);
                }
            }
        }
        return alternativesOf(candidates, url);
    }

    // 접두사만 보면 http://h:80 이 http://h:8000/v1 을, http://llm 이 http://llm2 를 제 것으로 잡는다.
    private static boolean startsAtBoundary(String url, String base) {
        if (!url.startsWith(base)) {
            return false;
        }
        if (url.length() == base.length()) {
            return true;
        }
        char next = url.charAt(base.length());
        return next == '/' || next == '?' || next == '#';
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    /** 후보가 하나뿐이거나 아직 등록되지 않은 주소는 살아 있는 것으로 본다. */
    public boolean isUp(String url) {
        Entry entry = entryOf(url);
        return entry == null || entry.up;
    }

    /**
     * 후보를 앞에서부터 시도한다 — 서버에 닿지 못한 실패(연결 거부·연결 시간 초과·이름 풀이 실패)만 다음 후보로 넘어간다. 그런
     * 실패는 요청이 서버에 닿기 전이라 어떤 메서드든 다시 보내도 두 번 실행되지 않는다. 그 밖의 실패는 그대로 던진다.
     *
     * <p>계약: {@code target} 은 {@code attempt} 가 egress 에 넘기는 대상 종류다({@link #declare}).
     */
    public <T> T call(List<String> candidates, EgressTarget target, Attempt<T> attempt) throws IOException {
        declare(candidates, target);
        List<String> ordered = order(candidates);
        IOException last = null;
        for (String candidate : ordered) {
            try {
                return attempt.run(candidate);
            } catch (IOException e) {
                if (ordered.size() == 1 || !isUnreachable(e)) {
                    throw e;
                }
                observeFailure(candidate, e);
                last = e;
            }
        }
        if (last == null) {
            throw new IOException("no endpoint to call");
        }
        throw last;
    }

    @FunctionalInterface
    public interface Attempt<T> {
        T run(String url) throws IOException;
    }

    /** 이 주소로 가던 호출이 연결에 실패했다(연결 거부·연결 시간 초과·502/503/504). 다음 점검 전까지 후순위가 된다. */
    public void reportFailure(String url) {
        Entry entry = entryOf(url);
        if (entry != null && entry.up) {
            entry.up = false;
            log.warn("failover 후보 제외 - {} (호출 실패)", EndpointCandidates.originOf(url));
        }
    }

    /** 응답 상태로 본 관찰 — 2xx 는 복귀, 502/503/504 는 제외 사유다. 그 밖의 상태는 서버가 살아 있다는 뜻이라 상태를 바꾸지 않는다. */
    public void observeStatus(String url, int statusCode) {
        if (statusCode >= 200 && statusCode < 300) {
            reportSuccess(url);
        } else if (statusCode == 502 || statusCode == 503 || statusCode == 504) {
            reportFailure(url);
        }
    }

    /** 전송 실패로 본 관찰 — 서버에 닿지 못한 실패만 제외 사유다. 읽기 시간 초과는 아니다. */
    public void observeFailure(String url, Throwable cause) {
        if (isUnreachable(cause)) {
            reportFailure(url);
        }
    }

    /** 서버에 닿지 못했나 — 연결 거부·연결 시간 초과·이름 풀이 실패·경로 없음. */
    public static boolean isUnreachable(Throwable cause) {
        for (Throwable t = cause; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof ConnectException || t instanceof HttpConnectTimeoutException
                    || t instanceof UnknownHostException || t instanceof NoRouteToHostException) {
                return true;
            }
        }
        return false;
    }

    public void reportSuccess(String url) {
        Entry entry = entryOf(url);
        if (entry != null && !entry.up) {
            entry.up = true;
            log.info("failover 후보 복귀 - {} (호출 성공)", EndpointCandidates.originOf(url));
        }
    }

    /** origin → 살아 있다고 판단하는가. 진단용 읽기 전용 사본. */
    public Map<String, Boolean> snapshot() {
        return entries.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, e -> e.getValue().up));
    }

    /** 점검 한 회차 — 스케줄러가 부르고, 테스트가 직접 부른다. */
    void probeAll() {
        long now = clock.getAsLong();
        Settings current = settings;
        List<Map.Entry<String, Entry>> targets = new ArrayList<>();
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            if (now - e.getValue().lastRequestedAt > IDLE_EVICT_MS) {
                entries.remove(e.getKey());
                declaredTargets.remove(e.getKey());
            } else {
                targets.add(e);
            }
        }
        if (targets.isEmpty()) {
            return;
        }
        List<Callable<Void>> tasks = new ArrayList<>();
        for (Map.Entry<String, Entry> target : targets) {
            tasks.add(() -> {
                applyProbe(target.getKey(), target.getValue(), current);
                return null;
            });
        }
        try {
            if (probePool != null) {
                probePool.invokeAll(tasks);
            } else {
                for (Callable<Void> task : tasks) {
                    task.call();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("failover 점검 회차 실패: {}", e.toString());
        }
    }

    private void applyProbe(String origin, Entry entry, Settings current) {
        boolean alive;
        try {
            alive = prober.probe(origin, declaredTargets.getOrDefault(origin, EgressTarget.PUBLIC), current);
        } catch (RuntimeException e) {
            alive = false;
        }
        if (alive != entry.up) {
            entry.up = alive;
            if (alive) {
                log.info("failover 후보 복귀 - {} (점검 성공)", origin);
            } else {
                log.warn("failover 후보 제외 - {} (점검 실패)", origin);
            }
        }
    }

    private Entry entryOf(String url) {
        String origin = EndpointCandidates.originOf(url);
        return origin == null ? null : entries.get(origin);
    }

    private synchronized void startScheduler() {
        if (!scheduled || scheduler != null) {
            return;
        }
        probePool = Executors.newFixedThreadPool(PROBE_THREADS, daemon("endpoint-probe"));
        scheduler = Executors.newSingleThreadScheduledExecutor(daemon("endpoint-health"));
        scheduler.scheduleWithFixedDelay(this::safeProbeAll, 0, Math.max(1, settings.intervalMs()), TimeUnit.MILLISECONDS);
    }

    private void safeProbeAll() {
        try {
            probeAll();
        } catch (RuntimeException e) {
            log.debug("failover 점검 회차 예외: {}", e.toString());
        }
    }

    private static ThreadFactory daemon(String name) {
        return runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        };
    }

    private static EgressHttpClient transport;

    // 점검도 고객 경계를 넘는 호출이라 egress HTTP client 를 지나 실제 호출과 같은 대상별 검증 skip 판단을 받는다. 기동이 아직
    // 싣지 않았으면(Spring 밖의 단위 테스트 등) 같은 transport 를 하나 만들어 쓴다.
    private static synchronized EgressHttpClient transport(Duration timeout) {
        if (transport == null) {
            transport = new EgressHttpClient(timeout.toMillis());
        }
        return transport;
    }

    static boolean probeOverNetwork(String origin, EgressTarget target, Settings settings) {
        return probeOverNetwork(transport(Duration.ofMillis(settings.timeoutMs())), origin, target, settings);
    }

    static boolean probeOverNetwork(EgressHttpClient egress, String origin, EgressTarget target, Settings settings) {
        URI uri = URI.create(origin);
        try {
            // tcp:// 후보(직결 DB 등 HTTP 가 아닌 서버)는 설정과 무관하게 연결만 본다 — 그쪽엔 health 경로가 없다.
            if (settings.mode() == ProbeMode.TCP || origin.startsWith(TCP_SCHEME)) {
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(uri.getHost(), uri.getPort()), (int) settings.timeoutMs());
                    return true;
                }
            }
            int status = egress.probe(target, origin + settings.path(), settings.timeoutMs());
            return settings.mode() == ProbeMode.STRICT ? status == 200 : status < 500;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
