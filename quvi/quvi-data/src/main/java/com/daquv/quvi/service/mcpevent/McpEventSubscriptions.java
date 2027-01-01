package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * MCP client 가 MCP Event 를 구독하고 받아 가는 쪽 — {@code events/list·poll·stream·subscribe·unsubscribe} 의 일. wire 모양은 MCP 계층이
 * 싸고, 여기는 무엇을 허락하고 무엇을 돌려줄지만 정한다.
 *
 * <p>구독은 (사람, 조건, 인자, 받는 방식[, 주소]) 하나에 하나이고 id 는 그 다섯에서 나온다 — 같은 것을 다시 구독하면 같은 구독을
 * 새로 고친다. 목록과 구독은 그 사람의 Universe 안의 것뿐이다.
 */
@Slf4j
@Service
public class McpEventSubscriptions {

    static final int MAX_PER_PERSON = 50;
    static final int DEFAULT_MAX_EVENTS = 50;
    static final int MAX_EVENTS = 100;
    /** 쌓아 두는 알림 — 이보다 오래된 것은 cursor 로 다시 받을 수 없다(truncated). */
    static final int RETAINED_EVENTS = 50;
    /** poll·push 구독이 아무도 받아 가지 않은 채 사는 시간. */
    static final Duration IDLE_TTL = Duration.ofHours(24);
    /** 읽을 때마다 기한을 쓰지 않으려고 기한에 얹는 여유 — 구독은 마지막으로 읽힌 지 {@link #IDLE_TTL} 이 지나서야 지워진다. */
    static final Duration IDLE_REFRESH_STEP = Duration.ofHours(1);
    static final Duration WEBHOOK_DEFAULT_TTL = Duration.ofHours(24);
    static final Duration WEBHOOK_MIN_TTL = Duration.ofMinutes(5);
    static final Duration WEBHOOK_MAX_TTL = Duration.ofDays(7);

    private static final ObjectMapper MAPPER = JsonMappers.DATE_AS_STRING;

    private final McpEventStore store;
    private final SettingService settingService;
    private final McpEventStreams streams;
    /** client 주소로의 webhook — 켠 배포에만 있다. */
    private final ObjectProvider<McpEventClientWebhook> webhooks;
    private final SecretCipher cipher;
    private final Clock clock;

    @Autowired
    public McpEventSubscriptions(McpEventStore store, SettingService settingService, McpEventStreams streams,
                                 ObjectProvider<McpEventClientWebhook> webhooks, SecretCipher cipher) {
        this(store, settingService, streams, webhooks, cipher, Clock.systemUTC());
    }

    McpEventSubscriptions(McpEventStore store, SettingService settingService, McpEventStreams streams,
                          ObjectProvider<McpEventClientWebhook> webhooks, SecretCipher cipher, Clock clock) {
        this.store = store;
        this.settingService = settingService;
        this.streams = streams;
        this.webhooks = webhooks;
        this.cipher = cipher;
        this.clock = clock;
    }

