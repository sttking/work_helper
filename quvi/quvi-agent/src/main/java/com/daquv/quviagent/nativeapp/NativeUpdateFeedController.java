package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.contract.NativeApi.Phone;
import com.daquv.quviagent.issuer.AuthCookies;
import com.daquv.quviagent.nativeapp.Release.ReleaseFile;
import com.daquv.quviagent.support.JsonMappers;

import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

/**
 * {@code GET /native/update/{win|mac|android}/{file}} — 앱이 스스로 갱신할 때 읽는 파일(색인과 그 릴리스의 설치 파일)을 출처에서 그대로
 * 중계한다. 앱은 출처에 직접 가지 않고 이 서버만 거친다. 앱은 화면이 아니라 로그인 세션 쿠키를 직접 들고 오므로 토큰이 아니라 그 쿠키로 사람을 알아본다.
 *
 * <p>휴대폰 앱의 릴리스에는 색인 파일이 없다 — {@code android/latest.json} 은 {@code /native/versions} 의 {@code phone} 과 같은 답이다.
 *
 * <p>계약: 세션의 시각을 밀지 않는다(앱이 몇 분마다 묻는다고 쉬는 한도가 늦춰지면 안 된다). quring-web 은 이 경로로만 이 쿠키를 넘긴다.
 */
@Slf4j
@RestController
class NativeUpdateFeedController {

    static final String PATH = "/native/update/{feed}/{file}";
    private static final String PHONE_INDEX = "latest.json";
    private static final int INDEX_MAX_BYTES = 64 * 1024;

    private final LoginSessions sessions;
    private final Accounts accounts;
    private final NativeVersions versions;
    private final AssetOpener assets;
    // 줄마다 마지막으로 읽은 색인 하나 — 켜진 앱이 모두 몇 분마다 읽으므로, 그때마다 출처에 물으면 출처의 호출 한도를 쓴다.
    private final Map<String, Index> indexes = new ConcurrentHashMap<>();

    private record Index(String handle, byte[] body) {
    }

    NativeUpdateFeedController(LoginSessions sessions, Accounts accounts, NativeVersions versions, AssetOpener assets) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.versions = versions;
        this.assets = assets;
    }

    @GetMapping(PATH)
    void read(@PathVariable("feed") String feed, @PathVariable("file") String file,
              @CookieValue(value = AuthCookies.LOGIN, required = false) String login,
              @RequestHeader(value = HttpHeaders.RANGE, required = false) String range, HttpServletResponse response)
            throws IOException {
        Optional<String> person = sessions.peek(login).filter(id -> accounts.usable(id).isPresent());
        if (person.isEmpty()) {
            NativeFiles.error(response, HttpStatus.UNAUTHORIZED, "auth.required", "sign in first", false);
            return;
        }
        Optional<ReleaseFile> asset;
        try {
            if ("android".equals(feed) && PHONE_INDEX.equals(file)) {
                phoneIndex(versions.latest().phone(), response);
                return;
            }
            asset = versions.feedAsset(feed, file);
        } catch (IOException e) {
            log.warn("[native] release list not read: {}", e.getMessage());
            NativeFiles.error(response, HttpStatus.BAD_GATEWAY, "native.releasesUnavailable", "the release source could not be read", true);
            return;
        }
        if (asset.isEmpty()) {
            NativeFiles.error(response, HttpStatus.NOT_FOUND, "native.fileNotFound", "no such file in the latest release", false);
            return;
        }
        byte[] index = range == null ? index(feed, asset.get()) : null;
        if (index != null) {
            NativeFiles.send(index, asset.get(), response);
            return;
        }
        NativeFiles.relay(assets, asset.get(), range, false, response);
    }

    /** 색인이 아니거나, 출처의 파일이 바뀔 수 있거나, 지금 읽지 못하면 null — 그때는 그대로 중계한다. */
    private byte[] index(String feed, ReleaseFile file) {
        if (!file.name().endsWith(".yml") || file.size() > INDEX_MAX_BYTES || !assets.immutable()) {
            return null;
        }
        Index kept = indexes.get(feed);
        if (kept != null && kept.handle().equals(file.handle())) {
            return kept.body();
        }
        try (AssetOpener.Opened opened = assets.open(file.handle(), null)) {
            byte[] body = opened.status() == 200 ? opened.body().readNBytes(INDEX_MAX_BYTES + 1) : new byte[0];
            if (body.length != file.size()) {
                return null;
            }
            indexes.put(feed, new Index(file.handle(), body));
            return body;
        } catch (IOException e) {
            return null;
        }
    }

    private static void phoneIndex(Phone phone, HttpServletResponse response) throws IOException {
        if (phone == null) {
            NativeFiles.error(response, HttpStatus.NOT_FOUND, "native.fileNotFound", "no phone app is released", false);
            return;
        }
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        JsonMappers.DEFAULT.writeValue(response.getOutputStream(), phone);
    }
}
