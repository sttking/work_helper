package com.daquv.quvi.repository;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.daquv.quvi.entity.UniverseConfig;
import jakarta.persistence.LockModeType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public interface UniverseConfigRepository extends JpaRepository<UniverseConfig, Long> {

    /** Universe 설정 행 — 배포 축 행(universe_id IS NULL)은 매칭되지 않아 남는다. */
    List<UniverseConfig> findByUniverseId(Long universeId);

    List<UniverseConfig> findByBranchAutoCloseDaysIsNotNull();

    List<UniverseConfig> findByAssignmentConditionIsNotNull();

    List<UniverseConfig> findByProspectorEnabled(Boolean enabled);

    List<UniverseConfig> findByDriftWatchEnabled(Boolean enabled);

    /**
     * 칸이 모두 빈 첫 행 — 이미 있으면 기본키 충돌로 실패한다. 자기 트랜잭션에서 낸다: 호출자 트랜잭션 안에서 충돌하면 PostgreSQL 은
     * 그 트랜잭션 전체를 무른다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO UniverseConfig (universeId) VALUES (:universeId)")
    int insertFirst(@Param("universeId") Long universeId);

    /** 잠그며 읽는다 — 호출자 트랜잭션의 낡은 스냅숏(REPEATABLE READ)이 방금 다른 트랜잭션이 세운 행을 가리지 않게. */
    @Transactional
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM UniverseConfig c WHERE c.universeId = :universeId")
    Optional<UniverseConfig> lockById(@Param("universeId") Long universeId);

    /**
     * 그 범위 행의 칸을 고친다. 행이 없으면 만든다. {@code universeId} 가 null 이면 아무것도 하지 않는다.
     *
     * <p>계약: 호출자의 트랜잭션 안에서 부른다. {@code edit} 은 자기 칸만 고친다 — 행은 여러 서비스가 칸을 나눠 쓴다.
     *
     * <p>함정: 같은 트랜잭션에서 그 행을 지운 뒤 부르지 않는다 — 첫 행을 세우는 자기 트랜잭션이 호출자의 지움이 끝나기를 기다린다.
     */
    default void editRow(Long universeId, Consumer<UniverseConfig> edit) {
        if (universeId == null) {
            return;
        }
        Optional<UniverseConfig> found = findById(universeId);
        UniverseConfig row;
        if (found.isPresent()) {
            row = found.get();
        } else {
            // 첫 행은 칸이 모두 빈 채 자기 트랜잭션에서 세운다 — 두 쓰기가 함께 처음 쓰면 늦은 쪽의 INSERT 가 기본키에 걸리고, 호출
            // 트랜잭션 안이면 그 쓰기 전체가 물러난다. 이 쓰기가 뒤에서 물러나도 남는 빈 행은 행 없음과 같게 읽힌다.
            try {
                insertFirst(universeId);
            } catch (DataIntegrityViolationException raced) {
                // 다른 쓰기가 먼저 세웠다 — 그 행에 쓴다.
            }
            row = lockById(universeId)
                    .orElseThrow(() -> new IllegalStateException("Universe 설정 행이 없다: universeId=" + universeId));
        }
        edit.accept(row);
        save(row);
    }
}
