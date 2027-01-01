package com.daquv.quvi.repository;

import com.daquv.quvi.entity.SignalEvent;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * quvi_feedback_event 접근 — 삽입과 읽기, 그리고 Universe 해체 때의 일괄 삭제뿐이다. 행을 고치지 않는다.
 *
 * <p>함정: {@code JpaRepository} 를 상속하지 말 것. 상속하는 순간 아무 행이나 지우는 {@code delete}·
 * {@code deleteAll} 이 생긴다. 지우는 길은 Universe 해체가 부르는 {@link #deleteByUniverseId} 하나다.
 */
public interface SignalEventRepository extends Repository<SignalEvent, Long> {

    SignalEvent save(SignalEvent event);

    List<SignalEvent> findByWorkflowId(String workflowId);

    List<SignalEvent> findByWorkflowIdIn(Collection<String> workflowIds);

    long countByUniverseId(Long universeId);

    /** 그 Universe 에서 이 시각 뒤에 남은 신호 — Prospector 가 범위에 새로 든 turn 을 찾는다. */
    List<SignalEvent> findByUniverseIdAndCreatedAtAfter(Long universeId, LocalDateTime after);

    @Transactional
    void deleteByUniverseId(Long universeId);
}
