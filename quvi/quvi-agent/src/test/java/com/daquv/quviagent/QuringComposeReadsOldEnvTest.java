package com.daquv.quviagent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.yaml.snakeyaml.Yaml;

/**
 * invariant — an `.env` that still carries the names web_quvi and quvi-data read gives quring the same login and screen
 * language settings: the reference compose reads the new name, then the old one, then the default, and quring-agent binds the
 * result. Run through the compose's own placeholders and the real application.yml, not a copy of either.
 *
 * Rule: DEP-D21
 */
class QuringComposeReadsOldEnvTest {

    private static final Path COMPOSE = Paths.get("..", "docker-compose.quring.yml");
    // 비면 compose 가 멈추는 키 — 이 시험이 보는 설정과 무관하다.
    private static final Map<String, String> REQUIRED = Map.of("SPRING_DATASOURCE_URL", "jdbc:h2:mem:x",
            "QUVI_AT_REST_KEY", "k", "QUVI_AGENT_ISSUER_URL", "https://quring.example", "IMAGE_TAG", "t");

    @Test
    void anOldEnvReadsTheSameSettingsOnTheQuring() throws Exception {
        Map<String, String> oldEnv = new HashMap<>();
        oldEnv.put("QUVI_DEFAULT_UI_LANGUAGE", "en");
        oldEnv.put("QUVI_PASSWORD_LOGIN_ENABLED", "false");
        oldEnv.put("WEB_QUVI_SIGNUP_ENABLED", "true");
        oldEnv.put("QUVI_AUTH_LOGIN_PAUSE_MAX_FAILURES", "3");
        oldEnv.put("QUVI_AUTH_LOGIN_PAUSE_WINDOW_MINUTES", "10");
        oldEnv.put("QUVI_AUTH_LOGIN_PAUSE_PAUSE_MINUTES", "30");
        oldEnv.put("QUVI_AUTH_SECOND_FACTOR_REQUIRED_ROLES", "SYSTEM_ADMIN,ACCESS_ADMIN");
        oldEnv.put("QUVI_AUTH_SECOND_FACTOR_ISSUER", "Acme");
        oldEnv.put("QUVI_AUTH_SECOND_FACTOR_RESET_USER_IDS", "admin1");
        oldEnv.put("QUVI_AUTH_SECOND_FACTOR_TICKET_MINUTES", "9");
        oldEnv.put("QUVI_SIGNUP_CODE_DEFAULT_VALIDITY_DAYS", "30");
        oldEnv.put("QUVI_OIDC_ISSUER_URI", "https://idp.example");
        oldEnv.put("QUVI_OIDC_CLIENT_ID", "client1");
        oldEnv.put("QUVI_OIDC_CLIENT_SECRET", "shh");
        oldEnv.put("QUVI_OIDC_CLIENT_NAME", "Acme SSO");
        oldEnv.put("QUVI_OIDC_SCOPES", "openid,profile");
        oldEnv.put("QUVI_OIDC_REQUIRE_VERIFIED_EMAIL", "false");

        StandardEnvironment agent = agentEnvironment(oldEnv);

        assertThat(agent.getProperty("quvi.agent.default-language")).isEqualTo("en");
        assertThat(agent.getProperty("quvi.agent.login.password-enabled")).isEqualTo("false");
        assertThat(agent.getProperty("quvi.agent.login.signup-enabled")).isEqualTo("true");
        assertThat(agent.getProperty("quvi.agent.login.pause.max-failures")).isEqualTo("3");
        assertThat(agent.getProperty("quvi.agent.login.pause.window-minutes")).isEqualTo("10");
        assertThat(agent.getProperty("quvi.agent.login.pause.pause-minutes")).isEqualTo("30");
        assertThat(agent.getProperty("quvi.agent.login.second-factor.required-roles"))
                .isEqualTo("SYSTEM_ADMIN,ACCESS_ADMIN");
        assertThat(agent.getProperty("quvi.agent.login.second-factor.issuer")).isEqualTo("Acme");
        assertThat(agent.getProperty("quvi.agent.login.second-factor.reset-user-ids")).isEqualTo("admin1");
        assertThat(agent.getProperty("quvi.agent.login.second-factor.ticket-minutes")).isEqualTo("9");
        assertThat(agent.getProperty("quvi.agent.signup-code.default-validity-days")).isEqualTo("30");
        assertThat(agent.getProperty("quvi.agent.idp.issuer-uri")).isEqualTo("https://idp.example");
        assertThat(agent.getProperty("quvi.agent.idp.client-id")).isEqualTo("client1");
        assertThat(agent.getProperty("quvi.agent.idp.client-secret")).isEqualTo("shh");
        assertThat(agent.getProperty("quvi.agent.idp.name")).isEqualTo("Acme SSO");
        assertThat(agent.getProperty("quvi.agent.idp.scopes")).isEqualTo("openid,profile");
        assertThat(agent.getProperty("quvi.agent.idp.require-verified-email")).isEqualTo("false");
    }

