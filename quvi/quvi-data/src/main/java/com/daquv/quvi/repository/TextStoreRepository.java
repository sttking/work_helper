package com.daquv.quvi.repository;

import java.util.List;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.TextStore;
import com.daquv.quvi.entity.TextStoreId;

/**
 * TextStore JPA repository.
 *
 * <p><b>DELETE 메서드가 모두 native SQL 인 이유.</b> {@link TextStore} 는
 * {@code @IdClass(TextStoreId.class)} + {@code Persistable.isNew()=true} 조합으로
 * 정의되어 있는데, 이 조합에서 Hibernate 의 {@code SimpleDeleteQueryPlan} 은 JPQL
 * bulk DELETE 를 단일 SQL 로 직접 번역하지 못하고 inline-IDs 전략으로 다운그레이드한다 —
 * 매칭 row 의 composite ID 를 먼저 SELECT 한 뒤
 * {@code WHERE (entity_type, entity_id, field_name, seq) IN ((?,?,?,?), …)} 로
 * 재발행하면서 row 수 × PK 컬럼 수만큼 파라미터를 폭발시킨다. 대용량 dataset 의
 * report refresh 같은 경로에서 PostgreSQL JDBC 의 65535 파라미터 한계를
 * 초과해 {@code PSQLException} 으로 실패. native SQL DELETE 는 위 함정을 우회하고
 * 단일 statement 로 떨어진다. 모든 native query 는 ANSI SQL only — vendor-neutral.
 */
public interface TextStoreRepository extends JpaRepository<TextStore, TextStoreId> {

    List<TextStore> findByEntityTypeAndEntityIdAndFieldNameOrderBySeqAsc(
            String entityType, String entityId, String fieldName);

    /**
     * 같은 조각들을 <b>공유 락으로</b> 읽는다 — 락을 거는 읽기는 격리 수준과 무관하게 최신 커밋을 보므로,
     * 이 트랜잭션의 스냅샷이 낡았어도(REPEATABLE READ) 그 사이 다른 트랜잭션이 지운 조각을 있다고 보지 않는다.
     * 벤더중립 — JPA 비관락은 Oracle/PostgreSQL/MySQL/H2 모두 {@code SELECT ... FOR UPDATE/SHARE} 로 매핑된다.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT t FROM TextStore t WHERE t.entityType = :entityType AND t.entityId = :entityId "
            + "AND t.fieldName = :fieldName ORDER BY t.seq")
    List<TextStore> lockChunks(@Param("entityType") String entityType, @Param("entityId") String entityId,
            @Param("fieldName") String fieldName);

    /**
     * {@link #lockChunks} 를 <b>배타 락으로</b> — 읽은 값을 보고 같은 칸을 고쳐 쓰는 호출자용. 공유 락을 쥔 두 쓰기는
     * 서로의 DELETE 를 기다려 교착하지만, 배타 락은 뒤쪽을 앞쪽 커밋까지 세웠다가 그 값을 읽게 한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM TextStore t WHERE t.entityType = :entityType AND t.entityId = :entityId "
            + "AND t.fieldName = :fieldName ORDER BY t.seq")
    List<TextStore> lockChunksForUpdate(@Param("entityType") String entityType, @Param("entityId") String entityId,
            @Param("fieldName") String fieldName);

    /**
     * 본문을 안 읽고 있고/없고만. 화면이 "펼칠 것이 있나" 를 물을 때 쓴다 — 유무를 알자고 수십 조각을
     * 읽어 붙이면 그 자리에서 문서 한 벌을 통째로 메모리에 올리게 된다.
     */
    boolean existsByEntityTypeAndEntityIdAndFieldName(
            String entityType, String entityId, String fieldName);

    @Modifying
    @Query(value = "DELETE FROM quvi_text_store WHERE entity_type = :entityType AND entity_id = :entityId AND field_name = :fieldName",
           nativeQuery = true)
    int deleteByEntityTypeAndEntityIdAndFieldName(
            @Param("entityType") String entityType,
            @Param("entityId") String entityId,
            @Param("fieldName") String fieldName);

    /** 종류 하나의 행을 모두 지운다 — 걷어낸 종류를 치우는 기동 보정만 부른다. 살아 있는 종류에 부르면 그 칸이 통째로 사라진다. */
    @Modifying
    @Query(value = "DELETE FROM quvi_text_store WHERE entity_type = :entityType", nativeQuery = true)
    int deleteByEntityType(@Param("entityType") String entityType);

