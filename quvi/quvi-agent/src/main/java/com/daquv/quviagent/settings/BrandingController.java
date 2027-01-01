package com.daquv.quviagent.settings;

import java.io.IOException;
import java.time.Duration;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.DeploymentSettingsApi;

/** 제품의 이름과 모습을 내주는 면 — 로그인 화면도 그리므로 신원 없이 연다. 고치는 문은 {@link DeploymentSettingsController} 다. */
@RestController
class BrandingController {

    private static final String PATH = "/api/branding";

    private final Branding branding;
    private final DeploymentLanguage language;

    BrandingController(Branding branding, DeploymentLanguage language) {
        this.branding = branding;
        this.language = language;
    }

    @GetMapping(PATH)
    ResponseEntity<DeploymentSettingsApi.PublicBranding> view() {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new DeploymentSettingsApi.PublicBranding(branding.current(), language.get()));
    }

    @GetMapping(PATH + "/images/{name}")
    ResponseEntity<byte[]> image(@PathVariable("name") String name) throws IOException {
        // SVG 는 주소로 바로 열면 문서다 — 스크립트도 바깥 요청도 하지 못하게 가둔다.
        return branding.image(name).map(i -> ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(i.mediaType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox")
                .body(i.bytes())).orElseGet(() -> ResponseEntity.notFound().build());
    }
}
