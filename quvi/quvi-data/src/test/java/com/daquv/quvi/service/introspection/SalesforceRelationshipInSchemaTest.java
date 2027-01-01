package com.daquv.quvi.service.introspection;

import com.daquv.quvi.agent.nl2sql.prompt.SemanticSchemaBuilder;
import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.SalesforceStub;
import com.daquv.quvi.service.sql.SalesforceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.SalesforceStub.field;
import static com.daquv.quvi.fixture.SalesforceStub.masterDetail;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Salesforce 의 lookup·master-detail field 는 스키마 조회에서 관계의 종류, 가리키는 객체, 경로로 읽을 관계
 * 이름을 컬럼 comment 에 싣고, 그 comment 가 semantic column 의 description 으로 들어가면 에이전트의 GetTableSchema 에 그대로
 * 보인다. SOQL 에는 JOIN 이 없어 그것이 에이전트가 {@code Account.Owner.Name} 같은 경로를 쓰는 유일한 근거다.
 *
 * Rule: DB-A3
 */
class SalesforceRelationshipInSchemaTest {

    private final SalesforceStub stub = new SalesforceStub()
            .describe("Opportunity",
                    field("Id", "id"), field("Amount", "currency", 18, 2, null, null),
                    field("AccountId", "reference", 0, 0, "Account", "Account"))
            .describe("Invoice__c",
                    field("Id", "id"), masterDetail("Opportunity__c", "Opportunity__r", "Opportunity"));
    private final SalesforceService service = new SalesforceService(new EgressHttpClient(5_000L), 30, 20_000);
    private final SalesforceIntrospectionStrategy strategy = new SalesforceIntrospectionStrategy(service);
    private final DbSource source = stub.dbSource(51L);

    @AfterEach
    void stop() {
        stub.close();
    }

    @Test
    @DisplayName("lookup field 의 관계가 GetTableSchema 의 컬럼 description 에 보인다")
    void lookupReachesTheAgentsSchema() {
        Map<String, Object> column = schemaColumn("Opportunity", "AccountId");

        assertThat((String) column.get("description"))
                .contains("lookup to Account")
                .contains("relationship Account")
                .contains("Account.Name");
    }

    @Test
    @DisplayName("master-detail field 는 master-detail 로, 커스텀 관계 이름(__r)과 함께 보인다")
    void masterDetailReachesTheAgentsSchema() {
        Map<String, Object> column = schemaColumn("Invoice__c", "Opportunity__c");

        assertThat((String) column.get("description"))
                .contains("master-detail to Opportunity")
                .contains("relationship Opportunity__r")
                .contains("Opportunity__r.Name");
    }

    @Test
    @DisplayName("관계가 없는 field 는 label 만 싣는다")
    void plainFieldCarriesItsLabelOnly() {
        assertThat(schemaColumn("Opportunity", "Amount").get("description")).isEqualTo("Amount");
    }

    // 가져오기는 컬럼 comment 를 semantic column 의 description 으로 옮긴다 — manifest 는 그 description 을 싣는다.
    @SuppressWarnings("unchecked")
    private Map<String, Object> schemaColumn(String object, String fieldName) {
        List<Map<String, Object>> columns = new ArrayList<>();
        for (DbColumnMetadataDto c : strategy.listColumns(source, object, null)) {
            Map<String, Object> column = new LinkedHashMap<>();
            column.put("name", c.getColumnName());
            column.put("column", c.getColumnName());
            column.put("type", c.getMappedType());
            column.put("description", c.getComment());
            columns.add(column);
        }
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("name", object);
        table.put("dialect", "soql");
        table.put("columns", columns);
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(table));

        Map<String, Object> schema = SemanticSchemaBuilder.build(manifest, List.of(object));
        for (Map<String, Object> group : SemanticSchemaBuilder.groupsOf(schema)) {
            for (Map<String, Object> t : (List<Map<String, Object>>) group.get("tables")) {
                for (Map<String, Object> column : (List<Map<String, Object>>) t.get("columns")) {
                    if (fieldName.equals(column.get("name"))) {
                        return column;
                    }
                }
            }
        }
        throw new AssertionError(fieldName + " is not in the schema of " + object);
    }
}
