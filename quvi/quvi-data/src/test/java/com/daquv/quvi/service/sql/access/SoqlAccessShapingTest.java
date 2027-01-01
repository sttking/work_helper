package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Purpose: invariant — FROM 에 질의를 둘 수 없는 방언(SOQL)에서도 Access Rule 은 걸린다. 행 권한은 그 객체를 읽는 SELECT 의
 * WHERE 에 AND 로 이어지고(semi·anti-join 서브쿼리는 제 WHERE 에), 결과는 그 방언이 다시 읽을 수 있는 문장이다. 보이는 열을
 * 아는 열 권한은 목록 밖 field 와 {@code FIELDS(...)} 를 막는다. 이 문법에 자리가 없는 규칙(조건부 열 권한·물리 주소)과,
 * 관계 경로로 읽는 부모 객체·SELECT 목록의 서브쿼리로 읽는 자식 객체는 거부된다 — 걸지 못한 규칙을 건너뛰고 실행하지 않는다.
 *
 * Rule: AS-A16
 */
@DisplayName("SOQL 권한 셰이핑 — WHERE 에 잇는다")
class SoqlAccessShapingTest {

    private static Map<String, Object> table(String object, List<Map<String, Object>> rules, String... columns) {
        List<Map<String, Object>> elements = new ArrayList<>();
        for (String column : columns) {
            elements.add(Map.of("name", column, "column", column));
        }
        return Map.of("name", object, "node_relation", Map.of("alias", object), "columns", elements,
                "access_rules", rules);
    }

    private static Map<String, Object> rule(String type, String expression) {
        return Map.of("type", type, "enforcement", "mandatory", "expression", expression);
    }

    @SafeVarargs
    private static Map<String, Object> manifest(Map<String, Object>... tables) {
        return Map.of("semantic_tables", List.of(tables), "expressions", List.of());
    }

    private static final Map<String, Object> OPPORTUNITY_BY_REGION = table("Opportunity",
            List.of(rule("where", "Region__c = {{region}}")), "Id", "AccountId", "Amount", "Region__c");
    private static final Map<String, Object> ACCOUNT = table("Account", List.of(), "Id", "Name", "Industry");

    private static ShapeResult shape(String soql, Map<String, Object> manifest) {
        return AccessShaper.shape(soql, "soql", manifest);
    }

