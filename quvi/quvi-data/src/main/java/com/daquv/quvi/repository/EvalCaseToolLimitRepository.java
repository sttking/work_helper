package com.daquv.quvi.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.EvalCaseToolLimit;

public interface EvalCaseToolLimitRepository
        extends JpaRepository<EvalCaseToolLimit, EvalCaseToolLimit.PK> {

    List<EvalCaseToolLimit> findByEvalCaseId(Integer evalCaseId);

    List<EvalCaseToolLimit> findByEvalCaseIdIn(Collection<Integer> evalCaseIds);

    /** 행을 읽어 하나씩 지운다 — 같은 키로 곧 다시 세울 때는 이것이어야 한다(session 의 옛 인스턴스도 치운다). */
    void deleteByEvalCaseId(Integer evalCaseId);

    /** 계약: session 에 적재된 인스턴스는 치우지 않는다 — 부모 행도 bulk 로 지우는 경로에서만 쓴다. */
    @Modifying
    @Query("DELETE FROM EvalCaseToolLimit l WHERE l.evalCaseId IN :evalCaseIds")
    int bulkDeleteByEvalCaseIds(@Param("evalCaseIds") Collection<Integer> evalCaseIds);
}
