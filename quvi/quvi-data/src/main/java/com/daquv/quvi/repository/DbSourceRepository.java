package com.daquv.quvi.repository;

import com.daquv.quvi.entity.DbSource;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DbSourceRepository extends JpaRepository<DbSource, Long> {

    /**
     * 야자 야간 사이클 대상 DbSource.
     * 조건:
     *  - 이 DbSource 를 감싼 Universe 에 선 사용자가 있음 (실사용)
     *  - ACTIVE main LayerVersion이 존재
     *  - 그 LayerVersion 아래에 tableName 비지 않은 SemanticTable이 1개 이상
     * 비활성 DbSource 는 제외한다 — 야간 사이클도 고객 DB 로 실제 SQL 을 보내므로, 여기서 거르지 않으면
     * "이 DB Source 를 쓰지 말라"는 결정이 낮에만 지켜진다. 빈 status 는 값이 설정되지 않은 것이지
     * 운영자의 결정이 아니라 활성으로 읽는다({@code DbSource.isActive} 와 같은 규칙).
     * 빈 문자열과 비교하지 않고 길이로 잰다 — Oracle 은 ''(와 TRIM 한 공백)을 NULL 로 저장해 {@code <> ''} 가
     * 늘 UNKNOWN 이 되고, 그러면 대상이 조용히 0건이 된다.
     * anchor 가 Universe 로 옮겨져 DbSource→Universe 는 binding(UniverseSource)을 타고 푼다.
     */
    @Query("""
        SELECT DISTINCT dc FROM DbSource dc
        WHERE (COALESCE(LENGTH(TRIM(dc.status)), 0) = 0 OR UPPER(TRIM(dc.status)) = 'ACTIVE')
        AND EXISTS (
            SELECT 1 FROM UniverseSource us, User u
            WHERE us.sourceKind = com.daquv.quvi.entity.UniverseSourceKind.DB
              AND us.sourceId = dc.id
              AND u.universeId = us.universeId
        )
        AND EXISTS (
            SELECT 1 FROM UniverseSource us2, LayerVersion lv
            WHERE us2.sourceKind = com.daquv.quvi.entity.UniverseSourceKind.DB
              AND us2.sourceId = dc.id
              AND lv.universeId = us2.universeId
              AND lv.branchName = 'main'
              AND lv.status = com.daquv.quvi.entity.LayerVersionStatus.ACTIVE
              AND EXISTS (
                SELECT 1 FROM SemanticTable sm
                WHERE sm.versionId = lv.versionId
                  AND LENGTH(TRIM(sm.tableName)) > 0
              )
        )
    """)
    List<DbSource> findQueryGuardCycleTargets();

    /** 컬럼에 실제로 저장된 비밀번호 — converter 를 거치지 않는다(marker 로 암호문인지 가르는 데만 쓴다). */
    @Query(value = "SELECT db_user_pw FROM quvi_db_connections WHERE id = :id", nativeQuery = true)
    String findStoredPassword(@Param("id") Long id);

    /** 이미 봉인한 값을 그대로 쓴다 — 호출자가 converter 로 봉인해 넘긴다. */
    @Modifying(flushAutomatically = true)
    @Query(value = "UPDATE quvi_db_connections SET db_user_pw = :sealed WHERE id = :id", nativeQuery = true)
    int overwriteStoredPassword(@Param("id") Long id, @Param("sealed") String sealed);
}
