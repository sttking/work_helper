package com.daquv.quviagent.nativeapp;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import com.daquv.quviagent.llm.egress.EgressHttpClient;

import lombok.extern.slf4j.Slf4j;

/** 데스크톱 앱 내려받기 화면과 앱의 갱신이 읽는 릴리스 — 출처 저장소가 없어도 서고, 화면이 "아직 릴리스가 없다"고 말한다. */
@Slf4j
@Configuration
class NativeAppConfig {

    private static final long CONNECT_TIMEOUT_MS = 5_000L;

    @Bean
    NativeAppSettings nativeAppSettings(Environment env) {
        NativeAppSettings settings = NativeAppSettings.read(env);
        if (settings.pageInstead() != null) {
            log.info("[native] no release source: the desktop app screen sends people to the release page, and installed apps do not update through this server");
        } else if (!settings.configured()) {
            log.info("[native] no release source (quvi.agent.native.directory or release-repo): the desktop app screen says nothing is released");
        } else if (!settings.releasePage().isEmpty()) {
            log.info("[native] a release source is named, so the release page is not used");
        }
        if (settings.fromDirectory()) {
            log.info("[native] releases are read from a directory of this server");
        }
        return settings;
    }

    // 디렉토리가 적혀 있으면 그것이 출처고, 아니면 GitHub 저장소다.
    @Bean
    ReleaseStore releaseStore(NativeAppSettings settings) {
        return settings.fromDirectory() ? new DirectoryReleaseSource(settings)
                : new GithubReleaseSource(new EgressHttpClient(CONNECT_TIMEOUT_MS), settings);
    }

    @Bean
    NativeVersions nativeVersions(NativeAppSettings settings, ReleaseStore store) {
        return new NativeVersions(settings, store, Clock.systemUTC());
    }
}
