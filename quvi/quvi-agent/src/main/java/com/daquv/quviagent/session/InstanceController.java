package com.daquv.quviagent.session;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.store.SessionStore;

/**
 * 배포가 인스턴스를 바꿔 끼울 때 부르는 문 — 누가 새 턴을 여는지 묻고 옮기며, 옛 인스턴스를 멈춰도 되는지 묻는다. 비밀값은 이 문의 것
 * 하나이고 정하지 않은 배포에서는 경로가 없는 것처럼 404 다. 인스턴스마다 직접 부른다: 앞의 프록시를 지나면 누가 답하는지 모른다.
 */
@RestController
class InstanceController {

    static final String PATH = "/internal/instance";

    private final AgentInstance self;
    private final InstanceRole role;
    private final SessionStore store;
    private final SessionService sessions;
    private final PcCalls calls;
    private final InternalDoorKey key;
    private final boolean handover;

    InstanceController(AgentInstance self, InstanceRole role, SessionStore store, SessionService sessions, PcCalls calls,
                       @Value("${quvi.agent.instance-key:}") String key,
                       @Value("${quvi.agent.sandbox.tier:none}") String tier,
                       @Value("${quvi.agent.sandbox.shared:false}") boolean boxesShared) {
        this.self = self;
        this.role = role;
        this.store = store;
        this.sessions = sessions;
        this.calls = calls;
        this.key = new InternalDoorKey(key);
        // 컨테이너를 함께 쓰지 않으면 새 인스턴스가 옛 인스턴스의 컨테이너를 남의 것으로 보아 그 대화의 다음 턴을 열지 못한다.
        this.handover = role.shared() && (boxesShared || "none".equals(tier.strip()));
    }

    /**
     * @param state    {@code active | draining | passive}
     * @param active   새 턴을 여는 인스턴스의 이름
     * @param background 턴은 끝났지만 스스로 다시 턴을 열 백그라운드 작업이 이 인스턴스에 남은 대화의 수
     * @param calls    여기서 끝나야 하는 PC call 의 수 — 새 턴을 여는 쪽의 턴이 만든 것도 있다(RD-A10)
     * @param drained  멈춰도 되는가 — 새 턴을 여는 쪽이면 늘 false
     * @param handover 남의 인스턴스에서 도는 턴에 온 요청을 그쪽으로 넘기고 컨테이너를 함께 쓰는가. 아니면 두 인스턴스로 바꿔 끼우면 안 된다
     */
    record Answer(String instance, String boot, String state, String active, int turns, int background, int calls, boolean drained,
                  boolean handover) {
    }

    @GetMapping(PATH)
    ResponseEntity<?> state(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        ResponseEntity<?> refusal = key.refusal(authorization);
        return refusal != null ? refusal : answer();
    }

    @PostMapping(PATH + "/activate")
    ResponseEntity<?> activate(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        ResponseEntity<?> refusal = key.refusal(authorization);
        if (refusal != null) {
            return refusal;
        }
        role.activate();
        return answer();
    }

    private ResponseEntity<?> answer() {
        String holder = role.holder().orElse(null);
        // 기록은 결과 파일을 가져올 때까지 도는 중이고, 막 선 턴은 기록보다 메모리에 먼저 있다 — 둘 가운데 많은 쪽이다.
        int turns = Math.max(store.runningHere(), sessions.runningHere());
        int background = sessions.backgroundHere();
        int open = calls.openHere();
        boolean left = turns + background + open > 0;
        boolean active = self.instanceId().equals(holder);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Answer(self.instanceId(), self.bootId(),
                active ? "active" : left ? "draining" : "passive", holder, turns, background, open, !active && !left, handover));
    }
}
