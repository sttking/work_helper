package com.daquv.quviagent.pccall;

import java.util.Optional;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.mcp.McpCall;
import com.daquv.quviagent.pccall.PcCallTokens.Turn;

/**
 * 등록한 서버가 PC call 을 만들고 읽고 거두는 문(SHL-C13) — 그 턴의 값({@value McpCall#TURN_HEADER})이 신원이다. 값은 다른 사람·다른 대화·다른 서버의
 * 이름으로 부를 길을 열지 않고, 서버는 자기 호출만 읽고 거둔다.
 *
 * <p>계약: 읽기의 {@code wait} 는 상태가 끝날 때까지 기다리는 초(최대 {@value #MAX_WAIT_SECONDS}) — 도구 호출의 상한 안에서 서버가 길게 묻지 않고 기다릴 수 있게.
 */
@RestController
class PcCallCreatorController {

    static final int MAX_WAIT_SECONDS = 50;
    private static final long POLL_MS = 500;

    private final PcCallTokens tokens;
    private final PcCalls calls;
    private final ShipSends ships;

    PcCallCreatorController(PcCallTokens tokens, PcCalls calls, ShipSends ships) {
        this.tokens = tokens;
        this.calls = calls;
        this.ships = ships;
    }

    @PostMapping(path = "/api/pc-calls", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> create(@RequestHeader(value = McpCall.TURN_HEADER, required = false) String turn,
                             @RequestBody(required = false) PcCallApi.Create body) {
        Optional<Turn> who = tokens.verify(turn);
        if (who.isEmpty()) {
            return unauthorized();
        }
        if (body == null) {
            return error(HttpStatus.BAD_REQUEST, "request.invalid", "a body is required");
        }
        if (PcCalls.OWN_KINDS.contains(body.kind())) {
            return error(HttpStatus.FORBIDDEN, "pccall.refused", "a call of a remote server's kind is made by this server alone, never by a registered server");
        }
        try {
            PcCalls.NewCall call = new PcCalls.NewCall(who.get().sessionId(), who.get().person(), who.get().server(), body.kind(),
                    body.target(), body.args(), Boolean.TRUE.equals(body.auto()), body.judgement(), body.requires());
            String id = calls.create(PcCalls.SHIP_SEND.equals(body.kind()) ? ships.admit(call) : call);
            return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(new PcCallApi.Created(id));
        } catch (PcCalls.Refused e) {
            return error(HttpStatus.valueOf(e.status()), "pccall.refused", e.getMessage());
        }
    }

    @GetMapping("/api/pc-calls/{id}")
    ResponseEntity<?> read(@RequestHeader(value = McpCall.TURN_HEADER, required = false) String turn, @PathVariable("id") String id,
                           @RequestParam(value = "wait", defaultValue = "0") int wait) throws InterruptedException {
        Optional<Turn> who = tokens.verify(turn);
        if (who.isEmpty()) {
            return unauthorized();
        }
        long until = System.currentTimeMillis() + Math.min(Math.max(wait, 0), MAX_WAIT_SECONDS) * 1000L;
        Optional<PcCallApi.State> state = calls.state(id, who.get().server(), who.get().sessionId());
        while (state.isPresent() && !ended(state.get().status()) && System.currentTimeMillis() < until) {
            Thread.sleep(POLL_MS);
            state = calls.state(id, who.get().server(), who.get().sessionId());
        }
        return state.<ResponseEntity<?>>map(s -> ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(s))
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "pccall.notFound", "no such call"));
    }

    @PostMapping("/api/pc-calls/{id}/cancel")
    ResponseEntity<?> cancel(@RequestHeader(value = McpCall.TURN_HEADER, required = false) String turn, @PathVariable("id") String id) {
        Optional<Turn> who = tokens.verify(turn);
        if (who.isEmpty()) {
            return unauthorized();
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new PcCallApi.Cancelled(calls.cancel(id, who.get().server(), who.get().sessionId())));
    }

    private static boolean ended(String status) {
        return !PcCalls.PENDING.equals(status) && !PcCalls.APPROVED.equals(status);
    }

    private static ResponseEntity<?> unauthorized() {
        return error(HttpStatus.UNAUTHORIZED, "auth.required", "this turn's value is missing, expired, or not good for PC calls");
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(new ErrorEnvelope(code, message, null, null));
    }
}
