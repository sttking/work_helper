package com.daquv.quvi.service.sql;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 사람에게 행을 돌려주는 Physical SQL 이 Version 을 이름 없이 왔는데 연결의 Universe 에 active main 이
 * 없으면, 셰이핑 없이 나가지 않고 그 사유로 거부된다(JDBC·PROXY 모두). 연결이 어느 Universe 에도 묶이지 않았거나
 * main 에 규칙이 없으면 걸 것이 없어 원본으로 간다.
 *
 * Rule: SX-C2
 */
class NoActiveMainRefusesPhysicalSqlTest {

    private static final String SQL = "SELECT amt FROM t_order";
    private static final String USER = "u-1";
    private static final Long CONN_ID = 8L;
    private static final Long UNIVERSE_ID = 7L;
    private static final Long MAIN_VERSION_ID = 42L;

    private SlVersionService versions;
    private ExecutionUniverseResolver universes;
    private SqlServiceFactory factory;
    private PhysicalSqlGateway gateway;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        factory = mock(SqlServiceFactory.class);
        when(factory.createCompileOnly(anyString())).thenReturn(analysis);

        versions = mock(SlVersionService.class);
        universes = mock(ExecutionUniverseResolver.class);
        AccessShapingService shaping = AccessShapingFixtures.sameSource(factory, versions,
                mock(SemanticService.class), universes);
        ObjectProvider<AccessShapingService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(shaping);
        gateway = new PhysicalSqlGateway(factory, provider);
    }

    @Test
    @DisplayName("JDBC 연결의 Universe 에 active main 이 없으면 그 사유로 거부한다")
    void jdbcWithoutMainIsRefused() {
        when(universes.resolve(CONN_ID, USER)).thenReturn(UNIVERSE_ID);
        when(versions.findMainVersionForUniverse(UNIVERSE_ID)).thenReturn(Optional.empty());

        PhysicalSqlGateway.Shaped shaped = shaped(ConnectionType.JDBC);

        assertThat(shaped.rejected()).isTrue();
        assertThat(shaped.sql()).isNull();
        assertThat(shaped.rejectReason()).isEqualTo(AccessShapingService.NO_ACTIVE_MAIN_REASON);
    }

    @Test
    @DisplayName("PROXY 연결의 Universe 에 active main 이 없으면 그 사유로 거부한다")
    void proxyWithoutMainIsRefused() {
        when(universes.resolve(CONN_ID, USER)).thenReturn(UNIVERSE_ID);
        when(versions.findMainVersionForUniverse(UNIVERSE_ID)).thenReturn(Optional.empty());

        PhysicalSqlGateway.Shaped shaped = shaped(ConnectionType.PROXY);

        assertThat(shaped.rejected()).isTrue();
        assertThat(shaped.sql()).isNull();
        assertThat(shaped.rejectReason()).isEqualTo(AccessShapingService.NO_ACTIVE_MAIN_REASON);
    }

    @Test
    @DisplayName("어느 Universe 에도 묶이지 않은 연결은 원본으로 간다")
    void connectionWithoutUniverseKeepsOriginal() {
        when(universes.resolve(CONN_ID, USER)).thenReturn(null);
        when(versions.findMainVersionForUniverse(null)).thenReturn(Optional.empty());

        for (ConnectionType type : new ConnectionType[] {ConnectionType.JDBC, ConnectionType.PROXY}) {
            PhysicalSqlGateway.Shaped shaped = shaped(type);

            assertThat(shaped.rejected()).as(type.name()).isFalse();
            assertThat(shaped.sql().sql()).as(type.name()).isEqualTo(SQL);
        }
    }

    @Test
    @DisplayName("active main 에 규칙이 없으면 원본으로 간다")
    void mainWithoutRulesKeepsOriginal() {
        LayerVersion main = mock(LayerVersion.class);
        when(main.getVersionId()).thenReturn(MAIN_VERSION_ID);
        when(universes.resolve(CONN_ID, USER)).thenReturn(UNIVERSE_ID);
        when(versions.findMainVersionForUniverse(UNIVERSE_ID)).thenReturn(Optional.of(main));
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.hasAccessRules()).thenReturn(false);
        when(shaper.applyAccessRules(any(), any(), any()))
                .thenAnswer(inv -> AccessShaper.ShapeResult.notApplied(inv.getArgument(0)));
        when(factory.createAccessShaper(any(Long.class), anyString(), anyString(), any())).thenReturn(shaper);

        PhysicalSqlGateway.Shaped shaped = shaped(ConnectionType.JDBC);

        assertThat(shaped.rejected()).isFalse();
        assertThat(shaped.sql().sql()).isEqualTo(SQL);
    }

    private PhysicalSqlGateway.Shaped shaped(ConnectionType type) {
        DbSource conn = DbSource.builder()
                .id(CONN_ID).dbType(DbType.POSTGRESQL).connectionType(type).databaseName("db").build();
        return gateway.shaped(SQL, conn, USER, SqlExecutionOption.EXECUTE, "test", null);
    }
}
