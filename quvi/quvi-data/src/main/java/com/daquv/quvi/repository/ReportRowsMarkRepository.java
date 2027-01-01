package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ReportRowsMark;
import com.daquv.quvi.entity.ReportRowsMarkState;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

// 읽기는 값만 낸다 — 표시를 entity 로 들이지 않으니, 아래 쓰기가 호출자 트랜잭션의 영속성 컨텍스트를 비우지 않아도 된다.
public interface ReportRowsMarkRepository extends Repository<ReportRowsMark, String> {

    @Query("SELECT m.state FROM ReportRowsMark m WHERE m.rowsRef = :rowsRef")
    Optional<ReportRowsMarkState> findState(@Param("rowsRef") String rowsRef);

    boolean existsByRowsRef(String rowsRef);

    /** 버린 것 전부와 {@code openBefore} 전에 열고 저장되지 못한 것 — 오래된 표시부터. */
    @Query("SELECT m.rowsRef FROM ReportRowsMark m"
            + " WHERE m.state = com.daquv.quvi.entity.ReportRowsMarkState.DROP"
            + " OR (m.state = com.daquv.quvi.entity.ReportRowsMarkState.OPEN AND m.markedAt < :openBefore)"
            + " ORDER BY m.markedAt, m.rowsRef")
    List<String> findDue(@Param("openBefore") LocalDateTime openBefore, Pageable page);

    /** 행이 있으면 1, 없으면 0. */
    @Transactional
    @Modifying
    @Query("UPDATE ReportRowsMark m SET m.state = :state, m.markedAt = :markedAt WHERE m.rowsRef = :rowsRef")
    int mark(@Param("rowsRef") String rowsRef, @Param("state") ReportRowsMarkState state,
             @Param("markedAt") LocalDateTime markedAt);

    @Transactional
    @Modifying
    @Query("INSERT INTO ReportRowsMark (rowsRef, state, markedAt) VALUES (:rowsRef, :state, :markedAt)")
    int insert(@Param("rowsRef") String rowsRef, @Param("state") ReportRowsMarkState state,
               @Param("markedAt") LocalDateTime markedAt);

    @Transactional
    @Modifying
    @Query("DELETE FROM ReportRowsMark m WHERE m.rowsRef = :rowsRef")
    int forget(@Param("rowsRef") String rowsRef);
}
