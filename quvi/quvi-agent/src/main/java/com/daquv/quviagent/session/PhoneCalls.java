package com.daquv.quviagent.session;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.daquv.quviagent.push.Phones;
import com.daquv.quviagent.store.PersonCallStore;

import lombok.extern.slf4j.Slf4j;

/**
 * 에이전트나 시스템이 사람을 부른 것을 휴대폰에도 울린다. 그 말이 선 대화를 보고 있는 화면이 있거나 울리지 않는 시간이면 울리지 않는다.
 * 다른 화면이 울렸어도 휴대폰은 울린다 — 켜 둔 PC 가 울렸다고 사람이 그 앞에 있는 것은 아니다.
 */
@Slf4j
final class PhoneCalls {

    private final Phones phones;
    private final PersonCallStore calls;
    private final long settleMs;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "phone-calls");
        t.setDaemon(true);
        return t;
    });

    /** @param settleMs 화면들이 답할 틈 */
    PhoneCalls(Phones phones, PersonCallStore calls, long settleMs) {
        this.phones = phones;
        this.calls = calls;
        this.settleMs = settleMs;
    }

    /** 화면들이 답한 뒤에 부른다. */
    List<Phones.Rung> ring(String person, String sessionId, String callStatus) {
        return rings(callStatus) ? phones.ring(person, Phones.Kind.CALL, "/session/" + sessionId) : List.of();
    }

    private static boolean rings(String callStatus) {
        return !PersonCallStore.WATCHING.equals(callStatus) && !PersonCallStore.QUIET.equals(callStatus);
    }

    /** 화면들이 답할 틈을 두고 뒤에서 울린다. */
    void ringLater(String person, String sessionId, String callId) {
        worker.schedule(() -> {
            try {
                if (rings(calls.statusOf(callId))) {
                    phones.tell(person, Phones.Kind.CALL, "/session/" + sessionId);
                }
            } catch (RuntimeException e) {
                log.warn("[push] 시스템의 부름을 휴대폰에 울리지 못했다: {}", e.toString());
            }
        }, settleMs, TimeUnit.MILLISECONDS);
    }

    void stop() {
        worker.shutdownNow();
    }
}
