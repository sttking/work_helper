package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import com.daquv.quviagent.contract.NativeApi.AppFile;
import com.daquv.quviagent.contract.NativeApi.AppVersions;
import com.daquv.quviagent.contract.NativeApi.Desktop;
import com.daquv.quviagent.contract.NativeApi.Phone;
import com.daquv.quviagent.nativeapp.Release.ReleaseFile;

import lombok.extern.slf4j.Slf4j;

/**
 * 데스크톱 앱과 휴대폰 앱의 가장 높은 릴리스와 설치 파일 — 출처가 GitHub 저장소든 디렉토리든 같다. 설치 파일은 이름이 아니라
 * 확장자로 고른다 — Windows 는 {@code .exe}, macOS 는 {@code .dmg}, Android 는 {@code .apk}(자동 갱신용 zip·yml·blockmap 은 내려받기 파일이 아니다).
 *
 * <p>출처에 닿지 못하면 마지막으로 읽은 답을 내고, 한 번도 읽지 못했으면 {@link IOException} 이다 — "릴리스 없음"과 "읽지 못함"은 다른 답이다.
 */
@Slf4j
public class NativeVersions {

    private static final Pattern VERSION = Pattern.compile("\\d{1,9}(\\.\\d{1,9})*");
    private static final Comparator<List<Integer>> ORDER = (a, b) -> {
        for (int i = 0; i < Math.max(a.size(), b.size()); i++) {
            int c = Integer.compare(i < a.size() ? a.get(i) : 0, i < b.size() ? b.get(i) : 0);
            if (c != 0) {
                return c;
            }
        }
        return 0;
    };

    private static final Map<String, String> FEED_INDEX = Map.of("win", "latest.yml", "mac", "latest-mac.yml");
    private static final Map<String, String> INSTALLER_EXTENSION = Map.of("windows", ".exe", "mac", ".dmg");
    private static final String ANDROID = "android";
    private static final String ANDROID_EXTENSION = ".apk";

    private final NativeAppSettings settings;
    private final ReleaseSource source;
    private final Clock clock;
    private List<Release> cached;
    private Instant readAt = Instant.MIN;

    NativeVersions(NativeAppSettings settings, ReleaseSource source, Clock clock) {
        this.settings = settings;
        this.source = source;
        this.clock = clock;
    }

    public synchronized AppVersions latest() throws IOException {
        if (!settings.configured()) {
            return new AppVersions(null, null, settings.pageInstead());
        }
        Phone phone = phone(list()).map(c -> new Phone(c.version(), appFile(installer(c.release().files(), ANDROID_EXTENSION)))).orElse(null);
        List<Candidate> found = candidates(list(), "");
        if (found.isEmpty()) {
            return new AppVersions(null, phone, null);
        }
        Candidate top = found.get(0);
        List<ReleaseFile> files = top.release().files();
        return new AppVersions(new Desktop(top.version(), appFile(installer(files, INSTALLER_EXTENSION.get("windows"))),
                appFile(installer(files, INSTALLER_EXTENSION.get("mac")))), phone, null);
    }

    /** 내려받기 화면의 설치 파일 — {@code latest()} 가 내놓는 것과 같은 릴리스·같은 파일이다. {@code platform} 은 windows·mac·android. */
    public synchronized Optional<ReleaseFile> installer(String platform) throws IOException {
        if (ANDROID.equals(platform) && settings.configured()) {
            return phone(list()).map(c -> installer(c.release().files(), ANDROID_EXTENSION));
        }
        String extension = INSTALLER_EXTENSION.get(platform);
        if (extension == null || !settings.configured()) {
            return Optional.empty();
        }
        List<Candidate> found = candidates(list(), "");
        return found.isEmpty() ? Optional.empty() : Optional.ofNullable(installer(found.get(0).release().files(), extension));
    }

    /**
     * 갱신 줄({@code win}·{@code mac})의 한 파일 — 그 줄의 색인({@code latest.yml}·{@code latest-mac.yml})을 가진 가장 높은 릴리스에서,
     * 그 릴리스의 파일만 준다. {@code android} 는 색인 없이 가장 높은 휴대폰 앱 릴리스의 설치 파일 하나다. GitHub 은 올린 이름의 공백을 점으로 바꾸므로 이름이 그대로 없으면 그렇게도 찾는다.
     */
    public synchronized Optional<ReleaseFile> feedAsset(String feed, String name) throws IOException {
        if (ANDROID.equals(feed)) {
            return installer(ANDROID).filter(f -> f.name().equals(name));
        }
        String index = FEED_INDEX.get(feed);
        if (index == null || !settings.configured()) {
            return Optional.empty();
        }
        for (Candidate c : candidates(list(), "")) {
            if (find(c.release().files(), index) == null) {
                continue;
            }
            ReleaseFile file = find(c.release().files(), name);
            return Optional.ofNullable(file != null ? file : find(c.release().files(), name.replace(' ', '.')));
        }
        return Optional.empty();
    }

    // 낡은 답이 빈 화면보다 낫다 — 출처가 닿지 않으면 마지막으로 읽은 목록을 쓰고, 다음 요청이 다시 읽어 본다.
    private List<Release> list() throws IOException {
        Instant now = clock.instant();
        if (cached != null && now.isBefore(readAt.plus(settings.cacheTtl()))) {
            return cached;
        }
        try {
            cached = source.releases();
            readAt = now;
        } catch (IOException | RuntimeException e) {
            if (cached == null) {
                throw e instanceof IOException io ? io : new IOException("release list unreadable", e);
            }
            log.warn("[native] release list not read, keeping the last answer: {}", e.getClass().getSimpleName());
        }
        return cached;
    }

    private record Candidate(List<Integer> number, String version, Release release) {
    }

    // 설치 파일이 없는 릴리스는 건너뛴다 — iOS 만 고친 릴리스가 Android 의 새 버전을 가리지 않는다.
    private static Optional<Candidate> phone(List<Release> releases) {
        return candidates(releases, Release.PHONE_TAG).stream().filter(c -> installer(c.release().files(), ANDROID_EXTENSION) != null).findFirst();
    }

    /** {@code prefix} 를 뗀 나머지가 올바른 버전인 릴리스를 높은 버전부터. */
    private static List<Candidate> candidates(List<Release> releases, String prefix) {
        List<Candidate> found = new ArrayList<>();
        for (Release release : releases) {
            String version = release.version().startsWith(prefix) ? release.version().substring(prefix.length()) : "";
            if (VERSION.matcher(version).matches()) {
                found.add(new Candidate(List.of(version.split("\\.")).stream().map(Integer::parseInt).toList(), version, release));
            }
        }
        found.sort((a, b) -> ORDER.compare(b.number(), a.number()));
        return found;
    }

    private static ReleaseFile find(List<ReleaseFile> files, String name) {
        return files.stream().filter(f -> name.equals(f.name())).findFirst().orElse(null);
    }

    private static ReleaseFile installer(List<ReleaseFile> files, String extension) {
        return files.stream().filter(f -> f.name().toLowerCase(Locale.ROOT).endsWith(extension) && f.size() > 0).findFirst().orElse(null);
    }

    private static AppFile appFile(ReleaseFile file) {
        return file == null ? null : new AppFile(file.name(), file.size());
    }
}
