package com.daquv.quvi.service.checkpoint;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.VersionItemLatestRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.util.DbSourceDisplay;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.InListChunks;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.ListSort;
import com.daquv.quvi.util.PageBounds;
import com.daquv.quvi.util.ProductZone;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Resources Version · Users Version 의 사슬 — 정의를 바꾼 한 건을 그 항목의 전후 모습으로 남기고, 목록·한 건·시점의
 * 모습을 읽는다. 되돌리기의 판정과 실행은 {@link CheckpointRestoreService} 가 한다.
 *
 * <p>쌓기만 한다 — 고치거나 지우는 연산이 없다. 비밀값은 값을 싣지 않고 바뀐 칸 이름만 싣는다. 항목의 첫 기록이면 그
 * 직전 모습을 출처 모르는 건으로 먼저 남긴다.
 *
 * <p>사슬의 건은 text_store 한 종류에 산다: 한 건은 {@code e-<UTC 시각>-<임의>}(시각 순으로 정렬되는 이름 — 주소에 그대로
 * 실린다). 항목마다의 마지막 건(이름이 가장 큰 건)은 {@code quvi_version_item_latest} 의 행(항목 key 의 sha256)이 가리킨다. 번호({@code r58})는
 * 저장하지 않고 읽을 때 시각 순 자리로 매긴다 — 지우는 연산이 없어 자리가 바뀌지 않고, 동시에 두 건이 써져도 번호가 겹치지 않는다.
 */
@Slf4j
@Service
public class CheckpointVersionService {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String FIELD = "body";
    private static final String ENTRY = "e-";
    // 울타리 키는 정해진 벌만 두고 지우지 않는다 — 항목마다 행을 만들지 않게 64칸을 나눠 쓴다.
    private static final int ITEM_FENCES = 64;
    private static final String ITEM_FENCE_PREFIX = "checkpoint-version:";
    // DbSourceService 가 DB Source 항목에 다는 key 의 머리 — 거기서 바꾸면 여기도 따라 바꾼다.
    private static final String DB_SOURCE_KEY = "db:";
    private static final DateTimeFormatter ID_TIME =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS").withZone(ZoneOffset.UTC);
    // 날짜 거르기의 하루는 KST 의 하루다 — 운영자가 고르는 날짜가 그 기준이다.
    private static final ZoneId DAY_ZONE = ProductZone.ZONE;

    public enum Op { BASELINE, CREATE, UPDATE, DELETE, RESTORE }

    /** 저장되는 한 건. {@code before}/{@code after} 가 null 이면 그때 그 항목이 없었다. */
    public record Entry(String id, String at, String actor, VersionItemKind kind, String key, String label,
                        Long universeId, Op op, Map<String, Object> before, Map<String, Object> after,
                        List<String> secrets, String restoredFrom, String note) {}

    /**
     * 화면에 나가는 한 건 — 번호와 되돌릴 수 있는지가 붙는다. {@code warnings} 는 되돌리기 응답만 채운다: 되돌린 저장이 남긴
     * 경고 코드(저장은 됐다)이고, 목록·상세에서는 비어 있다.
     */
    public record EntryView(Entry entry, String number, String group, boolean restorable, String notRestorable,
                            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> warnings) {
        EntryView withWarnings(List<String> warnings) {
            return new EntryView(entry, number, group, restorable, notRestorable, warnings);
        }
    }

    public record Page(long total, int page, int size, List<EntryView> items, String sort) {}

    // 시각 열은 이름으로 선다 — 이름이 UTC 시각으로 시작해 사슬의 순서와 같고, 같은 밀리초의 두 건도 갈린다.
    public static final ListSort<Function<EntryView, Comparable<?>>> SORT = ListSort.of("time", Sort.Direction.DESC,
            Map.of(
            "time", v -> v.entry().id(),
            "actor", v -> v.entry().actor(),
            "kind", v -> v.entry().kind() == null ? null : v.entry().kind().ordinal(),
            "item", v -> v.entry().label()));

    /**
     * 한 시점에 그 항목이 서 있던 모습. {@code state} 가 null 이면 그때 지워져 있었다 — 다만 {@code unreadable} 이면 그 시점까지의
     * 마지막 건을 읽지 못해 모습을 모르는 것이고, 그때 {@code lastAt} 도 null 이다.
     */
    public record PointItem(VersionItemKind kind, String group, String key, String label,
                            Map<String, Object> state, boolean unreadable, String lastNumber, String lastAt) {}

