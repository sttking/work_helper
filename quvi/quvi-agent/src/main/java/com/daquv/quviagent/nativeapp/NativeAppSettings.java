package com.daquv.quviagent.nativeapp;

import java.net.URI;
import java.time.Duration;

import org.springframework.core.env.Environment;

/**
 * 데스크톱 앱 릴리스의 출처({@code quvi.agent.native.*}) — 서버의 디렉토리 또는 GitHub 저장소. 둘 다 비면 출처가 없는 것이고 화면은
 * "아직 릴리스가 없다"고 말한다 — 어느 저장소도 코드에 박혀 있지 않다. 디렉토리가 있으면 그것이 출처다. 출처 대신 릴리스 페이지
 * 주소만 적은 배포는 서버가 아무것도 읽지 않고 화면이 그 페이지로 보낸다. 형식이 틀린 페이지 주소는 기동을 멈춘다.
 *
 * @param releaseRepo {@code owner/name} 형태의 GitHub 저장소 — 앱 릴리스가 올라오는 곳
 * @param tagPrefix   앱 릴리스의 태그 앞부분 — 나머지가 버전이다. 같은 저장소의 다른 릴리스는 이 앞부분이 달라 걸러진다
 * @param token       비공개 저장소를 읽을 때만 — 읽기 전용 토큰. 비면 익명으로 읽는다
 * @param cacheTtl    GitHub 의 익명 호출 한도를 아끼려고 한 답을 두는 시간
 * @param directory   릴리스를 담은 서버의 디렉토리 — 안의 폴더 하나가 릴리스 하나고 폴더 이름이 버전이다. 인터넷이 없는 배포의 출처다
 * @param githubApi   GitHub 의 API 주소 — GitHub Enterprise 면 그 서버의 것. 비면 api.github.com
 * @param releasePage 사람이 브라우저로 여는 릴리스 페이지({@code https://} 주소) — 출처가 없을 때만 쓴다. 비면 없다
 */
public record NativeAppSettings(String releaseRepo, String tagPrefix, String token, Duration cacheTtl, String directory,
        String githubApi, String releasePage) {

    public static final String DEFAULT_TAG_PREFIX = "native-v";
    public static final String DEFAULT_GITHUB_API = "https://api.github.com";

    public NativeAppSettings {
        releaseRepo = releaseRepo == null ? "" : releaseRepo.trim();
        tagPrefix = tagPrefix == null || tagPrefix.isBlank() ? DEFAULT_TAG_PREFIX : tagPrefix.trim();
        token = token == null ? "" : token.trim();
        cacheTtl = cacheTtl == null || cacheTtl.isNegative() ? Duration.ofMinutes(5) : cacheTtl;
        directory = directory == null ? "" : directory.trim();
        githubApi = githubApi == null || githubApi.isBlank() ? DEFAULT_GITHUB_API : githubApi.trim().replaceAll("/+$", "");
        releasePage = validatePage(releasePage);
    }

    /** GitHub 저장소가 출처인 설정. */
    public NativeAppSettings(String releaseRepo, String tagPrefix, String token, Duration cacheTtl) {
        this(releaseRepo, tagPrefix, token, cacheTtl, null, null, null);
    }

    public NativeAppSettings(String releaseRepo, String tagPrefix, String token, Duration cacheTtl, String directory,
                             String githubApi) {
        this(releaseRepo, tagPrefix, token, cacheTtl, directory, githubApi, null);
    }

    public static NativeAppSettings read(Environment env) {
        String prefix = "quvi.agent.native.";
        return new NativeAppSettings(env.getProperty(prefix + "release-repo", ""),
                env.getProperty(prefix + "tag-prefix", DEFAULT_TAG_PREFIX), env.getProperty(prefix + "release-token", ""),
                Duration.ofMinutes(env.getProperty(prefix + "cache-minutes", Long.class, 5L)),
                env.getProperty(prefix + "directory", ""), env.getProperty(prefix + "github-api", ""),
                env.getProperty(prefix + "release-page", ""));
    }

    /** 디렉토리가 적혀 있다. */
    public boolean fromDirectory() {
        return !directory.isEmpty();
    }

    /** 디렉토리가 있거나 저장소가 {@code owner/name} 한 쌍으로 적혀 있다 — 아니면 출처가 없는 것으로 본다. */
    public boolean configured() {
        return fromDirectory() || releaseRepo.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+");
    }

    /** 화면이 보낼 릴리스 페이지 — 페이지가 적혀 있고 출처는 없을 때만, 아니면 null. 출처가 있으면 출처가 이긴다. */
    public String pageInstead() {
        return configured() || releasePage.isEmpty() ? null : releasePage;
    }

    // 화면이 새 탭으로 여는 주소라 https 의 절대 주소만 받는다 — 거르기 조건(?q=)은 페이지의 일부라 둔다.
    private static String validatePage(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.trim();
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("quvi.agent.native.release-page must be a plain https:// URL: " + raw, e);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isBlank()
                || uri.getUserInfo() != null || uri.getFragment() != null) {
            throw new IllegalStateException(
                    "quvi.agent.native.release-page must be a plain https:// URL without credentials or fragment: " + raw);
        }
        return trimmed;
    }

    // 토큰을 로그에 싣지 않는다.
    @Override
    public String toString() {
        return "NativeAppSettings[releaseRepo=" + releaseRepo + ", directory=" + directory + ", githubApi=" + githubApi
                + ", releasePage=" + releasePage + ", tagPrefix=" + tagPrefix + ", token=" + (token.isEmpty() ? "none" : "set") + "]";
    }
}
