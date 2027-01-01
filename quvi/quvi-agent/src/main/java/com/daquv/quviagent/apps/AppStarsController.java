package com.daquv.quviagent.apps;

import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.AppsApi.AppStar;
import com.daquv.quviagent.contract.AppsApi.AppStarInput;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;

/**
 * 계약 {@code web-agent/app-star} 의 면 — 호출한 사람 자신의 별표를 읽고 달고 뗀다. 남의 별표를 읽거나 바꾸는 길은 없다. 신원 검증기
 * 빈이 없는 배포에서는 모두 401 이다.
 */
@RestController
class AppStarsController {

    private final ObjectProvider<IdentityVerifier> identity;
    private final AppAdmin admin;
    private final AppStars stars;

    AppStarsController(ObjectProvider<IdentityVerifier> identity, AppAdmin admin, AppStars stars) {
        this.identity = identity;
        this.admin = admin;
        this.stars = stars;
    }

    @GetMapping("/api/app-stars")
    ResponseEntity<?> list(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return ResponseEntity.ok(new AppStar(stars.of(person.get()).orElse(null)));
    }

    @PostMapping(path = "/api/app-stars", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> star(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @RequestBody AppStarInput body) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            admin.star(person.get().userId(), body.appId());
            return ResponseEntity.ok(new AppStar(body.appId()));
        } catch (AppAdmin.Refused e) {
            return error(HttpStatus.valueOf(e.status()), e.code(), e.getMessage());
        }
    }

    @PostMapping("/api/app-stars/delete")
    ResponseEntity<?> unstar(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        admin.unstar(person.get().userId());
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return invalid("body is not valid JSON of the expected shape");
    }

    private Optional<PersonKey> person(String auth) {
        IdentityVerifier verifier = identity.getIfAvailable();
        return verifier == null ? Optional.empty() : verifier.verify(auth);
    }

    private static ResponseEntity<ErrorEnvelope> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .contentType(MediaType.APPLICATION_JSON).body(envelope("auth.required", "identity token required"));
    }

    private static ResponseEntity<ErrorEnvelope> invalid(String message) {
        return error(HttpStatus.BAD_REQUEST, "app.invalidValue", message);
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(envelope(code, message));
    }

    private static ErrorEnvelope envelope(String code, String message) {
        return new ErrorEnvelope(code, message, null, null);
    }
}
