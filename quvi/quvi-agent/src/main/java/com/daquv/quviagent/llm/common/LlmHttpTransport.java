package com.daquv.quviagent.llm.common;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.llm.egress.EgressTls;
import com.daquv.quviagent.llm.auth.AwsSigV4Credential;
import com.daquv.quviagent.llm.auth.AwsSigV4Signer;
import com.daquv.quviagent.llm.auth.EntraIdCredential;
import com.daquv.quviagent.llm.auth.EntraTokenSource;
import com.daquv.quviagent.llm.auth.RequestSigner;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.support.RenewingHttpClient;

import lombok.extern.slf4j.Slf4j;

/**
 * LLM provider 들이 공유하는 java.net.http {@link HttpClient} 풀의 단일 lifecycle 주인
 * 과거 {@code LlmHttpClient.SHARED_CLIENTS} 정적 맵을 Spring 관리 bean 으로 승격.
 *
 * <p>JDK HttpClient 는 인스턴스마다 SelectorManager 데몬 스레드를 만들고 close API 가 없어(JDK 17)
 * 누적 시 OS 스레드 한도(pthread EAGAIN)에 도달한다. {@code (version, connectTimeout, insecureTls)} 키로
 * 인스턴스를 공유해 누수를 막는다.
 *
 * <p>insecure(고객사 사내 CA·self-signed) 시 {@link EgressTls} 의 단일 trust 정책(trust-all SSLContext
 * + hostname best-effort)을 quvi egress 와 동일하게 공유한다.
 *
 * <p>같은 이유로 LLM 호출이 지나는 공용 자리라 동시 호출 상한({@link LlmCallGate})과 배포의 호출 정책
 * ({@link LlmCallPolicy})도 여기서 얻는다 — 호출마다 새로 만드는 {@code LlmClient} 는 상한을 나눠 가질 수 없다.
 * Entra ID 토큰 캐시({@link EntraTokenSource})와 Service Account key file 의 자격 증명({@link #keyFileScoped})을
 * 여기 두는 것도 같은 이유다.
 *
 * <p>plain 클래스(public 생성자)라 비-Spring 단위 테스트에서 {@code new LlmHttpTransport()} 로도 쓸 수 있다.
 */
@Slf4j
@Component
public class LlmHttpTransport {

    private final ConcurrentMap<Key, HttpClient> clients = new ConcurrentHashMap<>();
    private final ConcurrentMap<KeyFileSlot, Object> keyFileScoped = new ConcurrentHashMap<>();
    private final LlmCallPolicy.Source policySource;
    private final LlmCallGate callGate;
    private final EntraTokenSource entraTokens;

    /** 화면에서 고친 정책 없이 제품 기본값으로 — 비-Spring 단위 테스트용. */
    public LlmHttpTransport() {
        this(() -> LlmCallPolicy.DEFAULT);
    }

    // 정책의 저장 자리는 service 층이다 — 이 패키지가 그쪽을 import 하지 않도록 구현을 주입받는다. 없는 context(조각
    // test)에서는 제품 기본값으로 돈다.
    @Autowired
    public LlmHttpTransport(ObjectProvider<LlmCallPolicy.Source> sources) {
        this(() -> {
            LlmCallPolicy.Source source = sources.getIfAvailable();
            return source == null ? LlmCallPolicy.DEFAULT : source.current();
        });
    }

    public LlmHttpTransport(LlmCallPolicy.Source policySource) {
        this.policySource = policySource;
        this.callGate = new LlmCallGate(() -> policySource.current().maxConcurrentCalls());
        // 토큰 endpoint(login.microsoftonline.com 등)는 공인 CA 라 insecure 설정과 무관하게 검증한다.
        this.entraTokens = new EntraTokenSource(
                () -> clientFor(HttpClient.Version.HTTP_1_1, Duration.ofSeconds(30), false), Clock.systemUTC());
    }

    public LlmCallGate callGate() {
        return callGate;
    }

    /** 배포의 지금 정책. 부를 때마다 화면의 값을 따른다 — 호출 하나를 시작할 때 한 번 읽어 쥔다. */
    public LlmCallPolicy callPolicy() {
        return policySource.current();
    }

