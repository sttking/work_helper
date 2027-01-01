package com.daquv.quviagent.ops;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.ErrorEnvelope;

/**
 * quring-web 이 자기 로그 줄을 밀어 넣는 문 — quring-web 이 여는 방향이다. 신원은 두 서버가 나눠 가진 key 하나이고(사람의 토큰도
 * quvi-data 의 key 도 아니다), key 를 정하지 않은 배포에서는 닫혀 있다. 받은 줄은 {@code web} ring 에만 간다.
 */
@RestController
class LogIngestController {

    static final String PATH = "/internal/logs/ingest";
    // 한 번에 받는 줄 수 — quring-web 의 batch-size 보다 넉넉하다. 넘으면 거절한다(쪼개 보내는 것은 보내는 쪽 몫이다).
    static final int MAX_LINES = 2000;
    private static final String BEARER = "Bearer ";

    private final QuringLogs logs;

    LogIngestController(QuringLogs logs) {
        this.logs = logs;
    }

    record Batch(List<String> lines) {
    }

    @PostMapping(PATH)
    ResponseEntity<?> ingest(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                             @RequestBody Batch batch) {
        if (!logs.webIntakeOn()) {
            return refuse(HttpStatus.NOT_FOUND, "log.closed", "log intake is not on in this deployment");
        }
        if (!logs.acceptsWebKey(bearer(authorization))) {
            return refuse(HttpStatus.UNAUTHORIZED, "log.key", "the key does not match");
        }
        if (batch == null || batch.lines() == null || batch.lines().size() > MAX_LINES) {
            return refuse(HttpStatus.BAD_REQUEST, "log.batch", "lines is a list of at most " + MAX_LINES);
        }
        int taken = logs.ingestWeb(batch.lines());
        return ResponseEntity.ok(Map.of("accepted", taken));
    }

    private static String bearer(String authorization) {
        return authorization != null && authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())
                ? authorization.substring(BEARER.length()) : null;
    }

    private static ResponseEntity<ErrorEnvelope> refuse(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(new ErrorEnvelope(code, message, false, null));
    }
}
