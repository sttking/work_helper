package com.daquv.quviagent.credential;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.scheduling.annotation.Scheduled;

import com.daquv.quviagent.adapter.PoolCredentials;
import com.daquv.quviagent.adapter.claude.ClaudeUsageProbe;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * Claude 계정들의 5시간·7일 사용률 — 풀의 계정마다 매 주기 한 번 읽어 이 프로세스의 메모리에 둔다. 풀이 새 대화에 줄 계정을 고르는 것과
 * 화면이 보이는 것이 이것을 쓴다. 인스턴스마다 따로 읽는다(값은 계정의 것이라 같다).
 *
 * <p>읽지 못한 계정은 마지막 값을 쥐지 않고 비운다 — 오래된 값이 여유로 읽히면 안 된다. 읽기는 로그인 파일을 쓰지 않는다: 만료한 접근
 * 토큰은 읽지 못한 것으로 두고, 계정의 다음 실제 호출이 CLI 로 갱신한다.
 */
@Slf4j
public class ClaudeUsage {

    /** 이 값보다 오래된 읽기는 쓰지 않는다 — 세 번 못 읽은 만큼. */
    static final Duration STALE_AFTER = Duration.ofMinutes(3);

    /** 읽은 값 한 줄. {@code problem} 이 있으면 못 읽은 것이다. */
    public record Reading(Integer fiveHourUtil, Instant fiveHourReset, Integer sevenDayUtil, Instant sevenDayReset,
                          String status, String problem, Instant readAt) {

        /**
         * 읽은 값으로 볼 때 이 계정을 배정에서 뺄 때 — 다 찬 창이 끝나는 때(둘 다면 늦은 쪽), 없으면 null. 전체 상태의
         * {@code rejected} 는 어느 창인지 말하지 않아 5시간 창에 둔다. 리셋 시각이 없는 창(요금제에 없는 창)은 빼지 않는다.
         */
        Instant outUntil(Instant now) {
            boolean fiveFull = (fiveHourUtil != null && fiveHourUtil >= 100)
                    || (status != null && status.toLowerCase(Locale.ROOT).contains("reject"));
            Instant until = fiveFull && fiveHourReset != null && fiveHourReset.isAfter(now) ? fiveHourReset : null;
            if (sevenDayUtil != null && sevenDayUtil >= 100 && sevenDayReset != null && sevenDayReset.isAfter(now)
                    && (until == null || sevenDayReset.isAfter(until))) {
                until = sevenDayReset;
            }
            return until;
        }

        /** 읽은 때에 이 계정을 막는 것이 없었는가. 상태를 모르거나 다 찬 창이 있으면 아니다. */
        boolean open() {
            return ("allowed".equalsIgnoreCase(status) || "allowed_warning".equalsIgnoreCase(status))
                    && (fiveHourUtil == null || fiveHourUtil < 100) && (sevenDayUtil == null || sevenDayUtil < 100);
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private final OrchestratorAccounts accounts;
    private final ClaudeUsageProbe.Http http;
    private final Duration timeout;
    private final Clock clock;
    private final boolean enabled;
    private final Map<String, Reading> readings = new ConcurrentHashMap<>();
    private final Map<String, Integer> warned = new ConcurrentHashMap<>();
    private final Executor moves;
    private final AtomicBoolean moving = new AtomicBoolean();
    private volatile FullAccountNotices notices = FullAccountNotices.NONE;

    ClaudeUsage(OrchestratorAccounts accounts, ClaudeUsageProbe.Http http, Duration timeout, Clock clock, boolean enabled) {
        this(accounts, http, timeout, clock, enabled, Runnable::run);
    }

    /**
     * @param moves 대화를 옮기는 일이 도는 곳 — 도는 턴이 멈추고 샌드박스가 답하기를 기다리므로, 이 인스턴스의 생존 기록과 스레드를 나눠
     *              쓰면 기다리는 동안 죽은 것으로 보인다
     */
    ClaudeUsage(OrchestratorAccounts accounts, ClaudeUsageProbe.Http http, Duration timeout, Clock clock, boolean enabled,
                Executor moves) {
        this.moves = moves;
        this.enabled = enabled;
        this.accounts = accounts;
        this.http = http;
        this.timeout = timeout;
        this.clock = clock;
    }

    public void notices(FullAccountNotices notices) {
        this.notices = notices;
    }

    /** 이 계정의 지금 쓸 수 있는 읽기 — 못 읽었거나 오래됐으면 비어 있다. */
    public Optional<Reading> of(String account) {
        Reading reading = readings.get(account);
        return reading == null || reading.problem() != null
                || (reading.fiveHourUtil() == null && reading.sevenDayUtil() == null)
                || reading.readAt().plus(STALE_AFTER).isBefore(clock.instant()) ? Optional.empty() : Optional.of(reading);
    }

    @Scheduled(initialDelayString = "${quvi.agent.credentials.usage.poll-ms:60000}",
            fixedDelayString = "${quvi.agent.credentials.usage.poll-ms:60000}")
    void scheduled() {
        try {
            poll();
        } catch (RuntimeException e) {
            log.warn("[claude-usage] 읽기 실패 — 다음 차례에 다시: {}", e.toString());
        }
    }

    void poll() {
        if (!enabled) {
            return;
        }
        Map<String, PoolCredentials.Entry> current = new ConcurrentHashMap<>();
        Map<String, Reading> full = new LinkedHashMap<>();
        for (PoolCredentials.Entry entry : accounts.entries(OrchestratorAccounts.Kind.CLAUDE)) {
            current.put(entry.name(), entry);
            if (!entry.signedIn()) {
                readings.remove(entry.name());
                continue;
            }
            String token = entry.token() != null ? entry.token() : accessToken(entry.dir()).orElse(null);
            if (token == null) {
                readings.put(entry.name(), new Reading(null, null, null, null, null, "token_unreadable", clock.instant()));
                continue;
            }
            ClaudeUsageProbe.Result result = ClaudeUsageProbe.probe(token, timeout, http);
            if (!result.ok()) {
                readings.put(entry.name(), new Reading(null, null, null, null, null, result.problem(), clock.instant()));
                continue;
            }
            ClaudeUsageProbe.Reading r = result.reading();
            Reading read = new Reading(r.fiveHourUtil(), r.fiveHourReset(), r.sevenDayUtil(), r.sevenDayReset(),
                    r.status(), null, clock.instant());
            readings.put(entry.name(), read);
            accounts.recordHistory(entry.name(), read);
            // 표에 적는다 — 다음 읽기에 실패해도 리셋까지 빠지고, 인스턴스들이 같이 본다.
            Instant out = read.outUntil(clock.instant());
            if (out != null) {
                if (accounts.holdOut(entry.name(), out)) {
                    log.warn("[claude-usage] account {} has a full window — held out until {}", entry.name(), out);
                }
            } else if (read.open() && entry.limitedAt(clock.instant())
                    // 읽기 전에 본 보류만 푼다 — 읽는 사이에 새로 잡힌 보류에는 이 읽기가 아무 말도 하지 못한다.
                    && accounts.releaseHold(entry.name(), entry.limitedUntil())) {
                log.info("[claude-usage] account {} reads {} — the hold until {} is taken off", entry.name(), r.status(),
                        entry.limitedUntil());
            }
            accounts.recordEmail(entry.name(), r.email());
            warn(entry.name(), r.sevenDayUtil());
            if (r.sevenDayUtil() != null && r.sevenDayUtil() >= PoolCredentials.NEARLY_FULL) {
                full.put(entry.name(), read);
            } else if (r.sevenDayUtil() != null) {
                notices.roomAgain(entry.name());
            }
        }
        readings.keySet().retainAll(current.keySet());
        warned.keySet().retainAll(current.keySet());
        // 옮길 곳은 이번에 읽은 값 전부로 고른다 — 읽는 도중에는 뒤 계정의 값이 아직 없다.
        if (full.isEmpty() || !moving.compareAndSet(false, true)) {
            return;
        }
        boolean handed = false;
        try {
            moves.execute(() -> {
                try {
                    full.forEach(this::moveOff);
                } finally {
                    moving.set(false);
                }
            });
            handed = true;
        } finally {
            if (!handed) {
                moving.set(false);
            }
        }
    }

    private void moveOff(String account, Reading read) {
        int util = read.sevenDayUtil();
        try {
            accounts.moveOff(OrchestratorAccounts.Kind.CLAUDE, account, util >= 100 ? OrchestratorAccounts.Step.TURNS
                    : util >= 99 ? OrchestratorAccounts.Step.BACKGROUND : OrchestratorAccounts.Step.IDLE)
                    .ifPresent(done -> notices.tell(account, util, read.sevenDayReset(), done));
        } catch (RuntimeException e) {
            log.warn("[claude-usage] moving the conversations off {} failed — next poll: {}", account, e.toString());
        }
    }

    // 98·99·100% 는 한 계정에 한 단계씩 한 번만 말한다 — 값이 내려가면 다음에 다시 오를 때 다시 말한다.
    private void warn(String account, Integer util) {
        int step = util == null ? 0 : util >= 100 ? 100 : util >= 99 ? 99 : util >= 98 ? 98 : 0;
        int before = warned.getOrDefault(account, 0);
        warned.put(account, step);
        if (step > before) {
            log.warn("[claude-usage] account {} reached {}% of its 7-day window — new conversations avoid it while another is below {}%",
                    account, step, PoolCredentials.NEARLY_FULL);
        }
    }

    /** 로그인 파일의 접근 토큰 — 만료했거나 읽을 수 없으면 비어 있다. 파일은 읽기만 하고 토큰을 어디에도 싣지 않는다. */
    Optional<String> accessToken(Path dir) {
        try {
            JsonNode oauth = JSON.readTree(Files.readString(dir.resolve(".credentials.json"))).path("claudeAiOauth");
            String token = oauth.path("accessToken").asText("");
            long expiresAt = oauth.path("expiresAt").asLong(0);
            if (token.isBlank() || (expiresAt > 0 && expiresAt <= clock.millis())) {
                return Optional.empty();
            }
            return Optional.of(token);
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }
}
