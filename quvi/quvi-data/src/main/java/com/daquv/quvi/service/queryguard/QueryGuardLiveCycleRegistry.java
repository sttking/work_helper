package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.service.scheduler.WorkHeldHere;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 이 JVM 이 지금 진행 중인 cycle 의 run_id 집합 — 시간 기반 stale sweep 이 <b>살아 있는 run 을
 * 좀비로 오인해 마감하는 것</b>을 막는다.
 *
 * <p>sweep 의 임계는 야간 창에서 파생되므로 정상 사이클에는 넉넉하지만, cutoff 없는 수동
 * trigger({@code run-full})는 창보다 오래 돌 수 있어 시간만으로는 좀비와 구분되지 않는다 —
 * "이 프로세스가 지금 붙들고 있는가"는 추정이 아니라 사실이라 그 사실을 그대로 쓴다.</p>
 *
 * <p>⚠️ 인스턴스 로컬. 타 인스턴스의 live run 은 여기 없다 — sweep 은 그 row 를 소유 process 의 생존
 * ({@code InstanceRegistry})으로 가리고, 생존을 모를 때(소유 미기록·registry 꺼짐)만 시간 임계에 기댄다. 그래서
 * 그 임계를 야간 창 길이에서 파생시킨다({@code QueryGuardScheduleDispatcher}).</p>
 */
@Component
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardLiveCycleRegistry implements WorkHeldHere {

    private final Set<String> live = ConcurrentHashMap.newKeySet();

    /** 진행 시작 — {@link #leave} 와 반드시 짝을 이룬다(finally). */
    public void enter(String runId) {
        if (runId != null) live.add(runId);
    }

    public void leave(String runId) {
        if (runId != null) live.remove(runId);
    }

    public boolean isLive(String runId) {
        return runId != null && live.contains(runId);
    }

    @Override
    public long heldHere() {
        return live.size();
    }
}