    /**
     * @param kinds 그 종류만 — null 이나 빈 집합이면 모든 종류. 설정 영역의 기록이 그 영역이 고치는 항목만 읽는다
     * @param queryFindsActor query 가 항목 이름·key 말고 바꾼 사람의 계정에서도 맞는다
     */
    public record Filter(String group, String query, String actor, LocalDate from, LocalDate to,
                         Set<VersionItemKind> kinds, boolean queryFindsActor) {
        public Filter(String group, String query, String actor, LocalDate from, LocalDate to, Set<VersionItemKind> kinds) {
            this(group, query, actor, from, to, kinds, false);
        }

        public Filter(String group, String query, String actor, LocalDate from, LocalDate to) {
            this(group, query, actor, from, to, null);
        }
    }

    private static final ThreadLocal<Integer> QUIET = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Restoring> RESTORING = new ThreadLocal<>();

    private record Restoring(String fromEntryId, String itemKey) {}

    private final TextStoreService textStoreService;
    private final VersionItemLatestRepository latestRepository;
    private final SettingService settingService;
    private final DbSourceRepository dbConnectionRepository;
    private final LeaseService leaseService;
    private final Clock clock;
    private final AtomicLong lastIdMillis = new AtomicLong();

    @Autowired
    public CheckpointVersionService(TextStoreService textStoreService, VersionItemLatestRepository latestRepository,
                                    SettingService settingService, DbSourceRepository dbConnectionRepository,
                                    LeaseService leaseService) {
        this(textStoreService, latestRepository, settingService, dbConnectionRepository, leaseService,
                Clock.systemUTC());
    }

    CheckpointVersionService(TextStoreService textStoreService, VersionItemLatestRepository latestRepository,
                             SettingService settingService, DbSourceRepository dbConnectionRepository,
                             LeaseService leaseService, Clock clock) {
        this.textStoreService = textStoreService;
        this.latestRepository = latestRepository;
        this.settingService = settingService;
        this.dbConnectionRepository = dbConnectionRepository;
        this.leaseService = leaseService;
        this.clock = clock;
    }

    // ===== 기록 =====

    /** {@link #record(VersionItem, Map, Map, Set, String)} 의 비밀값·메모가 없는 것. */
    @Transactional
    public void record(VersionItem item, Map<String, Object> before, Map<String, Object> after) {
        record(item, before, after, Set.of(), null);
    }

    /**
     * 그 항목이 {@code before} 에서 {@code after} 로 바뀌었다고 남긴다. 모습이 같고 바뀐 비밀값도 없으면 남기지 않는다.
     *
     * @param before 바꾸기 전 모습, 없던 항목이면 null. 비밀값 칸은 싣지 않는다
     * @param after  바꾼 뒤 모습, 지운 항목이면 null
     * @param secretsChanged 값이 바뀐 비밀값 칸 이름 — 값은 남기지 않는다
     * @param note   승인한 사람처럼 한 줄로 덧붙일 것
     */
    @Transactional
    public void record(VersionItem item, Map<String, Object> before, Map<String, Object> after,
                       Set<String> secretsChanged, String note) {
        record(item, before, after, secretsChanged, note, null);
    }

