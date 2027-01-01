package com.daquv.quviagent.pccall;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.issuer.AuthCookies;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.issuer.SiteOrigin;
import com.daquv.quviagent.nativeapp.SessionPcNets;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 데스크톱 앱이 PC call 을 다루는 문(SHL-C11–C14) — 기다리는 호출 읽기, 결정, 결과, "물어봤어야 해요" 표시, [지금 모두 중지]. 앱은 로그인 쿠키를
 * 직접 싣고 부르므로 사람을 그 쿠키로 알아본다(쉬는 시계는 밀지 않는다). 쓰는 문은 이 사이트의 {@code Origin} 이거나 {@code Origin} 이 없는
 * 호출만 받는다 — 남의 사이트의 페이지가 이 사람의 앱 대신 호출을 결정하지 못하게.
 *
 * <p>계약: 남의 호출은 404 다(있는지도 알리지 않는다). 원격 서버 호출은 그 사람이 그 호스트를 지금 쓸 수 없으면 기다리는 목록에서 빠지고
 * 결정·표시·파일 읽기·결과가 403 이다 — 사내 박스의 결과만은 그래도 받는다. 호출이 싣는 파일(보낼 것의 {@code content}, 가져온 것의
 * 결과)은 그것을 받은 프로세스만 쥔다 — 다른 인스턴스에 닿은 앱의 요청은 그 파일을 읽지 못한다. 반입의 패키지는 쥐지 않는다: 어느 인스턴스든
 * 만든 서버에서 읽어 그대로 건넨다.
 */
@RestController
class PcCallAppController {

    static final String CAPS_HEADER = "x-quring-relay-caps";
    /** The app's result is read up to this — a pull's 20 MB file as base64, and its words (RD-A20). */
    static final int RESULT_BODY_MAX = 28 * 1024 * 1024;
    /** One part of a file read from the PC. */
    private static final int GONE_MAX = 200;
    static final int PART_MAX = 4 * 1024 * 1024;

    static String elsewhere() {
        return Words.say("call.fileElsewhere");
    }

    private final LoginSessions sessions;
    private final Accounts accounts;
    private final IssuerSettings settings;
    private final PcCalls calls;
    private final SessionPcNets nets;
    private final ShipSends ships;