    /** 종류 하나에서 칸 하나를 모두 지운다 — 걷어낸 칸을 치우는 기동 보정만 부른다. */
    @Modifying
    @Query(value = "DELETE FROM quvi_text_store WHERE entity_type = :entityType AND field_name = :fieldName",
           nativeQuery = true)
    int deleteByEntityTypeAndFieldName(@Param("entityType") String entityType, @Param("fieldName") String fieldName);

    @Modifying
    @Query(value = "DELETE FROM quvi_text_store WHERE entity_type = :entityType AND entity_id = :entityId",
           nativeQuery = true)
    void deleteByEntityTypeAndEntityId(
            @Param("entityType") String entityType,
            @Param("entityId") String entityId);

    /**
     * entity_id 가 합성 키인 namespace 를 앞부분으로 한 번에 비운다 — 부모 하나가 자식 여럿을
     * "{부모}:{무언가}" 로 들고 있을 때, 자식 목록을 먼저 세지 않고 지우기 위한 자리다.
     *
     * <p>{@code pattern} 은 {@code LikePatterns.keyPrefix} 가 만든 것 — {@code pattern} 을 받는 메서드가 모두 그렇다.
     * 날 접두를 넘기면 그 속 {@code _}·{@code %} 가 와일드카드로 읽혀 남의 행까지 잡는다.
     */
    @Modifying
    @Query(value = "DELETE FROM quvi_text_store WHERE entity_type = :entityType "
                 + "AND entity_id LIKE :pattern ESCAPE '!'",
           nativeQuery = true)
    void deleteByEntityTypeAndEntityIdPrefix(
            @Param("entityType") String entityType,
            @Param("pattern") String pattern);

    /** 한 종류 전체에서 field_name 이 앞부분으로 맞는 행을 한 문장으로 지운다. {@code pattern} 은 {@code LikePatterns.keyPrefix} 가 만든 것. */
    @Modifying
    @Query(value = "DELETE FROM quvi_text_store WHERE entity_type = :entityType "
                 + "AND field_name LIKE :pattern ESCAPE '!'",
           nativeQuery = true)
    int deleteByEntityTypeAndFieldNamePrefix(
            @Param("entityType") String entityType,
            @Param("pattern") String pattern);

    /** 한 entity 의 행 전부를 다른 entity_id 로 옮긴다 — 행을 JVM 으로 읽지 않는다. */
    @Modifying
    @Query(value = "UPDATE quvi_text_store SET entity_id = :toEntityId "
                 + "WHERE entity_type = :entityType AND entity_id = :fromEntityId",
           nativeQuery = true)
    int moveEntity(
            @Param("entityType") String entityType,
            @Param("fromEntityId") String fromEntityId,
            @Param("toEntityId") String toEntityId);

    /** 한 field 의 행 전부를 다른 entity·field 로 옮긴다 — 행을 JVM 으로 읽지 않는다. 대상 칸에 행이 없어야 한다. */
    @Modifying
    @Query(value = "UPDATE quvi_text_store SET entity_type = :toEntityType, entity_id = :toEntityId, "
                 + "field_name = :toFieldName "
                 + "WHERE entity_type = :entityType AND entity_id = :entityId AND field_name = :fieldName",
           nativeQuery = true)
    int moveField(
            @Param("entityType") String entityType,
            @Param("entityId") String entityId,
            @Param("fieldName") String fieldName,
            @Param("toEntityType") String toEntityType,
            @Param("toEntityId") String toEntityId,
            @Param("toFieldName") String toFieldName);

    /** 한 entity 의 행 전부를 다른 entity_id 로 복사한다 — 행을 JVM 으로 읽지 않는다. 대상 id 에 행이 없어야 한다. */
    @Modifying
    @Query(value = "INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content) "
                 + "SELECT entity_type, :toEntityId, field_name, seq, content FROM quvi_text_store "
                 + "WHERE entity_type = :entityType AND entity_id = :fromEntityId",
           nativeQuery = true)
    int copyEntity(
            @Param("entityType") String entityType,
            @Param("fromEntityId") String fromEntityId,
            @Param("toEntityId") String toEntityId);

    /** 한 필드를 든 entity_id 를 {@code after} 다음부터 정렬 순서로 한 쪽씩 — 전량을 메모리에 올리지 않고 훑는 자리다. */
    @Query("SELECT DISTINCT t.entityId FROM TextStore t WHERE t.entityType = :entityType AND t.fieldName = :fieldName "
            + "AND t.entityId > :after ORDER BY t.entityId")
    List<String> findEntityIdsAfter(@Param("entityType") String entityType, @Param("fieldName") String fieldName,
                                    @Param("after") String after, Pageable page);

