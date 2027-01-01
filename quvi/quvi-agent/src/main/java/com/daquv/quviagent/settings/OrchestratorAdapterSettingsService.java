package com.daquv.quviagent.settings;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.adapter.claude.ClaudeSettings;
import com.daquv.quviagent.adapter.codex.CodexSettings;

import lombok.extern.slf4j.Slf4j;

/**
 * Claude Code·Codex 오케스트레이터 어댑터의 런타임 설정 — 기본 모델, 기본 effort, 요청/세션 열기 타임아웃을 저장한다.
 * 비운 칸은 어댑터의 제품 기본값이 선다.
 *
 * <p>세션을 열 때마다 읽는다. 저장한 instance 는 바로, 다른 instance 는 {@link #CACHE_MILLIS} 안에 새 값을 쓴다 — 재기동은 없다.
 */
@Slf4j
@Service
public class OrchestratorAdapterSettingsService {

    public static final String CLAUDE = "claude";
    public static final String CODEX = "codex";
    public static final List<String> ADAPTERS = List.of(CLAUDE, CODEX);
    public static final Set<String> EFFORTS = Set.of("none", "low", "medium", "high");

    public static final int MIN_TIMEOUT_SECONDS = 5;
    public static final int MAX_TIMEOUT_SECONDS = 600;
    /** 값 칸(255 바이트)에 들어가야 한다. */
    public static final int MAX_MODEL_BYTES = 255;

    static final String KEY_PREFIX = "orchestratorAdapter.";
    static final String MODEL = "model";
    static final String EFFORT = "effort";
    static final String REQUEST_TIMEOUT = "requestTimeoutSeconds";
    static final String OPEN_TIMEOUT = "openTimeoutSeconds";
    static final long CACHE_MILLIS = 10_000;

    /** 저장한 모양 — 비운 칸은 null 이고 읽을 때 어댑터 기본값이 선다. 줄이 하나도 없으면 {@code null} 이다. */
    private record Stored(Request values, String updatedBy, Instant updatedAt) {
    }

    /** 저장/조회하는 값 — 빈 칸은 어댑터 기본값이다. */
    public record Request(String model, String effort, Integer requestTimeoutSeconds, Integer openTimeoutSeconds) {
    }

    /** 제품 기본값. */
    public record Defaults(String model, String effort, int requestTimeoutSeconds, int openTimeoutSeconds) {
    }

    /** 현재 상태 보기. */
    public record View(String adapter, String source, Request values, Defaults defaults, String updatedBy,
                       Instant updatedAt) {
    }

    private record Cached(Stored stored, long at) {
    }

    private final DeploymentSettingRepository settings;
    private final TransactionTemplate tx;
    private final Map<String, Cached> cached = new ConcurrentHashMap<>();

