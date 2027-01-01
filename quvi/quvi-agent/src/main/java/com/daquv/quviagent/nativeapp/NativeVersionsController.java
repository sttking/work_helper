package com.daquv.quviagent.nativeapp;

import java.io.IOException;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;

import lombok.extern.slf4j.Slf4j;

/** {@code GET /native/versions} — 로그인한 사람이면 누구나 읽는다. quring-web 이 이 경로를 그대로 넘긴다. */
@Slf4j
@RestController
class NativeVersionsController {

    static final String PATH = "/native/versions";

    private final IdentityVerifier identity;
    private final NativeVersions versions;

    NativeVersionsController(IdentityVerifier identity, NativeVersions versions) {
        this.identity = identity;
        this.versions = versions;
    }

    @GetMapping(PATH)
    ResponseEntity<?> read(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        if (identity.verify(auth).isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new ErrorEnvelope("auth.required", "identity token required", false, null));
        }
        try {
            return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(versions.latest());
        } catch (IOException e) {
            log.warn("[native] release list not read: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(new ErrorEnvelope("native.releasesUnavailable", "the release source could not be read", true, null));
        }
    }
}
