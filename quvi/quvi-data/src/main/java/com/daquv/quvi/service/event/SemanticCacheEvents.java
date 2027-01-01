package com.daquv.quvi.service.event;

/**
 * Semantic 데이터 변경에 따른 캐시 무효화 이벤트.
 * SL 머지·임포트·삭제와 code-mapping CRUD 등 데이터 변경 주체가 publish, SemanticCacheInvalidator가 listen.
 * 직접 캐시 서비스를 호출하면 SlVersionService → CodeMappingService → SlVersionService 순환 의존이 생기므로 이벤트로 분리.
 */
public final class SemanticCacheEvents {

    private SemanticCacheEvents() {}

    /** 특정 versionId에 속한 데이터가 변경되었음. surgical 무효화. */
    public record VersionChanged(Long versionId) {}

    /**
     * 특정 Universe에 속한 모든 versionId 캐시를 sweep해야 함.
     * - main commit이 advance한 경우 (기존 main의 cache는 stale)
     * - branch가 main의 auto값을 머지하므로 main 변경 시 모든 branch도 stale
     * - branch 삭제 시 (해당 versionId 캐시 정리)
     */
    public record UniverseChanged(Long universeId) {}

    /**
     * node config 가 보는 context 데이터(prompt/tool/response_format)가 바뀌었음 — 커밋 이후 node config
     * 캐시({@code NodeConfigResolver.resolveCache})를 비워야 한다. context 데이터 변경으로 이 캐시를 전역 evict
     * 하는 길은 이 이벤트뿐이므로, 그 데이터를 바꾸는 경로는 새로 생기는 것까지 모두 이 이벤트를 발행해야 한다.
     *
     * <p>{@code reason} 은 <b>로그 전용</b>이다 — 무효화 대상 선정에 쓰지 않는다. node config 캐시 key 는
     * 범위와 main version 으로만 갈리므로 어느 경로든 전역 evict 면 충분하고, 남는 문제는 "변경
     * 직후 stale 이 보인다"는 운영 신고가 들어왔을 때 <i>무효화가 돌긴 했는지</i> 를 로그로 되짚는 것뿐이다.
     *
     * @param reason 무효화를 유발한 경로 (예: {@code "branch merge (branch=foo)"}, {@code "mcp registry"})
     */
    public record AgentConfigChanged(String reason) {}
}
