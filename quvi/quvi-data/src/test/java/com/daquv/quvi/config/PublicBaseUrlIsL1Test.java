package com.daquv.quvi.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 외부에서 닿는 공개 주소 {@code quvi.public-base-url} 은 배포 topology 의 사실이라 L1 이다. 기본값
 * (localhost)으로도 기동하므로, 기동 로그의 설정 표면에 해석된 값과 기본값 여부가 서야 빠뜨린 배포가 드러난다.
 */
class PublicBaseUrlIsL1Test {

    @Test
    void publicBaseUrlIsDeclaredL1() {
        assertThat(ConfigSurface.L1).extracting(ConfigSurface.Key::name).contains("quvi.public-base-url");
    }
}