    /**
     * {@link #record(VersionItem, Map, Map, Set, String)} 에 되돌리기 출처를 따로 싣는다 — 승인을 거쳐 나중에 쓰이는 되돌리기는 그 쓰기가
     * 되돌리기 호출 밖에서 일어나므로, 요청이 들고 온 출처를 넘긴다.
     *
     * @param restoredFrom 되돌린 기록 id. null 이면 지금 되돌리기 호출 안인지로 정한다
     */
    @Transactional
    public void record(VersionItem item, Map<String, Object> before, Map<String, Object> after,
                       Set<String> secretsChanged, String note, String restoredFrom) {
        if (QUIET.get() > 0) return;
        Set<String> secrets = secretsChanged == null ? Set.of() : secretsChanged;
        if (before == null && after == null) return;
        if (sameShape(item.kind(), before, after) && secrets.isEmpty()) return;
        VersionChain chain = item.kind().chain();
        Instant now = clock.instant();
        String itemHash = itemHash(item.key());
        // 같은 항목의 기록을 한 줄로 세운다 — 처음 기록이면 마지막 건 표시 행이 아직 없어 그 행의 락으로는 아무도 기다리지 않아, 둘 다 마지막
        // 건 표시를 새로 넣다 기본키 충돌로 운영자의 저장까지 실패시키고 출처 모르는 직전 모습도 두 건 남긴다. 울타리 행은 잠그기
        // 전에 따로 만들어 커밋하므로 처음 기록에도 선다.
        // 표시 행이 이미 있는 항목은 울타리 없이 그 행의 락으로 선다 — 행은 지우지 않으니 있다고 보이면 있다. 울타리 칸은 다른 항목과
        // 나눠 쓰므로, 여러 항목을 한 트랜잭션에서 남기는 두 호출이 칸을 반대 순서로 잡아 서로 기다리게 되기 때문이다. 낡은
        // 스냅숏이 없다고 보여도 울타리를 더 잡을 뿐이다.
        if (!latestRepository.existsByVersionChainAndItemHash(chain.name(), itemHash)) {
            leaseService.fence(ITEM_FENCE_PREFIX + Math.floorMod(item.key().hashCode(), ITEM_FENCES));
        }
        // 비어 있던 항목(조건 없음·역할 없음)은 출처 모르는 모습이 아니다 — 처음 기록을 따로 세우지 않는다.
        // 잠그는 읽기여야 울타리를 기다리는 동안 앞선 쓰기가 커밋한 표시를 본다(REPEATABLE READ 의 스냅숏은 그보다 낡았다).
        if (before != null && !blank(item.kind(), before)
                && latestRepository.lock(chain.name(), itemHash).isEmpty()) {
            Instant baselineAt = now.minusMillis(1);
            write(chain, itemHash, new Entry(entryId(baselineAt), baselineAt.toString(), null,
                    item.kind(), item.key(), item.label(), item.universeId(), Op.BASELINE, null, before,
                    List.of(), null, null));
        }
        // 되돌린 항목의 건만 출처를 단다 — 같은 저장이 함께 바꾼 다른 항목(alias 를 따라 옮겨 간 Tool Policy 등)은 승인이
        // 켜진 배포에서처럼 제 생성·수정·삭제로 남는다. 출처를 달면 되돌리기 한 번이 여러 항목을 되돌린 것으로 보인다.
        Restoring restoring = RESTORING.get();
        String origin = restoredFrom != null ? restoredFrom
                : restoring != null && restoring.itemKey().equals(item.key()) ? restoring.fromEntryId() : null;
        Op op = origin != null ? Op.RESTORE : before == null ? Op.CREATE : after == null ? Op.DELETE : Op.UPDATE;
        write(chain, itemHash, new Entry(entryId(now), now.toString(), actor(), item.kind(), item.key(), item.label(),
                item.universeId(), op, before, after, List.copyOf(new TreeSet<>(secrets)), origin, note));
    }

    /** 그 항목이 살아 있는 것으로 기록돼 있으면 지운 것으로 남긴다 — 매달린 것까지 한꺼번에 지우는 자리가 쓴다. */
    @Transactional
    public void closeItem(VersionChain chain, String key) {
        latest(chain, key).filter(e -> e.after() != null).ifPresent(e ->
                record(new VersionItem(e.kind(), e.key(), e.label(), e.universeId()), e.after(), null));
    }

    /**
     * 해체된 Universe 에 매달린 항목(Assignment Condition·Semantic Table Owner 등)을 지운 것으로 남긴다 — 해체는 그 항목들을 각자의
     * 경로가 아니라 한꺼번에 지우므로, 남기지 않으면 시점 보기에 없는 Universe 의 항목이 살아 있는 것으로 선다.
     */
    @Transactional
    public void closeUniverse(Long universeId) {
        for (Entry e : latestOfEveryItem(VersionChain.RESOURCES)) {
            if (universeId.equals(e.universeId()) && e.after() != null && e.kind() != VersionItemKind.UNIVERSE) {
                record(new VersionItem(e.kind(), e.key(), e.label(), e.universeId()), e.after(), null);
            }
        }
    }

    /**
     * 안에서 일어나는 기록을 남기지 않는다 — 여러 건을 한 건으로 남기는 자리(명단 시트 반입)와, 한 변경이 안쪽 경로를
     * 지나 같은 항목을 두 번 남기게 되는 자리가 쓴다. 바깥에서 한 건을 따로 남겨야 한다.
     */
    public <T> T quietly(Supplier<T> work) {
        QUIET.set(QUIET.get() + 1);
        try {
            return work.get();
        } finally {
            QUIET.set(QUIET.get() - 1);
        }
    }

    public void quietly(Runnable work) {
        quietly(() -> {
            work.run();
            return null;
        });
    }

    /** 지금 되돌리기 호출 안이면 그 출처 기록 id, 아니면 null — 승인을 기다리는 요청이 출처를 들고 가게. */
    public String restoringFrom() {
        Restoring restoring = RESTORING.get();
        return restoring == null ? null : restoring.fromEntryId();
    }

