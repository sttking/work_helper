package com.daquv.quvi.service.dbbrowse;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.StatementTargetResolver;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.sql.write.WriteAuditLine;
import com.daquv.quvi.service.sql.write.WriteFenceLocator;
import com.daquv.quvi.service.sql.write.WriteRowRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-12-06 개발망 CUBRID 쓰기가 DB Source 의 schema 없이 접속 계정의 schema 로 돌아 테이블을 못 찾았다
 * (#9285). 기본 schema 가 없는 방언에서는 사람이 보는 분해·울타리 판정·실행이 모두 DB Source 의 schema 로 한정한 문장을 본다.
 */
class WriteRunsInTheDbSourceSchemaTest {

    private static final String UPDATE = "UPDATE statistic_item SET v = 1 WHERE id = 2";

    private final DbBrowseService browse = mock(DbBrowseService.class);
    private final WriteSettingService settings = mock(WriteSettingService.class);
    private final WriteFenceLocator fences = mock(WriteFenceLocator.class);
    private final SqlExecutor executor = mock(SqlExecutor.class);
    private final AgentWriteService writes;

    @SuppressWarnings("unchecked")
    WriteRunsInTheDbSourceSchemaTest() {
        writes = new AgentWriteService(browse, new PhysicalSqlGateway(new SqlServiceFactory(),
                mock(ObjectProvider.class)), settings, fences, mock(WriteRowRules.class), executor,
                (ObjectProvider<QueryGuardGateService>) mock(ObjectProvider.class),
                new WriteAuditLine(mock(AuditLogService.class)), mock(DbSourceService.class));
        when(settings.opens(any())).thenReturn(true);
        when(fences.locate(any(), any(), anyBoolean())).thenReturn(new WriteFenceLocator.Fence(List.of(), false));
        when(executor.executeWrites(anyList(), any(), anyString(), any()))
                .thenReturn(new SqlExecutor.WriteRun(List.of(1L), -1, null));
    }

    private static DbSource source(DbType dbType) {
        return DbSource.builder().id(1L).dbType(dbType).connectionType(ConnectionType.JDBC).host("db").port(33000)
                .databaseName("demodb").dbUserId("user1").schemaName("sales").build();
    }

    private AgentWriteService.Write write(DbSource source) {
        when(browse.resolvedVersionId(any(), anyString(), any())).thenReturn(7L);
        when(browse.writeRoute(any(), anyString(), anyString(), any())).thenReturn(new SemanticSqlGateway.Rewritten(
                UPDATE, null, List.of(), List.of(), Map.of(), Map.of(), Set.of(), null,
                new SqlSourceRouter.Route(null, List.of("statistic_item"), null),
                new StatementTargetResolver.Target(source, null, source.resolveDialect(), null, false)));
        return writes.recognize(source, "user1", null, UPDATE).orElseThrow();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aCubridWriteIsAskedCheckedAndRunInTheDbSourceSchema() {
        DbSource cubrid = source(DbType.CUBRID);
        AgentWriteService.Write write = write(cubrid);

        AgentWriteService.Response asked = writes.respond(write, AgentWriteService.Mode.ASK, "user1");
        assertThat(asked.ask().targets()).containsExactly("sales.statistic_item");
        ArgumentCaptor<Collection<String>> touched = ArgumentCaptor.forClass(Collection.class);
        verify(fences, atLeastOnce()).locate(eq(1L), touched.capture(), anyBoolean());
        assertThat(touched.getValue()).containsExactly("sales.statistic_item");

        writes.respond(write, AgentWriteService.Mode.APPROVED, "user1");
        ArgumentCaptor<List<ExecutableSql>> ran = ArgumentCaptor.forClass(List.class);
        verify(executor).executeWrites(ran.capture(), eq(cubrid), eq("user1"), any());
        assertThat(ran.getValue()).extracting(ExecutableSql::sql)
                .containsExactly("UPDATE sales.statistic_item SET v = 1 WHERE id = 2");
    }

    @Test
    void aDialectWithASessionDefaultSchemaRunsTheStatementAsWritten() {
        AgentWriteService.Write write = write(source(DbType.POSTGRESQL));

        assertThat(write.formatted()).isEqualTo(UPDATE);
        assertThat(write.breakdown().statements().get(0).targets()).containsExactly("statistic_item");
    }
}
