package com.daquv.quviagent.announcement;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.contract.AnnouncementsApi.Announcement;
import com.daquv.quviagent.contract.AnnouncementsApi.AnnouncementGroup;
import com.daquv.quviagent.contract.AnnouncementsApi.AnnouncementItem;
import com.daquv.quviagent.contract.AnnouncementsApi.AnnouncementRow;
import com.daquv.quviagent.contract.AnnouncementsApi.UpdateNote;
import com.daquv.quviagent.coordination.LeaseService;
import com.daquv.quviagent.store.LongTexts;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * 콘솔의 Announcement — 배포 전체에 한 목록이다. 공지마다 떠 있는 구간이 있고 구간끼리 겹치지 않으므로 배너에 서는 공지는 언제나 많아야
 * 하나다.
 *
 * <p>긴 글 표의 한 칸 둘(공지·그룹)에 quvi-data 가 쓰던 JSON 모양 그대로 둔다. 칸이 없으면 빈 목록이다. 쓰기는 모두
 * {@code announcement} lease 뒤에서 읽고-고치고-쓴다 — 칸을 통째로 다시 쓰므로 울타리가 없으면 다른 instance 의 쓰기를 덮는다.
 *
 * <p>배너({@link #current()})는 모든 화면 진입이 읽는다. 그래서 공지 목록 한 벌을 메모리에 들고, 저장한 instance 는 저장 뒤 버리고 다른
 * instance 는 {@link #CACHE_MILLIS} 안에 다시 읽는다.
 */
@Slf4j
@Service
public class Announcements {

    static final String TEXT_TYPE = "announcement";
    static final String ENTITY_ID = "GLOBAL";
    static final String ITEMS = "items";
    static final String GROUPS = "groups";
    private static final String LEASE_KEY = "announcement";
    private static final long LEASE_SECONDS = 60;
    // 쓰기는 사람이 누르는 것이라 드물다 — 다른 쓰기가 끝나기를 이만큼 기다리고 넘으면 다시 하라고 답한다.
    private static final long LEASE_WAIT_MILLIS = 5_000;
    private static final Set<String> LEVELS = Set.of("info", "warning");
    // 배너 한 줄로 읽히는 길이. 긴 글 표가 더 긴 본문도 받지만 배너는 긴 글을 읽는 자리가 아니다.
    private static final int MAX_LENGTH = 1000;
    // 업데이트 내역에 모이지 않는 지난 공지의 보관 상한 — 없으면 이 칸만 계속 자란다.
    // 업데이트 내역에 모이는 공지는 그 목록이 곧 기록이라 세지 않는다.
    static final int ENDED_LIMIT = 50;

    static final String SCHEDULED = "scheduled";
    static final String LIVE = "live";
    static final String ENDED = "ended";
    static final long CACHE_MILLIS = 30_000;

    /** 호출자의 입력이 틀렸거나 할 수 없다 — {@code code} 는 오류 봉투의 코드, {@code status} 는 HTTP 상태. */
    public static final class Rejected extends RuntimeException {
        private final String code;
        private final int status;

        Rejected(String code, int status, String message) {
            super(message, null, false, false);
            this.code = code;
            this.status = status;
        }

        public String code() {
            return code;
        }

        public int status() {
            return status;
        }
    }

    private static Rejected invalid(String message) {
        return new Rejected("announcement.invalidValue", 400, message);
    }

    private static Rejected notFound(String message) {
        return new Rejected("announcement.notFound", 404, message);
    }

    private static Rejected conflict(String message) {
        return new Rejected("announcement.conflict", 409, message);
    }

    private final LongTexts texts;
    private final ObjectMapper json;
    private final ObjectProvider<LeaseService> leases;
    private final TransactionTemplate tx;
    private final Object writeLock = new Object();

    // 상태(예약·떠 있음·지남)가 아니라 목록을 든다 — 판정은 읽을 때마다 하므로 캐시가 예약 공지를 늦게 올리거나 지난 공지를 남기지 않는다.
    private record Cached(List<AnnouncementItem> items, long loadedAtNanos) {
    }

    /** {@code null} = 아직 안 읽음. 공지 저장이 이것을 비운다. */
    private volatile Cached cached;

    // 테스트가 TTL 만료를 기다리지 않고 시계를 앞당기는 자리.
    LongSupplier nanoClock = System::nanoTime;

    // 예약 공지가 올라가는 순간을 테스트가 시계를 옮겨 짚는 자리.
    Clock clock = Clock.systemUTC();

    // 비울 때마다 오른다. 읽기가 시작할 때 본 값과 다르면 그 사이 저장이 끝난 것이니 읽은 것을 캐시하지 않는다.
    private long invalidations;

    Announcements(LongTexts texts, ObjectMapper json, ObjectProvider<LeaseService> leases,
                  PlatformTransactionManager transactions) {
        this.texts = texts;
        this.json = json;
        this.leases = leases;
        this.tx = new TransactionTemplate(transactions);
    }

    /** 계약: 지금 떠 있는 공지가 없으면 null. */
    public Announcement current() {
        Instant now = Instant.now(clock);
        // 만료 판정은 서버 시계로 한다 — 사용자 PC 시계가 틀려도 지난 공지가 남지 않게.
        return cachedItems().stream()
                .filter(item -> LIVE.equals(status(item, now)))
                .max(Comparator.comparing(AnnouncementItem::startsAt))
                .map(item -> new Announcement(item.message(), item.level(), item.endsAt(), item.updatedAt()))
                .orElse(null);
    }

    /** 계약: 늦게 올라가는 것이 앞이다 — 예약이 맨 위, 지난 공지가 아래. */
    public List<AnnouncementRow> rows() {
        Instant now = Instant.now(clock);
        Map<Long, AnnouncementGroup> groups = groupsById(false);
        return readItems(false).stream()
                .sorted(Comparator.comparing(AnnouncementItem::startsAt).reversed())
                .map(item -> new AnnouncementRow(item, status(item, now), groupName(groups, item)))
                .toList();
    }

    /** 계약: 업데이트 내역에 모이는 그룹의, 이미 올라간 공지만. 최근에 올라간 것이 앞이다. */
    public List<UpdateNote> updates() {
        Instant now = Instant.now(clock);
        Map<Long, AnnouncementGroup> groups = groupsById(false);
        return readItems(false).stream()
                .filter(item -> collected(groups, item) && !SCHEDULED.equals(status(item, now)))
                .sorted(Comparator.comparing(AnnouncementItem::startsAt).reversed())
                .map(item -> new UpdateNote(item.id(), groupName(groups, item), item.message(), item.startsAt()))
                .toList();
    }

    /**
     * 계약: {@code startsAt} 을 비우거나 지난 시각으로 주면 지금 올라간다. {@code endsAt} 을 비우면 누가 내릴 때까지 떠 있다. 다른 공지와
     * 구간이 겹치면 거절하고 아무것도 쓰지 않는다.
     */
    public AnnouncementItem create(Long groupId, String level, String message, String startsAt, String endsAt,
                                   String userId) {
        return write(() -> {
            Instant now = Instant.now(clock);
            List<AnnouncementItem> items = readItems(true);
            requireGroup(groupId);
            Instant start = parseStart(startsAt, now);
            String end = validEnd(endsAt, start, now);
            String nowText = now.toString();
            AnnouncementItem item = new AnnouncementItem(nextId(items, AnnouncementItem::id), groupId,
                    validLevel(level), validMessage(message), start.toString(), end, nowText, userId, nowText, userId,
                    null);
            requireNoOverlap(items, item);
            items.add(item);
            writeItems(items, now);
            return item;
        });
    }

    /**
     * 계약: 지난 공지는 고칠 수 없다. 이미 올라간 공지의 {@code startsAt} 은 바뀌지 않는다 — 올라간 시각은 이미 일어난 일이다. 나머지 값은
     * {@link #create} 와 같은 규칙이다.
     */
    public AnnouncementItem update(Long id, Long groupId, String level, String message, String startsAt,
                                   String endsAt, String userId) {
        return write(() -> {
            Instant now = Instant.now(clock);
            List<AnnouncementItem> items = readItems(true);
            AnnouncementItem existing = find(items, id);
            String status = status(existing, now);
            if (ENDED.equals(status)) {
                throw invalid("This announcement has already ended.");
            }
            requireGroup(groupId);
            Instant start = LIVE.equals(status) ? Instant.parse(existing.startsAt()) : parseStart(startsAt, now);
            AnnouncementItem item = new AnnouncementItem(id, groupId, validLevel(level), validMessage(message),
                    start.toString(), validEnd(endsAt, start, now), existing.createdAt(), existing.createdBy(),
                    now.toString(), userId, null);
            items.removeIf(i -> i.id().equals(id));
            requireNoOverlap(items, item);
            items.add(item);
            writeItems(items, now);
            return item;
        });
    }

    /** 계약: 떠 있는 공지만 내린다 — 내리는 시각을 지금으로 당긴다. */
    public AnnouncementItem end(Long id, String userId) {
        return write(() -> {
            Instant now = Instant.now(clock);
            List<AnnouncementItem> items = readItems(true);
            AnnouncementItem existing = find(items, id);
            if (!LIVE.equals(status(existing, now))) {
                throw invalid("Only an announcement that is up can be taken down.");
            }
            AnnouncementItem ended = new AnnouncementItem(id, existing.groupId(), existing.level(), existing.message(),
                    existing.startsAt(), now.toString(), existing.createdAt(), existing.createdBy(),
                    existing.updatedAt(), existing.updatedBy(), userId);
            items.removeIf(i -> i.id().equals(id));
            items.add(ended);
            writeItems(items, now);
            return ended;
        });
    }

    public void delete(Long id) {
        write(() -> {
            Instant now = Instant.now(clock);
            List<AnnouncementItem> items = readItems(true);
            find(items, id);
            items.removeIf(i -> i.id().equals(id));
            writeItems(items, now);
            return null;
        });
    }

    public List<AnnouncementGroup> groups() {
        return readGroups(false).stream().sorted(Comparator.comparing(AnnouncementGroup::id)).toList();
    }

    public AnnouncementGroup createGroup(String name, String template, boolean collectInUpdates, String userId) {
        return write(() -> {
            List<AnnouncementGroup> groups = readGroups(true);
            String validName = validGroupName(groups, name, null);
            AnnouncementGroup group = new AnnouncementGroup(nextGroupId(groups, readItems(true)), validName,
                    validTemplate(template), collectInUpdates, Instant.now(clock).toString(), userId);
            groups.add(group);
            writeGroups(groups);
            return group;
        });
    }

    public AnnouncementGroup updateGroup(Long id, String name, String template, boolean collectInUpdates,
                                         String userId) {
        return write(() -> {
            List<AnnouncementGroup> groups = readGroups(true);
            if (groups.stream().noneMatch(g -> g.id().equals(id))) {
                throw notFound("No such announcement group.");
            }
            AnnouncementGroup group = new AnnouncementGroup(id, validGroupName(groups, name, id),
                    validTemplate(template), collectInUpdates, Instant.now(clock).toString(), userId);
            groups.replaceAll(g -> g.id().equals(id) ? group : g);
            writeGroups(groups);
            return group;
        });
    }

    /**
     * 계약: 그 그룹의 공지는 지우지 않는다 — 그룹 없는 공지가 되어 업데이트 내역에서 빠지고, 지난 것이면 다음 쓰기 때 보관 상한을 탄다.
     */
    public void deleteGroup(Long id) {
        write(() -> {
            List<AnnouncementGroup> groups = readGroups(true);
            if (!groups.removeIf(g -> g.id().equals(id))) {
                throw notFound("No such announcement group.");
            }
            writeGroups(groups);
            return null;
        });
    }

    // ── 판정

    static String status(AnnouncementItem item, Instant now) {
        if (now.isBefore(Instant.parse(item.startsAt()))) return SCHEDULED;
        if (item.endsAt() != null && !now.isBefore(Instant.parse(item.endsAt()))) return ENDED;
        return LIVE;
    }

    private static boolean overlaps(AnnouncementItem a, AnnouncementItem b) {
        Instant aStart = Instant.parse(a.startsAt());
        Instant bStart = Instant.parse(b.startsAt());
        Instant aEnd = a.endsAt() == null ? Instant.MAX : Instant.parse(a.endsAt());
        Instant bEnd = b.endsAt() == null ? Instant.MAX : Instant.parse(b.endsAt());
        return aStart.isBefore(bEnd) && bStart.isBefore(aEnd);
    }

    private static void requireNoOverlap(List<AnnouncementItem> others, AnnouncementItem item) {
        for (AnnouncementItem other : others) {
            if (overlaps(item, other)) {
                // 운영자가 어느 공지를 옮기거나 끝내야 하는지 알 수 있게 그 공지를 짚는다.
                throw conflict("Overlaps announcement #" + other.id() + " (" + other.startsAt() + " – "
                        + (other.endsAt() == null ? "until taken down" : other.endsAt())
                        + "). Change its time, or take it down first.");
            }
        }
    }

    private static Instant parseStart(String startsAt, Instant now) {
        if (startsAt == null || startsAt.isBlank()) return now;
        Instant parsed = parseInstant(startsAt, "Start");
        // 지난 시각에 올리면 이미 지난 구간을 지어내게 된다 — 지금 올리는 것으로 본다.
        return parsed.isBefore(now) ? now : parsed;
    }

    private static String validEnd(String endsAt, Instant start, Instant now) {
        if (endsAt == null || endsAt.isBlank()) return null;
        Instant parsed = parseInstant(endsAt, "End");
        if (!parsed.isAfter(now)) {
            throw invalid("End time has already passed.");
        }
        if (!parsed.isAfter(start)) {
            throw invalid("End time must be after the start time.");
        }
        return parsed.toString();
    }

    private static Instant parseInstant(String text, String label) {
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            throw invalid(label + " time is not a valid ISO-8601 instant.");
        }
    }

    private static String validMessage(String message) {
        String trimmed = message == null ? "" : message.strip();
        if (trimmed.isEmpty()) {
            throw invalid("Enter a message.");
        }
        if (trimmed.length() > MAX_LENGTH) {
            throw invalid("The message must be " + MAX_LENGTH + " characters or fewer.");
        }
        return trimmed;
    }

    private static String validLevel(String level) {
        String resolved = level == null || level.isBlank() ? "info" : level;
        if (!LEVELS.contains(resolved)) {
            throw invalid("Level must be info or warning.");
        }
        return resolved;
    }

    private static String validTemplate(String template) {
        String value = template == null ? "" : template.strip();
        if (value.length() > MAX_LENGTH) {
            throw invalid("The template must be " + MAX_LENGTH + " characters or fewer — it fills the message.");
        }
        return value.isEmpty() ? null : value;
    }

    private static String validGroupName(List<AnnouncementGroup> groups, String name, Long selfId) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty()) {
            throw invalid("Enter a group name.");
        }
        boolean taken = groups.stream()
                .anyMatch(g -> !g.id().equals(selfId) && g.name().equalsIgnoreCase(trimmed));
        if (taken) {
            throw conflict("A group with this name already exists.");
        }
        return trimmed;
    }

    private void requireGroup(Long groupId) {
        if (groupId != null && readGroups(false).stream().noneMatch(g -> g.id().equals(groupId))) {
            throw notFound("No such announcement group.");
        }
    }

    private static AnnouncementItem find(List<AnnouncementItem> items, Long id) {
        return items.stream().filter(i -> i.id().equals(id)).findFirst()
                .orElseThrow(() -> notFound("No such announcement."));
    }

    private static <T> long nextId(List<T> list, Function<T, Long> id) {
        return list.stream().map(id).max(Long::compare).orElse(0L) + 1;
    }

    // 지워진 그룹의 공지는 그 id 를 그대로 들고 있다 — 그 id 를 다시 주면 새 그룹의 공지가 되어 버린다.
    private static long nextGroupId(List<AnnouncementGroup> groups, List<AnnouncementItem> items) {
        long pointed = items.stream().map(AnnouncementItem::groupId).filter(Objects::nonNull)
                .max(Long::compare).orElse(0L);
        return Math.max(nextId(groups, AnnouncementGroup::id), pointed + 1);
    }

    private static String groupName(Map<Long, AnnouncementGroup> groups, AnnouncementItem item) {
        AnnouncementGroup group = item.groupId() == null ? null : groups.get(item.groupId());
        return group == null ? null : group.name();
    }

    private static boolean collected(Map<Long, AnnouncementGroup> groups, AnnouncementItem item) {
        AnnouncementGroup group = item.groupId() == null ? null : groups.get(item.groupId());
        return group != null && Boolean.TRUE.equals(group.collectInUpdates());
    }

    // ── 쓰기의 울타리

    // 한 instance 안은 자물쇠가, instance 사이는 lease 가 가른다. lease 가 없는 실행(협조를 끈 시험 실행)은 instance 가 하나다.
    // 읽기는 트랜잭션 밖이고 칸 하나를 쓰는 것만 트랜잭션이다 — 같은 트랜잭션에서 읽은 조각이 남아 있으면 칸을 다시 쓰는 INSERT 가
    // 지워진 행의 UPDATE 로 바뀌어 실패한다. 울타리 안이라 읽고 쓰는 사이에 다른 쓰기가 끼지 않는다.
    private <T> T write(Supplier<T> change) {
        return exclusive(() -> {
            T result = change.get();
            invalidate();
            return result;
        });
    }

    private <T> T exclusive(Supplier<T> work) {
        synchronized (writeLock) {
            LeaseService lease = leases.getIfAvailable();
            if (lease == null) {
                return work.get();
            }
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(LEASE_WAIT_MILLIS);
            while (!lease.tryAcquire(LEASE_KEY, LEASE_SECONDS)) {
                if (System.nanoTime() > deadline) {
                    throw conflict("Another announcement change is being saved. Try again.");
                }
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw conflict("Another announcement change is being saved. Try again.");
                }
            }
            try {
                return work.get();
            } finally {
                lease.release(LEASE_KEY);
            }
        }
    }

    // ── 저장

    private List<AnnouncementItem> cachedItems() {
        Cached hit = cached;
        long now = nanoClock.getAsLong();
        // 다른 instance 의 저장은 이 instance 의 캐시를 비우지 못한다 — 나이로 버려야 옛 공지가 재기동까지 남지 않는다.
        if (hit != null && now - hit.loadedAtNanos() < TimeUnit.MILLISECONDS.toNanos(CACHE_MILLIS)) {
            return hit.items();
        }
        long seen;
        synchronized (this) {
            seen = invalidations;
        }
        List<AnnouncementItem> loaded = List.copyOf(readItems(false));
        synchronized (this) {
            if (invalidations == seen) {
                cached = new Cached(loaded, now);
            }
        }
        return loaded;
    }

    private synchronized void invalidate() {
        invalidations++;
        cached = null;
    }

    /** 계약: {@code forWrite} 면 읽을 수 없는 칸에서 던진다 — 쓰기는 읽은 목록 전체를 다시 쓴다. */
    private List<AnnouncementItem> readItems(boolean forWrite) {
        String text = texts.read(TEXT_TYPE, ENTITY_ID, ITEMS);
        return parse(text, new TypeReference<List<AnnouncementItem>>() { }, forWrite, "announcements");
    }

    /** 계약: {@code forWrite} 면 읽을 수 없는 칸에서 던진다. */
    private List<AnnouncementGroup> readGroups(boolean forWrite) {
        String text = texts.read(TEXT_TYPE, ENTITY_ID, GROUPS);
        return parse(text, new TypeReference<List<AnnouncementGroup>>() { }, forWrite, "announcement groups");
    }

    private <T> List<T> parse(String text, TypeReference<List<T>> type, boolean forWrite, String what) {
        if (text == null || text.isBlank()) return new ArrayList<>();
        try {
            List<T> read = json.readValue(text, type);
            return read == null ? new ArrayList<>() : new ArrayList<>(read);
        } catch (JsonProcessingException e) {
            // 빈 목록에 한 건을 더해 쓰면 나머지 공지와 업데이트 내역이 그대로 지워진다.
            if (forWrite) {
                throw new IllegalStateException("stored " + what + " are unreadable; refusing to overwrite them", e);
            }
            // 읽을 수 없는 칸 때문에 모든 화면의 첫 요청이 실패하면 안 된다 — 공지가 없는 것으로 친다.
            log.warn("[Announcement] 저장된 {} 를 읽을 수 없어 무시한다", what, e);
            return new ArrayList<>();
        }
    }

    private void writeItems(List<AnnouncementItem> items, Instant now) {
        // 그룹을 읽지 못한 채 고르면 업데이트 내역에 모이는 공지까지 보관 상한에 걸려 지워진다.
        Map<Long, AnnouncementGroup> groups = groupsById(true);
        List<Long> dropped = items.stream()
                .filter(item -> ENDED.equals(status(item, now)) && !collected(groups, item))
                .sorted(Comparator.comparing(AnnouncementItem::endsAt).reversed())
                .skip(ENDED_LIMIT)
                .map(AnnouncementItem::id)
                .toList();
        List<AnnouncementItem> kept = items.stream().filter(item -> !dropped.contains(item.id())).toList();
        String text = toJson(kept);
        tx.executeWithoutResult(s -> texts.write(TEXT_TYPE, ENTITY_ID, ITEMS, text));
    }

    private Map<Long, AnnouncementGroup> groupsById(boolean forWrite) {
        return readGroups(forWrite).stream().collect(Collectors.toMap(AnnouncementGroup::id, Function.identity()));
    }

    private void writeGroups(List<AnnouncementGroup> groups) {
        String text = toJson(groups);
        tx.executeWithoutResult(s -> texts.write(TEXT_TYPE, ENTITY_ID, GROUPS, text));
    }

    private String toJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("announcement serialization failed", e);
        }
    }
}