    /** 이 사람이 구독할 수 있는 event — 그 사람의 Universe 에서 켜진 조건. */
    public ArrayNode list(String userId) {
        ArrayNode events = MAPPER.createArrayNode();
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) return events;
        for (McpEventCondition c : conditionsOf(universeId)) {
            if (c.isEnabled()) events.add(McpEventCatalog.descriptorOf(c, webhooks.getIfAvailable() != null));
        }
        return events;
    }

    // ── poll ──

    public ObjectNode poll(String userId, String name, JsonNode arguments, String cursor, Integer maxEvents,
                           Map<String, List<String>> attributes) {
        Resolved r = resolve(userId, name, arguments);
        Obtained o = obtain(r, userId, McpEventSubscription.Mode.POLL, null, attributes);
        McpEventSubscription s = o.subscription();
        Window w = window(o, cursor, maxEvents == null ? DEFAULT_MAX_EVENTS : Math.max(1, Math.min(MAX_EVENTS, maxEvents)));
        ObjectNode result = MAPPER.createObjectNode();
        ArrayNode events = result.putArray("events");
        for (McpEventSubscription.Occurrence e : w.events()) {
            events.add(occurrence(s, e, false));
        }
        result.put("cursor", w.cursor());
        result.put("truncated", w.truncated());
        result.put("hasMore", w.hasMore());
        result.put("nextPollMs", nextPollMs(r.condition()));
        if (!w.events().isEmpty()) {
            store.change(r.universeId(), s.getId(), x -> {
                x.setLastDeliveryAt(clock.instant());
                x.setLastDeliveryResult("taken");
            });
        }
        return result;
    }

    // ── push ──

    public SseEmitter stream(String userId, String name, JsonNode arguments, String cursor, JsonNode requestId,
                             Map<String, List<String>> attributes) {
        Resolved r = resolve(userId, name, arguments);
        Obtained o = obtain(r, userId, McpEventSubscription.Mode.PUSH, null, attributes);
        McpEventSubscription s = o.subscription();
        Window w = window(o, cursor, Integer.MAX_VALUE);
        String activeCursor = cursor == null || w.events().isEmpty() ? w.cursor()
                : McpEventCursor.of(s.getCreatedAt(), w.events().get(0).getSeq() - 1);
        return streams.open(s, requestId, activeCursor, w.truncated(), w.events());
    }

    // ── webhook ──

    public boolean clientWebhookOn() {
        return webhooks.getIfAvailable() != null;
    }

    /**
     * @param ttlMs null 이면 기본값. 없는 만료를 청해도 유한하게 준다
     */
    public ObjectNode subscribe(String userId, String name, JsonNode arguments, String url, String secret, String cursor,
                                Long ttlMs, Map<String, List<String>> attributes) {
        McpEventClientWebhook webhook = webhooks.getIfAvailable();
        if (webhook == null) {
            ObjectNode data = MAPPER.createObjectNode();
            data.put("feature", "deliveryMode");
            data.put("value", "webhook");
            throw new McpEventException(McpEventException.UNSUPPORTED,
                    "This server delivers events by events/poll and events/stream only", data);
        }
        Resolved r = resolve(userId, name, arguments);
        String urlProblem = url == null ? "delivery.url is required" : webhook.urlProblem(url);
        if (urlProblem != null) throw invalid(urlProblem);
        String secretProblem = McpEventClientWebhook.secretProblem(secret);
        if (secretProblem != null) throw invalid(secretProblem);
        if (cursor != null) parseCursor(cursor);

        String id = idOf(userId, McpEventSubscription.Mode.WEBHOOK, url, r.condition().getName(), r.arguments());
        McpEventSubscription existing = store.subscription(r.universeId(), id).orElse(null);
        refuseIfCut(r.universeId(), existing);
        refuseIfNewWhileOff(r, existing);
        List<McpEventSubscription> mine = liveOf(r.universeId(), userId);
        if (existing == null && mine.size() >= MAX_PER_PERSON) throw tooMany();
        boolean verified = (existing != null && existing.getVerifiedAt() != null)
                || mine.stream().anyMatch(x -> url.equals(x.getUrl()) && x.getVerifiedAt() != null);
        Instant now = clock.instant();
        if (!verified) {
            String reason = webhook.verify(url, secret, id);
            if (reason != null) {
                ObjectNode data = MAPPER.createObjectNode();
                data.put("reason", reason);
                throw new McpEventException(McpEventException.CALLBACK_ENDPOINT_ERROR,
                        "The webhook endpoint did not pass verification", data);
            }
        }
        Duration grant = ttlMs == null ? WEBHOOK_DEFAULT_TTL : Duration.ofMillis(ttlMs);
        if (grant.compareTo(WEBHOOK_MIN_TTL) < 0) grant = WEBHOOK_MIN_TTL;
        if (grant.compareTo(WEBHOOK_MAX_TTL) > 0) grant = WEBHOOK_MAX_TTL;
        Instant refreshBefore = now.plus(grant);

        String sealed = cipher.encrypt(secret);
        Consumer<McpEventSubscription> renew = x -> {
            x.setUrl(url);
            x.setSecret(sealed);
            x.setVerifiedAt(x.getVerifiedAt() != null ? x.getVerifiedAt() : now);
            x.setExpiresAt(refreshBefore);
            x.setLastSeenAt(now);
            x.setRequestAttributes(attributes);
        };
        // 있던 구독은 최신본에 얹는다 — 위에서 읽은 사본(검증 HTTP 를 거치는 사이 낡는다)을 통째로 쓰면 그 사이의 확인·전달이 되돌아간다.
        McpEventSubscription s = existing == null ? null : store.change(r.universeId(), id, renew).orElse(null);
        if (s == null) {
            s = newSubscription(r, userId, McpEventSubscription.Mode.WEBHOOK, id);
            renew.accept(s);
            store.put(s);
        }

        ObjectNode result = MAPPER.createObjectNode();
        result.put("id", s.getId());
        result.put("refreshBefore", refreshBefore.toString());
        result.put("cursor", McpEventCursor.of(s.getCreatedAt(), s.getDeliveredSeq()));
        // 끊겼던(만료된) 구독은 그 사이를 되돌려 보낼 수 없다.
        result.put("truncated", existing == null && cursor != null);
        if (existing != null) {
            ObjectNode status = result.putObject("deliveryStatus");
            status.put("active", true);
            putInstant(status, "lastDeliveryAt", s.getLastDeliveryAt());
            boolean failing = s.getDeliveryFailedSince() != null;
            if (failing) {
                status.put("lastError", s.getLastDeliveryResult());
                putInstant(status, "failedSince", s.getDeliveryFailedSince());
            } else {
                status.putNull("lastError");
            }
        }
        return result;
    }

    public void unsubscribe(String userId, String name, JsonNode arguments, String url) {
        Resolved r = resolve(userId, name, arguments);
        String id = idOf(userId, McpEventSubscription.Mode.WEBHOOK, url, r.condition().getName(), r.arguments());
        McpEventSubscription existing = store.subscription(r.universeId(), id).orElse(null);
        if (existing == null) {
            ObjectNode data = MAPPER.createObjectNode();
            data.put("kind", "subscription");
            throw new McpEventException(McpEventException.NOT_FOUND, "No such subscription", data);
        }
        store.delete(r.universeId(), id);
    }

    // ── 공통 ──

    record Resolved(Long universeId, McpEventCondition condition, Map<String, Object> arguments) {}

    /** @param made 이 요청이 구독을 (새로 또는 만료 뒤 다시) 만들었다 */
    private record Obtained(McpEventSubscription subscription, boolean made) {}

    private record Window(List<McpEventSubscription.Occurrence> events, String cursor, boolean truncated, boolean hasMore) {}

    private Resolved resolve(String userId, String name, JsonNode arguments) {
        if (name == null || name.isBlank()) throw invalid("name is required");
        Long universeId = settingService.universeIdOf(userId);
        McpEventCondition condition = universeId == null ? null : conditionsOf(universeId).stream()
                .filter(c -> name.equals(c.getName())).findFirst().orElse(null);
        if (condition == null) throw unknownEvent(name);
        return new Resolved(universeId, condition, normalized(condition, arguments));
    }

    // 읽지 못한 목록을 빈 목록으로 접으면 client 는 NotFound(kind: event) 를 받는다 — 조건이 지워졌다는 신호와 같아 client 가
    // 받기를 그치고 구독은 기한이 지나 지워진다. 내부 오류로 답해 다시 시도하게 한다.
    private List<McpEventCondition> conditionsOf(Long universeId) {
        try {
            return store.readableConditions(universeId);
        } catch (RuntimeException e) {
            log.warn("[mcp-event] 조건 목록을 읽지 못해 내부 오류로 답한다 (universeId={}): {}", universeId, e.toString());
            throw new McpEventException(McpEventException.INTERNAL_ERROR,
                    "Could not read the event conditions; retry shortly", null);
        }
    }

    // 꺼진 조건은 events/list 에 없으니 새로 구독할 수 없다. 있는 구독까지 막으면(resolve 에서 꺼진 조건을 거르면) client 는
    // event 가 사라진 줄 알고 받기를 그치고, 읽히지 않은 구독은 기한이 지나 지워져 다시 켰을 때 아무도 남지 않는다.
    private static void refuseIfNewWhileOff(Resolved r, McpEventSubscription existing) {
        if (existing == null && !r.condition().isEnabled()) throw unknownEvent(r.condition().getName());
    }

    private static McpEventException unknownEvent(String name) {
        ObjectNode data = MAPPER.createObjectNode();
        data.put("kind", "event");
        return new McpEventException(McpEventException.NOT_FOUND, "Unknown event: " + name, data);
    }

    /** inputSchema 대로 — 모르는 이름·틀린 type·빠진 필수 값은 거절. 비교·저장을 위해 값을 한 모양으로 맞춘다. */
    public static Map<String, Object> normalized(McpEventCondition condition, JsonNode arguments) {
        Map<String, Object> out = new TreeMap<>();
        if (arguments != null && !arguments.isNull() && !arguments.isObject()) throw invalid("arguments must be an object");
        if (arguments != null && arguments.isObject()) {
            arguments.fields().forEachRemaining(e -> {
                McpEventCondition.Parameter p = condition.getParameters().stream()
                        .filter(x -> x.getName().equals(e.getKey())).findFirst()
                        .orElseThrow(() -> invalid("unknown argument: " + e.getKey()));
                JsonNode v = e.getValue();
                if (v == null || v.isNull()) return;
                McpEventCondition.ParameterType type = p.getType() == null ? McpEventCondition.ParameterType.TEXT : p.getType();
                try {
                    switch (type) {
                        case NUMBER -> {
                            if (!v.isNumber() && !v.isTextual()) throw new IllegalArgumentException();
                            out.put(p.getName(), McpEventSql.number(v.asText().trim()).stripTrailingZeros().toPlainString());
                        }
                        case DATE -> out.put(p.getName(), LocalDate.parse(v.asText().trim()).toString());
                        default -> {
                            if (!v.isValueNode()) throw new IllegalArgumentException();
                            // 채울 때와 같은 규칙 — 빈 값은 빠진 값(기본값이 있으면 그것, 없으면 아래에서 거절)이다. 구독 때 받아 두면
                            // 구독은 서고 확인마다 실패한다.
                            if (!v.asText().isBlank()) out.put(p.getName(), v.asText());
                        }
                    }
                } catch (RuntimeException ex) {
                    throw invalid("argument `" + p.getName() + "` must be a " + type.name().toLowerCase(Locale.ROOT));
                }
                Object kept = out.get(p.getName());
                if (kept != null) {
                    // 채울 때 거절할 글(역슬래시·제어 문자)은 구독 때 틀린 인자로 거절한다.
                    try {
                        McpEventSql.literal(p, kept);
                    } catch (IllegalArgumentException ex) {
                        throw invalid(ex.getMessage());
                    }
                }
            });
        }
        for (McpEventCondition.Parameter p : condition.getParameters()) {
            if (!out.containsKey(p.getName()) && (p.getDefaultValue() == null || p.getDefaultValue().isBlank())) {
                throw invalid("argument `" + p.getName() + "` is required");
            }
        }
        return out;
    }

    private Obtained obtain(Resolved r, String userId, McpEventSubscription.Mode mode, String url,
                            Map<String, List<String>> attributes) {
        String id = idOf(userId, mode, url, r.condition().getName(), r.arguments());
        McpEventSubscription existing = store.subscription(r.universeId(), id).orElse(null);
        refuseIfCut(r.universeId(), existing);
        refuseIfNewWhileOff(r, existing);
        Instant now = clock.instant();
        if (existing == null) {
            if (liveOf(r.universeId(), userId).size() >= MAX_PER_PERSON) throw tooMany();
            McpEventSubscription s = newSubscription(r, userId, mode, id);
            s.setLastSeenAt(now);
            s.setExpiresAt(now.plus(IDLE_TTL).plus(IDLE_REFRESH_STEP));
            s.setRequestAttributes(attributes);
            store.put(s);
            return new Obtained(s, true);
        }
        // 쓰기는 Universe 행 락 아래 문서 전체를 다시 쓴다 — 읽을 때마다 쓰면 그 Universe 의 구독자 모두가 한 락에 줄을 선다. 기한이
        // 아직 IDLE_TTL 이상 남았고 Request Attribute 가 그대로면 쓰지 않는다.
        boolean current = existing.getExpiresAt() != null && existing.getExpiresAt().isAfter(now.plus(IDLE_TTL))
                && Objects.equals(existing.getRequestAttributes(), attributes);
        if (current) return new Obtained(existing, false);
        return new Obtained(store.change(r.universeId(), id, s -> {
            s.setLastSeenAt(now);
            s.setExpiresAt(now.plus(IDLE_TTL).plus(IDLE_REFRESH_STEP));
            s.setRequestAttributes(attributes);
        }).orElse(existing), false);
    }

    private McpEventSubscription newSubscription(Resolved r, String userId, McpEventSubscription.Mode mode, String id) {
        McpEventSubscription s = new McpEventSubscription();
        s.setId(id);
        s.setUniverseId(r.universeId());
        s.setConditionId(r.condition().getId());
        s.setEventName(r.condition().getName());
        s.setUserId(userId);
        s.setArguments(r.arguments());
        s.setMode(mode);
        s.setCreatedAt(clock.instant());
        return s;
    }

    private List<McpEventSubscription> liveOf(Long universeId, String userId) {
        return store.subscriptions(universeId).stream()
                .filter(x -> userId.equals(x.getUserId()) && x.getCutAt() == null).toList();
    }

    private static McpEventException tooMany() {
        ObjectNode data = MAPPER.createObjectNode();
        data.put("limit", "subscriptions");
        data.put("max", MAX_PER_PERSON);
        return new McpEventException(McpEventException.RESOURCE_EXHAUSTED, "Too many subscriptions", data);
    }

    /** 운영자가 끊은 구독은 한 번 거절로 알린다 — 그 뒤 같은 것을 다시 구독하면 새 구독이다. */
    private void refuseIfCut(Long universeId, McpEventSubscription existing) {
        if (existing != null && existing.getCutAt() != null) {
            store.delete(universeId, existing.getId());
            throw new McpEventException(McpEventException.FORBIDDEN,
                    "An operator ended this subscription. Subscribe again only if you still need it.", null);
        }
    }

    private Window window(Obtained obtained, String cursor, int max) {
        McpEventSubscription s = obtained.subscription();
        List<McpEventSubscription.Occurrence> held = s.getEvents() == null ? List.of() : s.getEvents();
        if (cursor == null) {
            return new Window(List.of(), McpEventCursor.of(s.getCreatedAt(), s.getLastSeq()), false, false);
        }
        McpEventCursor.Position at = parseCursor(cursor);
        // 앞선 구독(만료 뒤 다시 만듦)의 cursor 다 — 그 사이는 돌려줄 수 없으니 truncated 로 알리고 지금 구독의 처음부터 준다. 다른
        // client 가 먼저 다시 만들었으면 만든 시각으로, 이 요청이 만들었으면 그 사실로 가린다. 만든 시각이 없는 옛 모양 cursor 는
        // 자리가 지금 구독보다 앞서 있을 때만 드러난다.
        boolean lapsed = obtained.made() || !at.isOf(s.getCreatedAt()) || at.seq() > s.getLastSeq();
        long from = lapsed ? 0 : at.seq();
        long oldest = held.isEmpty() ? s.getLastSeq() + 1 : held.get(0).getSeq();
        boolean truncated = lapsed || from < oldest - 1;
        List<McpEventSubscription.Occurrence> after = held.stream().filter(o -> o.getSeq() > from).toList();
        boolean more = after.size() > max;
        List<McpEventSubscription.Occurrence> page = more ? after.subList(0, max) : after;
        String next = McpEventCursor.of(s.getCreatedAt(),
                page.isEmpty() ? Math.max(from, oldest - 1) : page.get(page.size() - 1).getSeq());
        return new Window(page, next, truncated, more);
    }

    private static McpEventCursor.Position parseCursor(String cursor) {
        try {
            return McpEventCursor.parse(cursor);
        } catch (IllegalArgumentException e) {
            throw invalid(e.getMessage());
        }
    }

    static ObjectNode occurrence(McpEventSubscription s, McpEventSubscription.Occurrence o, boolean withCursor) {
        ObjectNode e = MAPPER.createObjectNode();
        e.put("eventId", o.getEventId());
        e.put("name", s.getEventName());
        e.put("timestamp", o.getTimestamp().toString());
        e.set("data", o.getData());
        if (withCursor) e.put("cursor", McpEventCursor.of(s.getCreatedAt(), o.getSeq()));
        return e;
    }

    static long nextPollMs(McpEventCondition c) {
        return c.getEveryMinutes() != null ? c.getEveryMinutes() * 60_000L : 5 * 60_000L;
    }

    /** (사람, 받는 방식, 주소, 조건, 인자) 에서 나오는 id — 다시 구독해도, 재기동해도 같다. */
    static String idOf(String userId, McpEventSubscription.Mode mode, String url, String name, Map<String, Object> arguments) {
        try {
            String key = userId + "\n" + mode + "\n" + Objects.toString(url, "") + "\n" + name + "\n"
                    + JsonMappers.SORTED.writeValueAsString(arguments);
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return "sub_" + HexFormat.of().formatHex(hash, 0, 12);
        } catch (NoSuchAlgorithmException | JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void putInstant(ObjectNode node, String field, Instant value) {
        if (value == null) node.putNull(field);
        else node.put(field, value.toString());
    }

    private static McpEventException invalid(String message) {
        return new McpEventException(McpEventException.INVALID_PARAMS, message, null);
    }
}