    private static void readsAsSoql(String soql) {
        assertThatCode(() -> SqlAst.parseOne(soql.replace("{{region}}", "'EMEA'"), Dialect.of("soql")))
                .as(soql).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("행 권한은 WHERE 가 없으면 WHERE 로, 있으면 AND 로 붙는다")
    void rowRuleJoinsTheWhere() {
        ShapeResult bare = shape("SELECT Id, Amount FROM Opportunity ORDER BY Amount DESC LIMIT 10",
                manifest(OPPORTUNITY_BY_REGION));
        ShapeResult filtered = shape("SELECT Id FROM Opportunity o WHERE Amount > 100 OR Amount < 0",
                manifest(OPPORTUNITY_BY_REGION));

        assertThat(bare.getShapedSql())
                .isEqualTo("SELECT Id, Amount FROM Opportunity WHERE (Region__c = {{region}}) ORDER BY Amount DESC LIMIT 10");
        assertThat(filtered.getShapedSql())
                .isEqualTo("SELECT Id FROM Opportunity o WHERE (Amount > 100 OR Amount < 0) AND (Region__c = {{region}})");
        assertThat(bare.getPlaceholders()).containsExactly("{{region}}");
        readsAsSoql(bare.getShapedSql());
        readsAsSoql(filtered.getShapedSql());
    }

    @Test
    @DisplayName("semi·anti-join 서브쿼리는 제 객체의 규칙을 제 WHERE 에 받는다")
    void subqueryGetsItsOwnObjectsRule() {
        ShapeResult result = shape(
                "SELECT Name FROM Account WHERE Id NOT IN (SELECT AccountId FROM Opportunity WHERE Amount > 0)",
                manifest(ACCOUNT, OPPORTUNITY_BY_REGION));

        assertThat(result.getShapedSql()).isEqualTo("SELECT Name FROM Account WHERE Id NOT IN "
                + "(SELECT AccountId FROM Opportunity WHERE (Amount > 0) AND (Region__c = {{region}}))");
        readsAsSoql(result.getShapedSql());
    }

    @Test
    @DisplayName("보이는 열을 아는 열 권한은 목록 밖 field 와 FIELDS(...) 를 막고, 목록 안은 그대로 둔다")
    void knownColumnListBlocksOutsideFields() {
        Map<String, Object> narrowed = manifest(table("Account", List.of(rule("column", "Id, Name")),
                "Id", "Name", "Industry"));

        ShapeResult outside = shape("SELECT Id, Industry FROM Account", narrowed);
        ShapeResult fields = shape("SELECT FIELDS(STANDARD) FROM Account", narrowed);
        ShapeResult inside = shape("SELECT Id, Name FROM Account WHERE Name LIKE 'A%'", narrowed);

        assertThat(outside.isRejected()).isTrue();
        assertThat(outside.getDeniedColumns()).isNotEmpty();
        assertThat(fields.isRejected()).isTrue();
        assertThat(inside.isRejected()).isFalse();
        assertThat(inside.getShapedSql()).isEqualTo("SELECT Id, Name FROM Account WHERE Name LIKE 'A%'");
    }

    @Test
    @DisplayName("보이는 열을 미리 알 수 없는 열 권한과 물리 주소 규칙은 거부한다")
    void rulesWithNoPlaceInSoqlAreRefused() {
        ShapeResult placeholderColumns = shape("SELECT Id FROM Account",
                manifest(table("Account", List.of(rule("column", "{{cols}}")), "Id", "Name")));
        ShapeResult relation = shape("SELECT Id FROM Account",
                manifest(table("Account", List.of(rule("relation", "{{period}}")), "Id", "Name")));

        assertThat(placeholderColumns.isRejected()).isTrue();
        assertThat(relation.isRejected()).isTrue();
    }

    @Test
    @DisplayName("조건 때문에 열을 가리는 열 권한은 quvi 가 목록을 계산해 낼 수 있어도 거부한다")
    void columnsHiddenOnAConditionAreRefused() {
        Map<String, Object> hide = Map.of("type", "column", "enforcement", "mandatory", "expression", "Industry",
                "condition", "'admins' IN ({{groups}})");
        Map<String, Object> manifest = manifest(table("Account", List.of(hide), "Id", "Name", "Industry"));

        ShapeResult staff = AccessShaper.shape("SELECT Id, Name FROM Account", "soql", manifest,
                RequestAttributes.of(Map.of("groups", List.of("staff"))), true);
        ShapeResult noAttributes = AccessShaper.shape("SELECT Id, Name FROM Account", "soql", manifest,
                RequestAttributes.empty(), true);

        assertThat(staff.isRejected()).isTrue();
        assertThat(noAttributes.isRejected()).isTrue();
    }

    @Test
    @DisplayName("관계 경로로 부모 객체를 읽는 문장은 이 소스에 규칙이 있으면 거부한다")
    void parentObjectThroughAPathIsRefusedWhileRulesExist() {
        ShapeResult withRules = shape("SELECT Id, Account.Name FROM Opportunity",
                manifest(ACCOUNT, OPPORTUNITY_BY_REGION));
        ShapeResult longPath = shape("SELECT o.Id, o.Account.Owner.Manager.Manager.Name FROM Opportunity o",
                manifest(ACCOUNT, OPPORTUNITY_BY_REGION));
        ShapeResult withoutRules = shape("SELECT Id, Account.Name FROM Opportunity",
                manifest(ACCOUNT, table("Opportunity", List.of(), "Id", "AccountId")));

        assertThat(withRules.isRejected()).isTrue();
        assertThat(withRules.getReason()).contains("Account.Name");
        assertThat(longPath.isRejected()).isTrue();
        assertThat(longPath.getReason()).contains("o.Account.Owner.Manager.Manager.Name");
        assertThat(withoutRules.isRejected()).isFalse();
    }

    @Test
    @DisplayName("FROM 객체에 규칙이 없어도 다른 객체에 규칙이 있으면 관계 경로로 읽는 문장은 거부한다")
    void parentObjectThroughAPathIsRefusedWhenOnlyTheParentHasRules() {
        ShapeResult result = shape("SELECT Id, Account.Name FROM Opportunity",
                manifest(table("Account", List.of(rule("where", "Industry = {{industry}}")), "Id", "Name", "Industry"),
                        table("Opportunity", List.of(), "Id", "AccountId")));

        assertThat(result.isRejected()).isTrue();
        assertThat(result.getReason()).contains("Account.Name");
    }

    @Test
    @DisplayName("SELECT 목록의 자식 관계 서브쿼리는 규칙이 자식·바깥·다른 객체 어디에 있든 거부하고, 규칙이 없으면 그대로 둔다")
    void childRelationshipSubqueryIsRefusedWhileRulesExist() {
        String soql = "SELECT Name, (SELECT LastName FROM Contacts) FROM Account";
        Map<String, Object> contact = table("Contact", List.of(), "Id", "LastName");

        ShapeResult childRule = shape(soql, manifest(ACCOUNT,
                table("Contact", List.of(rule("where", "LastName = {{name}}")), "Id", "LastName")));
        ShapeResult childDenied = AccessShaper.shape(soql, "soql", manifest(ACCOUNT,
                table("Contact", List.of(Map.of("type", "deny", "enforcement", "mandatory")), "Id", "LastName")),
                RequestAttributes.empty(), true);
        ShapeResult outerRule = shape(soql, manifest(contact,
                table("Account", List.of(rule("where", "Industry = {{industry}}")), "Id", "Name", "Industry")));
        ShapeResult otherRule = shape(soql, manifest(ACCOUNT, contact, OPPORTUNITY_BY_REGION));
        ShapeResult withoutRules = shape(soql, manifest(ACCOUNT, contact));

        assertThat(List.of(childRule, childDenied, outerRule, otherRule))
                .allSatisfy(result -> {
                    assertThat(result.isRejected()).isTrue();
                    assertThat(result.getReason()).contains("Contacts");
                });
        assertThat(withoutRules.isRejected()).isFalse();
    }

    @Test
    @DisplayName("semi-join 서브쿼리의 관계 경로는 바깥 SELECT 가 같은 이름의 객체를 읽어도 거부한다")
    void pathInASubqueryIsRefusedWhenTheOuterSelectReadsTheSameObject() {
        Map<String, Object> manifest = manifest(
                table("Account", List.of(rule("where", "Region__c = {{region}}")), "Id", "ParentId", "Industry", "Region__c"),
                table("Opportunity", List.of(), "Id", "AccountId", "Amount"));

        ShapeResult path = shape("SELECT Id FROM Account WHERE ParentId IN "
                + "(SELECT AccountId FROM Opportunity WHERE Account.Industry = 'Energy')", manifest);
        ShapeResult ownName = shape("SELECT Id FROM Account WHERE Account.ParentId IN "
                + "(SELECT AccountId FROM Opportunity WHERE Opportunity.Amount > 0)", manifest);

        assertThat(path.isRejected()).isTrue();
        assertThat(path.getReason()).contains("Account.Industry");
        assertThat(ownName.getShapedSql()).isEqualTo("SELECT Id FROM Account WHERE (Account.ParentId IN "
                + "(SELECT AccountId FROM Opportunity WHERE Opportunity.Amount > 0)) AND (Region__c = {{region}})");
    }
}
