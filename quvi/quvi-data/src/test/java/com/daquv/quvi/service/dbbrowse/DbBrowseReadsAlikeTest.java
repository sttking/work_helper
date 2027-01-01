package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 알림 응답 화면이 저장본을 남에게 그대로 보이는 것은 그 문장에 두 사람 누구에게도 Access Rule 이 걸리지
 * 않고 실행 문장이 같을 때뿐이다. 규칙이 걸린 문장은 같아 보여도 같다고 하지 않는다 — 규칙의 변수는 여는 사람 요청의 속성으로
 * 채워져 다른 사람의 셰이핑을 재현할 수 없다.
 */
class DbBrowseReadsAlikeTest {

    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();
    private static final String SQL = "SELECT lot_no FROM WIP_LOT_DAILY";

    @Test
    void 규칙이_없고_실행_문장이_같으면_같다() {
        DbBrowseService service = service(Map.of(
                "owner", ExecutableSqlFixtures.executable("SELECT lot_no FROM t"),
                "kim", ExecutableSqlFixtures.executable("SELECT lot_no FROM t")));

        assertThat(service.readsAlike(CONNECTION, SQL, "owner", "kim")).isTrue();
    }

    @Test
    void 실행_문장이_다르면_다르다() {
        DbBrowseService service = service(Map.of(
                "owner", ExecutableSqlFixtures.executable("SELECT lot_no FROM t"),
                "kim", ExecutableSqlFixtures.executable("SELECT lot_no FROM t WHERE team = '1'")));

        assertThat(service.readsAlike(CONNECTION, SQL, "owner", "kim")).isFalse();
    }

    @Test
    void 규칙이_걸린_문장은_같아_보여도_같다고_하지_않는다() {
        String shaped = "SELECT lot_no FROM t WHERE team = 'A'";
        List<AccessShaper.AppliedRule> rules = List.of(new AccessShaper.AppliedRule("t", "ROW", "team = {{team}}"));
        DbBrowseService service = service(Map.of(
                "owner", ExecutableSqlFixtures.executable(shaped, true, rules),
                "kim", ExecutableSqlFixtures.executable(shaped, true, rules)));

        assertThat(service.readsAlike(CONNECTION, SQL, "owner", "kim")).isFalse();
    }

    private static DbBrowseService service(Map<String, SemanticSqlGateway.Executable> byUser) {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(SQL));
        when(semantic.toExecutable(any(), any())).thenAnswer(inv ->
                byUser.get(((SemanticSqlRequest) inv.getArgument(1)).userId()));
        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), mock(SqlExecutor.class),
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class),
                mock(AccessShapingService.class), mock(ReverseCodeMappingApplier.class));
    }
}
