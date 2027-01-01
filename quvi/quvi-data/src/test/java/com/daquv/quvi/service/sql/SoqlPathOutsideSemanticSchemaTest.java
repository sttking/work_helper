package com.daquv.quvi.service.sql;

import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — SOQL 의 관계 경로도 semantic schema 밖이면 실행문이 되지 않는다. 경로는 칸마다 그 관계를 맡은 lookup
 * field 가 지금 객체의 semantic 컬럼이고, 가리키는 객체가 semantic table 이고, 끝 칸이 그 table 의 semantic 컬럼일 때만
 * 안이다 — 깊이와 자리(SELECT·WHERE·ORDER BY·GROUP BY·semi-join 서브쿼리)와 무관하다. 경로를 따라갈 길이 없으면(object
 * metadata 를 못 읽는 연결) 경로는 밖이다. {@code FIELDS(...)} 는 짚는 열이 없어 판정할 수 없으므로 거부된다.
 *
 * Rule: SL-I69
 */
@DisplayName("SOQL 관계 경로 — semantic schema 밖이면 거부")
class SoqlPathOutsideSemanticSchemaTest {

    private static final Dialect SOQL = Dialect.of("soql");

    private static Map<String, Object> table(String object, String... columns) {
        List<Map<String, Object>> elements = new ArrayList<>();
        for (String column : columns) {
            Map<String, Object> element = new LinkedHashMap<>();
            element.put("name", column);
            element.put("column", column);
            elements.add(element);
        }
        return Map.of("name", object, "node_relation", Map.of("alias", object), "columns", elements);
    }

    // User 는 Semantic Layer 에 있지만 Profile 은 없다. Account 의 Phone 은 들이지 않았다.
    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(
                    table("Contact", "Id", "LastName", "AccountId", "OwnerId"),
                    table("Account", "Id", "Name", "Industry", "OwnerId"),
                    table("User", "Id", "Name", "ProfileId", "ManagerId"),
                    table("Opportunity", "Id", "AccountId", "Amount")),
            "expressions", List.of());

    private static final Map<String, SemanticSchemaGuard.Relationship> RELATIONSHIPS = Map.of(
            "contact.account", new SemanticSchemaGuard.Relationship("AccountId", List.of("Account")),
            "contact.owner", new SemanticSchemaGuard.Relationship("OwnerId", List.of("User")),
            "account.owner", new SemanticSchemaGuard.Relationship("OwnerId", List.of("User")),
            "user.manager", new SemanticSchemaGuard.Relationship("ManagerId", List.of("User")),
            "user.profile", new SemanticSchemaGuard.Relationship("ProfileId", List.of("Profile")),
            "opportunity.account", new SemanticSchemaGuard.Relationship("AccountId", List.of("Account")));

    private static SemanticSchemaGuard.Verdict judge(String soql) {
        return SemanticSchemaGuard.judge(soql, SOQL, MANIFEST, null, null, RequestAttributes.empty(),
                (object, relationship) -> RELATIONSHIPS.get((object + "." + relationship).toLowerCase()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT Id, Account.Name, Account.Owner.Name FROM Contact",
            "SELECT c.Id, c.Account.Owner.Name FROM Contact c WHERE c.Account.Industry = 'Energy'",
            "SELECT c.Account.Owner.Manager.Name FROM Contact c",
            "SELECT Id FROM Contact c WHERE c.Account.Owner.Manager.Manager.Manager.Name = 'Smith'",
            "SELECT Account.Name, COUNT(Id) FROM Contact GROUP BY Account.Name ORDER BY Account.Name",
            "SELECT Id FROM Account WHERE Id IN (SELECT AccountId FROM Opportunity WHERE Account.Industry = 'Energy')"})
    @DisplayName("lookup field·대상 객체·끝 field 가 모두 semantic schema 안이면 통과한다")
    void pathInsideSchemaPasses(String soql) {
        assertThat(judge(soql).passed()).as(soql).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT Id, Account.Phone FROM Contact",
            "SELECT Id FROM Contact WHERE Account.Phone != null",
            "SELECT Id FROM Contact ORDER BY Account.Owner.Profile.Name",
            "SELECT c.Account.Owner.Manager.Phone FROM Contact c",
            "SELECT c.ReportsTo.Account.Owner.Manager.Name FROM Contact c",
            "SELECT Id FROM Contact c WHERE c.Account.Owner.Manager.Manager.Profile.Name = 'Admin'",
            "SELECT Account.Phone, COUNT(Id) FROM Contact GROUP BY Account.Phone",
            "SELECT Id FROM Account WHERE Id IN (SELECT AccountId FROM Opportunity WHERE Account.Phone = '1')",
            "SELECT Id, ReportsTo.Name FROM Contact"})
    @DisplayName("끝 field 나 대상 객체가 밖이거나 관계가 없으면 열 거부다 — 자리와 깊이와 무관하다")
    void pathOutsideSchemaIsRefused(String soql) {
        SemanticSchemaGuard.Verdict verdict = judge(soql);

        assertThat(verdict.refusal()).as(soql).isNotNull();
        assertThat(verdict.refusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_COLUMN);
    }

    @Test
    @DisplayName("관계를 맡은 lookup field 가 숨었으면 그 관계로 부모를 읽지 못한다")
    void hiddenLookupFieldClosesThePath() {
        Map<String, Object> manifest = Map.of(
                "semantic_tables", List.of(table("Contact", "Id", "LastName"), table("Account", "Id", "Name")),
                "expressions", List.of());

        SemanticSchemaGuard.Verdict verdict = SemanticSchemaGuard.judge("SELECT Id, Account.Name FROM Contact", SOQL,
                manifest, null, null, RequestAttributes.empty(),
                (object, relationship) -> RELATIONSHIPS.get((object + "." + relationship).toLowerCase()));

        assertThat(verdict.refusal()).isNotNull();
        assertThat(verdict.refusal().names()).containsExactly("Account.Name");
    }

    @Test
    @DisplayName("관계를 따라갈 길이 없는 연결에서는 경로가 밖이다")
    void noWayToFollowMeansOutside() {
        SemanticSchemaGuard.Verdict verdict = SemanticSchemaGuard.judge("SELECT Id, Account.Name FROM Contact", SOQL,
                MANIFEST, null, null, RequestAttributes.empty(), null);

        assertThat(verdict.refusal()).isNotNull();
    }

    @Test
    @DisplayName("object metadata 를 못 읽으면 판정 불가로 거부한다")
    void unreadableMetadataRefuses() {
        SemanticSchemaGuard.Verdict verdict = SemanticSchemaGuard.judge("SELECT Id, Account.Name FROM Contact", SOQL,
                MANIFEST, null, null, RequestAttributes.empty(), (object, relationship) -> {
                    throw new IllegalStateException("down");
                });

        assertThat(verdict.passed()).isFalse();
        assertThat(verdict.unreadable()).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECT FIELDS(ALL) FROM Account LIMIT 200", "SELECT FIELDS(STANDARD) FROM Account",
            "SELECT Name, FIELDS(CUSTOM) FROM Account LIMIT 200"})
    @DisplayName("FIELDS(...) 는 판정할 수 없어 거부한다")
    void fieldsIsRefused(String soql) {
        SemanticSchemaGuard.Verdict verdict = judge(soql);

        assertThat(verdict.passed()).isFalse();
        assertThat(verdict.unreadable()).contains("FIELDS");
    }
}
