package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.service.sl.retrieval.TableRetriever.Entry;
import com.daquv.quvi.service.sl.DescriptionCitations;
import com.daquv.quvi.service.sl.QueryableTables;
import com.daquv.quvi.service.sl.VersionCacheTtl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class TableRetrieverLoader {

    private final QueryableTables queryableTables;
    private final RetrievalConfigService retrievalConfigService;

    private final Map<Long, TableRetriever> cache = new ConcurrentHashMap<>();
    private final VersionCacheTtl ttl = new VersionCacheTtl();

    public TableRetriever load(Long versionId) {
        if (versionId == null) {
            return new TableRetriever(List.of(), List.of(),
                    TextRetriever.DEFAULT_BM25_WEIGHT, TextRetriever.DEFAULT_PAIRWISE_WEIGHT);
        }
        if (ttl.renew(versionId)) {
            invalidate(versionId);
        }
        return cache.computeIfAbsent(versionId, this::build);
    }

    public void invalidate(Long versionId) {
        if (versionId == null) return;
        ttl.forget(versionId);
        TableRetriever removed = cache.remove(versionId);
        if (removed != null) {
            log.debug("[TableRetrieverLoader] cache invalidated for versionId={}", versionId);
        }
    }

    public void invalidateAll() {
        int size = cache.size();
        ttl.clear();
        cache.clear();
        if (size > 0) {
            log.info("[TableRetrieverLoader] cache fully invalidated ({} versions)", size);
        }
    }

    @EventListener
    public void onConfigChanged(RetrievalConfigChanged event) {
        if (event.domain() != RetrievalDomain.TABLE) {
            return;
        }
        if (event.versionId() == null) {
            invalidateAll();
        } else {
            invalidate(event.versionId());
        }
    }

    private TableRetriever build(Long versionId) {
        List<SemanticTable> tables = queryableTables.of(versionId).queryable();

        List<Entry> entries = entriesOf(tables);

        Map<String, Double> weights = TextRetriever.weights(
                retrievalConfigService.resolveAll(versionId, RetrievalDomain.TABLE));

        log.info("[TableRetrieverLoader] build versionId={} entries={} bm25={} pairwise={}",
                versionId, entries.size(), weights.get(RetrievalConfigKeys.WEIGHT_BM25),
                weights.get(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM));
        return RetrievalSimulator.buildTableRetriever(entries, weights);
    }

    // 운영 색인과 tuner(GoldCaseLoader) 가 같은 entry 를 쓰도록 하는 유일한 조립 경로 — 따로 베끼면 tuner 가
    // 운영이 쓰지 않는 corpus 에 가중치를 맞춘다.
    static List<Entry> entriesOf(List<SemanticTable> tables) {
        List<Entry> entries = new ArrayList<>(tables.size());
        for (SemanticTable m : tables) {
            // 인용 괄호는 저작용 표지 — 에이전트가 읽는 글과 같은 글로 점수를 매긴다
            entries.add(new Entry(m.getTableId(), m.getName(), DescriptionCitations.strip(m.getDescription())));
        }
        return entries;
    }
}