    PcCallAppController(LoginSessions sessions, Accounts accounts, IssuerSettings settings, PcCalls calls, SessionPcNets nets,
                        ShipSends ships) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.settings = settings;
        this.calls = calls;
        this.nets = nets;
        this.ships = ships;
    }

    @GetMapping("/relay/pending")
    ResponseEntity<?> pending(@CookieValue(value = AuthCookies.LOGIN, required = false) String login,
                              @RequestHeader(value = CAPS_HEADER, required = false) String caps) {
        Optional<String> person = person(login);
        if (person.isEmpty()) {
            return unauthorized();
        }
        List<PcCallApi.Pending> waiting = calls.pending(person.get(), capabilities(caps));
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(waiting);
    }

    @PostMapping(path = "/relay/{id}/decision", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> decision(@CookieValue(value = AuthCookies.LOGIN, required = false) String login,
                               @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
                               @PathVariable("id") String id, @RequestBody(required = false) PcCallApi.Decision body) {
        ResponseEntity<?> refused = refusal(login, origin);
        if (refused != null) {
            return refused;
        }
        if (body == null || body.approve() == null || body.device() == null) {
            return error(HttpStatus.BAD_REQUEST, "request.invalid", "approve and device are required");
        }
        String person = person(login).orElseThrow();
        ResponseEntity<?> unusable = unusable(id, person, false);
        if (unusable != null) {
            calls.closeEnded(id, person);
            return unusable;
        }
        Optional<PcCallApi.Decided> decided = calls.decision(id, person, body.approve(), body.device(), body.reason(),
                Boolean.TRUE.equals(body.remember()), body.asked(), Boolean.TRUE.equals(body.remembered()), body.grants());
        return decided.<ResponseEntity<?>>map(PcCallAppController::ok).orElseGet(PcCallAppController::notFound);
    }

    // The body is read here, not bound: a pull's file rides it as base64, longer than the JSON reader's default bound on one text.
    @PostMapping(path = "/relay/{id}/result", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> result(@CookieValue(value = AuthCookies.LOGIN, required = false) String login,
                             @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
                             @PathVariable("id") String id, HttpServletRequest request) throws IOException {
        ResponseEntity<?> refused = refusal(login, origin);
        if (refused != null) {
            return refused;
        }
        ResponseEntity<?> unusable = unusable(id, person(login).orElseThrow(), true);
        if (unusable != null) {
            return unusable;
        }
        byte[] raw = read(request, RESULT_BODY_MAX);
        if (raw == null) {
            return error(HttpStatus.PAYLOAD_TOO_LARGE, "request.tooLarge", "the result is larger than " + RESULT_BODY_MAX + " bytes");
        }
        PcCallApi.Result body;
        try {
            body = raw.length == 0 ? null : JsonMappers.FILE_BODIES.readValue(raw, PcCallApi.Result.class);
        } catch (IOException e) {
            return error(HttpStatus.BAD_REQUEST, "request.invalid", "the result is not a JSON object");
        }
        if (body == null || body.ok() == null) {
            return error(HttpStatus.BAD_REQUEST, "request.invalid", "ok is required");
        }
        Optional<PcCallApi.Resulted> resulted = calls.result(id, person(login).orElseThrow(), body);
        if (resulted.isEmpty()) {
            return notFound();
        }
        // A call already closed — by its own result or by its time — is not told again.
        return resulted.get().ok() ? ok(resulted.get()) : error(HttpStatus.CONFLICT, "pccall.closed", "the call is no longer waiting for a result");
    }

    /** 승인된 {@code pc_file_read} 의 내용 한 조각 — 어긋난 자리면 409 와 함께 이어 보낼 자리를 말한다. */
    @PostMapping(path = "/relay/{id}/part", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<?> part(@CookieValue(value = AuthCookies.LOGIN, required = false) String login,
                           @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
                           @PathVariable("id") String id, @RequestParam("offset") long offset, HttpServletRequest request) throws IOException {
        ResponseEntity<?> refused = refusal(login, origin);
        if (refused != null) {
            return refused;
        }
        if (offset < 0) {
            return error(HttpStatus.BAD_REQUEST, "request.invalid", "offset is where the part starts, 0 or more");
        }
        byte[] bytes = read(request, PART_MAX);
        if (bytes == null) {
            return error(HttpStatus.PAYLOAD_TOO_LARGE, "request.tooLarge", "a part is at most " + PART_MAX + " bytes");
        }
        PcCalls.Part part = calls.part(id, person(login).orElseThrow(), offset, bytes);
        if (part instanceof PcCalls.Part.Taken taken) {
            return ok(new PcCallApi.PartTaken(taken.next()));
        }
        if (part instanceof PcCalls.Part.Elsewhere held) {
            return ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                    .body(new PcCallApi.PartElsewhere("pccall.offset", held.next()));
        }
        if (part instanceof PcCalls.Part.TooLarge large) {
            return error(HttpStatus.PAYLOAD_TOO_LARGE, "pccall.fileTooLarge", "this read may bring at most " + large.max() + " bytes");
        }
        return notFound();
    }

    /** 앱이 PC 에 둘 새 내용의 한 조각을 읽는다 — {@code offset} 부터, 끝이면 빈 본문이다. */
    @GetMapping("/relay/{id}/part")
    ResponseEntity<?> content(@CookieValue(value = AuthCookies.LOGIN, required = false) String login, @PathVariable("id") String id,
                              @RequestParam("offset") long offset) throws IOException {
        Optional<String> person = person(login);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (offset < 0) {
            return error(HttpStatus.BAD_REQUEST, "request.invalid", "offset is where the part starts, 0 or more");
        }
        PcCalls.Content part = calls.content(id, person.get(), offset, PART_MAX);
        if (part instanceof PcCalls.Content.Here here) {
            return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .body(here.bytes());
        }
        return part instanceof PcCalls.Content.Elsewhere ? error(HttpStatus.CONFLICT, "pccall.fileElsewhere", elsewhere()) : notFound();
    }

    /** 앱의 창에서 사람이 막거나 푼 일 — 어디인지는 받지 않는다(PCF-I17). */
    @PostMapping(path = "/relay/pc-files/list-changed", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> listChanged(@CookieValue(value = AuthCookies.LOGIN, required = false) String login,
                                  @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
                                  @RequestBody(required = false) PcCallApi.ListChanged body) {
        ResponseEntity<?> refused = refusal(login, origin);
        if (refused != null) {
            return refused;
        }
        if (body == null || !List.of("block", "unblock").contains(String.valueOf(body.act())) || body.count() == null || body.count() < 1) {
            return error(HttpStatus.BAD_REQUEST, "request.invalid", "act is block or unblock, and count 1 or more");
        }
        calls.listChanged(person(login).orElseThrow(), body.act(), body.count(), body.device());
        return ok(new PcCallApi.ListNoted(true));
    }

    /** 사람이 앱의 창에서 자리를 열었거나 그 허용이 끝난 일 — 어디인지는 받지 않는다(PCF-C6). */
    @PostMapping(path = "/relay/pc-files/grant-changed", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> grantChanged(@CookieValue(value = AuthCookies.LOGIN, required = false) String login,
                                   @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
                                   @RequestBody(required = false) PcCallApi.GrantChanged body) {
        ResponseEntity<?> refused = refusal(login, origin);
        if (refused != null) {
            return refused;
        }
        if (body == null || !List.of("grant", "end").contains(String.valueOf(body.act())) || !PcGrants.isId(body.id())
                || !List.of("conversation", "standing").contains(String.valueOf(body.scope())) || body.changes() == null
                || body.why() != null && !List.of("person", "asked", "expired", "deployment").contains(body.why())) {
            return error(HttpStatus.BAD_REQUEST, "request.invalid", "act is grant or end, with the grant's id, scope and changes");
        }
        calls.grantChanged(person(login).orElseThrow(), body);
        return ok(new PcCallApi.ListNoted(true));
    }

    /** 앱이 허용을 쥐고 있는 대화 가운데 이제 없는 것 — 대화가 지워지면 그 허용도 끝난다(PCF-I19). */
    @PostMapping(path = "/relay/pc-files/gone", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> gone(@CookieValue(value = AuthCookies.LOGIN, required = false) String login,
                           @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
                           @RequestBody(required = false) PcCallApi.GrantedConversations body) {
        ResponseEntity<?> refused = refusal(login, origin);
        if (refused != null) {
            return refused;
        }
        if (body == null || body.conversations() == null || body.conversations().size() > GONE_MAX
                || body.conversations().stream().anyMatch(id -> id == null || id.isBlank())) {
            return error(HttpStatus.BAD_REQUEST, "request.invalid", "conversations is a list of at most " + GONE_MAX + " ids");
        }
        return ok(new PcCallApi.GoneConversations(calls.gone(person(login).orElseThrow(), body.conversations()),
                calls.withdrawnGrants(person(login).orElseThrow())));
    }

    @PostMapping(path = "/relay/{id}/flag", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> flag(@CookieValue(value = AuthCookies.LOGIN, required = false) String login,
                           @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
                           @PathVariable("id") String id, @RequestBody(required = false) PcCallApi.Flag body) {
        ResponseEntity<?> refused = refusal(login, origin);
        if (refused != null) {
            return refused;
        }
        String person = person(login).orElseThrow();
        if (!calls.isOf(id, person)) {
            return notFound();
        }
        ResponseEntity<?> unusable = unusable(id, person, false);
        if (unusable != null) {
            return unusable;
        }
        return ok(new PcCallApi.Flagged(calls.flag(id, person, body == null ? null : body.note())));
    }

    /** 승인을 기다리거나 승인된 {@code remote_push} 의 파일, 날 바이트 그대로 — 그 파일을 쥔 이 프로세스만 답한다. */
    @GetMapping("/relay/{id}/content")
    ResponseEntity<?> content(@CookieValue(value = AuthCookies.LOGIN, required = false) String login, @PathVariable("id") String id) {
        Optional<String> person = person(login);
        if (person.isEmpty()) {
            return unauthorized();
        }
        ResponseEntity<?> unusable = unusable(id, person.get(), false);
        if (unusable != null) {
            return unusable;
        }
        PcCalls.PushContent found = calls.pushContent(id, person.get());
        if (found instanceof PcCalls.PushContent.Here here) {
            try {
                return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .contentLength(Files.size(here.file())).body(new FileSystemResource(here.file()));
            } catch (IOException e) {
                // The call ended between the look and the read, and its file went with it.
                return notFound();
            }
        }
        if (found instanceof PcCalls.PushContent.Elsewhere) {
            return error(HttpStatus.NOT_FOUND, "pccall.fileElsewhere", elsewhere());
        }
        return notFound();
    }

    /**
     * 승인된 반입의 패키지 — quring 이 만든 서버의 그 주소에서 읽어 그대로 건넨다(RD-I34): 앱은 패키지를 quring 의 주소에서만 받는다. 앱이 보낸
     * {@code bytes=N-} 은 넘겨, 끊긴 내려받기를 잇는다.
     */
    @GetMapping("/relay/{id}/package")
    void shipPackage(@CookieValue(value = AuthCookies.LOGIN, required = false) String login, @PathVariable("id") String id,
                     @RequestHeader(value = HttpHeaders.RANGE, required = false) String range, HttpServletResponse response)
            throws IOException {
        Optional<String> person = person(login);
        if (person.isEmpty()) {
            write(response, unauthorized());
            return;
        }
        ResponseEntity<?> unusable = unusable(id, person.get(), false);
        if (unusable != null) {
            write(response, unusable);
            return;
        }
        Optional<PcCalls.ShipCall> call = calls.approvedShip(id, person.get());
        if (call.isEmpty()) {
            write(response, notFound());
            return;
        }
        HttpResponse<InputStream> upstream;
        try {
            upstream = ships.open(call.get(), range);
        } catch (ShipSends.Unreadable e) {
            write(response, error(HttpStatus.BAD_GATEWAY, "pccall.packageUnreadable", e.getMessage()));
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            write(response, error(HttpStatus.SERVICE_UNAVAILABLE, "pccall.packageUnreadable", "interrupted"));
            return;
        }
        try (InputStream in = upstream.body()) {
            int status = upstream.statusCode();
            if (status != 200 && status != 206 && status != 416) {
                write(response, error(HttpStatus.BAD_GATEWAY, "pccall.packageUnreadable",
                        Words.say("ship.notGiven", "server", call.get().server(), "status", status)));
                return;
            }
            response.setStatus(status);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
            for (String header : List.of(HttpHeaders.CONTENT_LENGTH, HttpHeaders.CONTENT_RANGE, HttpHeaders.ACCEPT_RANGES)) {
                upstream.headers().firstValue(header).ifPresent(v -> response.setHeader(header, v));
            }
            try {
                in.transferTo(response.getOutputStream());
            } catch (ShipSends.Unreadable e) {
                // Once bytes are out only a cut connection tells the app that the package is not whole.
                if (response.isCommitted()) {
                    throw e;
                }
                response.reset();
                write(response, error(HttpStatus.BAD_GATEWAY, "pccall.packageUnreadable", e.getMessage()));
            }
        }
    }

    /** 반입의 한 단계 — 끝 단계가 선 뒤의 보고는 409 다(기록은 더 움직이지 않는다). */
    @PostMapping(path = "/relay/{id}/report", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> shipReport(@CookieValue(value = AuthCookies.LOGIN, required = false) String login,
                                 @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
                                 @PathVariable("id") String id, @RequestBody(required = false) PcCallApi.ShipReport body) {
        ResponseEntity<?> refused = refusal(login, origin);
        if (refused != null) {
            return refused;
        }
        String person = person(login).orElseThrow();
        ResponseEntity<?> unusable = unusable(id, person, false);
        if (unusable != null) {
            return unusable;
        }
        return switch (calls.report(id, person, body)) {
            case TAKEN -> ok(new PcCallApi.ShipReported(true, body.stage(), "DONE".equals(body.stage()) || "FAILED".equals(body.stage())));
            case BAD -> error(HttpStatus.BAD_REQUEST, "request.invalid", "stage must be one of " + PcCalls.SHIP_STAGES
                    + ", and device one line of at most 128 characters");
            case SETTLED -> error(HttpStatus.CONFLICT, "pccall.settled", "the delivery has its final stage already");
            case NOT_FOUND -> notFound();
        };
    }

    /** [지금 모두 중지] — 이 사람이 만든 모든 대화의 PC 경유를 끄고 기다리는 호출을 거절한다. */
    @PostMapping(path = "/native/remote/stop-all")
    ResponseEntity<?> stopAll(@CookieValue(value = AuthCookies.LOGIN, required = false) String login,
                              @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
        ResponseEntity<?> refused = refusal(login, origin);
        if (refused != null) {
            return refused;
        }
        String person = person(login).orElseThrow();
        int off = nets.turnOffAll(person);
        calls.refuseWaiting(person, "the person stopped everything in the desktop app");
        return ok(new StopAll(true, off));
    }

    /** What the app reads of a stop: {@code netOff} is how many conversations had the network through the PC on. */
    record StopAll(boolean ok, int netOff) {
    }

    // ---- 돕는 것 ----

    private Optional<String> person(String login) {
        return sessions.peek(login).filter(id -> accounts.usable(id).isPresent());
    }

    // 쓰는 문의 앞 검사 — 로그인한 사람이 아니면 401, 다른 사이트의 Origin 이면 403.
    private ResponseEntity<?> refusal(String login, String origin) {
        if (person(login).isEmpty()) {
            return unauthorized();
        }
        if (origin != null && !SiteOrigin.same(settings, origin)) {
            return error(HttpStatus.FORBIDDEN, "pccall.crossOrigin", "refused");
        }
        return null;
    }

    // 제 호출이라도 그 호스트를 지금 쓸 수 없으면 403 이다(RD-I29, RD-I30) — 남의 호출은 각 길이 404 로 답하게 둔다.
    private ResponseEntity<?> unusable(String id, String person, boolean answering) {
        if (!calls.isOf(id, person) || (answering ? calls.mayAnswer(id, person) : calls.mayUse(id, person))) {
            return null;
        }
        return error(HttpStatus.FORBIDDEN, "pccall.notUsable", "this person may not use this call's server now");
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

    static Set<String> capabilities(String header) {
        Set<String> caps = new LinkedHashSet<>();
        if (header != null) {
            Arrays.stream(header.split(",")).map(String::trim).filter(c -> !c.isEmpty() && c.length() <= 24).limit(16).forEach(caps::add);
        }
        return caps;
    }

    private static void write(HttpServletResponse response, ResponseEntity<?> answer) throws IOException {
        response.setStatus(answer.getStatusCode().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        JsonMappers.DEFAULT.writeValue(response.getOutputStream(), answer.getBody());
    }

    private static ResponseEntity<?> ok(Object body) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static ResponseEntity<?> notFound() {
        return error(HttpStatus.NOT_FOUND, "pccall.notFound", "no such call");
    }

    private static ResponseEntity<?> unauthorized() {
        return error(HttpStatus.UNAUTHORIZED, "auth.required", "sign in first");
    }

    private static ResponseEntity<?> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(new ErrorEnvelope(code, message, null, null));
    }
}
