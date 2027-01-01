package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.util.Hashes;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;

/**
 * DB Source 하나에 실행 경로 하나를 두는 cache — 경로마다 그것을 만든 접속 정보의 지문을 함께 든다.
 *
 * <p>지문이 있어야 무효화가 instance 사이에서도 성립한다. 수정·비활성화를 받은 instance 는 직접 evict 하지만
 * 다른 instance 는 그 사실을 모른다 — 그쪽은 다음 질의가 실어 온 접속 정보의 지문이 들고 있는 경로와 다른 것으로
 * 알아채고, 질의가 오지 않는 경로는 {@link ConnectionPoolSweeper} 가 저장된 값과 대조해 닫는다.
 */
@Slf4j
public final class ConnectionPoolCache<P> {

    /**
     * {@code coordinates} 는 쓸 후보를 뺀 접속 정보의 지문 — 지문은 달라도 이것이 같으면 쓸 후보만 바뀐 것이라 경로를 물러나게 한다.
     * {@code binding} 은 묶인 후보({@code bound})에 대해 묶을 때 본 {@link DbSourceEndpoints#bindingOf} 값이다.
     */
    private record Entry<P>(String fingerprint, String coordinates, DbSourceEndpoints.Target bound, String binding, P pool) {}

    private record Retiring<P>(Long id, Entry<P> entry, long deadlineNanos) {}

    private static final long DRAIN_POLL_MS = 1_000;

