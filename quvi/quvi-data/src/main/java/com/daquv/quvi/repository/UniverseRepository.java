package com.daquv.quvi.repository;

import com.daquv.quvi.entity.Universe;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface UniverseRepository extends JpaRepository<Universe, Long> {

    List<Universe> findByUniverseIdIn(Collection<Long> universeIds);

    @Query("SELECT u.seedBootStamp FROM Universe u WHERE u.universeId = :universeId")
    String seedBootStampOf(@Param("universeId") Long universeId);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE Universe u SET u.seedBootStamp = :stamp WHERE u.universeId = :universeId")
    int setSeedBootStamp(@Param("universeId") Long universeId, @Param("stamp") String stamp);

    /**
     * 그 Universe 의 test display_no 부여·재배치를 직렬화하는 비관적 쓰기 락. 호출 트랜잭션이 끝날
     * 때까지 <b>같은 Universe 를 대상으로 하는</b> 다른 부여·재배치를 블록한다 — 다른 Universe 는 막지
     * 않는다.
     *
     * <p>계약: 호출자 트랜잭션 안에서만 의미가 있고, 행이 없으면 아무것도 잠그지 않는다(빈 Optional).
     * 벤더중립 — JPA 비관락은 Oracle/PostgreSQL/MySQL/H2 모두 {@code SELECT ... FOR UPDATE} 로 매핑된다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM Universe u WHERE u.universeId = :universeId")
    Optional<Universe> lockForDisplayNoAssignment(@Param("universeId") Long universeId);

    /**
     * 그 Universe 의 MCP Event 저장본(조건 목록·구독) 읽고-바꾸고-쓰기를 인스턴스를 넘어 직렬화하는 비관적 쓰기 락. 다른 Universe 는
     * 막지 않는다. 계약은 {@link #lockForDisplayNoAssignment} 와 같다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM Universe u WHERE u.universeId = :universeId")
    Optional<Universe> lockForMcpEventWrite(@Param("universeId") Long universeId);

    /**
     * 그 Universe 의 발화 뽑기 후보 목록에 대한 결정(승인·거절·되돌리기)과 수확의 쓰기, 그 읽고-바꾸고-쓰기를 직렬화하는
     * 비관적 쓰기 락. 다른 Universe 는 막지 않는다. 계약은 {@link #lockForDisplayNoAssignment} 와 같다 — 트랜잭션의 첫 조회로만 쓴다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM Universe u WHERE u.universeId = :universeId")
    Optional<Universe> lockForStarterCandidateDecision(@Param("universeId") Long universeId);

    /**
     * 그 Universe 에 Starter Question 을 더하고 문구를 고치는 일(상한 판정·같은 문구 판정·저장)을 인스턴스를 넘어 직렬화하는 비관적
     * 쓰기 락. 다른 Universe 는 막지 않는다. 계약은 {@link #lockForDisplayNoAssignment} 와 같다 — 트랜잭션의 첫 조회로만 쓴다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM Universe u WHERE u.universeId = :universeId")
    Optional<Universe> lockForStarterQuestionWrite(@Param("universeId") Long universeId);

    /**
     * 그 Universe 에 질문을 여는 일(같은 target 판정·상한 판정·열기)을 인스턴스를 넘어 직렬화하는 비관적 쓰기 락. 다른 Universe 는
     * 막지 않는다. 계약은 {@link #lockForDisplayNoAssignment} 와 같다 — 트랜잭션의 첫 조회로만 쓴다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM Universe u WHERE u.universeId = :universeId")
    Optional<Universe> lockForQuestionOpen(@Param("universeId") Long universeId);

    /**
     * 그 Universe 에서 초안 카드로 Issue 를 만드는 일(같은 카드 판정·만들기)을 인스턴스를 넘어 직렬화하는 비관적 쓰기 락. 다른
     * Universe 는 막지 않는다. 계약은 {@link #lockForDisplayNoAssignment} 와 같다 — 트랜잭션의 첫 조회로만 쓴다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM Universe u WHERE u.universeId = :universeId")
    Optional<Universe> lockForDraftCardCreate(@Param("universeId") Long universeId);

    /**
     * 그 Universe 에서 보낸 알림과 알림 메일의 응답이 그 알림의 QuFeed Issue 를 찾고 여는 일을 인스턴스를 넘어 직렬화하는 비관적 쓰기 락. 다른
     * Universe 는 막지 않는다. 계약은 {@link #lockForDisplayNoAssignment} 와 같다 — 트랜잭션의 첫 조회로만 쓴다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM Universe u WHERE u.universeId = :universeId")
    Optional<Universe> lockForNotificationResponse(@Param("universeId") Long universeId);

    /**
     * 그 Universe 의 Semantic Table Owner 를 갈아 끼우는 일(읽기·지우기·넣기)을 인스턴스를 넘어 직렬화하는 비관적 쓰기 락. 다른
     * Universe 는 막지 않는다. 계약은 {@link #lockForDisplayNoAssignment} 와 같다 — 트랜잭션의 첫 조회로만 쓴다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM Universe u WHERE u.universeId = :universeId")
    Optional<Universe> lockForTableOwnerWrite(@Param("universeId") Long universeId);

    /**
     * 그 Universe 에 수집 결과를 쓰는 일을 해체 표시({@link #lockAllForDissolutionMark})와 직렬화하는 비관적 쓰기 락. 다른 Universe 는
     * 막지 않는다. 계약은 {@link #lockForDisplayNoAssignment} 와 같고, 이 트랜잭션이 그 Universe 를 먼저 읽지 않았어야 한다 — 읽었으면
     * 표시가 옛 값으로 돌아온다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM Universe u WHERE u.universeId = :universeId")
    Optional<Universe> lockForCollectionWrite(@Param("universeId") Long universeId);

    /**
     * 해체 표시를 배정과, 그리고 다른 해체 표시와 직렬화하는 비관적 쓰기 락 — <b>모든</b> Universe 행을 잠근다.
     * 배정({@code UniverseCrudService#assignInternal})은 그 Universe 행을 잠그고, "마지막 남은 Universe" 판정은
     * 다른 Universe 의 표시를 세므로 대상 행 하나만 잠그면 동시에 도는 두 해체가 서로를 못 본 채 둘 다 통과한다.
     * id 순서로 잠그는 것은 두 해체가 서로의 행을 기다리는 교착을 막기 위해서다.
     *
     * <p>계약: 트랜잭션의 <b>첫 조회</b>로만 쓴다. 영속성 컨텍스트에 그 Universe 가 이미 있으면 잠금만 걸리고
     * 상태는 옛 값 그대로 돌아오며, 앞선 일반 읽기는 REPEATABLE READ(MySQL)에서 뒤따르는 판정의 스냅숏을 잠금 전
     * 시점에 고정한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM Universe u ORDER BY u.universeId")
    List<Universe> lockAllForDissolutionMark();
}
