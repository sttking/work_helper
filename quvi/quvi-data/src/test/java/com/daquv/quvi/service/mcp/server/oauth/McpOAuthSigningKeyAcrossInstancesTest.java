package com.daquv.quvi.service.mcp.server.oauth;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.service.atrest.DeploymentSecrets;
import com.daquv.quvi.service.atrest.DeploymentSecrets.Name;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — at-rest 키가 없는 배포에서 instance 여럿이 서명 키가 없다고 함께 보고 동시에 처음 만들어도, 모두 먼저
 * DB 에 들어간 같은 키를 쓴다. 갈리면 한 instance 가 낸 결과 파일·알림 응답 링크가 다른 instance 에서 열리지 않고, 진 쪽이
 * 재기동하면 제가 낸 링크가 모두 닫힌다.
 *
 * <p>테스트-관리 트랜잭션을 끈다({@code NOT_SUPPORTED}) — 켜두면 각 스레드가 남의 커밋을 못 봐 경쟁 자체가 재현되지 않는다.
 *
 * Rule: SEC-I4
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class McpOAuthSigningKeyAcrossInstancesTest extends BaseIntegrationTest {

    private static final int INSTANCES = 6;

    @Autowired private DeploymentSecrets deploymentSecrets;

    @BeforeEach
    @AfterEach
    void clean() {
        deploymentSecrets.delete(Name.MCP_OAUTH_SIGNING_KEY);
    }

    @Test
    void instancesThatAllFoundTheKeyAbsentConvergeOnTheFirstStoredKey() throws Exception {
        List<Callable<String>> boots = new ArrayList<>();
        for (int i = 0; i < INSTANCES; i++) {
            McpOAuthSigningKey instance = new McpOAuthSigningKey("", foundAbsent());
            boots.add(() -> Base64.getEncoder().encodeToString(instance.key()));
        }
        ExecutorService pool = Executors.newFixedThreadPool(INSTANCES);
        Set<String> keys = new HashSet<>();
        try {
            for (Future<String> f : pool.invokeAll(boots)) {
                keys.add(f.get());
            }
        } finally {
            pool.shutdownNow();
        }

        String stored = deploymentSecrets.find(Name.MCP_OAUTH_SIGNING_KEY).orElseThrow();
        assertThat(keys).containsExactly(stored);
        // 재기동한 instance 도 같은 키를 읽는다 — 그 사이에 낸 링크가 닫히지 않는다.
        assertThat(new McpOAuthSigningKey("", deploymentSecrets).key()).isEqualTo(Base64.getDecoder().decode(stored));
    }

    // 모든 instance 가 첫 읽기에서 키가 없다고 본 경우 — 만들기는 진짜 저장소를 탄다.
    private DeploymentSecrets foundAbsent() {
        DeploymentSecrets secrets = mock(DeploymentSecrets.class);
        when(secrets.find(any(Name.class))).thenReturn(Optional.empty());
        when(secrets.insertIfAbsent(any(Name.class), anyString()))
                .thenAnswer(inv -> deploymentSecrets.insertIfAbsent(inv.getArgument(0), inv.getArgument(1)));
        return secrets;
    }
}