    private static final ScheduledExecutorService DRAINING = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "connection-pool-drain");
        t.setDaemon(true);
        return t;
    });

    private final String name;
    private final Consumer<P> closer;
    private final ToIntFunction<P> borrowed;
    private final Supplier<Duration> drainLimit;
    private final Function<P, DbSourceEndpoints.Target> boundTo;
    private final ConcurrentMap<Long, Entry<P>> entries = new ConcurrentHashMap<>();
    // 만들기는 DB Source 마다 이 잠금으로 줄 세운다 — map 의 compute 안에서 만들면 접속·probe 를 기다리는 동안 같은 bin 의 다른
    // DB Source 까지 막힌다. evict 해도 지우지 않는다: 쥔 채 지우면 같은 id 에 잠금이 둘 생겨 만들기가 겹친다.
    private final ConcurrentMap<Long, Object> building = new ConcurrentHashMap<>();
    private final Set<Retiring<P>> retiring = ConcurrentHashMap.newKeySet();

    /** {@code closer} 는 경로가 붙든 접속을 놓는다 — 놓을 것이 없는 경로(HTTP client)는 아무것도 안 해도 된다. */
    public ConnectionPoolCache(String name, Consumer<P> closer) {
        this(name, closer, pool -> null);
    }

    /** {@code boundTo} 는 경로가 묶인 이중화 후보 — 이중화가 아니면 {@code null}. */
    public ConnectionPoolCache(String name, Consumer<P> closer, Function<P, DbSourceEndpoints.Target> boundTo) {
        this(name, closer, pool -> 0, () -> Duration.ZERO, boundTo);
    }

    /**
     * {@code borrowed} 는 경로가 지금 빌려 준 접속 수, {@code drainLimit} 은 쓸 후보만 바뀌어 물러나는 경로가 그 접속이 돌아오기를
     * 기다리는 상한이다 — 상한이 지나면 빌려 준 접속째 닫는다. 둘 다 map 밖 다른 thread 에서도 불린다.
     */
    public ConnectionPoolCache(String name, Consumer<P> closer, ToIntFunction<P> borrowed, Supplier<Duration> drainLimit,
                               Function<P, DbSourceEndpoints.Target> boundTo) {
        this.name = name;
        this.closer = closer;
        this.borrowed = borrowed;
        this.drainLimit = drainLimit;
        this.boundTo = boundTo;
    }

    /**
     * 계약: {@code conn} 은 저장된(id 가 있는) DB Source 다. 지문이 다르거나 묶인 후보의 판단이 바뀐 경로가 있으면 {@code builder} 로
     * 새로 만들고 옛 경로를 내린다 — 접속 정보가 바뀌었으면 바로 닫고, 쓸 후보만 바뀌었으면 빌려 준 접속이 돌아온 뒤 닫는다.
     * {@code builder} 가 던지면 아무것도 바뀌지 않는다.
     */
    public P get(DbSource conn, Function<DbSource, P> builder) {
        Long id = Objects.requireNonNull(conn.getId(), "저장된 DB Source 만 실행 경로를 둔다");
        String fingerprint = fingerprintOf(conn);
        Entry<P> current = entries.get(id);
        if (holds(current, conn, fingerprint)) {
            return current.pool();
        }
        String coordinates = coordinatesOf(conn);
        Entry<P> entry;
        Entry<P> replaced;
        synchronized (lockOf(id)) {
            current = entries.get(id);
            if (holds(current, conn, fingerprint)) {
                return current.pool();
            }
            P pool = builder.apply(conn);
            DbSourceEndpoints.Target bound = boundTo.apply(pool);
            // 여는 동안 건너뛴 후보의 판단이 바뀌었을 수 있어 연 뒤에 본다.
            entry = new Entry<>(fingerprint, coordinates, bound, DbSourceEndpoints.bindingOf(conn, bound), pool);
            // 만드는 사이 evictIfStale 이 옛 경로를 빼 닫았으면 null 이다.
            replaced = entries.put(id, entry);
        }
        // 내리기는 잠금 밖에서 — 접속을 놓는 데 네트워크를 기다릴 수 있다.
        if (replaced != null) {
            if (replaced.coordinates().equals(coordinates)) {
                retire(id, replaced);
            } else {
                closeNow(id, replaced, "접속 정보가 바뀌어");
            }
        }
        return entry.pool();
    }

    /**
     * idempotent — 없으면 no-op. 같은 DB Source 의 경로를 만드는 중이면 그것이 끝나기를 기다렸다가 함께 내린다. 물러나는 중인 경로는
     * 기다리지 않고 닫는다.
     */
    public void evict(Long id) {
        if (id == null) {
            return;
        }
        Entry<P> removed;
        // 안 기다리면 수정 commit 전에 읽은 옛 접속 정보로 만든 경로가 evict 뒤에 들어앉는다.
        synchronized (lockOf(id)) {
            removed = entries.remove(id);
        }
        if (removed != null) {
            close(id, removed, "evict 로");
        }
        closeRetiring(id, "evict 로");
    }

    // 지문의 쓸 후보는 살아 있다고 판단한 첫 후보일 뿐이다 — 앞 서버가 답은 하되 접속을 거절해(살아 있다고 남는다) 그보다 뒤에
    // 묶였으면, 묶인 서버가 죽어도 지문은 그대로라 묶인 후보 쪽 판단을 따로 본다.
    private static boolean holds(Entry<?> current, DbSource conn, String fingerprint) {
        return current != null && current.fingerprint().equals(fingerprint)
                && Objects.equals(current.binding(), DbSourceEndpoints.bindingOf(conn, current.bound()));
    }

    private Object lockOf(Long id) {
        return building.computeIfAbsent(id, unused -> new Object());
    }

    /** 지금 든 경로들의 지문. {@link #evictIfStale} 과 짝이다. */
    public Map<Long, String> fingerprints() {
        Map<Long, String> snapshot = new HashMap<>();
        entries.forEach((id, entry) -> snapshot.put(id, entry.fingerprint()));
        return snapshot;
    }

    /**
     * {@code fingerprint} 로 만든 경로가 아직 그대로 있고 저장된 값({@code stored} — 지워졌으면 {@code null})과 맞지 않을 때만
     * 내린다 — 대조하는 사이 새 접속 정보로 다시 만든 경로를 옛 값과 비교해 닫지 않기 위해서다. {@link #get} 처럼 쓸 후보만
     * 바뀌었으면 빌려 준 접속이 돌아온 뒤 닫는다.
     */
    public void evictIfStale(Long id, String fingerprint, DbSource stored) {
        Entry<P> current = entries.get(id);
        if (current == null || !current.fingerprint().equals(fingerprint)) {
            return;
        }
        boolean usable = stored != null && stored.isActive();
        if (usable && fingerprintOf(stored).equals(fingerprint)) {
            return;
        }
        if (!entries.remove(id, current)) {
            return;
        }
        if (usable && coordinatesOf(stored).equals(current.coordinates())) {
            retire(id, current);
        } else {
            closeNow(id, current, "저장된 접속 정보와 달라");
        }
    }

    public void clear() {
        entries.forEach((id, entry) -> {
            if (entries.remove(id, entry)) {
                close(id, entry, "종료로");
            }
        });
        retiring.forEach(r -> {
            if (retiring.remove(r)) {
                close(r.id(), r.entry(), "종료로");
            }
        });
    }

    // 쓸 후보만 바뀐 경로는 새 일을 받지 않게 map 에서 빼 두고, 빌려 준 접속이 돌아오면 닫는다 — 바로 닫으면 HikariCP 는 빌려 준
    // 접속을 기다리지 않고 끊어, 그 서버에서 돌던 질의가 실패한다.
    private void retire(Long id, Entry<P> entry) {
        Retiring<P> r = new Retiring<>(id, entry, System.nanoTime() + drainLimit.get().toNanos());
        retiring.add(r);
        drain(r);
    }

    private void drain(Retiring<P> r) {
        if (!retiring.contains(r)) {
            return;
        }
        int inUse;
        try {
            inUse = borrowed.applyAsInt(r.entry().pool());
        } catch (RuntimeException e) {
            inUse = 0;
        }
        boolean expired = System.nanoTime() - r.deadlineNanos() >= 0;
        if (inUse <= 0 || expired) {
            if (retiring.remove(r)) {
                close(r.id(), r.entry(), inUse <= 0 ? "쓸 후보가 바뀌어" : "쓸 후보가 바뀌고 빌려 준 접속이 상한 안에 돌아오지 않아");
            }
            return;
        }
        log.debug("🔌 {} DB Source ID '{}' 의 실행 경로가 물러나는 중 — 빌려 준 접속 {}개를 기다립니다", name, r.id(), inUse);
        DRAINING.schedule(() -> drain(r), DRAIN_POLL_MS, TimeUnit.MILLISECONDS);
    }

    // 접속 정보가 바뀌었거나 비활성이 됐다 — 물러나는 중인 옛 경로도 옛 접속 정보로 붙어 있으니 함께 닫는다.
    private void closeNow(Long id, Entry<P> entry, String why) {
        close(id, entry, why);
        closeRetiring(id, why);
    }

    private void closeRetiring(Long id, String why) {
        retiring.forEach(r -> {
            if (r.id().equals(id) && retiring.remove(r)) {
                close(id, r.entry(), why);
            }
        });
    }

    private void close(Long id, Entry<P> entry, String why) {
        try {
            closer.accept(entry.pool());
            log.info("🔌 {} DB Source ID '{}' 의 실행 경로를 {} 닫았습니다", name, id, why);
        } catch (RuntimeException e) {
            log.warn("🔌 {} DB Source ID '{}' 의 실행 경로를 닫지 못했습니다: {}", name, id, e.getMessage());
        }
    }

    /**
     * 실행 경로가 품는 접속 정보 전부의 지문 — 활성 여부는 넣지 않는다(비활성은 지문이 아니라 거부로 다룬다).
     * 비밀번호를 평문으로 들고 있지 않으려고 hash 로 줄인다.
     */
    public static String fingerprintOf(DbSource conn) {
        // 이중화면 지금 쓸 후보도 지문이다 — 후보의 생존 판단이 바뀌면 경로가 그 후보로 다시 만들어진다.
        // Writes 도 지문이다 — 드라이버 속성이 그 값에 따라 달라진다(ClickHouse 의 응답 압축).
        return digest(Stream.concat(coordinateSlots(conn),
                Stream.of(DbSourceEndpoints.preferredKey(conn), Boolean.TRUE.equals(conn.getWritesEnabled()))));
    }

    private static String coordinatesOf(DbSource conn) {
        return digest(coordinateSlots(conn));
    }

    private static Stream<Object> coordinateSlots(DbSource conn) {
        return Stream.of(conn.getDbType(), conn.getConnectionType(), conn.getHost(), conn.getPort(),
                conn.getDatabaseName(), conn.getSchemaName(), conn.getSid(),
                conn.getDbUserId(), conn.getDbUserPw());
    }

    private static String digest(Stream<Object> slots) {
        StringBuilder joined = new StringBuilder();
        slots
                // 길이를 앞에 붙여 칸 경계를 고정한다 — 그냥 이으면 ("ab","c") 와 ("a","bc") 가 같아진다.
                .map(value -> value == null ? "-" : value.toString().length() + ":" + value)
                .forEach(slot -> joined.append(slot).append('|'));
        return Hashes.sha256Hex(joined.toString());
    }
}
