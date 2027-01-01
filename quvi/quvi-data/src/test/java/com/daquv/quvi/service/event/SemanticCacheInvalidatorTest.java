package com.daquv.quvi.service.event;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.sl.retrieval.ExpressionReferenceIndexLoader;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetrieverLoader;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader;
import com.daquv.quvi.service.sl.retrieval.JoinAdjacencyIndexLoader;
import com.daquv.quvi.service.sl.retrieval.TableRetrieverLoader;

/**
 * Purpose: invariant — Retriever 인덱스는 SL Version 에 묶이며 카탈로그 description 수정 시
 *          invalidate 된다. 데이터 변경 이벤트 경로가 retriever 색인을
 *          비우는지 잠근다 (import/merge 등 대량 경로가 색인을 안 비워 stale serving 하던 회귀).
 *          <ul>
 *            <li>(1) {@code VersionChanged} 수신 → 두 retriever 로더(Expression/Model)를 그 versionId 로
 *                surgical invalidate. import(항상 branch, versionId 보유)·branch mergeImport 가 이 경로.
 *            <li>(2) {@code UniverseChanged} 는 이번 범위 밖 — 두 retriever 로더를 건드리지 않음
 *                (의도된 비대칭: main sweep 경로는 copy-on-write cold build 비중이 커 실익이 작고, versionId
 *                없는 sweep 은 by-connection 무효화 신설이 필요 = 후속).
 *          </ul>
 *          <p>함께 잠그는 것: 한 캐시의 무효화 실패가 나머지 캐시의 무효화를 막지도, 호출자에게
 *          전파되지도 않는다는 것. listener 는 커밋 이후에 돌아 던져봐야 롤백이 없다.
 *
 *          verify-mock 은 delegation 검증이 아니라 <b>cross-cutting stale-state 게이트</b> — retriever
 *          색인의 무효화 여부 자체가 부작용이라 mock 으로만 관측된다
 *          ({@code SemanticLayerServiceExpressionRetrievalInvalidationTest} 와 동일 논거).
 *
 * Rule: CM-I16, SLR-I7, SV-C7
 */
@ExtendWith(MockitoExtension.class)
class SemanticCacheInvalidatorTest {

    @Mock CodeMappingService codeMappingService;
    @Mock ExpressionEvalCaseLabelLoader expressionEvalCaseLabelLoader;
    @Mock ExpressionReferenceIndexLoader expressionReferenceIndexLoader;
    @Mock ExpressionRetrieverLoader expressionRetrieverLoader;
    @Mock TableRetrieverLoader tableRetrieverLoader;
    @Mock JoinAdjacencyIndexLoader joinAdjacencyIndexLoader;
    @Mock ActiveMainManifestCache activeMainManifestCache;

    @InjectMocks
    SemanticCacheInvalidator invalidator;

    @Test
    @DisplayName("VersionChanged 수신 시 두 retriever 색인을 그 versionId 로 surgical invalidate")
    void onVersionChanged_invalidatesBothRetrieverIndexes() {
        Long versionId = 42L;

        invalidator.onVersionChanged(new SemanticCacheEvents.VersionChanged(versionId));

        verify(expressionRetrieverLoader).invalidate(versionId);
        verify(tableRetrieverLoader).invalidate(versionId);
    }

    // Expression·Join 쓰기는 색인을 직접 비우지 않고 이 이벤트 하나에 맡긴다 — 여기서 하나라도 빠지면 그 색인은 stale 로 남는다.
    @Test
    @DisplayName("VersionChanged 수신 시 label·참조·join 인접 색인도 그 versionId 로 비운다")
    void onVersionChanged_invalidatesExpressionAndJoinIndexes() {
        Long versionId = 42L;

        invalidator.onVersionChanged(new SemanticCacheEvents.VersionChanged(versionId));

        verify(expressionEvalCaseLabelLoader).invalidate(versionId);
        verify(expressionReferenceIndexLoader).invalidate(versionId);
        verify(joinAdjacencyIndexLoader).invalidate(versionId);
    }

    @Test
    @DisplayName("VersionChanged 수신 시 main commit 의 라벨 사전도 그 versionId 로 비운다")
    void onVersionChanged_invalidatesActiveMainCache() {
        Long versionId = 42L;

        invalidator.onVersionChanged(new SemanticCacheEvents.VersionChanged(versionId));

        verify(activeMainManifestCache).invalidate(versionId);
    }

    @Test
    @DisplayName("UniverseChanged 는 retriever 색인을 건드리지 않는다 (옵션 ㄱ 범위 밖)")
    void onUniverseChanged_doesNotTouchRetrieverIndexes() {
        invalidator.onUniverseChanged(new SemanticCacheEvents.UniverseChanged(7L));

        verifyNoInteractions(expressionRetrieverLoader, tableRetrieverLoader);
    }

    @Test
    @DisplayName("invariant — 한 캐시의 무효화 실패가 나머지 캐시의 무효화를 막지 않는다")
    void oneFailingCacheDoesNotBlockTheOthers() {
        Long versionId = 42L;
        doThrow(new IllegalStateException("boom")).when(codeMappingService).clearCache(versionId);

        invalidator.onVersionChanged(new SemanticCacheEvents.VersionChanged(versionId));

        verify(expressionEvalCaseLabelLoader).invalidate(versionId);
        verify(expressionReferenceIndexLoader).invalidate(versionId);
        verify(expressionRetrieverLoader).invalidate(versionId);
        verify(tableRetrieverLoader).invalidate(versionId);
    }

    @Test
    @DisplayName("invariant — 무효화 실패는 호출자에게 던지지 않는다 (AFTER_COMMIT — 이미 커밋된 뒤라 롤백이 없다)")
    void invalidationFailureIsNotPropagated() {
        Long universeId = 7L;
        doThrow(new IllegalStateException("boom"))
                .when(expressionEvalCaseLabelLoader).invalidateByUniverseId(universeId);

        assertThatCode(() -> invalidator.onUniverseChanged(new SemanticCacheEvents.UniverseChanged(universeId)))
                .doesNotThrowAnyException();

        verify(expressionReferenceIndexLoader).invalidateByUniverseId(universeId);
    }
}
