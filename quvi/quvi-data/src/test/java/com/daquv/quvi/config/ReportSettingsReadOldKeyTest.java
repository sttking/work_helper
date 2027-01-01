package com.daquv.quvi.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 보고서 설정의 key 는 {@code quvi.report.*} 이고, 배포가 옛 이름 {@code quvi.custom-report.*}
 * 로 넣어 둔 값도 그 자리에서 계속 읽힌다. 새 key 를 넣은 배포는 옛 key 보다 새 key 가 이긴다.
 */
class ReportSettingsReadOldKeyTest {

    private static PropertySourcesPropertyResolver resolver(Map<String, Object> deployment) throws IOException {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addLast(new MapPropertySource("deployment", deployment));
        // yml 만 본다 — 빌드 머신의 QUVI_REPORT_* 가 결과를 정하면 안 된다.
        for (PropertySource<?> source : new YamlPropertySourceLoader()
                .load("application", new FileSystemResource("src/main/resources/application.yml"))) {
            sources.addLast(source);
        }
        return new PropertySourcesPropertyResolver(sources);
    }

    @Test
    void leftUnsetKeepsTheDefault() throws IOException {
        PropertySourcesPropertyResolver r = resolver(Map.of());

        assertThat(r.getProperty("quvi.report.inline-row-limit")).isEqualTo("10000");
        assertThat(r.getProperty("quvi.report.auto-refresh.pool-size")).isEqualTo("2");
        assertThat(r.getProperty("quvi.report.versions-to-keep")).isEqualTo("20");
    }

    @Test
    void oldKeyStillReachesTheValue() throws IOException {
        PropertySourcesPropertyResolver r = resolver(Map.of(
                "quvi.custom-report.inline-row-limit", "500",
                "quvi.custom-report.auto-refresh.pool-size", "4",
                "quvi.custom-report.versions-to-keep", "7"));

        assertThat(r.getProperty("quvi.report.inline-row-limit")).isEqualTo("500");
        assertThat(r.getProperty("quvi.report.auto-refresh.pool-size")).isEqualTo("4");
        assertThat(r.getProperty("quvi.report.versions-to-keep")).isEqualTo("7");
    }

    @Test
    void newKeyBeatsOldKey() throws IOException {
        PropertySourcesPropertyResolver r = resolver(Map.of(
                "quvi.report.inline-row-limit", "900",
                "quvi.custom-report.inline-row-limit", "500"));

        assertThat(r.getProperty("quvi.report.inline-row-limit")).isEqualTo("900");
    }
}
