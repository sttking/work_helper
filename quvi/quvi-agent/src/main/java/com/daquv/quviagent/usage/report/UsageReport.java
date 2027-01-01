package com.daquv.quviagent.usage.report;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.daquv.quviagent.apps.DeploymentReads;
import com.daquv.quviagent.apps.DeploymentReads.Refused;
import com.daquv.quviagent.credential.OrchestratorAccounts;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.usage.AccountUsageHistory;
import com.daquv.quviagent.usage.ModelUsageHistory;

/**
 * 오케스트레이터 계정이 얼마나 썼는지와 모델마다 쓴 토큰을 읽는 한 곳 — 대화의 도구와 앱이 같은 답을 받는다.
 *
 * <p>계약: 읽을 때마다 {@link UsagePermissions#USAGE_READ} 를 다시 본다. 이메일·토큰·디렉토리·비용은 싣지 않고, 읽지 못한 값은
 * 칸째 뺀다 — 0 으로 바꾸지 않는다.
 */
@Service
public class UsageReport implements DeploymentReads.Read {

    static final String NOW = "now";
    static final String HISTORY = "history";
    static final String MODELS = "models";
    static final List<String> PARTS = List.of(NOW, HISTORY, MODELS);
    static final List<String> BUCKETS = List.of("5m", "30m", "1h", "1d");
    static final int MAX_DAYS = 366;
    static final int MAX_BUCKETS = 4_500;
    private static final Duration DEFAULT_PERIOD = Duration.ofDays(7);

    private final Permissions permissions;
    private final OrchestratorAccounts accounts;
    private final AccountUsageHistory history;
    private final ModelUsageHistory models;
    private final Clock clock;

    @Autowired
    UsageReport(Permissions permissions, OrchestratorAccounts accounts, AccountUsageHistory history, ModelUsageHistory models) {
        this(permissions, accounts, history, models, Clock.systemUTC());
    }

    UsageReport(Permissions permissions, OrchestratorAccounts accounts, AccountUsageHistory history, ModelUsageHistory models,
                Clock clock) {
        this.permissions = permissions;
        this.accounts = accounts;
        this.history = history;
        this.models = models;
        this.clock = clock;
    }

    @Override
    public String name() {
        return ReadUsageTool.NAME;
    }

    @Override
    public Map<String, Object> schema() {
        return ReadUsageTool.definition().getParameters();
    }

    /** 감사를 남기지 않고 묻는다 — 도구를 세울지 정할 때. */
    public boolean mayRead(String person) {
        return person != null && permissions.holds(person, UsagePermissions.USAGE_READ);
    }

    @Override
    public Map<String, Object> read(String person, Map<String, Object> arguments) {
        if (person == null || !permissions.admit(person, UsagePermissions.USAGE_READ)) {
            throw new Refused(ToolResponse.NOT_AUTHORIZED, "Reading usage needs the Permission " + UsagePermissions.USAGE_READ
                    + ". An Access Admin gives it through a Custom Role.");
        }
        Instant now = clock.instant();
        Set<String> parts = parts(arguments.get("parts"));
        Instant to = time(arguments, "to", now);
        Instant from = time(arguments, "from", to.minus(DEFAULT_PERIOD));
        String bucket = oneOf(arguments, "bucket", BUCKETS, "1h");
        ZoneId zone = zone(arguments);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("asOf", text(now));
        if (parts.contains(NOW)) {
            Map<String, Object> pools = new LinkedHashMap<>();
            for (OrchestratorAccounts.Kind kind : OrchestratorAccounts.Kind.values()) {
                pools.put(kind.wire(), accounts.list(kind).stream().map(UsageReport::account).toList());
            }
            out.put(NOW, pools);
        }
        if (parts.contains(HISTORY)) {
            requirePeriod(from, to, bucket);
            out.put(HISTORY, history(from, to, bucket, zone));
        }
        if (parts.contains(MODELS)) {
            // 토큰은 한 시간의 합이라 그보다 잘게 나누지 못한다.
            String step = "1d".equals(bucket) ? "1d" : "1h";
            requirePeriod(from, to, step);
            out.put(MODELS, models(from, to, step, zone));
        }
        return out;
    }

