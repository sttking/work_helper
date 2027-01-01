package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Query Guard 스케줄러 결정 구간 직렬화용 단일-행 sentinel (lock_id=1) — 옛 table. 정본은 {@code quvi_lease} 의 울타리 키
 * {@code query-guard} 이고, 롤링 배포 동안 옛 인스턴스가 이 행만 보므로 새 인스턴스도 이 행을 먼저 잡는다. 다음 버전에 걷는다.
 *
 * <p>다중 인스턴스(이중화)에서 {@code QueryGuardScheduleDispatcher.tick()} 은 매 인스턴스가 매분
 * 발화하므로, cycle 시작/재개 결정을 그대로 두면 두 인스턴스가 같은 분에 게이트를 동시에 통과해
 * cycle 을 이중 시작한다. 이 행을 {@code SELECT ... FOR UPDATE} 로 잠그고 그 안에서 결정+행
 * 작성을 수행해, 인메모리 게이트(isRunning/startedToday/paused)를 다중 인스턴스에서도 정확하게
 * 만든다. (근거: "Query Guard 야간 cycle 은 동시에
 * <b>하나만</b> 실행된다".)</p>
 */
@Entity
@Table(name = "quvi_yaja_scheduler_lock")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class QueryGuardSchedulerLock {

    @Id
    @Column(name = "lock_id")
    private Long lockId;
}