    @Test
    void theNewNameWinsOverTheOldOneAndTheFirstOldNameOverTheSecond() throws Exception {
        Map<String, String> env = Map.of("QUVI_AGENT_DEFAULT_LANGUAGE", "ko", "QUVI_UI_LANGUAGE", "en",
                "QUVI_DEFAULT_UI_LANGUAGE", "en", "QUVI_AGENT_LOGIN_PASSWORD_ENABLED", "true",
                "QUVI_PASSWORD_LOGIN_ENABLED", "false", "QUVI_AGENT_LOGIN_SECOND_FACTOR_REQUIRED_ROLES", "",
                "QUVI_AUTH_SECOND_FACTOR_REQUIRED_ROLES", "SYSTEM_ADMIN");
        StandardEnvironment agent = agentEnvironment(env);

        assertThat(agent.getProperty("quvi.agent.default-language")).isEqualTo("ko");
        assertThat(agent.getProperty("quvi.agent.login.password-enabled")).isEqualTo("true");
        // 비어 있는 새 이름은 정하지 않은 것이다 — compose 의 `:-` 가 옛 이름으로 넘긴다.
        assertThat(agent.getProperty("quvi.agent.login.second-factor.required-roles")).isEqualTo("SYSTEM_ADMIN");
        assertThat(agentEnvironment(Map.of("QUVI_UI_LANGUAGE", "en", "QUVI_DEFAULT_UI_LANGUAGE", "ko"))
                .getProperty("quvi.agent.default-language")).isEqualTo("en");
    }

    @Test
    void anEnvWithNoneOfThemReadsTheDefaults() throws Exception {
        StandardEnvironment agent = agentEnvironment(Map.of());

        assertThat(agent.getProperty("quvi.agent.default-language")).isEqualTo("ko");
        assertThat(agent.getProperty("quvi.agent.login.password-enabled")).isEqualTo("true");
        assertThat(agent.getProperty("quvi.agent.login.signup-enabled")).isEqualTo("false");
        assertThat(agent.getProperty("quvi.agent.login.pause.max-failures")).isEqualTo("5");
        assertThat(agent.getProperty("quvi.agent.login.pause.window-minutes")).isEqualTo("15");
        assertThat(agent.getProperty("quvi.agent.login.pause.pause-minutes")).isEqualTo("5");
        assertThat(agent.getProperty("quvi.agent.login.second-factor.required-roles")).isEmpty();
        assertThat(agent.getProperty("quvi.agent.login.second-factor.issuer")).as("the deployment's product name").isEmpty();
        assertThat(agent.getProperty("quvi.agent.login.second-factor.reset-user-ids")).isEmpty();
        assertThat(agent.getProperty("quvi.agent.login.second-factor.ticket-minutes")).isEqualTo("5");
        assertThat(agent.getProperty("quvi.agent.signup-code.default-validity-days")).isEqualTo("14");
        assertThat(agent.getProperty("quvi.agent.idp.issuer-uri")).isEmpty();
        assertThat(agent.getProperty("quvi.agent.idp.scopes")).isEqualTo("openid profile email");
        assertThat(agent.getProperty("quvi.agent.idp.require-verified-email")).isEqualTo("true");
    }

    @Test
    void theScreenAndTheAgentTakeTheSameLanguageFromAnOldEnv() throws Exception {
        Map<String, String> env = Map.of("QUVI_UI_LANGUAGE", "en");

        assertThat(serviceEnvironment("quring-web", env)).containsEntry("QUVI_WEB_DEFAULT_LANGUAGE", "en");
        assertThat(serviceEnvironment("quring-agent", env)).containsEntry("QUVI_AGENT_DEFAULT_LANGUAGE", "en");
    }

    @Test
    void theTwoQuringServersTakeOneKeyForTheLogIntakeAndNeitherTakesQuviDatasKey() throws Exception {
        Map<String, String> env = Map.of("QUVI_WEB_LOG_KEY", "log-key", "QUVI_API_KEY", "api-key",
                "QUVI_WEB_DATA_KEY", "data-key");

        // quvi-data's call key can act as any person there — neither quring server holds one, an old env that still carries it included.
        assertThat(agentEnvironment(env).getProperty("quvi.agent.ops.web-log-key")).isEqualTo("log-key");
        assertThat(serviceEnvironment("quring-web", env)).containsEntry("QUVI_WEB_LOG_KEY", "log-key");
        assertThat(serviceEnvironment("quring-agent", env).values()).doesNotContain("api-key", "data-key");
        assertThat(serviceEnvironment("quring-web", env).values()).doesNotContain("api-key", "data-key");
        assertThat(agentEnvironment(Map.of()).getProperty("quvi.agent.ops.web-log-key")).isEmpty();
    }

