package com.daquv.quvi.service.sql;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 한 DB Source 에 묶인 표면에서 schema 없이 쓴 물리 테이블 이름이 여러 소스에 있으면, 소스 판정이 묶인 소스를
 * 고른 뒤 그 이름은 그 소스의 테이블의 schema 로 한정되어 나간다. 적힌 그대로 나가면 DB 가 session 기본 schema 의 같은 이름을
 * 읽는다 — 다른 테이블이거나 없는 테이블이다.
 *
 * Rule: SL-I2
 */
class PinnedSourceQualifiesASharedPhysicalNameTest {

    private static final Long VERSION_ID = 9L;
    private static final Long PINNED_BINDING = 2L;
    private static final String USER = "user1";

    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L)
            .dbType(DbType.POSTGRESQL)
            .connectionType(ConnectionType.JDBC)
            .databaseName("db")
            .build();

    // 두 소스가 같은 물리 이름 orders 를 다른 schema 에 둔다.
    private static final String MANIFEST = """
            {"semantic_tables": [
              {"name": "LocalOrders", "universe_source_id": 1,
               "node_relation": {"alias": "orders", "schema_name": "s1"},
               "columns": [{"name": "id", "column": "id"}]},
              {"name": "RemoteOrders", "universe_source_id": 2,
               "node_relation": {"alias": "orders", "schema_name": "s2"},
               "columns": [{"name": "id", "column": "id"}]}
            ], "expressions": []}
            """;

    private SemanticSqlGateway gateway;

    @BeforeEach
    void setUp() {
        SemanticService semanticService = mock(SemanticService.class);
        lenient().when(semanticService.findSemanticLayerJsonByVersionId(VERSION_ID)).thenReturn(MANIFEST);
        // 소스 판정은 같은 이름의 테이블을 호출자가 묶인 소스로 가른다.
        SqlSourceRouter router = mock(SqlSourceRouter.class);
        lenient().when(router.route(any(), any(), any())).thenAnswer(inv -> {
            Long pinned = inv.<Supplier<Long>>getArgument(2).get();
            return new SqlSourceRouter.Route(pinned, List.of("RemoteOrders"), null);
        });
        ExecutionUniverseResolver universes = mock(ExecutionUniverseResolver.class);
        lenient().when(universes.bindingOf(any(), any(), any())).thenReturn(PINNED_BINDING);
        UniverseService universeService = mock(UniverseService.class);
        lenient().when(universeService.dbConnectionForBinding(PINNED_BINDING)).thenReturn(Optional.of(CONNECTION));
        gateway = new SemanticSqlGateway(new SqlServiceFactory(), mock(SlVersionService.class), semanticService,
                universes, router, new StatementTargetResolver(universeService, null, null),
                AccessShapingFixtures.sameSource(), null);
    }

    @Test
    @DisplayName("묶인 소스로 정해진 문장의 schema 없는 물리 이름은 그 소스의 schema 로 한정된다")
    void sharedPhysicalNameIsQualifiedWithThePinnedSourcesSchema() {
        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(SemanticSqlRequest.builder()
                .sql("SELECT id FROM orders").userId(USER).connection(CONNECTION).versionId(VERSION_ID)
                .option(SqlExecutionOption.EXECUTE).build());

        assertThat(rewritten.rejected()).as(rewritten.rejectReason()).isFalse();
        assertThat(rewritten.route().universeSourceId()).isEqualTo(PINNED_BINDING);
        assertThat(rewritten.sql()).isEqualTo("SELECT id FROM s2.orders");
    }
}
