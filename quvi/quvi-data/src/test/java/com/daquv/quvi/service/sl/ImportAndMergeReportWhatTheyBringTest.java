package com.daquv.quvi.service.sl;

import com.daquv.quvi.controller.SemanticLayerController;
import com.daquv.quvi.dto.sl.SlDdlImportRequest;
import com.daquv.quvi.dto.sl.SlImportResultDto;
import com.daquv.quvi.dto.sl.SlValidationResult;
import com.daquv.quvi.dto.sl.ValidationIssue;
import com.daquv.quvi.dto.sl.ValidationIssue.IssueType;
import com.daquv.quvi.dto.sl.ValidationIssue.Severity;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — 저장 관문을 지나지 않는 import 와 merge 는 그 변경이 새로 남긴 검증 issue 를 결과에 싣는다. import 결과는
 * 같은 Branch 의 import 전과, merge 미리보기는 Branch 의 merge base 와 견주므로 바꾸기 전에도 있던 issue 는 싣지 않는다. 인용 없이
 * 쓴 이름은 깨진 것이 아니라 싣지 않고, ERROR 가 앞에 온다. 알리기만 하고 막지 않는다 — import 는 쓰이고 merge 는 그대로 된다.
 *
 * Rule: SL-C14
 */
class ImportAndMergeReportWhatTheyBringTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String OPERATOR_ID = "sl-c14-operator";

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SemanticLayerController semanticLayer;
    @Autowired private SlValidationService validationService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private UserRepository users;
    @PersistenceContext private EntityManager em;

    private Long universeId;
    private String orders;

    @BeforeEach
    void setUp() {
        universeId = universeIdFor(DB_CONN_ID);
        // 화면과 agent 가 함께 부르는 컨트롤러로 들인다 — 그 범위 검사는 호출자가 그 Universe 에 선 사람이기를 요구한다.
        User operator = users.findLive(OPERATOR_ID).orElseGet(() -> users.save(
                User.builder().userId(OPERATOR_ID).userPwd("").userNm("Operator").build()));
        operator.assignUniverse(universeId);
        users.saveAndFlush(operator);
        UserFixtures.setAuthentication(operator, UserFixtures.OPERATOR_ROLES);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "init");
        orders = "ord_" + UUID.randomUUID().toString().substring(0, 6);
        // main 에 이미 있는 issue 둘 — 깨진 인용 하나와, 질의에서 빠진 컬럼을 쓰는 Expression 하나.
        SemanticTable table = tableRepository.save(SemanticTable.builder().versionId(main.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID)).name(orders).tableName(orders)
                .description("[[ghost_before]] 기준으로 본다").build());
        columnRepository.save(SemanticColumn.builder().versionId(main.getVersionId()).tableId(table.getTableId())
                .name("amount").column("amount").type("NUMBER").visibility(ColumnVisibility.INCLUDED).build());
        columnRepository.save(SemanticColumn.builder().versionId(main.getVersionId()).tableId(table.getTableId())
                .name("status").column("status").type("VARCHAR").visibility(ColumnVisibility.EXCLUDED).build());
        expressionRepository.save(SemanticExpression.builder().versionId(main.getVersionId()).name("old_status")
                .expr("MAX(" + orders + ".status)").build());
        em.flush();
        em.clear();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anImportResultCarriesOnlyWhatTheImportBrought() {
        Long branch = branch("imp");
        String ddl = """
                CREATE TABLE PAYMENTS (PAY_ID INT, AMOUNT INT);
                COMMENT ON TABLE PAYMENTS IS '[[ghost_after]] 를 따르고 %s 와 묶인다';
                """.formatted(orders);

        SlImportResultDto result = semanticLayer.importDdl(branch, new SlDdlImportRequest(1L, null, null, ddl))
                .getBody().getData();

        assertThat(result.getTablesCreated()).isEqualTo(1);
        SlValidationResult introduced = result.getNewValidationIssues();
        assertThat(introduced.getIssues())
                .extracting(ValidationIssue::getType, ValidationIssue::getEntityName)
                .containsExactly(tuple(IssueType.DESCRIPTION_CITATION_BROKEN, "PAYMENTS"));
        assertThat(introduced.getIssues().get(0).getMessage()).contains("ghost_after");
        assertThat(introduced.getWarnCount()).isEqualTo(1);
        assertThat(introduced.getErrorCount()).isZero();
        // 같은 설명이 인용 없이 쓴 이름도 validation 에는 나온다 — 결과에서 빠진 것은 놓친 것이 아니라 뺀 것이다.
        assertThat(validationService.validateVersion(branch).getIssues())
                .extracting(ValidationIssue::getType, ValidationIssue::getEntityName)
                .contains(tuple(IssueType.DESCRIPTION_UNCITED_NAME, "PAYMENTS"));
    }

    @Test
    void aMergePreviewCarriesOnlyWhatTheBranchBrought_andTheMergeStillGoesThrough() {
        Long branch = branch("mrg");
        // JSON import 처럼 저장 관문을 지나지 않고 든 것 — 없는 컬럼을 쓰는 Expression 과, 질의에서 빠진 컬럼을 쓰는 Gold SQL.
        expressionRepository.save(SemanticExpression.builder().versionId(branch).name("broken")
                .expr("SUM(" + orders + ".no_such_column)").build());
        EvalCase test = evalCaseRepository.save(EvalCase.builder().universeId(universeId).versionId(branch)
                .caseKey(EvalCaseVersionService.newCaseKey()).displayNo(1).build());
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(test.getId()), "goldSql",
                "SELECT " + orders + ".status FROM " + orders);
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(test.getId()), "inputQuestion",
                "상태별 주문");
        em.flush();
        em.clear();

        SlValidationResult introduced = versionService.previewMergeValidation(branch);

        assertThat(introduced.getIssues()).extracting(ValidationIssue::getType).containsExactly(
                IssueType.EXPRESSION_COLUMN_NOT_FOUND, IssueType.TEST_COLUMN_INACTIVE);
        assertThat(introduced.getIssues().get(0).getSeverity()).isEqualTo(Severity.ERROR);
        assertThat(introduced.getIssues()).extracting(ValidationIssue::getEntityName)
                .containsExactly("broken", "상태별 주문");

        LayerVersion newMain = mergeService.merge("tester", branch);
        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(newMain.getVersionId()))
                .extracting(SemanticExpression::getName).contains("broken");
    }

    private Long branch(String prefix) {
        return versionService.createBranchForUniverse(universeId, prefix + "-" + orders, "b", "tester").getVersionId();
    }
}