    /** 되돌리기가 부른 쓰기 중 {@code itemKey} 항목의 것은 그 출처를 달고 남는다. */
    <T> T restoring(String fromEntryId, String itemKey, Supplier<T> work) {
        RESTORING.set(new Restoring(fromEntryId, itemKey));
        try {
            return work.get();
        } finally {
            RESTORING.remove();
        }
    }

    private void write(VersionChain chain, String itemHash, Entry entry) {
        String json;
        try {
            json = MAPPER.writeValueAsString(entry);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Version 기록 직렬화 실패: " + entry.key(), e);
        }
        textStoreService.write(chain.storeType(), entry.id(), FIELD, json);
        // 항목의 마지막 건은 이름이 가장 큰 건이다 — 목록·시점 보기가 이름 순으로 재므로 가리키는 쪽도 같은 규칙을 따른다.
        // 커밋 순서대로 덮으면 먼저 이름을 받고 늦게 커밋한 쓰기(다른 요청, 시계가 다른 인스턴스)가 뒤 건을 앞 건으로
        // 되돌려, 같은 건이 화면과 되돌리기에서 다르게 판정된다. 더 큰 이름으로만 옮기는 한 문장이 그것을 가른다.
        if (latestRepository.advance(chain.name(), itemHash, entry.id()) == 0
                && latestRepository.lock(chain.name(), itemHash).isEmpty()) {
            // 처음 기록이다 — record 가 잡은 항목 울타리 아래라 다른 쓰기가 함께 넣지 않는다. 있는지는 잠그는 읽기로 묻는다:
            // REPEATABLE READ 의 스냅숏은 울타리를 기다리는 동안 앞선 쓰기가 커밋한 행을 못 본다.
            latestRepository.insert(chain.name(), itemHash, entry.id());
        }
    }

    // ===== 읽기 =====

    @Transactional(readOnly = true)
    public Page list(VersionChain chain, Filter filter, int page, int size) {
        return list(chain, filter, null, page, size);
    }

    /** {@code sort} 는 요청에 실려 온 {@code 열,방향} 그대로다 — 모르는 값은 최신순. */
    @Transactional(readOnly = true)
    public Page list(VersionChain chain, Filter filter, String sort, int page, int size) {
        ListSort.Resolved<Function<EntryView, Comparable<?>>> resolved = SORT.resolve(sort);
        int safeSize = Math.max(1, Math.min(size, 200));
        List<String> ids = ids(chain);
        // 거르지도 다시 줄 세우지도 않고 다 보는 사람이면 이름(시각) 순의 자리가 곧 쪽이다 — 그 쪽의 건만 읽는다.
        // 사슬은 지우지 않고 쌓이기만 해, 다 읽으면 화면을 열 때마다 배포가 남긴 모든 건을 읽고 푼다.
        if (resolved.isDefault() && unfiltered(filter) && seesEverything()) {
            int total = ids.size();
            int from = Math.min(PageBounds.offset(Math.max(0, page), safeSize), total);
            int to = Math.min(from + safeSize, total);
            List<String> newestFirst = new ArrayList<>(ids.subList(total - to, total - from));
            Collections.reverse(newestFirst);
            List<Entry> rows = readAll(chain, newestFirst);
            Map<String, Entry> latest = latestOf(chain, rows.stream().map(Entry::key).toList());
            List<EntryView> items = rows.stream().map(e -> view(e, chain, ids, latest)).toList();
            return new Page(total, page, safeSize, items, resolved.param());
        }
        List<Entry> all = readAll(chain, ids);
        Map<String, Entry> latest = latestByKey(all);
        // 읽지 못한 건이 있으면 그 항목의 마지막 건이 빠졌을 수 있다 — 읽은 것 중 마지막을 세우면 옛 건이 지금 모습으로
        // 선다. 그때만 항목마다의 마지막 건 표시가 가리키는 건으로 다시 잰다.
        if (all.size() < ids.size()) latest = latestOf(chain, latest.keySet());
        Optional<Long> myUniverse = myUniverse();
        List<EntryView> matched = new ArrayList<>();
        for (int i = all.size() - 1; i >= 0; i--) {
            Entry e = all.get(i);
            if (!visible(e, myUniverse) || !matches(e, filter)) continue;
            matched.add(view(e, chain, ids, latest));
        }
        if (!resolved.isDefault()) {
            matched.sort(ListSort.comparator(resolved, v -> v.entry().id()));
        }
        int from = Math.min(PageBounds.offset(Math.max(0, page), safeSize), matched.size());
        int to = Math.min(from + safeSize, matched.size());
        return new Page(matched.size(), page, safeSize, matched.subList(from, to), resolved.param());
    }

