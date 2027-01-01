package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: incident — 2026-08-04, Branch→main 병합이 500(NonUniqueResultException) 으로 전량
 *          롤백. main 에 같은 identity 의 expression 2행이 잔존했고, Branch 가 그것을 삭제해 DELETED diff 를
 *          적용하는 순간 1건 가정 finder 가 터졌다. 중복은 오래전 유입된 뒤 1:1 version copy 를 타고 매 병합마다
 *          이월돼 왔다.
 *
 *          <p>identity 는 name 이고 {@code unique (version_id, name)} 이 걸려 있으므로 <b>같은 name 의 두 번째
 *          행이 애초에 저장되지 않는다</b> — 사고의 전제 자체가 없어졌고, 이 테스트는 그 전제가 다시 생기지
 *          않는지(그리고 복사가 name·expr 을 그대로 옮기는지)를 본다. SQL 이 같아도 name 이 다르면 서로 다른
 *          항목이다.
 */
@DisplayName("name identity 중복 — 저장 단계에서 막힌다")
class SlExprIdentityDuplicateTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SlVersionDataCopyService dataCopyService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private SemanticJoinRepository joinRepository;

    private static final Integer DB_CONN_ID = 1;
    private static final String EXPR = "SUM(t_orders.amount)";

    /**
     * copyVersionData 만 단독으로 관찰하기 위한 <b>빈</b> 대상 version.
     * {@code versionService.createVersion} 은 직전 main 을 자동 복사하므로 여기 쓸 수 없다.
     */
    private LayerVersion emptyTargetVersion() {
        return versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(DB_CONN_ID))
                .version(900)
                .message("copy target")
                .branchName(LayerVersion.MAIN_BRANCH_NAME)
                .status(LayerVersionStatus.MERGED)
                .createdBy("tester")
                .build());
    }

    private LayerVersion createMainWithTable() {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        SemanticTable model = tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId()).universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("orders").tableName("t_orders").build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(model.getVersionId())
                .tableId(model.getTableId())
                .name("amount").column("amount").type("number")
                .visibility(ColumnVisibility.INCLUDED)
                .build());
        return main;
    }

    @Test
    @DisplayName("한 version 에 같은 name 의 expression 두 행은 저장되지 않는다")
    void secondExpressionWithSameNameIsRejected() {
        LayerVersion main = createMainWithTable();
        expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(main.getVersionId()).name("총금액").expr(EXPR).build());

        assertThatThrownBy(() -> expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(main.getVersionId()).name("총금액").expr("SUM(t_orders.other)").build()))
                .as("unique (version_id, name) 가 두 번째 행을 막아야 한다 — 이 제약이"
                        + " 없으면 2026-08-04 사고의 전제가 되살아난다")
                .isInstanceOf(Exception.class);
    }

    @Test
    @DisplayName("SQL 이 같아도 name 이 다르면 서로 다른 항목이다")
    void sameSqlUnderDifferentNamesAreDifferentItems() {
        LayerVersion main = createMainWithTable();
        expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(main.getVersionId()).name("총금액").expr(EXPR).build());
        expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(main.getVersionId()).name("합계").expr(EXPR).build());

        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(main.getVersionId()))
                .extracting(SemanticExpression::getName).containsExactly("총금액", "합계");
    }

    @Test
    @DisplayName("join 도 같은 제약을 받는다")
    void secondJoinWithSameNameIsRejected() {
        LayerVersion main = createMainWithTable();
        String joinExpr = "LEFT JOIN t_items ON t_orders.id = t_items.order_id";
        joinRepository.saveAndFlush(SemanticJoin.builder()
                .versionId(main.getVersionId()).name("주문_항목").expr(joinExpr).build());

        assertThatThrownBy(() -> joinRepository.saveAndFlush(SemanticJoin.builder()
                .versionId(main.getVersionId()).name("주문_항목").expr(joinExpr + " AND 1 = 1").build()))
                .isInstanceOf(Exception.class);
    }

    @Test
    @DisplayName("property — copyVersionData 후 대상 version 에 같은 name 의 중복은 0 이고 name·expr 이 그대로다")
    void copyVersionDataKeepsNameAndExprWithoutDuplicates() {
        LayerVersion source = createMainWithTable();
        expressionRepository.saveAndFlush(SemanticExpression.builder()
                .versionId(source.getVersionId()).name("총금액").expr("/* 합계 */ " + EXPR).build());
        String joinExpr = "LEFT JOIN t_items ON t_orders.id = t_items.order_id";
        joinRepository.saveAndFlush(SemanticJoin.builder()
                .versionId(source.getVersionId()).name("주문_항목").expr(joinExpr).build());

        LayerVersion target = emptyTargetVersion();
        dataCopyService.copyVersionData(source.getVersionId(), target.getVersionId());

        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(target.getVersionId()))
                .extracting(SemanticExpression::getName, SemanticExpression::getExpr)
                .containsExactly(tuple("총금액", "/* 합계 */ " + EXPR));
        assertThat(joinRepository.findByVersionIdOrderByNameAsc(target.getVersionId()))
                .extracting(SemanticJoin::getName, SemanticJoin::getExpr)
                .containsExactly(tuple("주문_항목", joinExpr));
    }
}
