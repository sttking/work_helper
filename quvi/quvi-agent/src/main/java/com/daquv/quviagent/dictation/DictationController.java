package com.daquv.quviagent.dictation;

import java.io.IOException;
import java.io.InputStream;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.SessionApi;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import lombok.extern.slf4j.Slf4j;

/**
 * 말로 입력 — 화면이 소리 한 조각을 본문 그대로({@code Content-Type} 은 그 형식) 올리면 받아쓴 글을 돌려준다. 받아쓴 글은 작성란의
 * 초안이고 여기서 보내지는 것은 없다. 녹음은 요청 안에서만 살고 quring 은 저장하지 않는다. 마이크를 세울지는
 * {@code /api/capabilities} 의 {@code features.dictation} 이 말한다.
 *
 * <p>{@code verbatim=true} 면 고쳐 말한 것과 군말까지 들린 그대로 적는다 — 회의처럼 여러 사람의 말은 다듬으면 뜻이 바뀐다.
 *
 * <p>거절은 화면이 갈라 읽는 상태 그대로 — 400 빈 녹음 · 403 받아쓸 모델 없음 · 413 너무 큼 · 502 받아쓰지 못함.
 */
@Slf4j
@RestController
class DictationController {

    static final String PATH = "/api/dictation";

    private final IdentityVerifier identity;
    private final DictationService dictation;

    DictationController(IdentityVerifier identity, DictationService dictation) {
        this.identity = identity;
        this.dictation = dictation;
    }

    @PostMapping(PATH)
    ResponseEntity<?> transcribe(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @RequestParam(defaultValue = "false") boolean verbatim,
                                 HttpServletRequest request) {
        if (identity.verify(auth).map(PersonKey::userId).isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorEnvelope("auth.required", "identity token required", null, null));
        }
        byte[] audio;
        try (InputStream in = request.getInputStream()) {
            // 상한을 넘는 녹음은 다 읽기 전에 끊는다 — 통째로 들고 나서 재지 않는다.
            audio = in.readNBytes((int) DictationService.MAX_BYTES + 1);
        } catch (IOException e) {
            return error(HttpStatus.BAD_REQUEST, "request.invalid", "recording unreadable");
        }
        if (audio.length > DictationService.MAX_BYTES) {
            return error(HttpStatus.PAYLOAD_TOO_LARGE, "dictation.tooLarge", "the recording is over the limit");
        }
        if (audio.length == 0) {
            return error(HttpStatus.BAD_REQUEST, "request.invalid", "empty recording");
        }
        DictationService.Result result = dictation.transcribe(audio, request.getContentType(), verbatim);
        if (result instanceof DictationService.Unavailable) {
            return error(HttpStatus.FORBIDDEN, "dictation.unavailable", "no dictation model in this deployment");
        }
        if (result instanceof DictationService.Failed failed) {
            log.info("[dictation] 받아쓰지 못함 — {}", failed.why());
            return error(HttpStatus.BAD_GATEWAY, "dictation.failed", "not transcribed");
        }
        return ResponseEntity.ok(new SessionApi.DictationResponse(((DictationService.Text) result).text()));
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
