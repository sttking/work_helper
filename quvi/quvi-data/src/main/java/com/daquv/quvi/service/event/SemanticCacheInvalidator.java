package com.daquv.quvi.service.event;

import com.daquv.quvi.service.sl.branch.MainVersionCommitted;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.sl.retrieval.ExpressionReferenceIndexLoader;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetrieverLoader;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader;
import com.daquv.quvi.service.sl.retrieval.JoinAdjacencyIndexLoader;
import com.daquv.quvi.service.sl.retrieval.TableRetrieverLoader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Semantic 캐시 무효화 이벤트 listener.
 * SL 머지·임포트·삭제와 code-mapping CRUD 등이 publish한 이벤트를 받아 domain 별 캐시를 정리.
 *
 * <p>{@code AFTER_COMMIT} 인 이유: pre-commit 으로 비우면 <b>비운 직후 커밋 전</b> 사이에 다른
 * 트랜잭션의 lazy build 가 아직 안 바뀐 데이터를 읽어 캐시를 다시 채운다. 그 뒤로는 무효화 이벤트가
 * 다시 올 일이 없어 캐시가 영구히 stale 로 남는다 — 창은 ms 지만 결과는 영구다.
 *
 * <p>{@code fallbackExecution = true} 는 트랜잭션 밖 publish 도 무효화가 먹도록 열어둔다 — 이게 없으면
 * 이벤트가 조용히 버려져 "publish 는 했는데 캐시는 그대로"가 된다.
 *
 * <p>⚠️ AFTER_COMMIT 이라 이 listener 는 발행자의 스택 밖에서 돈다 — 발행자 쪽 try/catch 는 여기서
 * 나는 예외를 못 잡는다. 무효화 실패 방어는 {@link #safely} 하나가 전담한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SemanticCacheInvalidator {

    private final CodeMappingService codeMappingService;
    private final ExpressionEvalCaseLabelLoader expressionEvalCaseLabelLoader;
    private final ExpressionReferenceIndexLoader expressionReferenceIndexLoader;
    private final ExpressionRetrieverLoader expressionRetrieverLoader;
    private final TableRetrieverLoader tableRetrieverLoader;
    private final JoinAdjacencyIndexLoader joinAdjacencyIndexLoader;
    private final ActiveMainManifestCache activeMainManifestCache;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onVersionChanged(SemanticCacheEvents.VersionChanged event) {
        Long versionId = event.versionId();
        safely("codeMapping", () -> codeMappingService.clearCache(versionId));
        // SL merge 등으로 version 의 expression set 이 바뀌었을 수 있음.
        safely("evalCaseLabel", () -> expressionEvalCaseLabelLoader.invalidate(versionId));
        safely("referenceIndex", () -> expressionReferenceIndexLoader.invalidate(versionId));
        // db import/merge 도 semantic table/expression 설명을 in-place 갱신 → retriever 색인 stale.
        // versionId 기반 surgical 무효화라 by-connection sweep 불필요.
        safely("expressionRetriever", () -> expressionRetrieverLoader.invalidate(versionId));
        safely("tableRetriever", () -> tableRetrieverLoader.invalidate(versionId));
        // join·semantic table 이 바뀌면 클러스터 확장의 인접도 stale — semantic table retriever 와 같은 수명이다.
        safely("joinAdjacency", () -> joinAdjacencyIndexLoader.invalidate(versionId));
        // 캐시 키는 versionId 라 그 version 이 바뀌거나 지워지면 항목을 비운다. 옛 main 은 더 조회되지 않으므로 메모리 정리다.
        safely("activeMainManifest", () -> activeMainManifestCache.invalidate(versionId));
    }

    // why: 새 main 의 manifest 는 merge 트랜잭션 안에서 diff 적용 전에 읽힐 수 있다. SemanticService 가 쓰기
    // 트랜잭션 안에서는 캐시에 넣지 않지만, 다른 경로로 들어간 entry 가 남지 않게 커밋 직후 한 번 더 비운다.
    // 함정: 새 main 을 읽는 다른 AFTER_COMMIT 구독자(자동 튜닝)보다 먼저 돌아야 하므로 순서를 앞에 둔다.
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMainVersionCommitted(MainVersionCommitted event) {
        safely("activeMainManifest", () -> activeMainManifestCache.invalidate(event.newMainVersionId()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onUniverseChanged(SemanticCacheEvents.UniverseChanged event) {
        Long universeId = event.universeId();
        safely("codeMapping", () -> codeMappingService.clearCacheByUniverse(universeId));
        // Universe 단위 광역 변경 (SL import, main revert 등) — 그 Universe 의 모든
        // version label/reference cache 를 다음 lazy build 에서 재계산하도록 wipe. 단순 EvalCase CRUD 는
        // 이 이벤트를 발행하지 않고 EvalCrudService 가 evalCaseId 단위로 incremental update 한다.
        safely("evalCaseLabel", () -> expressionEvalCaseLabelLoader.invalidateByUniverseId(universeId));
        safely("referenceIndex", () -> expressionReferenceIndexLoader.invalidateByUniverseId(universeId));
        safely("joinAdjacency", () -> joinAdjacencyIndexLoader.invalidateByUniverseId(universeId));
    }

    /**
     * 계약: 한 캐시의 무효화 실패가 나머지 캐시의 무효화를 막지 않는다.
     *
     * <p>why: 여기 도달했을 땐 데이터가 이미 커밋됐다 — 던져봐야 롤백은 못 하면서 호출자에게 500 만
     * 가고 캐시는 여전히 stale 이다. 남길 수 있는 건 "무엇이 안 비워졌는가" 뿐이다.
     * {@code invalidateByUniverseId} 계열은 layer_version 을 조회하므로 실제로 던질 수 있다.
     */
    private void safely(String cache, Runnable invalidation) {
        try {
            invalidation.run();
        } catch (Exception e) {
            log.error("Semantic 캐시 무효화 실패 — 다음 무효화나 재기동 전까지 stale: cache={}", cache, e);
        }
    }
}
