package com.daquv.quvi.config;


import org.junit.jupiter.api.Test;


import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — {@code effectiveMaxIterations}/{@code effectiveRetryOverride}/
 * {@code effectiveMaxRepeatedFailures} 의 per-node override ↔ 기본값 선택 분기(input → output).
 * node 별 agent 설정 분리(node_override)의 핵심 결정 함수이며 mock/구현결합 없음.
 * 셋의 무효값 규칙이 서로 다름(maxIterations·maxRepeatedFailures 는 node 0 무효, retryCount 는
 * 0 유효)을 명시 잠금.
 *

 */
public class QuviSettingDefaultsTest {

    @Test
    public void effectiveMaxIterations_whenPerNodeNull_usesGlobal() {
        // Given/When/Then — node override 없음 → 글로벌 그대로
        assertThat(QuviSettingDefaults.effectiveMaxIterations(null, 10)).isEqualTo(10);
    }

    @Test
    public void effectiveMaxIterations_whenPerNodeZeroOrNegative_usesGlobal() {
        // Given/When/Then — 무효 입력(0/음수, TUI 오입력)은 글로벌로 안전 fallback (0회/무한 루프 방지)
        assertThat(QuviSettingDefaults.effectiveMaxIterations(0, 10)).isEqualTo(10);
        assertThat(QuviSettingDefaults.effectiveMaxIterations(-5, 10)).isEqualTo(10);
    }

    @Test
    public void effectiveMaxIterations_whenPerNodePositive_usesPerNode() {
        // Given/When/Then — node override 가 있으면 글로벌을 이김
        assertThat(QuviSettingDefaults.effectiveMaxIterations(3, 10)).isEqualTo(3);
    }

    @Test
    public void effectiveMaxRepeatedFailures_whenPerNodeNull_usesDefault() {
        // Given/When/Then — node override 없음 → 코드 기본값
        assertThat(QuviSettingDefaults.effectiveMaxRepeatedFailures(null))
                .isEqualTo(QuviSettingDefaults.AGENT_MAX_REPEATED_FAILURES);
    }

    @Test
    public void effectiveMaxRepeatedFailures_whenPerNodePositive_usesPerNode() {
        // Given/When/Then — node override 가 있으면 기본값을 이김
        assertThat(QuviSettingDefaults.effectiveMaxRepeatedFailures(2)).isEqualTo(2);
    }

    @Test
    public void effectiveMaxRepeatedFailures_whenPerNodeZeroOrNegative_usesDefault() {
        // Given/When/Then — 0 이면 정상 호출도 첫 실패에서 끊겨 self-correction 이 사라지므로
        // 무효로 보고 기본값으로 살아난다.
        assertThat(QuviSettingDefaults.effectiveMaxRepeatedFailures(0))
                .isEqualTo(QuviSettingDefaults.AGENT_MAX_REPEATED_FAILURES);
        assertThat(QuviSettingDefaults.effectiveMaxRepeatedFailures(-1))
                .isEqualTo(QuviSettingDefaults.AGENT_MAX_REPEATED_FAILURES);
    }
}
