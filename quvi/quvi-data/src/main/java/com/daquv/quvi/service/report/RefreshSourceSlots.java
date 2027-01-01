package com.daquv.quvi.service.report;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 배경 갱신이 실행 좌표(DbSource)마다 동시에 몇 개 도는지의 셈 — 보고서의 자동 갱신과 옮긴 앱의 예약 갱신이 같은 셈을 쓴다. 상한은
 * {@link RefreshPolicyStore#maxConcurrent()} 하나다.
 *
 * <p>불변식: 갱신 하나는 그것이 도는 좌표 <b>전부</b>에 하나로 세고, 그 슬롯은 전부 잡거나 하나도 안 잡는다. 이 JVM 의 갱신만 센다 —
 * 인스턴스가 여럿이면 상한은 인스턴스 수만큼 곱해진다.
 */
@Component
public class RefreshSourceSlots {

    private final RefreshPolicyStore policyStore;

    // 한 갱신이 여러 좌표를 한꺼번에 잡아야 해서 좌표별 잠금이 아니라 이 map 하나로 잠근다 — 좌표별로 잠그면 잡는 순서가 엇갈려 교착할 수 있다.
    private final Map<Long, Integer> inFlight = new HashMap<>();

    public RefreshSourceSlots(RefreshPolicyStore policyStore) {
        this.policyStore = policyStore;
    }

    /** @return 잡았으면 true — 그때만 같은 목록으로 {@link #release} 한다 */
    public boolean tryReserve(List<Long> sourceIds) {
        int cap = Math.max(1, policyStore.maxConcurrent());
        synchronized (inFlight) {
            for (Long sourceId : sourceIds) {
                if (inFlight.getOrDefault(sourceId, 0) >= cap) return false;
            }
            for (Long sourceId : sourceIds) {
                inFlight.merge(sourceId, 1, Integer::sum);
            }
        }
        return true;
    }

    public void release(List<Long> sourceIds) {
        synchronized (inFlight) {
            for (Long sourceId : sourceIds) {
                inFlight.computeIfPresent(sourceId, (k, v) -> v <= 1 ? null : v - 1);
            }
        }
    }
}
