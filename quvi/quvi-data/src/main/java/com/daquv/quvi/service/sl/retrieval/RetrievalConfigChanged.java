package com.daquv.quvi.service.sl.retrieval;

/**
 * Retrieval 매개변수 변경 이벤트. {@link RetrievalConfigService#set} 또는 {@code delete} 호출
 * 시 publish 되며, Retriever Loader 들이 listener 로 자기 domain cache 를 invalidate 한다.
 *
 * <p>{@code versionId == null} 은 domain global 변경 — 모든 version cache invalidate 필요.
 * {@code versionId} 가 있으면 해당 version 만.
 *
 * <p>cycle 회피 패턴: RetrievalConfigService 가 Retriever Loader 들을 직접 의존하지 않고
 * event 로 통보. Loader 들은 RetrievalConfigService 를 의존 (config 조회 위해).
 */
public record RetrievalConfigChanged(Long versionId, RetrievalDomain domain) {
}
