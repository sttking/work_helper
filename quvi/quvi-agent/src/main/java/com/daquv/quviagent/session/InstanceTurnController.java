package com.daquv.quviagent.session;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.Answer;

/**
 * 다른 인스턴스의 에이전트 도구가 여기서 도는 턴에 하는 일 — 합류·멈추기·질문에 답하기·보탠 말 거두기·백그라운드 작업 보기와 멈추기. 부르는 쪽이 이미 그 사람을 확인했고, 비밀값은
 * 인스턴스끼리의 것이다. 여기서 새 턴을 열지 않는다.
 */
@RestController
class InstanceTurnController {

    private final SessionService sessions;
    private final InternalDoorKey key;

    InstanceTurnController(SessionService sessions, @Value("${quvi.agent.instance-key:}") String key) {
        this.sessions = sessions;
        this.key = new InternalDoorKey(key);
    }

    record Ask(String person, String text, String questionId, Answer answer, List<String> attachments, List<String> taskIds,
               boolean byClient) {
    }

    @PostMapping(TurnPlace.PATH + "{id}/join")
    ResponseEntity<?> join(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                           @PathVariable("id") String id, @RequestBody Ask ask) {
        return with(authorization, () -> {
            if (!sessions.turnRunning(id)) {
                throw TurnPlace.busy();
            }
            return ask.byClient() ? sessions.joinForClient(id, ask.person(), ask.text(), ask.attachments())
                    : sessions.sayAsAgent(id, ask.person(), ask.text(), ask.attachments());
        });
    }

    @PostMapping(TurnPlace.PATH + "{id}/interrupt")
    ResponseEntity<?> interrupt(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                @PathVariable("id") String id, @RequestBody Ask ask) {
        return with(authorization, () -> {
            sessions.interruptHere(id, ask.person());
            return Map.of();
        });
    }

    /** 에이전트에게 닫히는 방의 턴을 멈추고, 멈출 때까지(한도 안에서) 기다린다. */
    @PostMapping(TurnPlace.PATH + "{id}/stop")
    ResponseEntity<?> stop(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                           @PathVariable("id") String id) {
        return with(authorization, () -> Map.of("stopped", sessions.interruptForMove(id)));
    }

    @PostMapping(TurnPlace.PATH + "{id}/answer")
    ResponseEntity<?> answer(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                             @PathVariable("id") String id, @RequestBody Ask ask) {
        return with(authorization, () -> {
            // 턴이 기다리지 않은 질문의 답은 턴이 없으면 새 턴을 연다 — 그것은 여는 쪽의 일이다.
            if (!sessions.turnRunning(id)) {
                throw TurnPlace.busy();
            }
            sessions.answerHere(id, ask.person(), ask.questionId(), ask.answer());
            return Map.of();
        });
    }

    /** 이 사람이 여기서 도는 턴에 보탰고 아직 받지 않은 말 — 다른 인스턴스에 붙은 화면이 보인다. */
    @PostMapping(TurnPlace.PATH + "{id}/waiting")
    ResponseEntity<?> waiting(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                              @PathVariable("id") String id, @RequestBody Ask ask) {
        return with(authorization, () -> sessions.waitingWordsHere(id, ask.person()));
    }

    @PostMapping(TurnPlace.PATH + "{id}/withdraw")
    ResponseEntity<?> withdraw(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                               @PathVariable("id") String id, @RequestBody Ask ask) {
        return with(authorization, () -> Map.of("withdrawn", sessions.withdrawHere(id, ask.person(), ask.text())));
    }

    @PostMapping(TurnPlace.PATH + "{id}/send-now")
    ResponseEntity<?> sendNow(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                              @PathVariable("id") String id, @RequestBody Ask ask) {
        return with(authorization, () -> Map.of("sent", sessions.sendNowHere(id, ask.person())));
    }

    /** 이 사람의 턴이 여기 남긴 백그라운드 작업. */
    @PostMapping(TurnPlace.PATH + "{id}/background")
    ResponseEntity<?> background(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                 @PathVariable("id") String id, @RequestBody Ask ask) {
        return with(authorization, () -> sessions.backgroundTasksHere(id, ask.person()));
    }

    @PostMapping(TurnPlace.PATH + "{id}/stop-background")
    ResponseEntity<?> stopBackground(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                     @PathVariable("id") String id, @RequestBody Ask ask) {
        return with(authorization, () -> sessions.stopBackgroundHere(id, ask.person(), ask.taskIds()));
    }

    /** 여기 열린 채 쉬는 세션을 놓는다 — 부르는 쪽이 이 대화를 이어 연다. */
    @PostMapping(TurnPlace.PATH + "{id}/let-go")
    ResponseEntity<?> letGo(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                            @PathVariable("id") String id) {
        return with(authorization, () -> Map.of("letGo", sessions.letGoIdle(id)));
    }

    private ResponseEntity<?> with(String authorization, Supplier<Object> work) {
        ResponseEntity<?> refusal = key.refusal(authorization);
        if (refusal != null) {
            return refusal;
        }
        try {
            return ResponseEntity.ok(work.get());
        } catch (SessionService.Rejected e) {
            return InternalDoorKey.refuse(HttpStatus.CONFLICT, e.code(), e.getMessage());
        }
    }
}
