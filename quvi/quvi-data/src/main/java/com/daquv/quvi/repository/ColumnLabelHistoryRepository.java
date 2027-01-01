package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ColumnLabelHistory;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ColumnLabelHistoryRepository extends JpaRepository<ColumnLabelHistory, Long> {

    // 같은 시각에 찍힌 줄(일괄 조작)은 id 로 순서를 가른다 — 시퀀스가 쓴 순서다.
    List<ColumnLabelHistory> findByUniverseIdOrderByChangedAtDescColumnLabelHistoryIdDesc(
            Long universeId, Pageable pageable);

    // 줄은 바뀐 행의 표기(ORDER_YM·order_ym)로 남는다 — 한 column 의 줄을 다 모으려면 캐시 조회와 같은 키(소문자)로
    // 본다. 정확히 맞추면 표기마다 갈리고, 대소문자를 가리는지도 DBMS collation 따라 달라진다.
    // lowerName 은 호출측이 소문자로 넘긴다.
    @Query("SELECT h FROM ColumnLabelHistory h WHERE h.universeId = :universeId AND LOWER(h.columnName) = :lowerName"
            + " ORDER BY h.changedAt DESC, h.columnLabelHistoryId DESC")
    List<ColumnLabelHistory> findByUniverseIdAndLowerColumnName(
            @Param("universeId") Long universeId, @Param("lowerName") String lowerName, Pageable pageable);

    List<ColumnLabelHistory> findByUniverseId(Long universeId);

    long countByUniverseId(Long universeId);
}
