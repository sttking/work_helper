package com.daquv.quvi.repository;

import com.daquv.quvi.entity.Nl2sqlResultRow;
import com.daquv.quvi.entity.Nl2sqlResultRowId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface Nl2sqlResultRowRepository extends JpaRepository<Nl2sqlResultRow, Nl2sqlResultRowId> {

    /** {@code [fromRow, toRow)} 의 행 조각을 행·조각 순으로. */
    @Query("SELECT r FROM Nl2sqlResultRow r WHERE r.workflowId = :workflowId AND r.execIndex = :execIndex"
            + " AND r.rowNo >= :fromRow AND r.rowNo < :toRow ORDER BY r.rowNo, r.seq")
    List<Nl2sqlResultRow> findRange(@Param("workflowId") String workflowId,
                                    @Param("execIndex") int execIndex,
                                    @Param("fromRow") int fromRow,
                                    @Param("toRow") int toRow);

    boolean existsByWorkflowIdAndExecIndex(String workflowId, Integer execIndex);

    @Modifying
    @Query("DELETE FROM Nl2sqlResultRow r WHERE r.workflowId = :workflowId AND r.execIndex = :execIndex")
    void deleteItem(@Param("workflowId") String workflowId, @Param("execIndex") int execIndex);

    @Query("SELECT MIN(r.execIndex) FROM Nl2sqlResultRow r WHERE r.workflowId = :workflowId")
    Integer findFirstExecIndex(@Param("workflowId") String workflowId);

    @Query("SELECT MIN(r.rowNo) FROM Nl2sqlResultRow r WHERE r.workflowId = :workflowId AND r.execIndex = :execIndex")
    Integer findFirstRowNo(@Param("workflowId") String workflowId, @Param("execIndex") int execIndex);

    @Query("SELECT MAX(r.rowNo) FROM Nl2sqlResultRow r WHERE r.workflowId = :workflowId AND r.execIndex = :execIndex")
    Integer findLastRowNo(@Param("workflowId") String workflowId, @Param("execIndex") int execIndex);

    /**
     * 그 항목 맨 앞 행의 첫 조각 앞 {@code length} 자. 행이 없으면 빈 목록 — 넓은 행의 나머지 조각은 읽지 않는다.
     */
    @Query("SELECT SUBSTRING(r.content, 1, :length) FROM Nl2sqlResultRow r"
            + " WHERE r.workflowId = :workflowId AND r.execIndex = :execIndex AND r.seq = 0"
            + " AND r.rowNo = (SELECT MIN(f.rowNo) FROM Nl2sqlResultRow f"
            + " WHERE f.workflowId = :workflowId AND f.execIndex = :execIndex)")
    List<String> findFirstRowHead(@Param("workflowId") String workflowId,
                                  @Param("execIndex") int execIndex,
                                  @Param("length") int length);

    @Modifying
    @Query("DELETE FROM Nl2sqlResultRow r WHERE r.workflowId = :workflowId AND r.execIndex = :execIndex"
            + " AND r.rowNo >= :fromRow AND r.rowNo < :toRow")
    int deleteRange(@Param("workflowId") String workflowId, @Param("execIndex") int execIndex,
                    @Param("fromRow") int fromRow, @Param("toRow") int toRow);

    @Modifying
    @Query("DELETE FROM Nl2sqlResultRow r WHERE r.workflowId IN :workflowIds")
    void deleteByWorkflowIdIn(@Param("workflowIds") List<String> workflowIds);
}