    @Transactional(readOnly = true)
    public EntryView detail(VersionChain chain, String id) {
        Entry e = Optional.ofNullable(id).filter(x -> x.startsWith(ENTRY))
                .flatMap(x -> read(chain, x))
                .filter(x -> visible(x, myUniverse()))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Version 을 찾을 수 없습니다: " + id));
        return view(e, chain, ids(chain), latestOf(chain, List.of(e.key())));
    }

    /** {@code at} 시점에 항목마다 서 있던 모습 — 그 시점까지의 마지막 건의 뒤 모습이다. */
    @Transactional(readOnly = true)
    public List<PointItem> stateAt(VersionChain chain, Instant at, String group) {
        List<String> ids = ids(chain);
        List<Entry> all = readAll(chain, ids);
        Map<String, Entry> last = new LinkedHashMap<>();
        for (Entry e : all) {
            if (!Instant.parse(e.at()).isAfter(at)) last.put(e.key(), e);
        }
        // 읽지 못한 건이 있으면 그 시점까지의 마지막 건이 빠졌을 수 있다 — 읽은 것 중 마지막을 세우면 옛 건이 그때 모습으로
        // 선다. 몸을 못 읽은 건은 어느 항목의 것인지 모르므로 항목마다의 마지막 건 표시가 가리키는 건으로만 잰다.
        Map<String, String> unreadable = all.size() < ids.size() ? unreadableLatestUpTo(chain, last.keySet(), at) : Map.of();
        Optional<Long> myUniverse = myUniverse();
        return last.values().stream()
                .filter(e -> visible(e, myUniverse))
                .filter(e -> group == null || group.isBlank() || group.equals(e.kind().group()))
                .sorted(Comparator.comparing((Entry e) -> e.kind().ordinal())
                        .thenComparing(e -> e.label() == null ? "" : e.label()))
                .map(e -> {
                    String unreadableId = unreadable.get(e.key());
                    return unreadableId == null
                            ? new PointItem(e.kind(), e.kind().group(), e.key(), e.label(), e.after(), false,
                                    number(chain, ids, e.id()), e.at())
                            : new PointItem(e.kind(), e.kind().group(), e.key(), e.label(), null, true,
                                    number(chain, ids, unreadableId), null);
                })
                .toList();
    }

    /** 마지막 건을 읽지 못한 항목 중 그 건이 {@code at} 까지 남은 것 — 항목 key 에서 그 건의 id 로. */
    private Map<String, String> unreadableLatestUpTo(VersionChain chain, Collection<String> keys, Instant at) {
        // 읽지 못한 건은 시각(at)을 모른다 — 이름 머리의 시각으로 잰다.
        String bound = ENTRY + ID_TIME.format(at);
        Map<String, String> out = new LinkedHashMap<>();
        latestOf(chain, keys).forEach((key, e) -> {
            if (e.kind() == null && e.id().substring(0, Math.min(bound.length(), e.id().length())).compareTo(bound) <= 0) {
                out.put(key, e.id());
            }
        });
        return out;
    }

    /** 그 항목의 마지막 건. 기록된 적이 없으면 empty. */
    @Transactional(readOnly = true)
    public Optional<Entry> latest(VersionChain chain, String key) {
        return latestRepository.entryIdOf(chain.name(), itemHash(key)).flatMap(id -> read(chain, id));
    }

    /** 그 종류의 항목마다의 마지막 건 — 지운 것으로 남은 항목도 든다. 읽지 못한 건은 빠진다. */
    @Transactional(readOnly = true)
    public List<Entry> latestOfKind(VersionItemKind kind) {
        return latestOfEveryItem(kind.chain()).stream().filter(e -> e.kind() == kind).toList();
    }

    /** 되돌릴 수 있는지를 잴 그 항목의 마지막 건 — 기록된 적이 없으면 null, 마지막 건을 읽지 못했으면 그 자리를 채운 건. */
    Entry latestOfItem(VersionChain chain, String key) {
        return latestOf(chain, List.of(key)).get(key);
    }

    @Transactional(readOnly = true)
    public Optional<Entry> read(VersionChain chain, String id) {
        String json = textStoreService.read(chain.storeType(), id, FIELD);
        Entry e = json == null ? null : parse(id, json);
        return e == null ? Optional.empty() : Optional.of(withCurrentLabels(List.of(e)).get(0));
    }

    // ===== 안쪽 =====

