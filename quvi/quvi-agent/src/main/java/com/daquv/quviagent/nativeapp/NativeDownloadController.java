package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.util.Optional;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.nativeapp.Release.ReleaseFile;

import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

/**
 * {@code GET /native/download/{windows|mac|android}} — 내려받기 화면의 설치 파일. 목록({@code /native/versions})이 보여 준 것과 같은 릴리스의
 * 같은 파일이고, 사람은 출처에 가지 않고 이 서버에서 받는다. 로그인한 사람이면 누구나 받는다.
 */
@Slf4j
@RestController
class NativeDownloadController {

    static final String PATH = "/native/download/{platform}";

    private final IdentityVerifier identity;
    private final NativeVersions versions;
    private final AssetOpener assets;

    NativeDownloadController(IdentityVerifier identity, NativeVersions versions, AssetOpener assets) {
        this.identity = identity;
        this.versions = versions;
        this.assets = assets;
    }

    @GetMapping(PATH)
    void read(@PathVariable("platform") String platform,
              @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
              @RequestHeader(value = HttpHeaders.RANGE, required = false) String range, HttpServletResponse response) throws IOException {
        if (identity.verify(auth).isEmpty()) {
            NativeFiles.error(response, HttpStatus.UNAUTHORIZED, "auth.required", "identity token required", false);
            return;
        }
        Optional<ReleaseFile> installer;
        try {
            installer = versions.installer(platform);
        } catch (IOException e) {
            log.warn("[native] release list not read: {}", e.getMessage());
            NativeFiles.error(response, HttpStatus.BAD_GATEWAY, "native.releasesUnavailable", "the release source could not be read", true);
            return;
        }
        if (installer.isEmpty()) {
            NativeFiles.error(response, HttpStatus.NOT_FOUND, "native.fileNotFound", "no installer in the latest release", false);
            return;
        }
        NativeFiles.relay(assets, installer.get(), range, true, response);
    }
}
