package com.daquv.quvi.config;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EndpointHealth;
import com.daquv.quvi.client.egress.EndpointHealth.ProbeMode;
import com.daquv.quvi.client.egress.EndpointHealth.Settings;

import java.util.Locale;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

/** {@code app.egress.failover.*} 를 {@link EndpointHealth} 에 싣는 단일 바인딩. */
@Configuration
public class EndpointHealthConfig {

    private final ObjectProvider<EgressHttpClient> egress;

    public EndpointHealthConfig(ObjectProvider<EgressHttpClient> egress) {
        this.egress = egress;
    }

    @Value("${app.egress.failover.probe-interval-ms:10000}")
    private long intervalMs;

    @Value("${app.egress.failover.probe-timeout-ms:2000}")
    private long timeoutMs;

    @Value("${app.egress.failover.probe-path:/health}")
    private String path;

    @Value("${app.egress.failover.probe-mode:http}")
    private String mode;

    @PostConstruct
    void bind() {
        ProbeMode probeMode = switch (mode.trim().toLowerCase(Locale.ROOT)) {
            case "tcp" -> ProbeMode.TCP;
            case "strict" -> ProbeMode.STRICT;
            default -> ProbeMode.HTTP;
        };
        String probePath = path.startsWith("/") ? path : "/" + path;
        EndpointHealth.configure(new Settings(intervalMs, timeoutMs, probePath, probeMode), egress.getIfAvailable());
    }
}
