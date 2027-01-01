package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** refactor-safety — 배포 기본 언어는 en·ko 만 받고, 알 수 없는 값으로 기동을 막지 않고 ko 로 뜬다. */
class DeploymentLanguageTest {

    @Test
    void takesTheConfiguredLanguage() {
        assertThat(new DeploymentLanguage("en").get()).isEqualTo("en");
        assertThat(new DeploymentLanguage(" KO ").get()).isEqualTo("ko");
    }

    @Test
    void anUnknownOrEmptyValueFallsBackToKorean() {
        assertThat(new DeploymentLanguage("fr").get()).isEqualTo("ko");
        assertThat(new DeploymentLanguage("").get()).isEqualTo("ko");
        assertThat(new DeploymentLanguage(null).get()).isEqualTo("ko");
    }
}
