package com.daquv.quviagent.apps;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import lombok.extern.slf4j.Slf4j;

/**
 * 제품 jar 안의 공유 {@code _kit/} — 저장소 루트 {@code apps/_kit} 을 빌드가 넣은 것이고, quring-web 이 제 앱 번들마다 넣는 것과 같은
 * 파일이다. 경로는 {@code _kit/} 아래 기준이다.
 */
@Slf4j
final class AppKit {

    private static final String ROOT = "classpath*:apps/" + Bundle.KIT_DIR + "/";

    private AppKit() {
    }

    /** @return 읽지 못했으면 빈 map — 쓰는 쪽이 필요한 파일이 있는지 본다 */
    static Map<String, byte[]> files() {
        return Holder.FILES;
    }

    private static final class Holder {
        static final Map<String, byte[]> FILES = read();
    }

    private static Map<String, byte[]> read() {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Map<String, byte[]> out = new TreeMap<>();
        try {
            List<String> roots = new ArrayList<>();
            for (Resource root : resolver.getResources(ROOT)) {
                String url = root.getURL().toString();
                roots.add(url.endsWith("/") ? url : url + "/");
            }
            for (Resource resource : resolver.getResources(ROOT + "**")) {
                String url = resource.getURL().toString();
                if (!resource.isReadable() || url.endsWith("/")) {
                    continue;
                }
                String root = roots.stream().filter(url::startsWith).findFirst().orElse(null);
                if (root == null) {
                    continue;
                }
                try (InputStream in = resource.getInputStream()) {
                    out.put(url.substring(root.length()), in.readAllBytes());
                }
            }
        } catch (IOException e) {
            log.warn("the shared {}/ could not be read from the classpath: {}", Bundle.KIT_DIR, e.toString());
            return Map.of();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(out));
    }
}
