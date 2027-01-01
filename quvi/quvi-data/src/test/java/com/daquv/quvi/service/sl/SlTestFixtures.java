package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import org.springframework.test.util.ReflectionTestUtils;

public final class SlTestFixtures {

    public static final Long VERSION_ID = 100L;
    public static final Long VERSION_ID_2 = 200L;
    public static final Integer DB_CONNECTION_ID = 10;
    /** semantic model 의 소스 좌표(binding). 단위 테스트는 repository 를 mock 하므로 값만 맞으면 된다. */
    public static final Long UNIVERSE_SOURCE_ID = 55L;

    private SlTestFixtures() {
    }

    // ===== Model =====

    public static SemanticTable createTable(Long tableId, Long versionId, String name, String tableName) {
        SemanticTable model = SemanticTable.builder()
                .versionId(versionId)
                .universeSourceId(UNIVERSE_SOURCE_ID)
                .name(name)
                .tableName(tableName)
                .build();
        ReflectionTestUtils.setField(model, "tableId", tableId);
        return model;
    }

    public static SemanticTable createTable(Long tableId, String name, String tableName) {
        return createTable(tableId, VERSION_ID, name, tableName);
    }

    public static SemanticTable createTableFull(Long tableId, Long versionId, String name,
                                               String description, String dbName,
                                               String schemaName, String tableName) {
        SemanticTable model = SemanticTable.builder()
                .versionId(versionId)
                .universeSourceId(UNIVERSE_SOURCE_ID)
                .name(name)
                .description(description)
                .dbName(dbName)
                .schemaName(schemaName)
                .tableName(tableName)
                .build();
        ReflectionTestUtils.setField(model, "tableId", tableId);
        return model;
    }

    // ===== Element =====

    public static SemanticColumn createColumn(Long columnId, Long tableId, String name,
                                                ColumnVisibility type, String dataType, String column) {
        SemanticColumn element = SemanticColumn.builder()
                .versionId(VERSION_ID)
                .tableId(tableId)
                .name(name)
                .visibility(type)
                .type(dataType)
                .column(column)
                .build();
        ReflectionTestUtils.setField(element, "columnId", columnId);
        return element;
    }

    public static SemanticColumn createColumn(Long columnId, Long tableId, String name, String column) {
        return createColumn(columnId, tableId, name, ColumnVisibility.INCLUDED, "number", column);
    }

    public static SemanticColumn createDimension(Long columnId, Long tableId, String name, String column) {
        return createColumn(columnId, tableId, name, ColumnVisibility.INCLUDED, "string", column);
    }

    // ===== Expression =====
    // identity = name. 설명은 expr 안 주석이다.

    public static SemanticExpression createExpression(Long expressionId, Long versionId, String name, String expr) {
        SemanticExpression expression = SemanticExpression.builder()
                .versionId(versionId)
                .name(name != null ? name : "expression_" + expressionId)
                .expr(expr)
                .build();
        ReflectionTestUtils.setField(expression, "expressionId", expressionId);
        return expression;
    }

    public static SemanticExpression createExpression(Long expressionId, String name, String expr) {
        return createExpression(expressionId, VERSION_ID, name, expr);
    }

    public static SemanticExpression createExpressionFull(Long expressionId, Long versionId, String name,
                                                  String description, String label, String expr) {
        // label 인자는 무시. 설명은 expr 맨 앞 주석으로 합친다.
        SemanticExpression expression = SemanticExpression.builder()
                .versionId(versionId)
                .name(name != null ? name : "expression_" + expressionId)
                .expr(ExprComments.withHeader(expr, description))
                .build();
        ReflectionTestUtils.setField(expression, "expressionId", expressionId);
        return expression;
    }

    // ===== Join =====

    public static SemanticJoin createJoin(Long joinId, Long versionId, String from, String to,
                                          String left, String right) {
        String expr = "LEFT JOIN " + to + " ON " + from + "." + left + " = " + to + "." + right;
        SemanticJoin join = SemanticJoin.builder()
                .versionId(versionId)
                .name("join_" + joinId)
                .expr(expr)
                .build();
        ReflectionTestUtils.setField(join, "joinId", joinId);
        return join;
    }

    public static SemanticJoin createJoin(Long joinId, String from, String to,
                                          String left, String right) {
        return createJoin(joinId, VERSION_ID, from, to, left, right);
    }

    public static SemanticJoin createJoinFull(Long joinId, Long versionId, String expr,
                                              String description) {
        SemanticJoin join = SemanticJoin.builder()
                .versionId(versionId)
                .name("join_" + joinId)
                .expr(ExprComments.withHeader(expr, description))
                .build();
        ReflectionTestUtils.setField(join, "joinId", joinId);
        return join;
    }

    // ===== Version =====

    /**
     * 단위 테스트용 Universe anchor. DbSource id 와 <b>일부러 다른 값</b>이라, 둘을 뒤바꿔 쓴 코드가
     * 우연히 통과하지 못한다(둘 다 숫자라 값이 같으면 그 실수가 안 보인다).
     */
    public static Long universeIdOf(Integer dbConnectionId) {
        return dbConnectionId == null ? null : dbConnectionId + 900_000L;
    }

    public static LayerVersion createVersion(Long versionId, Integer dbConnectionId,
                                                Integer version, String message) {
        return createVersion(versionId, dbConnectionId, version, message,
                LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE);
    }

    public static LayerVersion createVersion(Long versionId, Integer dbConnectionId,
                                                Integer version, String message,
                                                String branchName, LayerVersionStatus status) {
        LayerVersion v = LayerVersion.builder()
                
                .universeId(universeIdOf(dbConnectionId))
                .version(version)
                .message(message)
                .branchName(branchName)
                .status(status)
                .createdBy("system")
                .build();
        ReflectionTestUtils.setField(v, "versionId", versionId);
        return v;
    }

    public static LayerVersion createBranchVersion(Long versionId, Integer dbConnectionId,
                                             Integer version, String branchName,
                                             Long sourceVersionId) {
        LayerVersion v = LayerVersion.builder()
                
                .universeId(universeIdOf(dbConnectionId))
                .version(version)
                .message(branchName)
                .branchName(branchName)
                .sourceVersionId(sourceVersionId)
                .status(LayerVersionStatus.ACTIVE)
                .createdBy("testUser")
                .build();
        ReflectionTestUtils.setField(v, "versionId", versionId);
        return v;
    }
}
