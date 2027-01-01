package com.daquv.quvi.config.bootstrap;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;

/**
 * Agent Test 시절의 설정 이름(env var·JVM 옵션·{@code app.agent-test.*})을 {@code app.eval.*} 로 읽는다. 배포 서버의 {@code .env}·
 * compose 는 이 repository 가 고치지 못해 옛 이름을 그대로 쥔다 — 새 이름이 같은 자리에 없을 때만 옛 값이 새 키에 실린다.
 *
 * <p>yml 에 선언된 키라 코드 기본값과 yml 기본값이 같아야 한다(ConfigBindingPolicyTest) — 그래서 별칭을 placeholder 안에 겹쳐 쓰지
 * 않고 여기서 환경에 얹는다. yml 보다 앞서고, 시스템 환경·시스템 속성에 새 이름이 있으면 그쪽이 이긴다.
 */
public class FormerEvalConfigKeys implements EnvironmentPostProcessor, Ordered {

    static final String SOURCE_NAME = "formerEvalConfigKeys";

    /** {옛 env 이름 → 새 키}. */
    static final Map<String, String> FORMER_ENV = Map.of(
            "QUVI_AGENT_TEST_SPILL_DIR", "app.eval.compare.spill-dir",
            "QUVI_AGENT_TEST_IN_HEAP_CELLS", "app.eval.compare.in-heap-cells",
            "QUVI_AGENT_TEST_MAX_SPILL_SIZE", "app.eval.compare.max-spill-size",
            "QUVI_AGENT_TEST_RUN_SETTINGS_SNAPSHOT_ENABLED", "app.eval.run-settings-snapshot.enabled");

    /** {새 env 이름 → 새 키} — 새 이름으로 준 값이 옛 이름보다 앞선다. */
    static final Map<String, String> CURRENT_ENV = Map.of(
            "QUVI_EVAL_SPILL_DIR", "app.eval.compare.spill-dir",
            "QUVI_EVAL_IN_HEAP_CELLS", "app.eval.compare.in-heap-cells",
            "QUVI_EVAL_MAX_SPILL_SIZE", "app.eval.compare.max-spill-size",
            "QUVI_EVAL_RUN_SETTINGS_SNAPSHOT_ENABLED", "app.eval.run-settings-snapshot.enabled");

    /** {옛 속성 키 → 새 키}. */
    static final Map<String, String> FORMER_KEYS = Map.of(
            "app.agent-test.compare.spill-dir", "app.eval.compare.spill-dir",
            "app.agent-test.compare.in-heap-cells", "app.eval.compare.in-heap-cells",
            "app.agent-test.compare.max-spill-size", "app.eval.compare.max-spill-size",
            "app.agent-test.run-settings-snapshot.enabled", "app.eval.run-settings-snapshot.enabled",
            "app.agent-test.detail-max-rows", "app.eval.detail-max-rows");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        PropertySource<?> sysEnv = environment.getPropertySources().get(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        PropertySource<?> sysProps = environment.getPropertySources().get(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        Map<String, Object> carried = new LinkedHashMap<>();
        FORMER_ENV.forEach((former, key) -> {
            if (!carried.containsKey(key) && !explicit(key, sysEnv, sysProps) && !explicitCurrentEnv(key, sysEnv)) {
                Object value = sysEnv == null ? null : sysEnv.getProperty(former);
                if (value != null) {
                    carried.put(key, value);
                }
            }
        });
        FORMER_KEYS.forEach((former, key) -> {
            if (!carried.containsKey(key) && !explicit(key, sysEnv, sysProps) && !explicitCurrentEnv(key, sysEnv)) {
                Object value = first(former, sysProps, sysEnv);
                if (value != null) {
                    carried.put(key, value);
                }
            }
        });
        if (!carried.isEmpty()) {
            environment.getPropertySources().addFirst(new MapPropertySource(SOURCE_NAME, carried));
        }
    }

    private static boolean explicit(String key, PropertySource<?>... sources) {
        return first(key, sources) != null;
    }

    private static boolean explicitCurrentEnv(String key, PropertySource<?> sysEnv) {
        if (sysEnv == null) {
            return false;
        }
        return CURRENT_ENV.entrySet().stream()
                .anyMatch(e -> e.getValue().equals(key) && sysEnv.getProperty(e.getKey()) != null);
    }

    private static Object first(String key, PropertySource<?>... sources) {
        for (PropertySource<?> source : sources) {
            Object value = source == null ? null : source.getProperty(key);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
