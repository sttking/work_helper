package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.PipelineObject;
import com.daquv.quvi.exception.BusinessException;
import jakarta.persistence.Column;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a name is too long for the target when it is longer than that engine's own identifier limit (a table name:
 * less the four characters the load adds), not longer than the shortest limit among all engines; and no engine's limit
 * is wider than the column quvi keeps a load's table name in.
 * Rule: DP-C3
 */
class PipelineNameLengthFollowsTheTargetEngineTest extends PipelineServiceTestBase {

    private static final String TABLE_28 = "a".repeat(28);

    @Test
    void aTableNameTheEngineHoldsWithTheLoadSuffixSaves() {
        String admin = systemAdmin();
        actAs(admin);

        assertThatCode(() -> service.save(admin, null, request(DbType.MYSQL, TABLE_28))).doesNotThrowAnyException();
        assertThatCode(() -> service.save(admin, null, request(DbType.MARIA, "b".repeat(60))))
                .doesNotThrowAnyException();
        assertThatCode(() -> service.save(admin, null, request(DbType.POSTGRESQL, "c".repeat(59))))
                .doesNotThrowAnyException();
    }

    @Test
    void aTableNameLongerThanTheEngineHoldsWithTheLoadSuffixIsRefused() {
        String admin = systemAdmin();
        actAs(admin);

        refused(admin, DbType.ORACLE, TABLE_28);
        refused(admin, DbType.MYSQL, "d".repeat(61));
        refused(admin, DbType.POSTGRESQL, "e".repeat(60));
    }

    @Test
    void everyNameTheLoadMakesFitsTheColumnThatKeepsIt() throws NoSuchFieldException {
        int kept = PipelineObject.class.getDeclaredField("objectName")
                .getAnnotation(Column.class).length();

        for (TargetDialect dialect : TargetDialect.values()) {
            assertThat(dialect.maxNameLength()).as(dialect.name()).isLessThanOrEqualTo(kept);
        }
    }

    private void refused(String admin, DbType type, String table) {
        assertThatThrownBy(() -> service.save(admin, null, request(type, table)))
                .as(type + " " + table.length()).isInstanceOf(BusinessException.class).hasMessageContaining(table);
    }

    private PipelineSaveRequest request(DbType type, String table) {
        Long target = dbSources.save(DbSource.builder().dbType(type).connectionType(ConnectionType.JDBC)
                .host("h").port(1).databaseName("mart").writesEnabled(true).build()).getId();
        PipelineSaveRequest base = definition("len_" + type.name().toLowerCase() + table.length(),
                "https://api.example.com/a", null);
        Stream s = new Stream(table, SyncMode.FULL_REFRESH_OVERWRITE, null, null,
                List.of(PipelineDefinition.Column.of("code", NeutralType.TEXT, 20, null, null, null, null)), null, null,
                null, null, null, null, null, null, null, null);
        return new PipelineSaveRequest(base.name(), base.sourceKind(), target, base.targetSchema(),
                base.scheduleCron(), base.enabled(), new PipelineDefinition(base.definition().http(), null, List.of(s)),
                base.sourceKey(), base.upstreamPipelineId(), base.operatorUserId(), base.notification(),
                base.freshnessMinutes());
    }
}
