package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.SemanticColumn;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

@Repository
public interface SemanticColumnRepository extends JpaRepository<SemanticColumn, SemanticColumn.PK> {

    /**
     * 계약: tableId 만으로는 행을 고를 수 없다 — version 복사가 model_id 를 보존하므로 같은 값이
     * version 수만큼 존재한다. 부모 스코프 조회는 언제나 versionId 를 함께 준다.
     */
    List<SemanticColumn> findByVersionIdAndTableIdOrderByNameAsc(Long versionId, Long tableId);

    /**
     * 살아 있는 version(진행 중인 main·Branch, PR 이 열린 Branch)에 Masking 대상 컬럼이 몇 개인가.
     * 기동 가드가 읽는다.
     *
     * <p>닫힌 version(MERGED·CLOSED)은 세지 않는다 — 다시 실행되지 않는 이력이라 거기 켜져 있던
     * Masking 은 어떤 저장물도 만들지 않는다. 세면 이미 끈 Masking 이 옛 version 에 남아 있다는 이유만으로
     * 키 없는 배포가 영영 뜨지 않는다. 열린 Branch 는 센다 — 언젠가 main 이 된다.
     *
     * <p>boolean 대신 개수를 돌려주는 이유: {@code select count(..) > 0} 은 JPQL 표준이 아니라
     * 방언마다 해석이 갈린다.
     */
    @Query("select count(e) from SemanticColumn e where e.maskLevel in :levels and e.versionId in "
            + "(select v.versionId from LayerVersion v where v.status in :statuses)")
    long countMaskedInVersions(@Param("levels") Collection<MaskLevel> levels,
                               @Param("statuses") Collection<LayerVersionStatus> statuses);

    /**
     * 이 배포가 Masking 을 쓰는가 — 다시 실행될 수 있는 version(ACTIVE·PR_OPEN)에 민감 컬럼이 있는가.
     * 기동 가드와 재개 복원이 <b>같은 정의</b>를 쓰도록 여기 한 곳에 둔다.
     */
    default long countSensitiveInLiveVersions() {
        return countMaskedInLiveVersions(MaskLevel::masksRecords);
    }

    /**
     * 살아 있는 version 에 이 판정으로 가리는 컬럼이 몇 개인가. 재개 복원이 기록·운영자 화면·일반 사용자 화면마다
     * "이 배포가 그 자리를 가리는가" 를 따로 묻는다 — 기록 기준 하나로 묻으면 화면에서만 가리는 배포의 복원 실패가
     * "가릴 것 없음" 으로 읽힌다.
     */
    default long countMaskedInLiveVersions(Predicate<MaskLevel> masks) {
        List<MaskLevel> levels = Arrays.stream(MaskLevel.values()).filter(masks).toList();
        return levels.isEmpty() ? 0
                : countMaskedInVersions(levels, List.of(LayerVersionStatus.ACTIVE, LayerVersionStatus.PR_OPEN));
    }

    /** 엔티티가 아니라 id 만 — 부르는 자리가 merge 계열의 {@code applyDiff} 앞뒤라 managed 사본을 남기지 않는다. */
    @Query("select e.columnId from SemanticColumn e where e.versionId = :versionId and e.maskLevel in :levels")
    List<Long> findColumnIdsMaskedInVersion(@Param("versionId") Long versionId,
                                            @Param("levels") Collection<MaskLevel> levels);

    List<SemanticColumn> findByVersionIdAndTableIdAndVisibilityOrderByNameAsc(
            Long versionId, Long tableId, ColumnVisibility visibility);

    /** 한 version 의 semantic column 전량 — semantic column 이 version_id 를 갖게 되어 semantic table join 없이 답한다. */
    List<SemanticColumn> findByVersionIdOrderByNameAsc(Long versionId);

    /** manifest·검증용 배치 로드 (N+1 회피). 호출측에서 tableId 로 group. */
    List<SemanticColumn> findByVersionIdAndTableIdInOrderByNameAsc(Long versionId, List<Long> tableIds);

    /** ref 해석용 배치 로드 (N+1 회피) — 지목한 semantic column 만. 호출측에서 columnId 로 lookup. */
    List<SemanticColumn> findByVersionIdAndColumnIdIn(Long versionId, List<Long> columnIds);

    Optional<SemanticColumn> findByVersionIdAndTableIdAndName(Long versionId, Long tableId, String name);

    Optional<SemanticColumn> findByVersionIdAndTableIdAndColumnIgnoreCase(
            Long versionId, Long tableId, String column);

    List<SemanticColumn> findAllByVersionIdAndName(Long versionId, String name);

    List<SemanticColumn> findAllByVersionIdAndColumnIgnoreCase(Long versionId, String column);

    @Modifying
    @Query("DELETE FROM SemanticColumn e WHERE e.versionId = :versionId AND e.tableId = :tableId")
    void deleteByVersionIdAndTableId(@Param("versionId") Long versionId, @Param("tableId") Long tableId);

    @Modifying
    @Query("DELETE FROM SemanticColumn e WHERE e.versionId = :versionId")
    void deleteByVersionId(@Param("versionId") Long versionId);
}
