package com.daquv.quvi.repository;

import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ColumnLabel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ColumnLabelRepository extends JpaRepository<ColumnLabel, Long> {

    // ── Management queries ──

    List<ColumnLabel> findByStatus(PromptStatus status);

    List<ColumnLabel> findByStatusAndUniverseId(PromptStatus status, Long universeId);

    long countByStatus(PromptStatus status);

    // 요청이 실어 온 id 목록을 받는 자리 — Universe 없이 id 만으로 잡는 판은 두지 않는다.
    List<ColumnLabel> findByIdInAndUniverseId(List<Long> ids, Long universeId);

    // 컬럼으로 묻는 운영자 조회용 — 지금 보이는 것과 내린 것을 함께 보여야 해서 status 무관. 컬럼은 캐시 조회와
    // 같은 키(소문자)로 본다 — 운영자가 친 표기와 저장된 표기가 달라도 캐시가 내주는 행은 다 잡혀야 한다.
    // lowerNames 는 호출측이 소문자로 넘긴다.
    @Query("SELECT c FROM ColumnLabel c WHERE LOWER(c.columnName) IN :lowerNames AND c.universeId = :universeId")
    List<ColumnLabel> findByLowerColumnNameInAndUniverseId(
            @Param("lowerNames") List<String> lowerNames, @Param("universeId") Long universeId);

    // ── Internal semantic layer queries ──

    // 결과 헤더 표기는 DBMS 가 정한다(ORDER_YM·order_ym) — 저장된 표기와 대소문자가 달라도 찾는다.
    // lowerNames 는 호출측이 소문자로 넘긴다.
    @Query("SELECT c FROM ColumnLabel c WHERE LOWER(c.columnName) IN :lowerNames"
            + " AND c.universeId = :universeId AND c.status = :status")
    List<ColumnLabel> findByLowerColumnNameInAndUniverseIdAndStatus(
            @Param("lowerNames") List<String> lowerNames, @Param("universeId") Long universeId,
            @Param("status") PromptStatus status);

    // Universe 해체용 — status 무관.
    List<ColumnLabel> findByUniverseId(Long universeId);
}
