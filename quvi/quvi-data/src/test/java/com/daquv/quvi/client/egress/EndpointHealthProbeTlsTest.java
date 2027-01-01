package com.daquv.quvi.client.egress;

import com.daquv.quvi.client.egress.EndpointHealth.Settings;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 검증 skip 플래그가 켜져도 failover 점검은 그 서버로 가는 실제 호출이 skip 을 받을 때만 skip 한다. 실제 호출이
 * 알리지 않은 서버와 공인 인터넷 대상으로 알린 서버는 검증한다.
 *
 * <p>{@code @Isolated}: 플래그({@link EgressTls})는 JVM 전역이고 Spring context 가 뜰 때마다 다시 싣는다.
 *
 * Rule: ET-I3
 */
@Isolated
class EndpointHealthProbeTlsTest {

    private static final String PASSWORD = "changeit";
    private static final String HOSTNAME_PROPERTY = "jdk.internal.httpclient.disableHostnameVerification";

    private static HttpsServer server;
    private static String origin;
    private static String hostnameBefore;

    @BeforeAll
    static void selfSignedServer(@TempDir Path dir) throws Exception {
        Path keystore = dir.resolve("self-signed.p12");
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "probe", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
                "-dname", "CN=localhost", "-ext", "SAN=ip:127.0.0.1,dns:localhost",
                "-storetype", "PKCS12", "-keystore", keystore.toString(), "-storepass", PASSWORD, "-keypass", PASSWORD)
                .redirectErrorStream(true).start();
        assertThat(keytool.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(keytool.exitValue()).isZero();

        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keystore)) {
            ks.load(in, PASSWORD.toCharArray());
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, PASSWORD.toCharArray());
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(kmf.getKeyManagers(), null, null);

        server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        origin = "https://127.0.0.1:" + server.getAddress().getPort();
        hostnameBefore = System.getProperty(HOSTNAME_PROPERTY);
    }

    @AfterAll
    static void stop() {
        if (server != null) server.stop(0);
        EgressTls.configure(false);
        if (hostnameBefore == null) System.clearProperty(HOSTNAME_PROPERTY);
        else System.setProperty(HOSTNAME_PROPERTY, hostnameBefore);
    }

    @Test
    void withSkipOnTheProbeSkipsOnlyWhereTheRealCallWould() {
        EgressTls.configure(true);
        EgressHttpClient egress = new EgressHttpClient(5_000L);
        EndpointHealth health = new EndpointHealth(Settings.DEFAULT,
                (o, target, settings) -> EndpointHealth.probeOverNetwork(egress, o, target, settings),
                System::currentTimeMillis, false);
        List<String> candidates = List.of(origin, "https://127.0.0.1:1");

        // 실제 호출이 아직 대상 종류를 알리지 않았다 — 검증하므로 self-signed 서버는 죽은 것으로 본다.
        health.order(candidates);
        health.probeAll();
        assertThat(health.isUp(origin)).isFalse();

        // 고객 경계로 가는 호출이 알렸다 — 그 호출처럼 skip 해 서버가 산다.
        health.declare(candidates, EgressTarget.CUSTOMER_BOUNDARY);
        health.probeAll();
        assertThat(health.isUp(origin)).isTrue();

        // 같은 서버를 공인 인터넷 대상으로 부르는 호출도 있으면 검증하는 쪽이 남는다.
        health.declare(candidates, EgressTarget.PUBLIC);
        health.declare(candidates, EgressTarget.CUSTOMER_BOUNDARY);
        health.probeAll();
        assertThat(health.isUp(origin)).isFalse();
    }
}
