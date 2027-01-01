package com.daquv.quviagent.relay;

import org.apache.catalina.connector.Connector;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;

import lombok.extern.slf4j.Slf4j;

/**
 * 릴레이의 전용 listener({@code quvi.agent.orchestrator.relay-port}) — 켜져 있으면 커넥터 하나를 더 열고 포트마다 문을 가르는 필터를 맨 앞에
 * 세운다(SBX-I14). 컨테이너 벽 안의 오케스트레이터는 이 포트만 만나므로 agent 의 API(토큰·발급자·관리)는 벽 밖에 있다. 포트가 비면(0) 없다.
 *
 * <p>계약: 포트가 agent 의 API 포트와 같거나 범위 밖이면 기동을 막는다 — 닫아야 할 문이 같은 문이 되지 않게.
 */
@Slf4j
@Configuration
class RelayListenerConfig {

    private static final int CONNECTION_TIMEOUT_MS = 60_000;

    static int portOf(Environment env) {
        int port = env.getProperty("quvi.agent.orchestrator.relay-port", Integer.class, 0);
        if (port <= 0) {
            return 0;
        }
        if (port > 65535 || port == env.getProperty("server.port", Integer.class, 8020)) {
            throw new IllegalStateException(
                    "QUVI_AGENT_ORCHESTRATOR_RELAY_PORT must be a port of its own, apart from the agent's API port");
        }
        return port;
    }

    @Bean
    static WebServerFactoryCustomizer<TomcatServletWebServerFactory> relayListenerConnector(Environment env) {
        int port = portOf(env);
        return factory -> {
            if (port > 0) {
                Connector connector = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
                connector.setPort(port);
                connector.setProperty("connectionTimeout", String.valueOf(CONNECTION_TIMEOUT_MS));
                factory.addAdditionalTomcatConnectors(connector);
                log.info("[relay] the orchestrator relay listens on its own port {}; the agent's API port no longer carries it",
                        port);
            }
        };
    }

    @Bean
    static FilterRegistrationBean<RelayDoorFilter> relayDoorFilter(Environment env) {
        int port = portOf(env);
        FilterRegistrationBean<RelayDoorFilter> registration = new FilterRegistrationBean<>(new RelayDoorFilter(port));
        registration.setEnabled(port > 0);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