    private static Map<String, Object> account(OrchestratorAccounts.View a) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("account", a.name());
        out.put("signedIn", a.signIn() != OrchestratorAccounts.SignIn.SIGNED_OUT);
        out.put("paused", a.paused());
        out.put("conversations", a.sessions());
        put(out, "limitedUntil", text(a.limitedUntil()));
        List<Map<String, Object>> windows = new ArrayList<>();
        window(windows, AccountUsageHistory.FIVE_HOUR, a.fiveHourUtil(), a.fiveHourReset(), 300);
        window(windows, AccountUsageHistory.SEVEN_DAY, a.sevenDayUtil(), a.sevenDayReset(), 10_080);
        window(windows, AccountUsageHistory.PRIMARY, a.primary());
        window(windows, AccountUsageHistory.SECONDARY, a.secondary());
        out.put("windows", windows);
        return out;
    }

    private static void window(List<Map<String, Object>> out, String name, OrchestratorAccounts.Window w) {
        if (w != null) {
            window(out, name, w.usedPercent(), w.resetsAt(), w.minutes());
        }
    }

    private static void window(List<Map<String, Object>> out, String name, Integer percent, Instant resetAt, Integer minutes) {
        if (percent == null) {
            return;
        }
        Map<String, Object> window = new LinkedHashMap<>();
        window.put("window", name);
        put(window, "minutes", minutes);
        window.put("usedPercent", percent);
        put(window, "resetAt", text(resetAt));
        out.add(window);
    }

    private Map<String, Object> history(Instant from, Instant to, String bucket, ZoneId zone) {
        Map<String, Object> out = period(from, to, bucket, zone, history.since().orElse(null));
        out.put("columns", List.of("at", "usedPercent", "resetAt"));
        out.put("series", history.read(from, to, buckets(bucket, zone)).stream().map(s -> {
            Map<String, Object> series = new LinkedHashMap<>();
            series.put("orchestrator", s.orchestrator());
            series.put("account", s.account());
            series.put("window", s.window());
            series.put("rows", s.points().entrySet().stream()
                    .map(p -> Arrays.asList(text(p.getKey()), p.getValue().usedPercent(), text(p.getValue().resetAt()))).toList());
            return series;
        }).toList());
        return out;
    }

    private Map<String, Object> models(Instant from, Instant to, String bucket, ZoneId zone) {
        Map<String, Object> out = period(from, to, bucket, zone, models.since().orElse(null));
        out.put("columns", List.of("at", "inputTokens", "cachedInputTokens", "outputTokens"));
        out.put("series", models.read(from, to, buckets(bucket, zone)).stream().map(s -> {
            ModelUsageHistory.Tokens total = s.points().values().stream()
                    .reduce(new ModelUsageHistory.Tokens(0, 0, 0), ModelUsageHistory.Tokens::plus);
            Map<String, Object> series = new LinkedHashMap<>();
            series.put("orchestrator", s.orchestrator());
            series.put("model", s.model());
            series.put("inputTokens", total.input());
            series.put("cachedInputTokens", total.cachedInput());
            series.put("outputTokens", total.output());
            series.put("rows", s.points().entrySet().stream().map(p -> List.of(text(p.getKey()), p.getValue().input(),
                    p.getValue().cachedInput(), p.getValue().output())).toList());
            return series;
        }).toList());
        return out;
    }

    private static Map<String, Object> period(Instant from, Instant to, String bucket, ZoneId zone, Instant since) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", text(from));
        out.put("to", text(to));
        out.put("bucket", bucket);
        out.put("timeZone", zone.getId());
        put(out, "recordedSince", text(since));
        return out;
    }

    private static UnaryOperator<Instant> buckets(String bucket, ZoneId zone) {
        if ("1d".equals(bucket)) {
            return at -> at.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant();
        }
        long step = seconds(bucket);
        return at -> Instant.ofEpochSecond(Math.floorDiv(at.getEpochSecond(), step) * step);
    }

    private static long seconds(String bucket) {
        return switch (bucket) {
            case "5m" -> 300;
            case "30m" -> 1_800;
            case "1h" -> 3_600;
            default -> 86_400;
        };
    }

    private static void requirePeriod(Instant from, Instant to, String bucket) {
        Duration period = Duration.between(from, to);
        if (period.isNegative() || period.isZero()) {
            throw new Refused(ToolResponse.INVALID_ARGUMENT, "'from' must be before 'to'");
        }
        if (period.compareTo(Duration.ofDays(MAX_DAYS)) > 0) {
            throw new Refused(ToolResponse.INVALID_ARGUMENT, "One read covers at most " + MAX_DAYS + " days");
        }
        if (period.toSeconds() / seconds(bucket) > MAX_BUCKETS) {
            throw new Refused(ToolResponse.INVALID_ARGUMENT, "This period has more than " + MAX_BUCKETS + " buckets of "
                    + bucket + " — use a wider bucket or a shorter period");
        }
    }

    private static Set<String> parts(Object value) {
        if (value == null) {
            return Set.of(NOW);
        }
        if (!(value instanceof List<?> list) || list.isEmpty() || !PARTS.containsAll(list)) {
            throw new Refused(ToolResponse.INVALID_ARGUMENT, "'parts' is a list of " + String.join(", ", PARTS));
        }
        return Set.copyOf(list.stream().map(String::valueOf).distinct().toList());
    }

    private static String oneOf(Map<String, Object> arguments, String name, List<String> allowed, String otherwise) {
        Object value = arguments.get(name);
        if (value == null) {
            return otherwise;
        }
        if (!(value instanceof String text) || !allowed.contains(text)) {
            throw new Refused(ToolResponse.INVALID_ARGUMENT, "'" + name + "' is one of " + String.join(", ", allowed));
        }
        return text;
    }

    private static Instant time(Map<String, Object> arguments, String name, Instant otherwise) {
        Object value = arguments.get(name);
        if (value == null) {
            return otherwise;
        }
        try {
            return OffsetDateTime.parse(String.valueOf(value)).toInstant();
        } catch (DateTimeException e) {
            throw new Refused(ToolResponse.INVALID_ARGUMENT, "'" + name + "' is a time with its offset, as "
                    + "2026-01-31T09:00:00Z");
        }
    }

    private static ZoneId zone(Map<String, Object> arguments) {
        Object value = arguments.get("timeZone");
        if (value == null) {
            return ZoneOffset.UTC;
        }
        try {
            return ZoneId.of(String.valueOf(value));
        } catch (DateTimeException e) {
            throw new Refused(ToolResponse.INVALID_ARGUMENT, "'timeZone' is an IANA name, as Asia/Seoul");
        }
    }

    private static void put(Map<String, Object> out, String key, Object value) {
        if (value != null) {
            out.put(key, value);
        }
    }

    private static String text(Instant at) {
        return at == null ? null : at.toString();
    }
}
