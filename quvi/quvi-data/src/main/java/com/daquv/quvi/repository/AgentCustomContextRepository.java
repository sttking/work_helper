package com.daquv.quvi.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;

/**
 * 조회가 두 갈래다 — 축 참여를 {@code ownerType} 이 정하기 때문이다. universe 소유는
 * {@code versionId} 로 좁히고, 개인 소유는 {@code versionId IS NULL} 로 좁힌다.
 *
 * <p>한 메서드에 versionId 를 넘겨 두 경우를 겸하게 만들지 않은 이유: 그러려면 JPQL 에 파라미터
 * {@code IS NULL} 비교가 들어가는데 드라이버마다 취급이 갈리고, 무엇보다 호출자가 어느
 * 갈래를 부르는지 이름으로 안 보이게 된다.
 */
@Repository
public interface AgentCustomContextRepository extends JpaRepository<AgentCustomContext, Long> {

    // ===== universe 소유 (ownerType=UNIVERSE) — version 축 =====

    List<AgentCustomContext> findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(
            Long versionId, AgentCustomContextOwnerType ownerType);

    List<AgentCustomContext> findByVersionIdAndOwnerTypeAndOwnerKey(
            Long versionId, AgentCustomContextOwnerType ownerType, String ownerKey);

    /**
     * merge 적용의 대상 조회 — diff 는 저장소 id 가 아니라 {@code (ownerKey, title)} 로 항목을 맞춘다.
     * 대상 version 안에서 그 쌍은 유일하다.
     */
    Optional<AgentCustomContext> findByVersionIdAndOwnerKeyAndTitle(
            Long versionId, String ownerKey, String title);

    /** version 복사·삭제용 — 그 version 의 행 전부. */
    List<AgentCustomContext> findByVersionId(Long versionId);

    void deleteByVersionId(Long versionId);

    // ===== 개인 소유 (ownerType=USER) — 축 밖 =====

    List<AgentCustomContext> findByOwnerTypeAndOwnerKeyAndVersionIdIsNull(
            AgentCustomContextOwnerType ownerType, String ownerKey);

    /** 기동 이행용 — 그 소유 종류의 축 밖 행 전부. */
    List<AgentCustomContext> findByOwnerTypeAndVersionIdIsNull(AgentCustomContextOwnerType ownerType);

    /** 개인 소유 항목의 실릴 agent·node 만 쓴다 — 기동 이행만 부른다. @return 고친 행 수 — 항목이 없으면 0 */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE AgentCustomContext a SET a.storedAgentTypes = :types, a.storedNodes = :nodes WHERE a.id = :id")
    int place(@Param("id") Long id, @Param("types") String types, @Param("nodes") String nodes);
}
