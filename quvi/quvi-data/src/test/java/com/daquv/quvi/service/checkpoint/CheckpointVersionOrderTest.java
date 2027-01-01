package com.daquv.quvi.service.checkpoint;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.fixture.VersionItemLatestRows;
import com.daquv.quvi.repository.VersionItemLatestRepository;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.EntryView;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Op;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.PointItem;
import com.daquv.quvi.service.scheduler.LeaseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Version 사슬의 순서는 기록한 순서다. 같은 밀리초에 이어 남긴 건도 나중 건이 뒤 번호를 받고 그 항목의
 * 마지막 건이 되며, 처음 기록의 출처 모르는 직전 모습은 그 변경보다 앞에 선다. 시점 보기는 그 시점까지 남긴 마지막 모습이다.
 * 그 항목의 마지막 건은 어느 읽기에서나 이름이 가장 큰 건이다 — 남은 순서가 이름 순서와 어긋나도, 그 건을 읽지 못해도
 * 옛 건이 그 자리를 대신하지 않는다.
 */
@DisplayName("Version 사슬 — 같은 밀리초의 건도 기록한 순서로 번호가 서고, 시점 보기는 정한 시각으로 잰다")
class CheckpointVersionOrderTest {

    private static final Instant T0 = Instant.parse("2026-11-01T00:00:00Z");

    private final Map<String, String> store = new ConcurrentHashMap<>();
    private final MutableClock clock = new MutableClock(T0);
    private TextStoreService text;
    private final VersionItemLatestRepository latest = VersionItemLatestRows.inMemory();
    private CheckpointVersionService versions;

