package com.daquv.quviagent.screentext;

import java.util.Optional;
import java.util.function.Function;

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

import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.ScreenTextApi;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;

/**
 * 채팅 화면 문구의 면 — 읽기는 로그인한 누구나(자기가 닿는 Universe 의 것), 쓰기는 {@link ScreenTexts} 가 정한 사람만. 이 면은 신원을 읽고
 * 결과를 HTTP 로 옮길 뿐이고 판정·검증·감사는 서비스가 한다.
 */
@RestController
class ScreenTextController {

    static final String PATH = "/api/screen-text";
    static final String ADMIN_PATH = "/api/admin/screen-text";

    private final IdentityVerifier identity;
    private final ScreenTexts texts;

    ScreenTextController(IdentityVerifier identity, ScreenTexts texts) {
        this.identity = identity;
        this.texts = texts;
    }

    /** {@code universeId} 를 빼면 그 사람의 기본 Universe 의 문구. */
    @GetMapping(PATH)
    ResponseEntity<?> read(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @RequestParam(value = "universeId", required = false) Long universeId) {
        return asPerson(auth, person -> ok(texts.read(person.userId(), universeId)));
    }

    @GetMapping(ADMIN_PATH)
    ResponseEntity<?> editable(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asPerson(auth, person -> ok(texts.editable(person.userId())));
    }

    @PostMapping(path = ADMIN_PATH + "/{universeId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> write(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("universeId") Long universeId, @RequestBody ScreenTextApi.Texts body) {
        return asPerson(auth, person -> ok(texts.write(person.userId(), universeId, body.texts())));
    }

    private ResponseEntity<?> asPerson(String auth, Function<PersonKey, ResponseEntity<?>> action) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "identity token required");
        }
        try {
            return action.apply(person.get());
        } catch (ScreenTextRejected e) {
            return error(HttpStatus.valueOf(e.status()), e.code(), e.getMessage());
        }
    }

    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
