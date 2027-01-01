package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 셰이핑 엔진 호출이 예외로 실패해도 그 예외의 클래스명·메시지는 응답에 실리지 않고 고정 문구만 나간다.
 */
class AccessRuleShapingFailureResponseTest {

    @Test
    void 엔진_예외의_클래스명과_메시지는_응답_오류에_실리지_않는다() {
        Exception leak = new IllegalStateException("manifest 를 읽지 못했습니다: /var/quvi/manifest/internal.json");

        ShapeResult result = SemanticAccessRuleService.engineFailure("SELECT 1", leak);

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getError())
                .isEqualTo("셰이핑 엔진 호출에 실패했습니다.")
                .doesNotContain("IllegalStateException")
                .doesNotContain("/var/quvi");
    }
}
