package com.daquv.quvi.i18n;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * 배포의 화면 언어 — 언어를 고르지 않은 사람, 로그인 전 화면, 사람 없는 호출(MCP·API 직접 호출)이 따른다.
 *
 * <p>표준 prompt 의 언어({@code quvi.seed.prompt-language})와 합치지 않는다 — 화면은 한국어, prompt 는 영어인 배포가 있다.
 */
@Slf4j
@Component
public class DeploymentUiLanguage {

    private final UiLanguage language;

    // 옛 이름 QUVI_DEFAULT_UI_LANGUAGE 는 web_quvi 가 읽던 값이다 — 배포 서버 .env 를 고치지 않아도 그 값이 이어진다.
    public DeploymentUiLanguage(@Value("${quvi.ui-language:${QUVI_DEFAULT_UI_LANGUAGE:ko}}") String configured) {
        // 잘못 적은 값으로 기동을 막지 않는다 — 화면은 어느 언어로든 뜨는 편이 낫다.
        // 다만 이 값은 배포 서버 .env 에 살아 repo 에서 안 보이므로, 버린 사실은 기동 log 에 남긴다.
        this.language = UiLanguage.of(configured).orElseGet(() -> {
            log.warn("quvi.ui-language='{}' 는 알 수 없는 값이라 {} 로 띄운다 (허용: {})", configured, UiLanguage.KO.code(),
                    Arrays.stream(UiLanguage.values()).map(UiLanguage::code).collect(Collectors.joining(", ")));
            return UiLanguage.KO;
        });
    }

    public UiLanguage get() {
        return language;
    }

    /** 그 사람에게 걸리는 언어 — 고른 값, 없거나 알 수 없는 값이면 배포 언어. */
    public UiLanguage appliedTo(String chosen) {
        return UiLanguage.of(chosen).orElse(language);
    }
}
