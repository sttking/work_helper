package com.daquv.quvi.service.report;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.TestDatabases;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 저장 전 초안 id 를 여럿이 동시에 처음 쓰면 한 사람만 그 초안의 소유자가 되고, 초안에는 그 사람의 행만 남는다.
 * 소유자가 선 초안에 다른 사람이 쓰면 거절되고 소유자와 행은 그대로이며, 소유자는 다시 쓸 수 있다.
 *
 * <p>테스트-관리 트랜잭션을 끈다({@code NOT_SUPPORTED}) — 켜두면 각 스레드가 남의 커밋을 못 봐 경쟁 자체가 재현되지 않는다.
 *
 * Rule: DL-I20
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class ReportDraftClaimHasOneWinnerTest extends BaseIntegrationTest {

    private static final int WRITERS = 6;

    @Autowired private ReportDataStorageService storage;

    // 커밋된 행이 같은 DB 를 쓰는 다른 클래스에 남지 않게 테스트마다 새 id 를 쓰고 끝나면 지운다.
    private final String draftId = "draft-claim-" + UUID.randomUUID();

    @AfterEach
    void clean() {
        storage.deleteByDraft(draftId);
    }

    @Test
    void concurrentFirstWritesOfOneDraftEndWithOneOwnerAndOnlyItsRows() throws Exception {
        CyclicBarrier start = new CyclicBarrier(WRITERS);
        ExecutorService pool = Executors.newFixedThreadPool(WRITERS);
        List<String> won = new ArrayList<>();
        try {
            List<Future<String>> writers = new ArrayList<>();
            for (int i = 0; i < WRITERS; i++) {
                String user = "claim-user-" + i;
                writers.add(pool.submit(() -> {
                    start.await(60, TimeUnit.SECONDS);
                    try {
                        storage.saveDatasetsByDraft(draftId, user, rows(user));
                        return user;
                    } catch (BusinessException lost) {
                        // 진 쪽은 권한 없음으로 거절되고 아무것도 쓰지 않는다. 그 밖의 실패는 패배가 아니다.
                        assertThat(lost.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED);
                        return null;
                    }
                }));
            }
            for (Future<String> f : writers) {
                String user = f.get(60, TimeUnit.SECONDS);
                if (user != null) won.add(user);
            }
        } catch (ExecutionException e) {
            throw new AssertionError("a loser must be refused as not authorized, nothing else", e.getCause());
        } finally {
            pool.shutdownNow();
        }

        assertThat(won).hasSize(1);
        String winner = won.get(0);
        assertThat(storage.readDraftOwner(draftId)).isEqualTo(winner);
        assertThat(storage.getAllDatasetsByDraft(draftId)).singleElement()
                .satisfies(ds -> assertThat(ds.getLabel()).isEqualTo(winner));
    }

    @Test
    void anotherPersonCannotWriteAnOwnedDraftAndTheOwnerStillCan() {
        storage.saveDatasetsByDraft(draftId, "claim-owner", rows("first"));

        assertThatThrownBy(() -> storage.saveDatasetsByDraft(draftId, "claim-other", rows("other")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> storage.saveDraftView(draftId, "claim-other", "{}"))
                .isInstanceOf(BusinessException.class);
        assertThat(storage.readDraftOwner(draftId)).isEqualTo("claim-owner");
        assertThat(storage.getAllDatasetsByDraft(draftId)).singleElement()
                .satisfies(ds -> assertThat(ds.getLabel()).isEqualTo("first"));

        storage.saveDatasetsByDraft(draftId, "claim-owner", rows("second"));
        assertThat(storage.getAllDatasetsByDraft(draftId)).singleElement()
                .satisfies(ds -> assertThat(ds.getLabel()).isEqualTo("second"));
    }

    private static List<DatasetInfo> rows(String label) {
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel(label);
        ds.setRows(new SqlResult(List.of(new ColumnHeader("k", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{label})), null);
        return List.of(ds);
    }
}
