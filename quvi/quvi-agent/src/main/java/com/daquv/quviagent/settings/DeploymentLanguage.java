package com.daquv.quviagent.settings;

import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.words.Words;

/**
 * 배포의 화면 언어 — 언어를 고르지 않은 사람과 로그인 전 화면이 따른다. 신원 토큰의 {@code locale} 은 표시용이라 이 기본의
 * 힌트로도 쓰지 않는다.
 */
@Slf4j
@Component
public class DeploymentLanguage {

    static final String FALLBACK = Words.UNSET;

    private final String language;

    public DeploymentLanguage(@Value("${quvi.agent.default-language:" + FALLBACK + "}") String configured) {
        String normalized = configured == null ? "" : configured.strip().toLowerCase(Locale.ROOT);
        // 잘못 적은 값으로 기동을 막지 않는다 — 화면은 어느 언어로든 뜨는 편이 낫다. 버린 사실은 기동 log 에 남긴다.
        if (UserSettingService.LANGUAGES.contains(normalized)) {
            this.language = normalized;
        } else {
            log.warn("quvi.agent.default-language is not one of {}; using {}", UserSettingService.LANGUAGES, FALLBACK);
            this.language = FALLBACK;
        }
    }

    public String get() {
        return language;
    }
}