    /** 사슬의 모든 건의 이름만, 오래된 것부터 — 몸은 읽지 않는다. */
    private List<String> ids(VersionChain chain) {
        List<String> ids = new ArrayList<>(textStoreService.listEntityIdsByPrefix(chain.storeType(), ENTRY));
        ids.sort(Comparator.naturalOrder());
        return ids;
    }

    /** {@code ids} 의 순서대로 읽는다. 읽지 못한 건은 빠진다. */
    private List<Entry> readAll(VersionChain chain, List<String> ids) {
        Map<String, String> bodies = textStoreService.readBatch(chain.storeType(), ids, FIELD);
        List<Entry> out = new ArrayList<>(ids.size());
        for (String id : ids) {
            Entry e = parse(id, bodies.get(id));
            if (e != null) out.add(e);
        }
        return withCurrentLabels(out);
    }

    // DB Source 의 한 줄은 카탈로그가 지금 정한다 — 기록할 때의 줄을 그대로 그리면 겹침을 가르는 꼬리가 다른 소스의
    // 등록·편집에 따라 바뀌어, 한 소스가 제 이력 안에서 여러 이름으로 불린다. 지워진 소스는 기록된 좌표로 다시 짓는다.
    // Execute as subject·쓰기 설정도 그 소스를 가리키므로 같은 줄로 부른다.
    private List<Entry> withCurrentLabels(List<Entry> entries) {
        if (entries.stream().noneMatch(e -> namesDbSource(e.kind()))) return entries;
        Map<Long, String> current = DbSourceService.labelsOf(dbConnectionRepository.findAll());
        List<Entry> out = new ArrayList<>(entries.size());
        for (Entry e : entries) {
            out.add(namesDbSource(e.kind()) ? relabeled(e, current) : e);
        }
        return out;
    }

    private static boolean namesDbSource(VersionItemKind kind) {
        return kind == VersionItemKind.DB_SOURCE || kind == VersionItemKind.EXECUTE_AS || kind == VersionItemKind.WRITES;
    }

    private static Entry relabeled(Entry e, Map<Long, String> current) {
        String line = dbSourceId(e.key()).map(current::get).orElse(null);
        String label;
        if (e.kind() == VersionItemKind.EXECUTE_AS) {
            // Execute as subject 의 모습에는 좌표가 없다 — 지워진 소스는 기록된 이름으로 남는다.
            if (line == null) return e;
            label = ExecuteAsSettingService.versionLabel(line);
        } else if (e.kind() == VersionItemKind.WRITES) {
            if (line == null) return e;
            label = WriteSettingService.versionLabel(line);
        } else if (line != null) {
            label = line;
        } else {
            Map<String, Object> state = e.after() != null ? e.after() : e.before();
            if (state == null) return e;
            label = DbSourceDisplay.url(DbSourceService.coordinateOf(DbSourceService.fromVersionState(state)));
        }
        return new Entry(e.id(), e.at(), e.actor(), e.kind(), e.key(), label, e.universeId(), e.op(), e.before(),
                e.after(), e.secrets(), e.restoredFrom(), e.note());
    }

