package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.PipelineRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — every read and load of a run on its target goes out with the DB Source stored at that moment, not the copy
 * read when the run started: a changed account is used from the next execution on, and a target that went inactive,
 * stopped allowing writes or now points at another database is not reached again.
 *
 * Rule: DB-I8
 */
class PipelineLoadsIntoStoredTargetTest {

    private static final PipelineDefinition DEF = PipelineRunHarness.definition(PipelineRunHarness.stream("events",
            SyncMode.INCREMENTAL_APPEND, List.of(Column.of("code", NeutralType.TEXT, 5, null, null, null, null),
                    Column.of("seq", NeutralType.BIGINT, null, null, null, null, null)), null, "seq"));
    private static final String FIRST = "{\"code\":\"a\",\"seq\":1}\n";
    private static final String NEXT = "{\"code\":\"b\",\"seq\":2}\n";

    private PipelineRunHarness h;

    @BeforeEach
    void aLoadedTable() throws SQLException {
        h = new PipelineRunHarness();
        h.target = target().build();
        assertThat(h.willFetch(FIRST).run(DEF).getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        h.reached.clear();
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void anAccountChangedDuringTheFetchIsTheOneTheLoadUses() throws SQLException {
        DbSource before = h.target;
        DbSource after = target().dbUserId("loader2").build();

        PipelineRun run = runWhileTargetBecomes(after);

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.reached.get(0)).isSameAs(before);
        assertThat(h.reached.get(h.reached.size() - 1)).isSameAs(after);
        assertThat(h.rows("SELECT code FROM demo.events ORDER BY seq")).containsExactly("a", "b");
    }

    @Test
    void aTargetDeactivatedDuringTheFetchIsNotLoaded() throws SQLException {
        assertNotLoaded(target().status(DbSource.STATUS_DEACTIVE).build(), "비활성");
    }

    @Test
    void aTargetWhoseWritesWereTurnedOffDuringTheFetchIsNotLoaded() throws SQLException {
        assertNotLoaded(target().writesEnabled(false).build(), "쓰기를 허용하지 않습니다");
    }

    @Test
    void aTargetMovedToAnotherAddressDuringTheFetchIsNotLoaded() throws SQLException {
        assertNotLoaded(target().host("db2").build(), "다른 데이터베이스");
    }

    @Test
    void aTargetOfAnotherDialectIsNotLoaded() throws SQLException {
        assertNotLoaded(target().dbType(DbType.MYSQL).build(), "다른 데이터베이스");
    }

    private void assertNotLoaded(DbSource after, String reason) throws SQLException {
        DbSource before = h.target;

        PipelineRun run = runWhileTargetBecomes(after);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(run.getFailureReason()).contains(reason);
        // 받기 전의 cursor 읽기만 나갔다.
        assertThat(h.reached).isNotEmpty().allMatch(used -> used == before);
        assertThat(h.rows("SELECT code FROM demo.events")).containsExactly("a");
        assertThat(h.cursor("events")).isEqualTo("1");
    }

    private PipelineRun runWhileTargetBecomes(DbSource after) {
        h.duringFetch = () -> h.target = after;
        return h.willFetch(NEXT).run(DEF);
    }

    private static DbSource.DbSourceBuilder target() {
        return DbSource.builder().id(1L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).host("db1")
                .port(5432).databaseName("dw").dbUserId("loader1").writesEnabled(true);
    }
}