    @BeforeEach
    void setUp() {
        text = mock(TextStoreService.class);
        doAnswer(inv -> store.put(inv.getArgument(1), inv.getArgument(3)))
                .when(text).write(any(TextStoreEntityType.class), anyString(), anyString(), anyString());
        when(text.read(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(inv -> store.get((String) inv.getArgument(1)));
        when(text.readForUpdate(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(inv -> store.get((String) inv.getArgument(1)));
        when(text.listEntityIdsByPrefix(any(TextStoreEntityType.class), anyString()))
                .thenAnswer(inv -> store.keySet().stream().filter(k -> k.startsWith(inv.getArgument(1))).toList());
        when(text.readBatch(any(TextStoreEntityType.class), any(), anyString())).thenAnswer(inv -> {
            Map<String, String> out = new LinkedHashMap<>();
            for (String id : inv.<List<String>>getArgument(1)) {
                if (store.containsKey(id)) out.put(id, store.get(id));
            }
            return out;
        });
        versions = new CheckpointVersionService(text, latest, mock(SettingService.class), mock(DbSourceRepository.class),
                mock(LeaseService.class), clock);
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.DEPLOYMENT_ADMIN_ROLES);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("같은 밀리초에 이어 남긴 건은 남긴 순서로 번호가 서고, 마지막에 남긴 건만 지금 모습이다")
    void entriesInOneMillisecond_followRecordingOrder() {
        VersionItem item = VersionItem.of(VersionItemKind.TOOL_POLICY, "tool:t1", "t1");
        List<Map<String, Object>> shapes = new ArrayList<>();
        Map<String, Object> before = null;
        for (int i = 0; i < 20; i++) {
            Map<String, Object> after = Map.of("roles", List.of("R" + i));
            versions.record(item, before, after);
            shapes.add(after);
            before = after;
        }

        List<EntryView> rows = versions.list(VersionChain.RESOURCES, null, 0, 200).items();
        List<Map<String, Object>> newestFirst = new ArrayList<>(shapes);
        Collections.reverse(newestFirst);

        assertThat(rows).extracting(EntryView::number)
                .containsExactlyElementsOf(IntStream.iterate(20, n -> n - 1).limit(20).mapToObj(n -> "r" + n).toList());
        assertThat(rows).extracting(r -> r.entry().after())
                .containsExactlyElementsOf(newestFirst);
        assertThat(rows.get(0).notRestorable()).isEqualTo("current");
        assertThat(rows.subList(1, rows.size())).allSatisfy(r -> assertThat(r.restorable()).isTrue());
        assertThat(rows.get(rows.size() - 1).entry().op()).isEqualTo(Op.CREATE);
    }

    @Test
    @DisplayName("처음 기록의 직전 모습은 앞선 건이 그 밀리초를 차지했어도 그 변경보다 앞에 선다")
    void baseline_staysBeforeItsChange_whenTheMillisecondIsTaken() {
        versions.record(VersionItem.of(VersionItemKind.TOOL_POLICY, "tool:a", "a"), null, Map.of("roles", List.of("A")));
        versions.record(VersionItem.of(VersionItemKind.TOOL_POLICY, "tool:b", "b"),
                Map.of("roles", List.of("OLD")), Map.of("roles", List.of("NEW")));

        List<EntryView> rows = versions.list(VersionChain.RESOURCES, null, 0, 200).items();

        assertThat(rows).extracting(r -> r.entry().key() + ":" + r.entry().op() + ":" + r.number())
                .containsExactly("tool:b:UPDATE:r3", "tool:b:BASELINE:r2", "tool:a:CREATE:r1");
    }

    @Test
    @DisplayName("시점 보기는 그 시각까지 남긴 마지막 모습이다 — 처음 기록의 직전 모습은 그 변경 1ms 전에 서 있다")
    void stateAt_isMeasuredAgainstTheRecordedInstants() {
        VersionItem item = VersionItem.of(VersionItemKind.TOOL_POLICY, "tool:p", "p");
        Instant t1 = T0.plusSeconds(60);
        Instant t2 = T0.plusSeconds(120);
        clock.set(t1);
        versions.record(item, Map.of("roles", List.of("OLD")), Map.of("roles", List.of("A")));
        clock.set(t2);
        versions.record(item, Map.of("roles", List.of("A")), Map.of("roles", List.of("B")));

        assertThat(rolesAt(T0)).isNull();
        assertThat(rolesAt(t1.minusMillis(1))).isEqualTo(List.of("OLD"));
        assertThat(rolesAt(t1)).isEqualTo(List.of("A"));
        assertThat(rolesAt(t2.minusNanos(1))).isEqualTo(List.of("A"));
        assertThat(rolesAt(t2)).isEqualTo(List.of("B"));
    }

    @Test
    @DisplayName("시각을 늦게 받은 건이 먼저 남아도 그 항목의 마지막 건은 이름이 큰 건이다 — 목록·거른 목록·한 건 보기가 같은 판정을 한다")
    void laterNamedEntry_staysLatest_whenAnEarlierNamedOneLandsAfterIt() {
        // 시계가 5초 늦은 다른 인스턴스가 같은 항목을 고쳐, 이름이 앞서는 건이 나중에 남는다.
        CheckpointVersionService lagging = new CheckpointVersionService(text, latest, mock(SettingService.class),
                mock(DbSourceRepository.class), mock(LeaseService.class),
                Clock.fixed(T0.plusSeconds(5), ZoneOffset.UTC));
        VersionItem item = VersionItem.of(VersionItemKind.TOOL_POLICY, "tool:s", "s");
        clock.set(T0.plusSeconds(10));
        versions.record(item, null, Map.of("roles", List.of("A")));
        versions.record(item, Map.of("roles", List.of("A")), Map.of("roles", List.of("B")));
        lagging.record(item, Map.of("roles", List.of("B")), Map.of("roles", List.of("C")));

        EntryView newest = versions.list(VersionChain.RESOURCES, null, 0, 200).items().get(0);
        assertThat(newest.entry().after()).isEqualTo(Map.of("roles", List.of("B")));
        assertThat(versions.latest(VersionChain.RESOURCES, "tool:s")).get()
                .extracting(e -> e.id()).isEqualTo(newest.entry().id());

        Map<String, String> unfiltered = restorability(versions.list(VersionChain.RESOURCES, null, 0, 200).items());
        Map<String, String> filtered = restorability(versions.list(VersionChain.RESOURCES,
                new CheckpointVersionService.Filter("toolPolicy", null, null, null, null), 0, 200).items());
        assertThat(filtered).isEqualTo(unfiltered);
        unfiltered.forEach((id, verdict) -> assertThat(String.valueOf(
                versions.detail(VersionChain.RESOURCES, id).notRestorable())).isEqualTo(verdict));
        assertThat(unfiltered.get(newest.entry().id())).isEqualTo("current");
    }

    @Test
    @DisplayName("마지막 건을 읽지 못하면 옛 건은 지금 모습으로도 되돌릴 수 있는 것으로도 서지 않는다 — 목록·거른 목록·한 건 보기·되돌리기가 같다")
    void unreadableLatestEntry_doesNotLetAnOlderOneStandIn() {
        VersionItem item = VersionItem.of(VersionItemKind.TOOL_POLICY, "tool:u", "u");
        versions.record(item, null, Map.of("roles", List.of("A")));
        versions.record(item, Map.of("roles", List.of("A")), Map.of("roles", List.of("B")));
        versions.record(item, Map.of("roles", List.of("B")), Map.of("roles", List.of("C")));
        List<EntryView> before = versions.list(VersionChain.RESOURCES, null, 0, 200).items();
        String newest = before.get(0).entry().id();
        String older = before.get(1).entry().id();
        // 종류 상수가 이름을 바꿔 마지막 건의 몸이 더는 풀리지 않는다.
        store.put(newest, store.get(newest).replace("TOOL_POLICY", "RENAMED_KIND"));

        List<EntryView> unfiltered = versions.list(VersionChain.RESOURCES, null, 0, 200).items();
        List<EntryView> filtered = versions.list(VersionChain.RESOURCES,
                new CheckpointVersionService.Filter("toolPolicy", null, null, null, null), 0, 200).items();

        assertThat(unfiltered).extracting(r -> r.entry().id()).doesNotContain(newest).startsWith(older);
        assertThat(unfiltered).extracting(EntryView::notRestorable).containsOnly("latestUnreadable");
        assertThat(restorability(filtered)).isEqualTo(restorability(unfiltered));
        assertThat(versions.detail(VersionChain.RESOURCES, older).notRestorable()).isEqualTo("latestUnreadable");
        CheckpointRestoreService restore = new CheckpointRestoreService(versions, List.of());
        assertThatThrownBy(() -> restore.restore(VersionChain.RESOURCES, older))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("마지막 기록을 읽지 못해");
    }

    @Test
    @DisplayName("시점 보기도 그 시점까지의 마지막 건을 읽지 못하면 옛 건을 세우지 않고 모습을 모른다고 한다")
    void stateAt_unreadableLastEntry_doesNotLetAnOlderOneStandIn() {
        VersionItem item = VersionItem.of(VersionItemKind.TOOL_POLICY, "tool:p", "p");
        Instant t1 = T0.plusSeconds(60);
        Instant t2 = T0.plusSeconds(120);
        clock.set(t1);
        versions.record(item, null, Map.of("roles", List.of("A")));
        clock.set(t2);
        versions.record(item, Map.of("roles", List.of("A")), Map.of("roles", List.of("B")));
        String newest = versions.list(VersionChain.RESOURCES, null, 0, 200).items().get(0).entry().id();
        store.put(newest, store.get(newest).replace("TOOL_POLICY", "RENAMED_KIND"));

        PointItem atT2 = pointAt(t2);
        assertThat(atT2.unreadable()).isTrue();
        assertThat(atT2.state()).isNull();
        assertThat(atT2.lastNumber()).isEqualTo("r2");
        assertThat(rolesAt(t2.minusMillis(1))).isEqualTo(List.of("A"));
        assertThat(pointAt(t2.minusMillis(1)).unreadable()).isFalse();
    }

    private PointItem pointAt(Instant at) {
        return versions.stateAt(VersionChain.RESOURCES, at, "toolPolicy").stream()
                .filter(p -> p.key().equals("tool:p")).findFirst().orElseThrow();
    }

    private static Map<String, String> restorability(List<EntryView> rows) {
        Map<String, String> out = new LinkedHashMap<>();
        for (EntryView r : rows) out.put(r.entry().id(), String.valueOf(r.notRestorable()));
        return out;
    }

    private Object rolesAt(Instant at) {
        return versions.stateAt(VersionChain.RESOURCES, at, "toolPolicy").stream()
                .filter(p -> p.key().equals("tool:p"))
                .findFirst().map(PointItem::state).map(s -> s.get("roles")).orElse(null);
    }

    private static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(Instant now) {
            this.now = now;
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
