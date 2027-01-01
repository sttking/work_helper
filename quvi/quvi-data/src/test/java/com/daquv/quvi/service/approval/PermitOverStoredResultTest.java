package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowsService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseService;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.mock;

/**
 * Permit 를 쥔 사람이 자기 결과의 행을 읽는 시험의 바닥 — 실제 H2 위에 Hide from users(name)·Hide on screens(memo)·Hide from
 * everyone(ssn) 컬럼을 가진 저장 결과 한 항목과, 그 항목을 질문한 사람의 승인된 Permit 를 세운다.
 */
abstract class PermitOverStoredResultTest extends ApprovalIntegrationTest {

    static final String NAME = "홍길동";
    static final String MEMO = "특이사항";
    static final String SSN = "9001011234567";
    static final String DEPT = "영업";
    static final String MASKED = "***";
    static final String SQL = "SELECT name, memo, ssn, dept FROM emp";

    @Autowired Nl2sqlResultStorageService storage;
    @Autowired MaskedValueRegistry registry;
    @Autowired WorkflowRepository workflows;
    @Autowired UniverseService universeService;

    /** 저장 결과를 읽는 서비스 — Permit 판정은 시험의 시계를 쥔 PermitService 가 한다. */
    Nl2sqlResultRowsService rows() {
        return new Nl2sqlResultRowsService(storage, universeService, mock(DbBrowseService.class), permitService());
    }

    /** Universe 에서 한 사람이 질문한 turn 하나 — 항목 0 이 네 컬럼의 한 행이다. */
    String turnAskedBy(Long universeId, String asker) {
        String workflowId = "wf-permit-" + asker;
        workflows.save(Workflow.builder().workflowId(workflowId).userId(asker).universeId(universeId)
                .workflowStart(LocalDateTime.now()).workflowStatus(WorkflowStatus.completed).build());
        SqlResult live = new SqlResult(
                List.of(new ColumnHeader("name", ColumnType.VARCHAR), new ColumnHeader("memo", ColumnType.VARCHAR),
                        new ColumnHeader("ssn", ColumnType.VARCHAR), new ColumnHeader("dept", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{NAME, MEMO, SSN, DEPT})));
        Map<String, Object> manifest = manifest();
        Map<String, String> trace = Map.of("name", "name", "memo", "memo", "ssn", "ssn", "dept", "dept");
        registry.collect(workflowId, SensitiveMasker.catalog(manifest), SQL, trace, live);
        registry.forOperators().collect(workflowId, SensitiveMasker.operatorCatalog(manifest), SQL, trace, live);
        registry.forUsers().collect(workflowId, SensitiveMasker.userCatalog(manifest), SQL, trace, live);
        QueryResult item = new QueryResult(SQL, List.of(), live);
        item.setExecIndex(0);
        storage.saveItem(workflowId, asker, item);
        storage.finalizeTurn(workflowId, asker, new Nl2sqlResultStorageService.TurnRecord(
                NAME + " 님의 주민등록번호는 " + SSN + " 입니다.", List.of(), List.of(item)));
        registry.clear(workflowId);
        return workflowId;
    }

    /** 항목 하나가 Hide from everyone 컬럼뿐인 turn — 풀 것이 없는 결과. */
    String turnWithOnlyHideFromEveryone(Long universeId, String asker) {
        String workflowId = "wf-permit-everyone-" + asker;
        workflows.save(Workflow.builder().workflowId(workflowId).userId(asker).universeId(universeId)
                .workflowStart(LocalDateTime.now()).workflowStatus(WorkflowStatus.completed).build());
        String sql = "SELECT ssn, dept FROM emp";
        SqlResult live = new SqlResult(
                List.of(new ColumnHeader("ssn", ColumnType.VARCHAR), new ColumnHeader("dept", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{SSN, DEPT})));
        Map<String, Object> manifest = Map.of("semantic_tables", List.of(Map.of("columns", List.of(
                column("ssn", "HIDE_FROM_EVERYONE"), column("dept", "NONE")))));
        Map<String, String> trace = Map.of("ssn", "ssn", "dept", "dept");
        registry.collect(workflowId, SensitiveMasker.catalog(manifest), sql, trace, live);
        registry.forOperators().collect(workflowId, SensitiveMasker.operatorCatalog(manifest), sql, trace, live);
        registry.forUsers().collect(workflowId, SensitiveMasker.userCatalog(manifest), sql, trace, live);
        QueryResult item = new QueryResult(sql, List.of(), live);
        item.setExecIndex(0);
        storage.saveItem(workflowId, asker, item);
        storage.finalizeTurn(workflowId, asker,
                new Nl2sqlResultStorageService.TurnRecord(null, List.of(), List.of(item)));
        registry.clear(workflowId);
        return workflowId;
    }

    /** 그 사람이 그 결과에 승인된 Permit 를 쥐게 한다 — Universe 에 Approval Rule 이 있고 Universe Admin 이 결정한다. */
    void grantPermit(Long universeId, String requester, String workflowId, int days) {
        if (rules.findAll().stream().noneMatch(r -> universeId.equals(r.getUniverseId()))) {
            rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.UNIVERSE_ADMIN, null, 30);
        }
        String decider = person(universeId, QuviRole.UNIVERSE_ADMIN);
        ApprovalRequestService service = requestService();
        service.approve(service.request(requester, workflowId, ITEM, "why", days).id(), decider, null, null);
    }

    List<AuditLog> permitUses(String actor) {
        return auditLinesOf(actor).stream().filter(l -> l.getAction().equals("approval.permit-use")).toList();
    }

    static List<Object[]> drain(Nl2sqlResultRowsService.RowStream stream) {
        List<Object[]> out = new ArrayList<>();
        stream.stream(header -> { }, out::addAll);
        return out;
    }

    private static Map<String, Object> manifest() {
        return Map.of("semantic_tables", List.of(Map.of("columns", List.of(
                column("name", "HIDE_FROM_USERS"), column("memo", "HIDE_ON_SCREENS"),
                column("ssn", "HIDE_FROM_EVERYONE"), column("dept", "NONE")))));
    }

    private static Map<String, Object> column(String name, String level) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("column", name);
        element.put("mask_level", level);
        return element;
    }
}
