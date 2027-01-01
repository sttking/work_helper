package com.daquv.quvi.service.sl.retrieval;

/**
 * 한 version 의 expression retrieval corpus 내용이 바뀌었음을 알리는 이벤트.
 * {@link ExpressionEvalCaseLabelLoader} 가 EvalCase CRUD 로 corpus view 를 in-place 갱신할 때 publish 한다.
 *
 * <p>계약: corpus 를 재료로 쓰는 캐시는 이 이벤트를 구독해 자기 스냅샷을 버려야 한다. corpus 자체를
 * 소유하지 않는 쪽이 "누가 내 재료를 바꿨나" 를 추적하는 구조를 피하려는 것 —
 * 재료 소유자가 알린다.
 *
 * <p>cycle 회피: {@link ExpressionRetrieverLoader} 가 {@link ExpressionEvalCaseLabelLoader} 를
 * 의존(corpus 조회)하므로 역방향 직접 호출이 불가하다. {@link RetrievalConfigChanged} 와 같은 패턴.
 */
public record ExpressionCorpusChanged(Long versionId) {
}
