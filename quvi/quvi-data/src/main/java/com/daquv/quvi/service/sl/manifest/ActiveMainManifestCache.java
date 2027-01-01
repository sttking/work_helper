package com.daquv.quvi.service.sl.manifest;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import com.daquv.quvi.service.sl.SqlTableResolver;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * main commit {@code LayerVersion}의 serialized manifest JSON과 그 version 의 라벨 사전·semantic table 색인을
 * process-level로 캐시한다. 라벨 사전과 색인도 같은 main commit 에서 유도되므로 아래 안전 조건과 무효화가 그대로
 * 적용된다 — 같은 {@code invalidate} 가 셋을 함께 비운다.
 *
 * <p>Safety: <b>커밋된</b> main branch의 LayerVersion은 in-place 편집이
 * 없고, advance하면 새 versionId가 생긴다. 따라서 {@code versionId → manifest JSON}은
 * 커밋된 main에 한해 안정적인 함수다. {@link SemanticService} 가 main commit 인지 확인한 뒤에만
 * 이 캐시를 쓴다. ACTIVE branch의 versionId는 같은 id 아래에서 semantic column/expression이
 * 편집되므로 절대 캐시하면 안 된다.
 *
 * <p>함정: merge 트랜잭션 안의 새 main 은 커밋 전까지 같은 versionId 아래서 바뀐다(옛 main 을 복사한 뒤
 * diff 를 적용한다). 그래서 {@link SemanticService} 는 쓰기 트랜잭션 안에서는 이 캐시를 쓰지 않는다.
 *
 * <p>함정: manifest 에는 version 밖의 값도 실린다 — semantic table 이 사는 DbSource 의 dialect·schema·catalog.
 * 그 연결을 고쳐도 versionId 는 그대로라, entry 는 만들 때의 접속 정보 지문을 품고 다른 지문이 오면 다시 만든다.
 * 연결 수정 경로의 {@link #invalidateAll()} 은 수정을 받은 instance 만 비운다 — 다중 instance 에서 나머지 instance 를
 * 맞추는 것은 지문이다.
 *
 * <p>main이 advance하면 옛 versionId는 더 이상 lookup되지 않아 자연 만료된다. 새 main 은 merge 커밋 직후
 * {@link #invalidate(Long)} 로 한 번 비운다(커밋 전에 들어간 entry 방어). opportunistic eviction으로
 * 메모리 상한만 강제.
 */
@Slf4j
@Component
public class ActiveMainManifestCache {

    /**
     * 통상 deployment에는 dbConnection이 한 자릿수, 각 dbConnection당 active main 1개라
     * working set이 매우 작다. 32면 historical drift까지 흡수 가능.
     */
    private static final int MAX_ENTRIES = 32;

    private record Entry(String sourceFingerprint, String json) {}

    private final ConcurrentHashMap<Long, Entry> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, SemanticService.LabelMaps> labelMaps = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, SqlTableResolver.TableIndex> tableIndexes = new ConcurrentHashMap<>();

    /** @param sourceFingerprint 지금의 접속 정보 지문 — entry 의 것과 다르면 hit 이 아니라 다시 만든다. */
    public String getOrLoad(Long versionId, String sourceFingerprint, Supplier<String> loader) {
        Entry cached = cache.get(versionId);
        if (cached != null && Objects.equals(cached.sourceFingerprint(), sourceFingerprint)) {
            return cached.json();
        }

        if (cached == null && cache.size() >= MAX_ENTRIES) {
            evictOne();
        }

        return cache.compute(versionId, (k, current) -> {
            if (current != null && Objects.equals(current.sourceFingerprint(), sourceFingerprint)) {
                return current;
            }
            String json = loader.get();
            log.debug("[ActiveMainManifestCache] {} — versionId={}, bytes={}, cacheSize={}",
                    current == null ? "miss" : "connection changed", k, json.length(), cache.size() + 1);
            return new Entry(sourceFingerprint, json);
        }).json();
    }

    /** entry 는 main commit 만 들어가므로 true 면 main 이다. 접속 정보 지문은 보지 않는다 — 그건 {@link #getOrLoad} 가 맞춘다. */
    public boolean contains(Long versionId) {
        return versionId != null && cache.containsKey(versionId);
    }

    /**
     * @return 캐시된 라벨 사전, 없으면 null. entry 는 main commit 만 들어가므로 hit 이면 main 이다.
     */
    public SemanticService.LabelMaps cachedLabelMaps(Long versionId) {
        return labelMaps.get(versionId);
    }

    public SemanticService.LabelMaps getOrLoadLabelMaps(Long versionId, Supplier<SemanticService.LabelMaps> loader) {
        SemanticService.LabelMaps cached = labelMaps.get(versionId);
        if (cached != null) {
            return cached;
        }
        if (labelMaps.size() >= MAX_ENTRIES) {
            evictOne(labelMaps);
        }
        return labelMaps.computeIfAbsent(versionId, k -> loader.get());
    }

    /** @return 캐시된 semantic table 색인, 없으면 null. entry 는 main commit 만 들어가므로 hit 이면 main 이다. */
    public SqlTableResolver.TableIndex cachedTableIndex(Long versionId) {
        return tableIndexes.get(versionId);
    }

    public SqlTableResolver.TableIndex getOrLoadTableIndex(Long versionId,
                                                           Supplier<SqlTableResolver.TableIndex> loader) {
        SqlTableResolver.TableIndex cached = tableIndexes.get(versionId);
        if (cached != null) {
            return cached;
        }
        if (tableIndexes.size() >= MAX_ENTRIES) {
            evictOne(tableIndexes);
        }
        return tableIndexes.computeIfAbsent(versionId, k -> loader.get());
    }

    private void evictOne() {
        evictOne(cache);
    }

    private static void evictOne(ConcurrentHashMap<Long, ?> map) {
        var it = map.keySet().iterator();
        if (it.hasNext()) {
            map.remove(it.next());
        }
    }

    /**
     * 명시적 무효화. 부르는 곳은 둘이다: merge 커밋 직후의 새 main(커밋 전 diff 적용 도중에 들어간 entry
     * 방어), 그리고 RLS 편집 경로. 후자가 넘기는 versionId 는 branch 것이라 이 map 에 없어 no-op 이다
     * (active main 직접 편집은 금지돼 SL 데이터는 branch → merge 로만 바뀐다).
     */
    public void invalidate(Long versionId) {
        if (versionId != null) {
            cache.remove(versionId);
            labelMaps.remove(versionId);
            tableIndexes.remove(versionId);
        }
    }

    /** why: 어느 version 이 그 연결을 짚는지 따로 들지 않는다 — 항목이 적어(최대 32) 통째로 비운다. */
    public void invalidateAll() {
        cache.clear();
        labelMaps.clear();
        tableIndexes.clear();
    }
}
