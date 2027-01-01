package com.daquv.quvi.repository;

import com.daquv.quvi.entity.GuardrailEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

public interface GuardrailEventRepository extends JpaRepository<GuardrailEvent, Long> {

    long countByUniverseId(Long universeId);

    Page<GuardrailEvent> findAllByOrderByGuardrailEventIdDesc(Pageable pageable);

    Page<GuardrailEvent> findByUniverseIdOrderByGuardrailEventIdDesc(Long universeId, Pageable pageable);

    // 규칙 id 는 두 층에서 겹칠 수 있어 층(rule_universe_id)을 함께 건다. 이 칸이 생기기 전의 이벤트는 배포 규칙의 것이다.
    Page<GuardrailEvent> findByRuleIdAndRuleUniverseIdIsNullOrderByGuardrailEventIdDesc(String ruleId, Pageable pageable);

    Page<GuardrailEvent> findByRuleIdAndRuleUniverseIdOrderByGuardrailEventIdDesc(String ruleId, Long ruleUniverseId,
                                                                                 Pageable pageable);

    Page<GuardrailEvent> findByUniverseIdAndRuleIdAndRuleUniverseIdIsNullOrderByGuardrailEventIdDesc(
            Long universeId, String ruleId, Pageable pageable);

    Page<GuardrailEvent> findByUniverseIdAndRuleIdAndRuleUniverseIdOrderByGuardrailEventIdDesc(
            Long universeId, String ruleId, Long ruleUniverseId, Pageable pageable);

    /** 행마다 {@code [rule_id, rule_universe_id, 전체 수, 오탐 표시 수]}. */
    @Query("select e.ruleId, e.ruleUniverseId, count(e), sum(case when e.falsePositive = true then 1 else 0 end) "
            + "from GuardrailEvent e where e.occurredAt >= :since and e.action <> 'SKIPPED' group by e.ruleId, e.ruleUniverseId")
    List<Object[]> countsSince(@Param("since") LocalDateTime since);

    /** 한 Universe 사람의 호출만 센 {@link #countsSince}. */
    @Query("select e.ruleId, e.ruleUniverseId, count(e), sum(case when e.falsePositive = true then 1 else 0 end) "
            + "from GuardrailEvent e where e.occurredAt >= :since and e.universeId = :universeId and e.action <> 'SKIPPED' "
            + "group by e.ruleId, e.ruleUniverseId")
    List<Object[]> countsSinceIn(@Param("since") LocalDateTime since, @Param("universeId") Long universeId);

    // 창은 (universe_id, rule_universe_id) 다. 둘 다 null 일 수 있어 null 끼리도 같은 창으로 건다.
    String IN_WINDOW = "(e.universeId = :universeId or (e.universeId is null and :universeId is null)) "
            + "and (e.ruleUniverseId = :ruleUniverseId or (e.ruleUniverseId is null and :ruleUniverseId is null))";

    @Query("select e.guardrailEventId from GuardrailEvent e where " + IN_WINDOW + " order by e.guardrailEventId desc")
    List<Long> idsInWindowNewestFirst(@Param("universeId") Long universeId, @Param("ruleUniverseId") Long ruleUniverseId,
                                      Pageable pageable);

    @Modifying
    @Transactional
    @Query("delete from GuardrailEvent e where e.guardrailEventId < :belowId and " + IN_WINDOW)
    int deleteInWindowBelow(@Param("universeId") Long universeId, @Param("ruleUniverseId") Long ruleUniverseId,
                            @Param("belowId") Long belowId);
}
