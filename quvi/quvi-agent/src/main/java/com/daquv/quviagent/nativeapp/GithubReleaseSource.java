package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.egress.EgressHttpClient;
import com.daquv.quviagent.llm.egress.EgressTarget;
import com.daquv.quviagent.nativeapp.Release.ReleaseFile;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/** GitHub 의 릴리스 API 로 읽는다 — 한 쪽(100개)이면 가장 높은 버전을 고르기에 충분하다. */
class GithubReleaseSource implements ReleaseStore {

    private static final long TIMEOUT_MS = 15_000L;
    private static final String[] PASSED_BACK = {"content-length", "content-range", "accept-ranges", "etag", "last-modified"};

    private final EgressHttpClient egress;
    private final NativeAppSettings settings;
    private final String api;
    // 기본 주소가 아니면 배포가 이름 붙인 GitHub Enterprise 다 — 고객 인프라 안의 endpoint 로 친다(사설 CA 의 검증 skip 플래그가 닿는다).
    private final EgressTarget target;

    GithubReleaseSource(EgressHttpClient egress, NativeAppSettings settings) {
        this(egress, settings, settings.githubApi());
    }

    // 시험이 GitHub 대신 로컬 서버를 가리킨다.
    GithubReleaseSource(EgressHttpClient egress, NativeAppSettings settings, String api) {
        this.egress = egress;
        this.settings = settings;
        this.api = api;
        this.target = NativeAppSettings.DEFAULT_GITHUB_API.equals(api) ? EgressTarget.PUBLIC : EgressTarget.CUSTOMER_BOUNDARY;
    }

    @Override
    public List<Release> releases() throws IOException {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/vnd.github+json");
        headers.put("User-Agent", "quring-native-versions");
        if (!settings.token().isEmpty()) {
            headers.put("Authorization", "Bearer " + settings.token());
        }
        return parse(JsonMappers.DEFAULT.readTree(egress.getJson(target,
                api + "/repos/" + settings.releaseRepo() + "/releases?per_page=100", headers, TIMEOUT_MS)), settings.tagPrefix());
    }

    /** 초안·사전 릴리스와 두 앱의 것이 아닌 태그는 뺀다. 목록이 아닌 답(모르는 저장소의 오류 객체)은 {@link IOException} 이다. */
    static List<Release> parse(JsonNode releases, String tagPrefix) throws IOException {
        if (!releases.isArray()) {
            throw new IOException("release source did not answer a list");
        }
        List<Release> found = new ArrayList<>();
        for (JsonNode release : releases) {
            String tag = release.path("tag_name").asText("");
            boolean phone = tag.startsWith(Release.PHONE_TAG);
            if (release.path("draft").asBoolean(false) || release.path("prerelease").asBoolean(false)
                    || !phone && !tag.startsWith(tagPrefix)) {
                continue;
            }
            List<ReleaseFile> files = new ArrayList<>();
            for (JsonNode asset : release.path("assets")) {
                files.add(new ReleaseFile(asset.path("id").asText(), asset.path("name").asText(""), asset.path("size").asLong(0)));
            }
            found.add(new Release(phone ? tag : tag.substring(tagPrefix.length()), files));
        }
        return found;
    }

    /**
     * 에셋의 바이트 — 비공개 저장소는 API 주소가 저장소의 서명된 주소로 넘겨 준다. 그 주소는 토큰 없이 한 번만 따라간다(토큰이
     * 저장소 호스트로 가지 않는다).
     */
    @Override
    public Opened open(String assetId, String range) throws IOException {
        return parts(assetId).open(range);
    }

    /** 올린 파일을 바꾸면 id 가 바뀐다. */
    @Override
    public boolean immutable() {
        return true;
    }

    /** 저장소의 서명된 주소를 한 번 받아 이어 쓴다. 그 주소가 끝났으면 다시 받는다. */
    @Override
    public PartOpener parts(String assetId) {
        return new PartOpener() {
            private String location;

            @Override
            public Opened open(String range) throws IOException {
                if (location != null) {
                    HttpResponse<InputStream> again = egress.sendStreaming(target, "GET", location, null, headers(range));
                    if (again.statusCode() / 100 == 2) {
                        return opened(again);
                    }
                    again.body().close();
                }
                HttpResponse<InputStream> answer = ask(assetId, range);
                if (answer.statusCode() / 100 == 3) {
                    String given = answer.headers().firstValue("Location").orElse("");
                    answer.body().close();
                    if (!given.startsWith("https://") && !given.startsWith("http://")) {
                        throw new IOException("release asset redirect has no usable address");
                    }
                    location = given;
                    answer = egress.sendStreaming(target, "GET", location, null, headers(range));
                }
                return opened(answer);
            }
        };
    }

    private static Map<String, String> headers(String range) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/octet-stream");
        headers.put("User-Agent", "quring-native-update");
        if (range != null) {
            headers.put("Range", range);
        }
        return headers;
    }

    private HttpResponse<InputStream> ask(String assetId, String range) throws IOException {
        Map<String, String> headers = headers(range);
        if (!settings.token().isEmpty()) {
            headers.put("Authorization", "Bearer " + settings.token());
        }
        return egress.sendStreaming(target, "GET",
                api + "/repos/" + settings.releaseRepo() + "/releases/assets/" + assetId, null, headers);
    }

    private static Opened opened(HttpResponse<InputStream> answer) {
        Map<String, String> passed = new LinkedHashMap<>();
        for (String name : PASSED_BACK) {
            answer.headers().firstValue(name).ifPresent(v -> passed.put(name, v));
        }
        return new Opened(answer.statusCode(), passed, answer.body());
    }
}