    @Query(value = "SELECT DISTINCT entity_id FROM quvi_text_store WHERE entity_type = :entityType "
                 + "AND entity_id LIKE :pattern ESCAPE '!'",
           nativeQuery = true)
    List<String> findDistinctEntityIdsByPrefix(@Param("entityType") String entityType,
                                               @Param("pattern") String pattern);

    @Modifying
    @Query(value = "DELETE FROM quvi_text_store WHERE entity_type = :entityType AND entity_id IN (:entityIds)",
           nativeQuery = true)
    void deleteByEntityTypeAndEntityIdIn(
            @Param("entityType") String entityType,
            @Param("entityIds") List<String> entityIds);

    @Modifying
    @Query(value = "DELETE FROM quvi_text_store WHERE entity_type = :entityType AND entity_id IN (:entityIds) AND field_name = :fieldName",
           nativeQuery = true)
    void deleteByEntityTypeAndEntityIdInAndFieldName(
            @Param("entityType") String entityType,
            @Param("entityIds") List<String> entityIds,
            @Param("fieldName") String fieldName);

    @Modifying
    @Query(value = "DELETE FROM quvi_text_store WHERE entity_type = :entityType AND entity_id = :entityId AND field_name IN (:fieldNames)",
           nativeQuery = true)
    void deleteByEntityTypeAndEntityIdAndFieldNameIn(
            @Param("entityType") String entityType,
            @Param("entityId") String entityId,
            @Param("fieldNames") List<String> fieldNames);

    /**
     * 한 entity 의 field_name prefix 매치 row 를 단일 statement 로 삭제. NL2SQL streaming spill 의
     * per-execution namespace(exec:&lt;i&gt;:row:*) 를 retry 시 통째 비우는 데 쓴다 — fieldName 단위
     * IN-list 면 row 수만큼 파라미터가 폭발하므로 LIKE prefix 로 떨군다.
     */
    @Modifying
    @Query(value = "DELETE FROM quvi_text_store WHERE entity_type = :entityType AND entity_id = :entityId "
                 + "AND field_name LIKE :pattern ESCAPE '!'",
           nativeQuery = true)
    void deleteByEntityTypeAndEntityIdAndFieldNamePrefix(
            @Param("entityType") String entityType,
            @Param("entityId") String entityId,
            @Param("pattern") String pattern);

    /**
     * 한 entity 에서 field_name prefix 매치 row 를 (field_name, seq) 순으로 읽는다 — 이름이 인덱스를
     * 품는 namespace({@code exec:<i>:sql})를 통째로 훑는 자리용.
     */
    @Query(value = "SELECT t.field_name, t.content FROM quvi_text_store t "
                 + "WHERE t.entity_type = :entityType AND t.entity_id = :entityId "
                 + "AND t.field_name LIKE :pattern ESCAPE '!' ORDER BY t.field_name ASC, t.seq ASC",
           nativeQuery = true)
    List<Object[]> findContentTuplesByFieldNamePrefix(
            @Param("entityType") String entityType,
            @Param("entityId") String entityId,
            @Param("pattern") String pattern);

    List<TextStore> findByEntityTypeAndEntityIdInAndFieldNameOrderByEntityIdAscSeqAsc(
            String entityType, List<String> entityIds, String fieldName);

    /**
     * 본문을 읽지 않고 "그 field 가 있는가"만 본다. seq = 0 만 세는 이유는 분할 저장된 값도
     * 첫 chunk 는 반드시 있기 때문이고, 그래야 chunk 수만큼 중복 행이 돌아오지 않는다.
     */
    @Query("SELECT t.entityId FROM TextStore t WHERE t.entityType = :entityType "
         + "AND t.entityId IN :entityIds AND t.fieldName = :fieldName AND t.seq = 0")
    List<String> findEntityIdsWithFieldPresent(
            @Param("entityType") String entityType,
            @Param("entityIds") List<String> entityIds,
            @Param("fieldName") String fieldName);

    /**
     * 대량 read 전용 projection. 풀 엔티티 hydrate + session attach 를 건너뛰어 16K
     * 행 fetch 시 Hibernate per-entity 오버헤드 (~수십초) 를 제거.
     *
     * @return Object[]{entityId, fieldName, content} 튜플 리스트. seq 오름차순으로
     *         정렬되어 들어오므로 호출 측에서 content 를 그대로 join 하면 분할 전 원본 복원.
     */
    @Query("SELECT t.entityId, t.fieldName, t.content FROM TextStore t " +
           "WHERE t.entityType = :entityType " +
           "AND t.entityId IN :entityIds " +
           "AND t.fieldName IN :fieldNames " +
           "ORDER BY t.entityId, t.fieldName, t.seq")
    List<Object[]> findContentTuplesByEntityIdInAndFieldNameIn(
            @Param("entityType") String entityType,
            @Param("entityIds") List<String> entityIds,
            @Param("fieldNames") List<String> fieldNames);