    @Test
    void theAgentTakesTheTlsSkipFlagQuviDataTakes() throws Exception {
        assertThat(agentEnvironment(Map.of("EGRESS_INSECURE_TLS", "true")).getProperty("app.egress.insecure-tls")).isEqualTo("true");
        assertThat(agentEnvironment(Map.of()).getProperty("app.egress.insecure-tls")).isEqualTo("false");
    }

    @Test
    void theAgentTakesTheFailoverProbeSettingsQuviDataTakes() throws Exception {
        StandardEnvironment agent = agentEnvironment(Map.of("EGRESS_FAILOVER_PROBE_MODE", "strict",
                "EGRESS_FAILOVER_PROBE_PATH", "/ready", "EGRESS_FAILOVER_PROBE_INTERVAL_MS", "3000",
                "EGRESS_FAILOVER_PROBE_TIMEOUT_MS", "500"));

        assertThat(agent.getProperty("app.egress.failover.probe-mode")).isEqualTo("strict");
        assertThat(agent.getProperty("app.egress.failover.probe-path")).isEqualTo("/ready");
        assertThat(agent.getProperty("app.egress.failover.probe-interval-ms")).isEqualTo("3000");
        assertThat(agent.getProperty("app.egress.failover.probe-timeout-ms")).isEqualTo("500");
        assertThat(agentEnvironment(Map.of()).getProperty("app.egress.failover.probe-mode")).isEqualTo("http");
    }

    @Test
    void theResolverSeesAMissingRequiredKey() {
        assertThatThrownBy(() -> resolve("${NEEDED:?fill it}", Map.of())).isInstanceOf(IllegalStateException.class);
    }

    private static StandardEnvironment agentEnvironment(Map<String, String> envFile) throws Exception {
        Map<String, Object> container = new HashMap<>(serviceEnvironment("quring-agent", envFile));
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        // 컨테이너가 받는 env 가 먼저, 그 뒤에 실제 application.yml — 앱이 기동할 때와 같은 순서다.
        environment.getPropertySources().addLast(new MapPropertySource("container", container));
        for (PropertySource<?> source : new YamlPropertySourceLoader().load("application",
                new ClassPathResource("application.yml"))) {
            environment.getPropertySources().addLast(source);
        }
        return environment;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> serviceEnvironment(String service, Map<String, String> envFile)
            throws IOException {
        Map<String, String> env = new HashMap<>(REQUIRED);
        env.putAll(envFile);
        Map<String, Object> compose = new Yaml().load(Files.readString(COMPOSE));
        Map<String, Object> services = (Map<String, Object>) compose.get("services");
        Map<String, Object> declared = (Map<String, Object>) ((Map<String, Object>) services.get(service))
                .get("environment");
        Map<String, Object> resolved = new HashMap<>();
        declared.forEach((key, value) -> resolved.put(key, resolve(String.valueOf(value), env)));
        return resolved;
    }

    // docker compose 의 ${KEY} · ${KEY:-기본} · ${KEY:?메시지} — 기본 안의 ${…} 도 풀린다. 비어 있는 값은 `:-` 에서 정하지 않은 것이다.
    static String resolve(String text, Map<String, String> env) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            int start = text.indexOf("${", i);
            if (start < 0) {
                out.append(text, i, text.length());
                break;
            }
            out.append(text, i, start);
            int end = matchingBrace(text, start + 1);
            String body = text.substring(start + 2, end);
            String key = body;
            String fallback = null;
            boolean required = false;
            int dash = body.indexOf(":-");
            int question = body.indexOf(":?");
            if (dash >= 0 && (question < 0 || dash < question)) {
                key = body.substring(0, dash);
                fallback = body.substring(dash + 2);
            } else if (question >= 0) {
                key = body.substring(0, question);
                required = true;
            }
            String value = env.get(key);
            if (value != null && !value.isEmpty()) {
                out.append(value);
            } else if (fallback != null) {
                out.append(resolve(fallback, env));
            } else if (required) {
                throw new IllegalStateException(key + " is required");
            }
            i = end + 1;
        }
        return out.toString();
    }

    private static int matchingBrace(String text, int open) {
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            if (text.charAt(i) == '{') {
                depth++;
            } else if (text.charAt(i) == '}' && --depth == 0) {
                return i;
            }
        }
        throw new IllegalStateException("unclosed ${ in " + text);
    }
}
