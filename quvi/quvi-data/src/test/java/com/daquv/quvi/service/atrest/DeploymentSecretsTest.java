package com.daquv.quvi.service.atrest;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.DeploymentSecrets.Name;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 배포에 하나뿐인 비밀은 동시에 처음 넣은 쪽이 여럿이어도 먼저 들어간 하나만 남고 모두 그 값을 받는다.
 * 호출 트랜잭션 안에서 진 쪽도 이긴 값을 받고 그 트랜잭션은 그대로 커밋된다. 비밀을 이 table 로 옮기기 전에 text_store 에 둔
 * 값은 새 값을 뽑지 않고 그대로 이어받으며 옛 칸에는 사본이 남지 않는다.
 *
 * <p>테스트-관리 트랜잭션을 끈다({@code NOT_SUPPORTED}) — 켜두면 각 스레드가 남의 커밋을 못 봐 경쟁 자체가 재현되지 않는다.
 *
 * Rule: DL-I20
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class DeploymentSecretsTest extends BaseIntegrationTest {

    private static final int WRITERS = 6;
    private static final Name NAME = Name.RECOVERY_CODE_KEY;

    @Autowired private DeploymentSecrets secrets;
    @Autowired private TextStoreService textStore;
    @Autowired private PlatformTransactionManager transactionManager;

    @BeforeEach
    @AfterEach
    void clean() {
        secrets.delete(NAME);
    }

    @Test
    void concurrentFirstWritersEndWithOneWinnerAndEveryoneGetsItsValue() throws Exception {
        List<Callable<String>> writers = new ArrayList<>();
        for (int i = 0; i < WRITERS; i++) {
            String mine = "value-" + i;
            writers.add(() -> secrets.insertIfAbsent(NAME, mine));
        }
        ExecutorService pool = Executors.newFixedThreadPool(WRITERS);
        Set<String> seen = new HashSet<>();
        try {
            for (Future<String> f : pool.invokeAll(writers)) {
                seen.add(f.get());
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(seen).hasSize(1);
        assertThat(secrets.find(NAME)).contains(seen.iterator().next());
    }

    @Test
    void theLoserInsideACallerTransactionGetsTheWinnersValueAndTheCallerStillCommits() {
        String winner = secrets.insertIfAbsent(NAME, "first");

        String seen = new TransactionTemplate(transactionManager).execute(status ->
                secrets.insertIfAbsent(NAME, "second"));

        assertThat(winner).isEqualTo("first");
        assertThat(seen).isEqualTo("first");
        assertThat(secrets.find(NAME)).contains("first");
    }

    @Test
    void aValueKeptInTheTextStoreBeforeTheMoveIsAdoptedNotReplacedAndNoCopyStaysBehind() {
        textStore.write(TextStoreEntityType.RECOVERY_CODE_KEY, "deployment", "key", "old-value");

        assertThat(secrets.find(NAME)).contains("old-value");

        assertThat(textStore.read(TextStoreEntityType.RECOVERY_CODE_KEY, "deployment", "key")).isNull();
        assertThat(secrets.find(NAME)).contains("old-value");
    }
}
