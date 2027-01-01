package com.daquv.quviagent.apps;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 저장된 앱의 {@code manifest.json} — 번들은 해시로 불변이라 해시가 키면 비울 일이 없다. 번들은 크고 manifest 는 작아서 번들을 매번 읽지
 * 않으려는 것이다.
 *
 * <p>계약: 읽지 못한 것은 캐시에 두지 않는다 — 일시적인 실패가 다음 읽기까지 남지 않게. 읽지 못하면 던진다.
 */
@Component
class AppManifests {

    private static final int CACHE_MAX = 512;

    private final AppStore store;
    private final ObjectMapper json;
    private final Map<String, AppManifest> byBundle = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, AppManifest> eldest) {
            return size() > CACHE_MAX;
        }
    };

    AppManifests(AppStore store, ObjectMapper json) {
        this.store = store;
        this.json = json;
    }

    /** @return 번들에 manifest 가 없으면 빈 것 */
    Optional<AppManifest> of(String bundleHash) {
        synchronized (byBundle) {
            AppManifest cached = byBundle.get(bundleHash);
            if (cached != null) {
                return Optional.of(cached);
            }
        }
        Optional<AppManifest> read = store.bundleFiles(bundleHash).map(files -> files.get(Bundle.MANIFEST))
                .map(text -> AppManifest.parse(json, text.getBytes(StandardCharsets.UTF_8), null));
        read.ifPresent(manifest -> {
            synchronized (byBundle) {
                byBundle.put(bundleHash, manifest);
            }
        });
        return read;
    }
}
