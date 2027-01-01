package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ColumnHandling;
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

import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * invariant — each batch of values a load hands to the gateway of an encrypted column goes out with the DB Source stored
 * at that moment, not the copy an earlier batch of the same Stream used: a changed address and credentials are used from
 * the next batch on, and a gateway that went inactive is handed no more values.
 *
 * Rule: DB-I8
 */
class PipelineEncryptsThroughStoredGatewayTest {

    private static final PipelineDefinition DEF = PipelineRunHarness.definition(PipelineRunHarness.stream("people",
            SyncMode.FULL_REFRESH_OVERWRITE, List.of(new Column("phone", NeutralType.TEXT, 20, null, null, null, null,
                    ColumnHandling.ENCRYPTED, "person.phone", 3L)), null, null));

    private final List<String> sent = new ArrayList<>();
    private PipelineRunHarness h;
    // 첫 묶음을 암호화하는 동안 저장되는 gateway.
    private DbSource after;

    @BeforeEach
    void aGatewayThatChangesWhileItEncryptsTheFirstBatch() throws SQLException, IOException {
        h = new PipelineRunHarness();
        h.gateway = gateway().build();
        when(h.gatewayHttp.postJson(any(), anyString(), anyString(), any(), anyLong())).thenAnswer(inv -> {
            Map<String, String> headers = inv.getArgument(3);
            sent.add(inv.getArgument(1) + " " + headers.get("Authorization"));
            h.gateway = after;
            return "{\"success\":true,\"columns\":[{\"name\":\"value\",\"type\":\"VARCHAR\"}],\"rows\":[[\"c"
                    + sent.size() + "\"]]}";
        });
        h.willFetch("{\"phone\":\"010\"}\n", "{\"phone\":\"011\"}\n");
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void aChangedAddressAndCredentialAreUsedFromTheNextBatch() throws SQLException {
        after = gateway().host("https://gw2.example.com").dbUserPw("new").build();

        PipelineRun run = h.run(DEF);

        assertThat(run.getState()).as(run.getFailureReason()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(sent).containsExactly("https://gw1.example.com/encrypt old", "https://gw2.example.com/encrypt new");
        assertThat(h.rows("SELECT phone FROM demo.people ORDER BY phone")).containsExactly("c1", "c2");
    }

    @Test
    void aDeactivatedGatewayIsHandedNoMoreValues() {
        after = gateway().status(DbSource.STATUS_DEACTIVE).build();

        PipelineRun run = h.run(DEF);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(run.getFailureReason()).contains("비활성");
        assertThat(sent).containsExactly("https://gw1.example.com/encrypt old");
    }

    private static DbSource.DbSourceBuilder gateway() {
        return DbSource.builder().id(3L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY)
                .host("https://gw1.example.com").dbUserPw("old");
    }
}