    /** {@code db:<id>} 와 {@code db:<id>:<칸>} 의 소스 id. */
    private static Optional<Long> dbSourceId(String key) {
        if (key == null || !key.startsWith(DB_SOURCE_KEY)) return Optional.empty();
        String rest = key.substring(DB_SOURCE_KEY.length());
        int colon = rest.indexOf(':');
        try {
            return Optional.of(Long.parseLong(colon < 0 ? rest : rest.substring(0, colon)));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    // 번호는 이름의 자리로 매긴다 — 몸을 읽은 건만 세면 쪽만 읽는 목록과 한 건 보기가 같은 건에 다른 번호를 단다.
    private static String number(VersionChain chain, List<String> ascendingIds, String id) {
        int at = Collections.binarySearch(ascendingIds, id);
        return at < 0 ? null : chain.prefix() + (at + 1);
    }

    /** 그 항목들의 마지막 건을 항목 key 로 — 항목마다의 마지막 건 표시가 가리키는 건만 읽는다. */
    private Map<String, Entry> latestOf(VersionChain chain, Collection<String> keys) {
        Map<String, String> keyOfHash = new LinkedHashMap<>();
        for (String key : keys) keyOfHash.put(itemHash(key), key);
        Map<String, String> pointers = pointerMap(InListChunks.query(keyOfHash.keySet(),
                hashes -> latestRepository.pointersOf(chain.name(), hashes)));
        Map<String, Entry> out = latestByIndex(chain, pointers);
        // 가리키는 건을 읽지 못한 항목은 비워 두지 않는다 — 비우면 기록이 없는 항목처럼 재여 옛 건이 되돌릴 수 있는 것으로 선다.
        pointers.forEach((itemHash, entryId) -> {
            String key = keyOfHash.get(itemHash);
            out.putIfAbsent(key, unreadable(entryId, key));
        });
        return out;
    }

    private List<Entry> latestOfEveryItem(VersionChain chain) {
        return List.copyOf(latestByIndex(chain, pointerMap(latestRepository.pointersOf(chain.name()))).values());
    }

    private static Map<String, String> pointerMap(List<VersionItemLatestRepository.Pointer> pointers) {
        Map<String, String> out = new LinkedHashMap<>();
        for (VersionItemLatestRepository.Pointer p : pointers) out.put(p.getItemHash(), p.getEntryId());
        return out;
    }

    private Map<String, Entry> latestByIndex(VersionChain chain, Map<String, String> pointers) {
        Map<String, Entry> out = new LinkedHashMap<>();
        for (Entry e : readAll(chain, new ArrayList<>(pointers.values()))) out.put(e.key(), e);
        return out;
    }

    // 읽지 못한 마지막 건의 자리 — 종류도 모습도 모르므로 kind 가 비어 있다. 목록에 서지 않고 되돌리기 판정에만 쓰인다.
    private static Entry unreadable(String id, String key) {
        return new Entry(id, null, null, null, key, null, null, null, null, null, List.of(), null, null);
    }

    private static Map<String, Entry> latestByKey(List<Entry> ascending) {
        Map<String, Entry> out = new LinkedHashMap<>();
        for (Entry e : ascending) out.put(e.key(), e);
        return out;
    }

    private static EntryView view(Entry e, VersionChain chain, List<String> ascendingIds, Map<String, Entry> latest) {
        RestoreBlock blocked = notRestorable(e, latest.get(e.key()));
        return new EntryView(e, number(chain, ascendingIds, e.id()), e.kind().group(), blocked == null,
                blocked == null ? null : blocked.key(), List.of());
    }

    /** 그 건의 모습으로 되돌릴 수 없으면 그 까닭, 되돌릴 수 있으면 null. */
    static RestoreBlock notRestorable(Entry e, Entry latestOfItem) {
        if (!e.kind().restorable()) return RestoreBlock.KIND;
        if (e.after() == null) return RestoreBlock.DELETED_ENTRY;
        // 지금 모습을 모르면 지운 항목인지도, 이미 그 모습인지도 잴 수 없다.
        if (latestOfItem != null && latestOfItem.kind() == null) return RestoreBlock.LATEST_UNREADABLE;
        if (latestOfItem != null && latestOfItem.after() == null) return RestoreBlock.ITEM_DELETED;
        // 마지막 건인지가 아니라 모습으로 잰다 — 뒤의 건이 비밀값만 바꿨거나 A→B→A 로 돌아왔으면 옛 건도 지금 모습이고,
        // 그 모습을 다시 써도 편집 경로는 아무것도 남기지 않아 되돌린 것처럼 보이기만 한다.
        if (latestOfItem != null && sameShape(e.kind(), latestOfItem.after(), e.after())) return RestoreBlock.CURRENT;
        if (sameShape(e.kind(), e.before(), e.after())) return RestoreBlock.SECRET_ONLY;
        if (e.kind() == VersionItemKind.DB_SOURCE && latestOfItem != null && latestOfItem.after() != null
                && DbSourceService.revertNeedsPassword(latestOfItem.after(), e.after())) return RestoreBlock.RETYPE_PASSWORD;
        return null;
    }

    static boolean sameShape(VersionItemKind kind, Map<String, Object> a, Map<String, Object> b) {
        return Objects.equals(withoutReferences(kind, a), withoutReferences(kind, b));
    }

    private static Map<String, Object> withoutReferences(VersionItemKind kind, Map<String, Object> state) {
        if (state == null || kind.referenceFields().isEmpty()) return state;
        Map<String, Object> out = new LinkedHashMap<>(state);
        out.keySet().removeAll(kind.referenceFields());
        return out;
    }

    private static boolean unfiltered(Filter f) {
        return f == null || (blank(f.group()) && blank(f.query()) && blank(f.actor()) && f.from() == null && f.to() == null
                && (f.kinds() == null || f.kinds().isEmpty()));
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static boolean matches(Entry e, Filter f) {
        if (f == null) return true;
        if (f.group() != null && !f.group().isBlank() && !f.group().equals(e.kind().group())) return false;
        if (f.kinds() != null && !f.kinds().isEmpty() && !f.kinds().contains(e.kind())) return false;
        if (f.actor() != null && !f.actor().isBlank()
                && (e.actor() == null || !e.actor().toLowerCase(Locale.ROOT).contains(f.actor().toLowerCase(Locale.ROOT)))) {
            return false;
        }
        if (f.query() != null && !f.query().isBlank()) {
            String q = f.query().toLowerCase(Locale.ROOT);
            boolean hit = (e.label() != null && e.label().toLowerCase(Locale.ROOT).contains(q))
                    || e.key().toLowerCase(Locale.ROOT).contains(q)
                    || (f.queryFindsActor() && e.actor() != null && e.actor().toLowerCase(Locale.ROOT).contains(q));
            if (!hit) return false;
        }
        LocalDate day = Instant.parse(e.at()).atZone(DAY_ZONE).toLocalDate();
        if (f.from() != null && day.isBefore(f.from())) return false;
        return f.to() == null || !day.isAfter(f.to());
    }

    // 배포 전체를 보는 사람이 아니면 자기 Universe 의 항목만 — 남의 Universe 의 배정 조건·Semantic Table Owner 는 그쪽 사람의 것이다.
    private static boolean visible(Entry e, Optional<Long> myUniverse) {
        if (e.kind().systemAdminOnly()) {
            return AuthContext.hasAnyRole(QuviRole.SYSTEM_ADMIN, QuviRole.AUDITOR);
        }
        if (e.universeId() == null || AuthContext.isDeploymentWide()) return true;
        return myUniverse.map(u -> u.equals(e.universeId())).orElse(false);
    }

    // visible 이 누구에게도 거르지 않는 사람 — visible 의 갈래를 바꾸면 이것도 따라 바꾼다.
    private static boolean seesEverything() {
        return AuthContext.isDeploymentWide() && AuthContext.hasAnyRole(QuviRole.SYSTEM_ADMIN, QuviRole.AUDITOR);
    }

    // 배정이 빈 사람은 배포 기본 범위에 선다 — 고치는 문이 그 자리로 재므로, 배정만 보면 고칠 수 있는 항목의 이력을 못 본다.
    private Optional<Long> myUniverse() {
        String me = AuthContext.getCurrentUserId();
        return me == null ? Optional.empty() : Optional.ofNullable(settingService.universeIdOf(me));
    }

    // 항목을 이루는 칸만 본다 — Semantic Table Owner 의 모습은 그 semantic table 의 좌표(소스·테이블)를 함께 실어 주인이 없어도 칸이 차 있고,
    // 꺼진 Execute as 는 꺼짐(false) 자체가 값이다. 그 칸들로 재면 비어 있던 항목이 출처 모르는 모습을 하나 더 남긴다.
    private static boolean blank(VersionItemKind kind, Map<String, Object> state) {
        return switch (kind) {
            case TABLE_OWNER -> empty(state.get("owners"));
            case EXECUTE_AS, WRITES -> !Boolean.TRUE.equals(state.get("enabled"));
            default -> state.values().stream().allMatch(CheckpointVersionService::empty);
        };
    }

    private static boolean empty(Object v) {
        return v == null || (v instanceof Collection<?> c && c.isEmpty()) || (v instanceof Map<?, ?> m && m.isEmpty());
    }

    private static String actor() {
        try {
            return AuthContext.getCurrentUserId();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Entry parse(String id, String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return MAPPER.readValue(json, Entry.class);
        } catch (Exception e) {
            log.warn("[Version] {} 를 읽지 못해 건너뛴다: {}", id, e.getMessage());
            return null;
        }
    }

    // 이름의 시각은 이 JVM 이 앞서 낸 이름보다 늘 뒤다 — 같은 밀리초의 두 건을 임의 꼬리에 맡기면 나중 건이 앞에 서서
    // 번호·마지막 건·시점 보기가 뒤바뀐다. 꼬리는 다른 인스턴스가 같은 밀리초에 낸 이름과 겹치지 않게 할 뿐이다.
    // 기록의 시각(at)은 시계 그대로 둔다 — 이름만 밀리초를 뒤로 밀어 쓰므로 시점 보기가 아직 오지 않은 시각에 건을 세우지 않는다.
    private String entryId(Instant at) {
        long millis = lastIdMillis.updateAndGet(last -> Math.max(last + 1, at.toEpochMilli()));
        return ENTRY + ID_TIME.format(Instant.ofEpochMilli(millis)) + "-"
                + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextInt());
    }

    private static String itemHash(String key) {
        return Hashes.sha256Hex(key);
    }
}
