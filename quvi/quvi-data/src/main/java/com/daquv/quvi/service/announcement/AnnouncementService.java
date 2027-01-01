package com.daquv.quvi.service.announcement;

import com.daquv.quvi.dto.announcement.AnnouncementDto;
import com.daquv.quvi.dto.announcement.AnnouncementGroupDto;
import com.daquv.quvi.dto.announcement.AnnouncementItemDto;
import com.daquv.quvi.dto.announcement.AnnouncementRowDto;
import com.daquv.quvi.dto.announcement.UpdateNoteDto;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

/**
 * 배포 공지 — 배포 전체에 한 목록이다. 범위(Universe)로 나뉘지 않는다. 공지마다 떠 있는 구간이 있고
 * 구간끼리 겹치지 않으므로 배너에 서는 공지는 언제나 많아야 하나다.
 *
 * <p>text_store 한 entity 의 두 칸(공지·그룹)에 JSON 으로 둔다 — 걷어낼 때 enum 한 줄과
 * 이 클래스만 지우면 끝나게 하려는 것이다. 쓰기는 모두 {@code announcement} {@link NamedLock} 뒤에서 읽고-고치고-쓴다 —
 * 두 칸을 통째로 다시 쓰므로 울타리가 없으면 다른 instance 의 쓰기를 덮는다.
 *
 * <p>배너({@link #current()})는 모든 화면 진입이 읽는다. 그래서 공지 목록 한 벌을 메모리에 들고, 저장한 instance 는
 * 트랜잭션이 끝날 때 버리고 다른 instance 는 {@link #CACHE_MILLIS} 안에 다시 읽는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnnouncementService {

    private static final String ENTITY_ID = "GLOBAL";
    private static final String ITEMS_FIELD = "items";
    private static final String GROUPS_FIELD = "groups";
    private static final Set<String> LEVELS = Set.of("info", "warning");
    // 배너 한 줄로 읽히는 길이. text_store 가 더 긴 본문도 받지만 배너는 긴 글을 읽는 자리가 아니다.
    private static final int MAX_LENGTH = 1000;
    // 업데이트 내역에 모이지 않는 지난 공지의 보관 상한 — 없으면 이 칸만 계속 자란다.
    // 업데이트 내역에 모이는 공지는 그 목록이 곧 기록이라 세지 않는다.
    static final int ENDED_LIMIT = 50;

    static final String SCHEDULED = "scheduled";
    static final String LIVE = "live";
    static final String ENDED = "ended";
    static final long CACHE_MILLIS = 30_000;

    private final TextStoreService textStoreService;
    private final ObjectMapper objectMapper;
    private final NamedLock namedLock;

    // 상태(예약·떠 있음·지남)가 아니라 목록을 든다 — 판정은 읽을 때마다 하므로 캐시가 예약 공지를 늦게 올리거나
    // 지난 공지를 남기지 않는다.
    private record Cached(List<AnnouncementItemDto> items, long loadedAtNanos) {
    }

    /** {@code null} = 아직 안 읽음. 공지 저장이 이것을 비운다. */
    private volatile Cached cached;

    // 테스트가 TTL 만료를 기다리지 않고 시계를 앞당기는 자리 — final 로 묶으면 그 테스트가 TTL 만큼 잔다.
    LongSupplier nanoClock = System::nanoTime;

    // 예약 공지가 올라가는 순간을 테스트가 시계를 옮겨 짚는 자리 — 없으면 그 전이를 보려고 실제로 기다려야 한다.
    Clock clock = Clock.systemUTC();

    // 비울 때마다 오른다. 읽기가 시작할 때 본 값과 다르면 그 사이 저장이 끝난 것이니 읽은 것을 캐시하지 않는다.
    private long invalidations;

    /** 계약: 지금 떠 있는 공지가 없으면 null. */
    @Transactional(readOnly = true)
    public AnnouncementDto current() {
        Instant now = Instant.now(clock);
        // 만료 판정은 서버 시계로 한다 — 사용자 PC 시계가 틀려도 지난 공지가 남지 않게.
        return cachedItems().stream()
                .filter(item -> LIVE.equals(status(item, now)))
                .max(Comparator.comparing(AnnouncementItemDto::startsAt))
                .map(item -> new AnnouncementDto(item.message(), item.level(), item.endsAt(),
                        item.updatedAt(), item.updatedBy()))
                .orElse(null);
    }

    /** 계약: 늦게 올라가는 것이 앞이다 — 예약이 맨 위, 지난 공지가 아래. */
    @Transactional(readOnly = true)
    public List<AnnouncementRowDto> rows() {
        Instant now = Instant.now(clock);
        Map<Long, AnnouncementGroupDto> groups = groupsById();
        return readItems().stream()
                .sorted(Comparator.comparing(AnnouncementItemDto::startsAt).reversed())
                .map(item -> new AnnouncementRowDto(item, status(item, now), groupName(groups, item)))
                .toList();
    }

    /** 계약: 업데이트 내역에 모이는 그룹의, 이미 올라간 공지만. 최근에 올라간 것이 앞이다. */
    @Transactional(readOnly = true)
    public List<UpdateNoteDto> updates() {
        Instant now = Instant.now(clock);
        Map<Long, AnnouncementGroupDto> groups = groupsById();
        return readItems().stream()
                .filter(item -> collected(groups, item) && !SCHEDULED.equals(status(item, now)))
                .sorted(Comparator.comparing(AnnouncementItemDto::startsAt).reversed())
                .map(item -> new UpdateNoteDto(item.id(), groupName(groups, item), item.message(), item.startsAt()))
                .toList();
    }

    /**
     * 계약: {@code startsAt} 을 비우거나 지난 시각으로 주면 지금 올라간다. {@code endsAt} 을 비우면 누가
     * 내릴 때까지 떠 있다. 다른 공지와 구간이 겹치면 거절하고 아무것도 쓰지 않는다.
     */
    @Transactional
    public AnnouncementItemDto create(Long groupId, String level, String message, String startsAt, String endsAt,
                                      String userId) {
        fence();
        Instant now = Instant.now(clock);
        List<AnnouncementItemDto> items = readItems(true);
        requireGroup(groupId);
        Instant start = parseStart(startsAt, now);
        String end = validEnd(endsAt, start, now);
        String nowText = now.toString();
        AnnouncementItemDto item = new AnnouncementItemDto(nextId(items, AnnouncementItemDto::id), groupId,
                validLevel(level), validMessage(message), start.toString(), end, nowText, userId, nowText, userId,
                null);
        requireNoOverlap(items, item);
        items.add(item);
        writeItems(items, now);
        return item;
    }

    /**
     * 계약: 지난 공지는 고칠 수 없다. 이미 올라간 공지의 {@code startsAt} 은 바뀌지 않는다 — 올라간
     * 시각은 이미 일어난 일이다. 나머지 값은 {@link #create} 와 같은 규칙이다.
     */
    @Transactional
    public AnnouncementItemDto update(Long id, Long groupId, String level, String message, String startsAt,
                                      String endsAt, String userId) {
        fence();
        Instant now = Instant.now(clock);
        List<AnnouncementItemDto> items = readItems(true);
        AnnouncementItemDto existing = find(items, id);
        String status = status(existing, now);
        if (ENDED.equals(status)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "This announcement has already ended.");
        }
        requireGroup(groupId);
        Instant start = LIVE.equals(status) ? Instant.parse(existing.startsAt()) : parseStart(startsAt, now);
        AnnouncementItemDto item = new AnnouncementItemDto(id, groupId, validLevel(level), validMessage(message),
                start.toString(), validEnd(endsAt, start, now), existing.createdAt(), existing.createdBy(),
                now.toString(), userId, null);
        items.removeIf(i -> i.id().equals(id));
        requireNoOverlap(items, item);
        items.add(item);
        writeItems(items, now);
        return item;
    }

    /** 계약: 떠 있는 공지만 내린다 — 내리는 시각을 지금으로 당긴다. */
    @Transactional
    public AnnouncementItemDto end(Long id, String userId) {
        fence();
        Instant now = Instant.now(clock);
        List<AnnouncementItemDto> items = readItems(true);
        AnnouncementItemDto existing = find(items, id);
        if (!LIVE.equals(status(existing, now))) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Only an announcement that is up can be taken down.");
        }
        AnnouncementItemDto ended = new AnnouncementItemDto(id, existing.groupId(), existing.level(),
                existing.message(), existing.startsAt(), now.toString(), existing.createdAt(), existing.createdBy(),
                existing.updatedAt(), existing.updatedBy(), userId);
        items.removeIf(i -> i.id().equals(id));
        items.add(ended);
        writeItems(items, now);
        return ended;
    }

    @Transactional
    public void delete(Long id) {
        fence();
        Instant now = Instant.now(clock);
        List<AnnouncementItemDto> items = readItems(true);
        find(items, id);
        items.removeIf(i -> i.id().equals(id));
        writeItems(items, now);
    }

    @Transactional(readOnly = true)
    public List<AnnouncementGroupDto> groups() {
        return readGroups().stream().sorted(Comparator.comparing(AnnouncementGroupDto::id)).toList();
    }

    @Transactional
    public AnnouncementGroupDto createGroup(String name, String template, boolean collectInUpdates, String userId) {
        fence();
        List<AnnouncementGroupDto> groups = readGroups(true);
        String validName = validGroupName(groups, name, null);
        AnnouncementGroupDto group = new AnnouncementGroupDto(nextId(groups, AnnouncementGroupDto::id), validName,
                validTemplate(template), collectInUpdates, Instant.now(clock).toString(), userId);
        groups.add(group);
        writeGroups(groups);
        return group;
    }

    @Transactional
    public AnnouncementGroupDto updateGroup(Long id, String name, String template, boolean collectInUpdates,
                                            String userId) {
        fence();
        List<AnnouncementGroupDto> groups = readGroups(true);
        if (groups.stream().noneMatch(g -> g.id().equals(id))) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "No such announcement group.");
        }
        AnnouncementGroupDto group = new AnnouncementGroupDto(id, validGroupName(groups, name, id),
                validTemplate(template), collectInUpdates, Instant.now(clock).toString(), userId);
        groups.replaceAll(g -> g.id().equals(id) ? group : g);
        writeGroups(groups);
        return group;
    }

    /**
     * 계약: 그 그룹의 공지는 지우지 않는다 — 그룹 없는 공지가 되어 업데이트 내역에서 빠지고, 지난 것이면
     * 다음 쓰기 때 보관 상한을 탄다.
     */
    @Transactional
    public void deleteGroup(Long id) {
        fence();
        List<AnnouncementGroupDto> groups = readGroups(true);
        if (!groups.removeIf(g -> g.id().equals(id))) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "No such announcement group.");
        }
        writeGroups(groups);
    }

    private void fence() {
        namedLock.fence(SchedulerLock.LOCK_ANNOUNCEMENT);
    }

    // ── 판정

    static String status(AnnouncementItemDto item, Instant now) {
        if (now.isBefore(Instant.parse(item.startsAt()))) return SCHEDULED;
        if (item.endsAt() != null && !now.isBefore(Instant.parse(item.endsAt()))) return ENDED;
        return LIVE;
    }

    private static boolean overlaps(AnnouncementItemDto a, AnnouncementItemDto b) {
        Instant aStart = Instant.parse(a.startsAt());
        Instant bStart = Instant.parse(b.startsAt());
        Instant aEnd = a.endsAt() == null ? Instant.MAX : Instant.parse(a.endsAt());
        Instant bEnd = b.endsAt() == null ? Instant.MAX : Instant.parse(b.endsAt());
        return aStart.isBefore(bEnd) && bStart.isBefore(aEnd);
    }

    private static void requireNoOverlap(List<AnnouncementItemDto> others, AnnouncementItemDto item) {
        for (AnnouncementItemDto other : others) {
            if (overlaps(item, other)) {
                // 운영자가 어느 공지를 옮기거나 끝내야 하는지 알 수 있게 그 공지를 짚는다.
                throw new BusinessException(ExceptionMessage.DUPLICATE_RESOURCE,
                        "Overlaps announcement #" + other.id() + " (" + other.startsAt() + " – "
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
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "End time has already passed.");
        }
        if (!parsed.isAfter(start)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "End time must be after the start time.");
        }
        return parsed.toString();
    }

    private static Instant parseInstant(String text, String label) {
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, label + " time is not a valid ISO-8601 instant.");
        }
    }

    private static String validMessage(String message) {
        String trimmed = message == null ? "" : message.strip();
        if (trimmed.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Enter a message.");
        }
        if (trimmed.length() > MAX_LENGTH) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "The message must be " + MAX_LENGTH + " characters or fewer.");
        }
        return trimmed;
    }

    private static String validLevel(String level) {
        String resolved = level == null || level.isBlank() ? "info" : level;
        if (!LEVELS.contains(resolved)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Level must be info or warning.");
        }
        return resolved;
    }

    private static String validTemplate(String template) {
        String value = template == null ? "" : template.strip();
        if (value.length() > MAX_LENGTH) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "The template must be " + MAX_LENGTH + " characters or fewer — it fills the message.");
        }
        return value.isEmpty() ? null : value;
    }

    private static String validGroupName(List<AnnouncementGroupDto> groups, String name, Long selfId) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Enter a group name.");
        }
        boolean taken = groups.stream()
                .anyMatch(g -> !g.id().equals(selfId) && g.name().equalsIgnoreCase(trimmed));
        if (taken) {
            throw new BusinessException(ExceptionMessage.DUPLICATE_RESOURCE, "A group with this name already exists.");
        }
        return trimmed;
    }

    private void requireGroup(Long groupId) {
        if (groupId != null && readGroups().stream().noneMatch(g -> g.id().equals(groupId))) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "No such announcement group.");
        }
    }

    private static AnnouncementItemDto find(List<AnnouncementItemDto> items, Long id) {
        return items.stream().filter(i -> i.id().equals(id)).findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "No such announcement."));
    }

    private static <T> long nextId(List<T> list, Function<T, Long> id) {
        return list.stream().map(id).max(Long::compare).orElse(0L) + 1;
    }

    private static String groupName(Map<Long, AnnouncementGroupDto> groups, AnnouncementItemDto item) {
        AnnouncementGroupDto group = item.groupId() == null ? null : groups.get(item.groupId());
        return group == null ? null : group.name();
    }

    private static boolean collected(Map<Long, AnnouncementGroupDto> groups, AnnouncementItemDto item) {
        AnnouncementGroupDto group = item.groupId() == null ? null : groups.get(item.groupId());
        return group != null && group.collectInUpdates();
    }

    // ── 저장

    private List<AnnouncementItemDto> cachedItems() {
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
        List<AnnouncementItemDto> loaded = List.copyOf(readItems());
        synchronized (this) {
            if (invalidations == seen) {
                cached = new Cached(loaded, now);
            }
        }
        return loaded;
    }

    // 지금 비우는 것은 같은 트랜잭션의 뒤 읽기가 고치기 전 목록을 보지 않게, 끝날 때 또 비우는 것은 그 사이 다른
    // 읽기가 커밋 전 옛 목록을 캐시했거나 롤백된 목록이 캐시에 남았을 수 있어서다.
    private void invalidate() {
        clearCache();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    clearCache();
                }
            });
        }
    }

    private synchronized void clearCache() {
        invalidations++;
        cached = null;
    }

    private List<AnnouncementItemDto> readItems() {
        return readItems(false);
    }

    /** 계약: {@code forWrite} 면 읽을 수 없는 칸에서 던진다 — 쓰기는 읽은 목록 전체를 다시 쓴다. */
    private List<AnnouncementItemDto> readItems(boolean forWrite) {
        String json = textStoreService.read(TextStoreEntityType.ANNOUNCEMENT, ENTITY_ID, ITEMS_FIELD);
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            return objectMapper.readValue(json, new TypeReference<List<AnnouncementItemDto>>() {});
        } catch (JsonProcessingException e) {
            // 빈 목록에 한 건을 더해 쓰면 나머지 공지와 업데이트 내역이 그대로 지워진다.
            if (forWrite) {
                throw new IllegalStateException("stored announcements are unreadable; refusing to overwrite them", e);
            }
            // 읽을 수 없는 칸 때문에 모든 화면의 첫 요청이 실패하면 안 된다 — 공지가 없는 것으로 친다.
            log.warn("[Announcement] 저장된 공지를 읽을 수 없어 무시한다", e);
            return new ArrayList<>();
        }
    }

    private void writeItems(List<AnnouncementItemDto> items, Instant now) {
        // 그룹을 읽지 못한 채 고르면 업데이트 내역에 모이는 공지까지 보관 상한에 걸려 지워진다.
        Map<Long, AnnouncementGroupDto> groups = groupsById(true);
        List<Long> dropped = items.stream()
                .filter(item -> ENDED.equals(status(item, now)) && !collected(groups, item))
                .sorted(Comparator.comparing(AnnouncementItemDto::endsAt).reversed())
                .skip(ENDED_LIMIT)
                .map(AnnouncementItemDto::id)
                .toList();
        List<AnnouncementItemDto> kept = items.stream().filter(item -> !dropped.contains(item.id())).toList();
        try {
            textStoreService.write(TextStoreEntityType.ANNOUNCEMENT, ENTITY_ID, ITEMS_FIELD,
                    objectMapper.writeValueAsString(kept));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("공지 직렬화 실패", e);
        }
        invalidate();
    }

    private List<AnnouncementGroupDto> readGroups() {
        return readGroups(false);
    }

    /** 계약: {@code forWrite} 면 읽을 수 없는 칸에서 던진다. */
    private List<AnnouncementGroupDto> readGroups(boolean forWrite) {
        String json = textStoreService.read(TextStoreEntityType.ANNOUNCEMENT, ENTITY_ID, GROUPS_FIELD);
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            return objectMapper.readValue(json, new TypeReference<List<AnnouncementGroupDto>>() {});
        } catch (JsonProcessingException e) {
            if (forWrite) {
                throw new IllegalStateException("stored announcement groups are unreadable; refusing to overwrite them", e);
            }
            log.warn("[Announcement] 저장된 공지 그룹을 읽을 수 없어 무시한다", e);
            return new ArrayList<>();
        }
    }

    private Map<Long, AnnouncementGroupDto> groupsById() {
        return groupsById(false);
    }

    private Map<Long, AnnouncementGroupDto> groupsById(boolean forWrite) {
        return readGroups(forWrite).stream().collect(Collectors.toMap(AnnouncementGroupDto::id, Function.identity()));
    }

    private void writeGroups(List<AnnouncementGroupDto> groups) {
        try {
            textStoreService.write(TextStoreEntityType.ANNOUNCEMENT, ENTITY_ID, GROUPS_FIELD,
                    objectMapper.writeValueAsString(groups));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("공지 그룹 직렬화 실패", e);
        }
    }
}
