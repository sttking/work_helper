package com.daquv.quvi.config.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * Purpose: invariant — 배포 서버의 .env 가 Eval 로 바뀌기 전의 이름(QUVI_AGENT_TEST_*·app.agent-test.*)을 그대로 쥐고 있어도 그 값이
 * app.eval.* 로 읽힌다. 새 이름으로 준 값이 있으면 그쪽이 이기고, 아무것도 주지 않았으면 환경에 아무것도 얹지 않는다.
 *
 * Rule: TI-A104
 */
class FormerEvalConfigKeysTest {

    private static StandardEnvironment environment(Map<String, Object> env, Map<String, Object> props) {
        StandardEnvironment e = new StandardEnvironment();
        e.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, env));
        e.getPropertySources().replace(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME,
                new MapPropertySource(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME, props));
        return e;
    }

    private static StandardEnvironment run(Map<String, Object> env, Map<String, Object> props) {
        StandardEnvironment e = environment(env, props);
        new FormerEvalConfigKeys().postProcessEnvironment(e, null);
        return e;
    }

    @Test
    void aFormerEnvNameOrPropertyKeyIsReadAsTheCurrentKey() {
        StandardEnvironment e = run(
                Map.of("QUVI_AGENT_TEST_SPILL_DIR", "/app/agent-test-spill", "QUVI_AGENT_TEST_IN_HEAP_CELLS", "1000"),
                Map.of("app.agent-test.detail-max-rows", "300"));

        assertThat(e.getProperty("app.eval.compare.spill-dir")).isEqualTo("/app/agent-test-spill");
        assertThat(e.getProperty("app.eval.compare.in-heap-cells")).isEqualTo("1000");
        assertThat(e.getProperty("app.eval.detail-max-rows")).isEqualTo("300");
    }

    @Test
    void aCurrentNameGivenOnTheSameServerWins() {
        StandardEnvironment byEnv = run(
                Map.of("QUVI_AGENT_TEST_SPILL_DIR", "/old", "QUVI_EVAL_SPILL_DIR", "/new"), Map.of());
        StandardEnvironment byProperty = run(
                Map.of("QUVI_AGENT_TEST_MAX_SPILL_SIZE", "1GB"), Map.of("app.eval.compare.max-spill-size", "9GB"));

        assertThat(byEnv.getPropertySources().contains(FormerEvalConfigKeys.SOURCE_NAME)).isFalse();
        assertThat(byProperty.getProperty("app.eval.compare.max-spill-size")).isEqualTo("9GB");
    }

    @Test
    void nothingIsAddedWhenNoFormerNameIsGiven() {
        StandardEnvironment e = run(Map.of("QUVI_EVAL_SPILL_DIR", "/new"), Map.of());

        assertThat(e.getPropertySources().contains(FormerEvalConfigKeys.SOURCE_NAME)).isFalse();
    }
}