    public OrchestratorAdapterSettingsService(DeploymentSettingRepository settings,
                                              PlatformTransactionManager transactionManager) {
        this.settings = settings;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public ClaudeSettings claudeSettings() {
        Stored s = currentStored(CLAUDE);
        ClaudeSettings d = ClaudeSettings.DEFAULT;
        if (s == null) {
            return d;
        }
        Request v = s.values();
        return new ClaudeSettings(
                d.sidecarCommand(),
                d.stateDir(),
                d.workDir(),
                v.model(),
                v.effort(),
                v.requestTimeoutSeconds() == null ? d.requestTimeout() : Duration.ofSeconds(v.requestTimeoutSeconds()),
                v.openTimeoutSeconds() == null ? d.openTimeout() : Duration.ofSeconds(v.openTimeoutSeconds()),
                d.passEnv());
    }

    public CodexSettings codexSettings() {
        Stored s = currentStored(CODEX);
        CodexSettings d = CodexSettings.DEFAULT;
        if (s == null) {
            return d;
        }
        Request v = s.values();
        return new CodexSettings(
                d.command(),
                d.workDir(),
                v.model(),
                v.effort(),
                v.requestTimeoutSeconds() == null ? d.requestTimeout() : Duration.ofSeconds(v.requestTimeoutSeconds()),
                v.openTimeoutSeconds() == null ? d.openTimeout() : Duration.ofSeconds(v.openTimeoutSeconds()),
                d.passEnv(),
                d.ownTools());
    }

    /** 화면·대화가 읽는 지금 값 — 캐시 없이 저장소를 읽는다. 읽지 못하면 제품 기본값으로 보인다. */
    public View view(String adapter) {
        String kind = normalizeKind(adapter);
        Stored s;
        try {
            s = readStored(kind);
        } catch (RuntimeException e) {
            s = null;
        }
        return toView(kind, s);
    }

    /**
     * 네 칸을 통째로 바꾼다 — 비운 칸은 저장한 줄을 지워 제품 기본값이 서게 한다.
     *
     * @throws SettingRejectedException 모르는 effort, 범위 밖의 타임아웃, 너무 긴 모델 이름
     */
    public View save(String userId, String adapter, Request r) {
        String kind = normalizeKind(adapter);
        if (r == null) {
            throw new SettingRejectedException("nothing to save");
        }
        String model = blankToNull(r.model());
        String effort = blankToNull(r.effort());
        if (model != null && model.getBytes(StandardCharsets.UTF_8).length > MAX_MODEL_BYTES) {
            throw new SettingRejectedException("'model' must be at most " + MAX_MODEL_BYTES + " bytes");
        }
        if (effort != null) {
            effort = effort.toLowerCase(Locale.ROOT);
            if (!EFFORTS.contains(effort)) {
                throw new SettingRejectedException("'effort' must be one of none, low, medium, high");
            }
        }
        validateTimeout(REQUEST_TIMEOUT, r.requestTimeoutSeconds());
        validateTimeout(OPEN_TIMEOUT, r.openTimeoutSeconds());

        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        String m = model;
        String e = effort;
        tx.executeWithoutResult(status -> {
            put(kind, MODEL, m, userId, at);
            put(kind, EFFORT, e, userId, at);
            put(kind, REQUEST_TIMEOUT, number(r.requestTimeoutSeconds()), userId, at);
            put(kind, OPEN_TIMEOUT, number(r.openTimeoutSeconds()), userId, at);
        });
        Stored next = readStored(kind);
        cached.put(kind, new Cached(next, System.currentTimeMillis()));
        return toView(kind, next);
    }

    /** 저장한 줄을 모두 지워 제품 기본값으로 돌린다. */
    public View clear(String adapter) {
        String kind = normalizeKind(adapter);
        tx.executeWithoutResult(status -> {
            for (String field : List.of(MODEL, EFFORT, REQUEST_TIMEOUT, OPEN_TIMEOUT)) {
                settings.deleteById(key(kind, field));
            }
        });
        cached.put(kind, new Cached(null, System.currentTimeMillis()));
        return toView(kind, null);
    }

    public static String normalizeKind(String adapter) {
        if (adapter == null) {
            throw new SettingRejectedException("'id' must be 'claude' or 'codex'");
        }
        String normalized = adapter.strip().toLowerCase(Locale.ROOT);
        if (!CLAUDE.equals(normalized) && !CODEX.equals(normalized)) {
            throw new SettingRejectedException("'id' must be 'claude' or 'codex'");
        }
        return normalized;
    }

    public static Defaults defaultsFor(String kind) {
        if (CLAUDE.equals(kind)) {
            ClaudeSettings d = ClaudeSettings.DEFAULT;
            return new Defaults(d.model(), d.effort(), (int) d.requestTimeout().toSeconds(),
                    (int) d.openTimeout().toSeconds());
        }
        CodexSettings d = CodexSettings.DEFAULT;
        return new Defaults(d.model(), d.effort(), (int) d.requestTimeout().toSeconds(),
                (int) d.openTimeout().toSeconds());
    }

    private static View toView(String kind, Stored s) {
        Defaults defaults = defaultsFor(kind);
        if (s == null) {
            return new View(kind, "default", new Request(null, null, null, null), defaults, null, null);
        }
        return new View(kind, "saved", s.values(), defaults, s.updatedBy(), s.updatedAt());
    }

    private static void validateTimeout(String name, Integer seconds) {
        if (seconds != null && (seconds < MIN_TIMEOUT_SECONDS || seconds > MAX_TIMEOUT_SECONDS)) {
            throw new SettingRejectedException("'" + name + "' must be between " + MIN_TIMEOUT_SECONDS + " and "
                    + MAX_TIMEOUT_SECONDS + " seconds");
        }
    }

    private static String blankToNull(String s) {
        if (s == null) {
            return null;
        }
        String trimmed = s.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String number(Integer value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String key(String kind, String field) {
        return KEY_PREFIX + kind + "." + field;
    }

    private void put(String kind, String field, String value, String actor, LocalDateTime at) {
        String key = key(kind, field);
        if (value == null) {
            settings.deleteById(key);
            return;
        }
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(key)).stream().findFirst().orElse(null);
        if (row == null) {
            settings.save(DeploymentSetting.builder().settingKey(key).settingValue(value).updatedBy(actor)
                    .updatedAt(at).build());
        } else {
            row.change(value, actor, at);
            settings.save(row);
        }
    }

    private Stored currentStored(String kind) {
        Cached c = cached.get(kind);
        long now = System.currentTimeMillis();
        if (c != null && now - c.at() < CACHE_MILLIS) {
            return c.stored();
        }
        Stored loaded;
        try {
            loaded = readStored(kind);
        } catch (RuntimeException e) {
            loaded = c != null ? c.stored() : null;
            log.warn("[OrchestratorAdapterSettings] 저장된 {} 어댑터 설정을 읽지 못해 {} 값으로 돈다: {}", kind,
                    c != null ? "마지막에 읽은" : "제품 기본", e.toString());
        }
        cached.put(kind, new Cached(loaded, now));
        return loaded;
    }

    private Stored readStored(String kind) {
        List<String> keys = List.of(MODEL, EFFORT, REQUEST_TIMEOUT, OPEN_TIMEOUT).stream()
                .map(field -> key(kind, field)).toList();
        List<DeploymentSetting> rows = tx.execute(status -> settings.findBySettingKeyIn(keys));
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        Map<String, String> byKey = rows.stream()
                .collect(Collectors.toMap(DeploymentSetting::getSettingKey, DeploymentSetting::getSettingValue));
        // 읽지 못하는 줄은 없는 줄로 본다 — 깨진 줄 하나가 세션을 못 열게 하지 않는다.
        Request values = new Request(byKey.get(key(kind, MODEL)), effort(byKey.get(key(kind, EFFORT))),
                timeout(byKey.get(key(kind, REQUEST_TIMEOUT))), timeout(byKey.get(key(kind, OPEN_TIMEOUT))));
        DeploymentSetting latest = rows.stream().max(Comparator.comparing(DeploymentSetting::getUpdatedAt)).get();
        return new Stored(values, latest.getUpdatedBy(), latest.getUpdatedAt().toInstant(ZoneOffset.UTC));
    }

    private static String effort(String value) {
        return value != null && EFFORTS.contains(value) ? value : null;
    }

    private static Integer timeout(String value) {
        if (value == null) {
            return null;
        }
        try {
            int seconds = Integer.parseInt(value.trim());
            return seconds < MIN_TIMEOUT_SECONDS || seconds > MAX_TIMEOUT_SECONDS ? null : seconds;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