    /**
     * 여러 entity 에서 prefix 와 suffix 를 둘 다 가진 field 만 — 칸마다 같은 모양의 작은 field(예: {@code ds:N:meta})를
     * 한 번에 읽는다. prefix·suffix 에 LIKE wildcard 문자({@code %}, {@code _})를 넣지 않는다.
     *
     * @return Object[]{entityId, fieldName, content} 튜플 리스트, seq 오름차순.
     */
    @Query("SELECT t.entityId, t.fieldName, t.content FROM TextStore t " +
           "WHERE t.entityType = :entityType " +
           "AND t.entityId IN :entityIds " +
           "AND t.fieldName LIKE CONCAT(:prefix, '%', :suffix) " +
           "ORDER BY t.entityId, t.fieldName, t.seq")
    List<Object[]> findContentTuplesByEntityIdInAndFieldNamePrefixAndSuffix(
            @Param("entityType") String entityType,
            @Param("entityIds") List<String> entityIds,
            @Param("prefix") String prefix,
            @Param("suffix") String suffix);

    /** entityType 전수 조회 — entity 수가 작게 유지되는 타입에만 쓴다. */
    @Query("SELECT t.entityId, t.content FROM TextStore t " +
           "WHERE t.entityType = :entityType " +
           "AND t.fieldName = :fieldName " +
           "ORDER BY t.entityId, t.seq")
    List<Object[]> findContentTuplesByFieldName(
            @Param("entityType") String entityType,
            @Param("fieldName") String fieldName);

    /** 한 entity 의 field_name 을 정렬 없이 limit 만큼 — 지우고 다시 부르는 조각 삭제용이라 offset 이 필요 없다. */
    @Query("SELECT t.fieldName FROM TextStore t " +
           "WHERE t.entityType = :entityType " +
           "AND t.entityId = :entityId " +
           "AND t.seq = 0")
    List<String> findFieldNames(
            @Param("entityType") String entityType,
            @Param("entityId") String entityId,
            Pageable pageable);

    /**
     * 한 entity 의 field_name prefix 매치 + seq=0 row 페이지네이션.
     * ORDER BY LENGTH(fieldName), fieldName 로 'row:1','row:10' numeric 순서 유지.
     */
    @Query("SELECT t.fieldName FROM TextStore t " +
           "WHERE t.entityType = :entityType " +
           "AND t.entityId = :entityId " +
           "AND t.fieldName LIKE CONCAT(:prefix, '%') " +
           "AND t.seq = 0 " +
           "ORDER BY LENGTH(t.fieldName), t.fieldName")
    List<String> findFieldNamesWithPrefix(
            @Param("entityType") String entityType,
            @Param("entityId") String entityId,
            @Param("prefix") String prefix,
            Pageable pageable);

    /**
     * prefix 와 suffix 를 둘 다 가진 field_name 만 — 같은 prefix 아래 수만 개 행 field 사이에서 몇 안 되는 칸
     * (예: {@code ds:N:meta})을 찾을 때 행 이름을 끌어오지 않는다. 정렬하지 않는다. prefix·suffix 에 LIKE
     * wildcard 문자({@code %}, {@code _})를 넣지 않는다.
     */
    @Query("SELECT t.fieldName FROM TextStore t " +
           "WHERE t.entityType = :entityType " +
           "AND t.entityId = :entityId " +
           "AND t.fieldName LIKE CONCAT(:prefix, '%', :suffix) " +
           "AND t.seq = 0")
    List<String> findFieldNamesWithPrefixAndSuffix(
            @Param("entityType") String entityType,
            @Param("entityId") String entityId,
            @Param("prefix") String prefix,
            @Param("suffix") String suffix);

    /**
     * 한 entity 에서 field_name prefix 매치 row 를 인덱스의 숫자 순서({@code row:1} 다음 {@code row:2}, {@code row:10})로,
     * 같은 field 안에서는 seq 순으로 읽는다. IN clause 를 쓰지 않아 field 가 17k 개 넘어도 DB parameter 한도에 걸리지 않는다.
     */
    @Query("SELECT t.fieldName, t.content FROM TextStore t " +
           "WHERE t.entityType = :entityType " +
           "AND t.entityId = :entityId " +
           "AND t.fieldName LIKE :pattern ESCAPE '!' " +
           "ORDER BY LENGTH(t.fieldName), t.fieldName, t.seq")
    List<Object[]> findContentTuplesByFieldNamePrefixInIndexOrder(
            @Param("entityType") String entityType,
            @Param("entityId") String entityId,
            @Param("pattern") String pattern);
}