    /** config 의 {@link LlmConfig#getRequestCredential()} 이 정하는 요청 인증. 없으면 {@link RequestSigner#NONE}. */
    public RequestSigner signerFor(LlmConfig config) {
        if (config == null || config.getRequestCredential() == null) {
            return RequestSigner.NONE;
        }
        // 고정 key 보다, 그리고 운영자 header 보다 나중에 얹힌다 — 이 endpoint 는 이 인증만 받는다.
        if (config.getRequestCredential() instanceof EntraIdCredential entra) {
            return (method, uri, body, headers) ->
                    CustomHeaders.put(headers, "Authorization", "Bearer " + entraTokens.token(entra));
        }
        return new AwsSigV4Signer((AwsSigV4Credential) config.getRequestCredential(), Clock.systemUTC());
    }

    /** (version, connectTimeout, insecureTls) 키별 공유 HttpClient 반환(없으면 생성). */
    public HttpClient clientFor(HttpClient.Version version, Duration connectTimeout, boolean insecureTls) {
        return clients.computeIfAbsent(new Key(version, connectTimeout, insecureTls),
                key -> new RenewingHttpClient(() -> build(key)));
    }

    /**
     * key file 하나에서 만든 자격 증명 객체(access token 을 쥔 것)를 instance 에 하나만 둔다 — client 에 두면 node 마다
     * key file 을 다시 읽고 token 을 다시 받는다. 파일의 수정 시각·크기가 바뀌면 새로 만들어 교체된 key 가 다음 요청부터 쓰인다.
     * {@code kind} 는 같은 파일에서 만드는 서로 다른 객체를 가르며 {@code factory} 가 돌려주는 형과 짝이어야 한다.
     * {@code factory} 가 던지면 아무것도 담지 않아 다음 요청이 다시 만든다.
     */
    @SuppressWarnings("unchecked")
    public <T> T keyFileScoped(Object kind, String keyFile, Supplier<T> factory) {
        KeyFileSlot slot = KeyFileSlot.of(kind, keyFile);
        Object shared = keyFileScoped.get(slot);
        if (shared == null) {
            keyFileScoped.keySet().removeIf(old -> old.replacedBy(slot));
            shared = keyFileScoped.computeIfAbsent(slot, s -> factory.get());
        }
        return (T) shared;
    }

    private record KeyFileSlot(Object kind, String path, long modifiedMillis, long size) {

        static KeyFileSlot of(Object kind, String path) {
            long modified = -1;
            long size = -1;
            if (path != null && !path.isEmpty()) {
                try {
                    Path file = Path.of(path);
                    modified = Files.getLastModifiedTime(file).toMillis();
                    size = Files.size(file);
                } catch (IOException | InvalidPathException e) {
                    // 읽을 수 없는 파일은 factory 쪽이 실패를 알린다 — 여기서는 '없는 판' 으로 둔다.
                }
            }
            return new KeyFileSlot(kind, path, modified, size);
        }

        boolean replacedBy(KeyFileSlot newer) {
            return Objects.equals(kind, newer.kind) && Objects.equals(path, newer.path) && !equals(newer);
        }
    }

    private static HttpClient build(Key key) {
        HttpClient.Builder builder = HttpClient.newBuilder()
                .version(key.version)
                .connectTimeout(key.connectTimeout);
        if (key.insecureTls) {
            // 통합 egress TLS 정책 — trust-all SSLContext. hostname property 와 경고는 플래그를 싣는 EgressTlsConfig 가
            // 기동 시 한 번 건다 — 플래그가 켜진 뒤에만 여기 오므로 다시 걸면 경고만 겹친다.
            builder = builder.sslContext(EgressTls.trustAllContext());
        } else {
            // 공인 CA provider 도 같은 JVM 의 skip 플래그가 끄는 전역 hostname property 에 휘말리지 않게 이름 검증을 고정한다.
            builder = builder.sslParameters(EgressTls.verifyingParameters());
        }
        return builder.build();
    }

    private static final class Key {
        private final HttpClient.Version version;
        private final Duration connectTimeout;
        private final boolean insecureTls;

        Key(HttpClient.Version version, Duration connectTimeout, boolean insecureTls) {
            this.version = version;
            this.connectTimeout = connectTimeout;
            this.insecureTls = insecureTls;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Key)) return false;
            Key that = (Key) o;
            return version == that.version
                    && insecureTls == that.insecureTls
                    && Objects.equals(connectTimeout, that.connectTimeout);
        }

        @Override
        public int hashCode() {
            return Objects.hash(version, connectTimeout, insecureTls);
        }
    }
}
