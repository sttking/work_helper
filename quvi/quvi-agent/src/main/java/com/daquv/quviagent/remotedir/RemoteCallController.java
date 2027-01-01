package com.daquv.quviagent.remotedir;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.PersonLanguage;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;

/**
 * 샌드박스의 {@code ssh}·{@code scp}·{@code secret} 이 부르는 길(RD-C2, RD-C3) — {@code POST /remote/exec}·{@code /pull}·{@code /push}·
 * {@code /secret} 은 호출을 만들고 곧바로 그 id 와 상태로 답하고, {@code GET /remote/calls/{id}} 는 지금까지의 결과를 답한다. 샌드박스는 이 길을
 * quring-web 의 원격 호출 문(자기 포트)으로만 만난다 — 콘솔의 포트는 이 길을 넘기지 않는다(SBX-I14). {@code GET /remote/dirs} 는 대화의
 * 원격 서버를 지금 그대로 답한다 — 만든 사람이 턴 도중에 붙이고 떼므로, 명령은 명령을 시작할 때 받은 목록이 아니라 이것을 읽는다.
 * 샌드박스의 명령이 스스로 하는 말({@code words})도 대화를 만든 사람의 언어로 함께 준다.
 *
 * <p>계약: 대화의 값이 신원이다 — 그 값이 아니면 401. 거절은 {@code {ok:false, refused}} 이고 그 말이 에이전트에게 그대로 보인다: 문의 거절은 403,
 * JSON 객체가 아닌 본문은 400, 상한을 넘은 본문은 413, 이 대화의 원격 호출이 아니면 404. 본문은 길마다 자기 상한까지만 읽는다.
 */
@Slf4j
@RestController
class RemoteCallController {

    /** 명령이나 경로를 싣는 본문의 상한 — 파일이 아니다(메모리의 한도이지 정책이 아니다, RD-A20). */
    static final int SMALL_BODY_MAX = 1024 * 1024;
    /** {@code scp} 로 보내는 본문의 상한 — 20 MB 파일의 base64 와 그 나머지 64 KiB(RD-A20). */
    static final int PUSH_BODY_MAX = PcCalls.base64Length(PcCalls.FILE_MAX_BYTES) + 64 * 1024;

    /** 샌드박스의 명령이 스스로 하는 말 — {@code sandbox/remote-shim/words.json} 이 그 영어 사본이다. */
    private static final String SHIM_WORDS = "shim.";

    private final RemoteCalls calls;
    private final SandboxRemoteDirs dirs;
    private final PersonLanguage languages;

    RemoteCallController(RemoteCalls calls, SandboxRemoteDirs dirs, PersonLanguage languages) {
        this.languages = languages;
        this.calls = calls;
        this.dirs = dirs;
    }

    @GetMapping("/remote/dirs")
    ResponseEntity<?> dirs(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<RemoteCalls.Caller> caller = calls.caller(auth);
        if (caller.isEmpty()) {
            return answer(401, RemoteCalls.refusal(RemoteCalls.tokenRefused()));
        }
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode();
        body.set("dirs", dirs.list(caller.get().sessionId()));
        try (Words.Scope spoken = languages.speakTo(caller.get().ownerId())) {
            body.set("words", JsonMappers.DEFAULT.valueToTree(Words.under(SHIM_WORDS)));
        }
        return answer(200, body);
    }

    @PostMapping("/remote/exec")
    ResponseEntity<?> exec(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth, HttpServletRequest request)
            throws IOException {
        return make(auth, request, RemoteCalls.Op.EXEC);
    }

    @PostMapping("/remote/pull")
    ResponseEntity<?> pull(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth, HttpServletRequest request)
            throws IOException {
        return make(auth, request, RemoteCalls.Op.PULL);
    }

    @PostMapping("/remote/push")
    ResponseEntity<?> push(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth, HttpServletRequest request)
            throws IOException {
        return make(auth, request, RemoteCalls.Op.PUSH);
    }

    @PostMapping("/remote/secret")
    ResponseEntity<?> secret(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth, HttpServletRequest request)
            throws IOException {
        return make(auth, request, RemoteCalls.Op.SECRET);
    }

    @GetMapping("/remote/calls/{id}")
    ResponseEntity<?> call(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth, @PathVariable("id") String id) {
        Optional<RemoteCalls.Caller> caller = calls.caller(auth);
        if (caller.isEmpty()) {
            return answer(401, RemoteCalls.refusal(RemoteCalls.tokenRefused()));
        }
        try (Words.Scope spoken = languages.speakTo(caller.get().ownerId())) {
            return calls.answer(caller.get(), id).<ResponseEntity<?>>map(a -> answer(200, a))
                    .orElseGet(() -> answer(404, RemoteCalls.refusal(Words.say("remote.noSuchCall"))));
        }
    }

    private ResponseEntity<?> make(String auth, HttpServletRequest request, RemoteCalls.Op op) throws IOException {
        Optional<RemoteCalls.Caller> caller = calls.caller(auth);
        if (caller.isEmpty()) {
            return answer(401, RemoteCalls.refusal(RemoteCalls.tokenRefused()));
        }
        try (Words.Scope spoken = languages.speakTo(caller.get().ownerId())) {
            return make(caller.get(), request, op);
        }
    }

    private ResponseEntity<?> make(RemoteCalls.Caller caller, HttpServletRequest request, RemoteCalls.Op op) throws IOException {
        boolean push = op == RemoteCalls.Op.PUSH;
        byte[] raw = read(request, push ? PUSH_BODY_MAX : SMALL_BODY_MAX);
        if (raw == null) {
            return answer(413, RemoteCalls.refusal(push ? RemoteCalls.bigFile() : Words.say("remote.bigRequest")));
        }
        JsonNode body;
        try {
            body = (push ? JsonMappers.FILE_BODIES : JsonMappers.DEFAULT).readTree(raw);
        } catch (IOException e) {
            body = null;
        }
        if (body == null || !body.isObject()) {
            return answer(400, RemoteCalls.refusal(Words.say("remote.badRequest")));
        }
        try {
            RemoteCalls.Answer a = calls.make(caller, op, body);
            return answer(a.status(), a.body());
        } catch (RuntimeException e) {
            log.error("[remote] {} failed session={}: {}", op, caller.sessionId(), e.toString());
            return answer(500, RemoteCalls.refusal(Words.say("remote.failed")));
        }
    }

    /** 본문을 {@code max} 바이트까지 — 넘으면 null. */
    private static byte[] read(HttpServletRequest request, int max) throws IOException {
        if (request.getContentLengthLong() > max) {
            return null;
        }
        try (InputStream in = request.getInputStream()) {
            byte[] bytes = in.readNBytes(max + 1);
            return bytes.length > max ? null : bytes;
        }
    }

    private static ResponseEntity<?> answer(int status, JsonNode body) {
        return ResponseEntity.status(status).header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }
}
