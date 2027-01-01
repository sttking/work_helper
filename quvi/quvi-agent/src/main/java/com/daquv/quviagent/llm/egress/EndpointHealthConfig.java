package com.daquv.quviagent.llm.egress;

import java.util.Locale;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.llm.egress.EndpointHealth.ProbeMode;
import com.daquv.quviagent.llm.egress.EndpointHealth.Settings;

/**
 * {@code app.egress.failover.*} 를 {@link EndpointHealth} 에 싣는 단일 바인딩.
 *
 * <p>함정: 점검 주기는 여러 서버를 적은 주소를 처음 부를 때 굳는다 — 기동 중에 부르는 bean 보다 먼저 실리도록 {@link EgressTlsConfig}
 * 처럼 post processor 다.
 */
@Component
public class EndpointHealthConfig implements BeanFactoryPostProcessor, EnvironmentAware {

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        long intervalMs = environment.getProperty("app.egress.failover.probe-interval-ms", Long.class, Settings.DEFAULT.intervalMs());
        long timeoutMs = environment.getProperty("app.egress.failover.probe-timeout-ms", Long.class, Settings.DEFAULT.timeoutMs());
        String path = environment.getProperty("app.egress.failover.probe-path", Settings.DEFAULT.path());
        String mode = environment.getProperty("app.egress.failover.probe-mode", "http");
        ProbeMode probeMode = switch (mode.trim().toLowerCase(Locale.ROOT)) {
            case "tcp" -> ProbeMode.TCP;
            case "strict" -> ProbeMode.STRICT;
            default -> ProbeMode.HTTP;
        };
        String probePath = path.startsWith("/") ? path : "/" + path;
        // client 는 첫 점검이 만든다 — 여기서 만들면 검증 skip 플래그가 실리기 전일 수 있다.
        EndpointHealth.configure(new Settings(intervalMs, timeoutMs, probePath, probeMode), null);
    }
}
