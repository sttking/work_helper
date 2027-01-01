package com.daquv.quvi.service.dbbrowse;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.dbbrowse.ShapedSqlDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.universe.UniverseSourceViewService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 권한 적용본 보기는 편집기가 DB 로 보내는 문장을 그대로 보이되 아무것도 실행하지 않고,
 * 편집기 실행과 같은 관문의 거부를 그대로 따른다. 이 문장은 DB 도구에서 같은 행이 나오라고 보이는 것이라
 * 관문이 만든 실행문과 한 글자도 달라서는 안 된다.
 *
 * <p>협력자는 흉내내고 단언은 값의 흐름이다.
 *
 * Rule: AS-I9, AS-I11, CW-C16
 */
class DbBrowseShapedSqlViewTest {

    private static final String AUTHORED = "SELECT * FROM Orders";
    private static final String SHAPED = "SELECT * FROM sales.T002M235 WHERE dept = 'A01'";

    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L)
            .dbType(DbType.POSTGRESQL)
            .databaseName("db")
            .build();

    private record Harness(DbBrowseService service, SqlExecutor executor) {
    }

    private static SemanticSqlGateway.Rewritten rewritten(String sql, String rejectReason) {
        return new SemanticSqlGateway.Rewritten(sql, rejectReason, List.of(), List.of(),
                java.util.Map.of(), java.util.Map.of(), Set.of(), null, null, null);
    }

    private static Harness harness(SemanticSqlGateway.Rewritten rewritten,
            SemanticSqlGateway.Executable executable) {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(CONNECTION));
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(rewritten);
        when(semantic.toExecutable(any(), any())).thenReturn(executable);
        SqlExecutor executor = mock(SqlExecutor.class);
        DbBrowseService service = new DbBrowseService(connections,
                mock(UniverseSourceViewService.class), mock(SettingService.class),
                mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class),
                mock(AccessShapingService.class), mock(ReverseCodeMappingApplier.class));
        return new Harness(service, executor);
    }

    private static SemanticSqlGateway.Executable executable(String sql, boolean accessApplied,
            List<String> placeholders) {
        return new SemanticSqlGateway.Executable(ExecutableSqlFixtures.of(sql), null, false, null,
                List.of(), false, accessApplied, List.of(), List.of(), placeholders, Set.of(),
                AUTHORED, List.of());
    }

    @Test
    @DisplayName("권한 적용본은 관문이 만든 실행문 그대로다 — 실행은 하지 않는다")
    void showsTheGateStatementWithoutRunningIt() {
        Harness h = harness(rewritten(SHAPED, null), executable(SHAPED, true, List.of()));

        ShapedSqlDto dto = h.service().shapedSql("user", null, AUTHORED);

        assertThat(dto.sql()).isEqualTo(SHAPED);
        assertThat(dto.accessApplied()).isTrue();
        assertThat(dto.placeholders()).isEmpty();
        verifyNoInteractions(h.executor());
    }

    @Test
    @DisplayName("채워지지 않은 변수가 남으면 알린다 — 그 문장은 DB 도구에서 그대로 돌릴 수 없다")
    void reportsPlaceholdersLeftInTheStatement() {
        String handedOff = "SELECT * FROM sales.T002M235 WHERE dept = {{dept}}";
        Harness h = harness(rewritten(handedOff, null), executable(handedOff, true, List.of("dept")));

        assertThat(h.service().shapedSql("user", null, AUTHORED).placeholders()).containsExactly("dept");
    }

    @Test
    @DisplayName("문장에 들어간 규칙을 알려 준다 — 화면이 어느 자리가 권한인지 짚는 근거다")
    void listsTheRulesThatEnteredTheStatement() {
        String shaped = "SELECT * FROM (SELECT * FROM sales.T002M235 WHERE (dept = 'A01')) T002M235";
        List<AccessShaper.AppliedRule> applied = List.of(
                new AccessShaper.AppliedRule("T002M235", "where", "dept = 'A01'", "Orders", "내 부서 주문만"),
                // 같은 규칙이 다른 자리에 또 들어가도 한 줄이다
                new AccessShaper.AppliedRule("T002M235", "where", "dept = 'A01'", "Orders", "내 부서 주문만"));
        Harness h = harness(rewritten(shaped, null), new SemanticSqlGateway.Executable(
                ExecutableSqlFixtures.of(shaped), null, false, null, List.of(), false, true, List.of(),
                applied, List.of(), Set.of(), AUTHORED, List.of()));

        assertThat(h.service().shapedSql("user", null, AUTHORED).rules())
                .containsExactly(new ShapedSqlDto.Rule("T002M235", "Orders", "where", "내 부서 주문만"));
    }

    @Test
    @DisplayName("권한이 걸리지 않은 문장은 걸리지 않았다고 답한다")
    void saysWhenNoAccessRuleApplied() {
        Harness h = harness(rewritten(SHAPED, null), executable(SHAPED, false, List.of()));

        ShapedSqlDto dto = h.service().shapedSql("user", null, AUTHORED);

        assertThat(dto.accessApplied()).isFalse();
        assertThat(dto.rules()).isEmpty();
    }

    @Test
    @DisplayName("관문이 거부하면 편집기 실행처럼 예외다 — 보일 문장이 없다")
    void refusesLikeTheEditorWhenTheGateRejects() {
        Harness h = harness(rewritten(null, "이 조회가 가리키는 테이블은 지금 연결된 DB Source 에 없습니다."), null);

        assertThatThrownBy(() -> h.service().shapedSql("user", null, AUTHORED))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("지금 연결된 DB Source 에 없습니다");
    }
}
