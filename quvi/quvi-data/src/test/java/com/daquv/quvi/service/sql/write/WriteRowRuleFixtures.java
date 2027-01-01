package com.daquv.quvi.service.sql.write;

import java.util.List;
import java.util.Map;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.analyze.WriteBreakdown;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 실물 셰이퍼로 도는 {@link WriteRowRules} — claims 는 신청자 자신의 줄만, claim_days 는 그 신청에 딸린 줄만 보인다. teams 의
 * 규칙은 teams 를 다시 읽는다. */
public final class WriteRowRuleFixtures {

    public static final DbSource POSTGRES = DbSource.builder().id(1L).dbType(DbType.POSTGRESQL)
            .connectionType(ConnectionType.JDBC).build();

    private WriteRowRuleFixtures() {
    }

    public static WriteRowRules rules() {
        Map<String, Object> manifest = Map.of("semantic_tables", List.of(
                table("claims", List.of("claim_id", "email", "status"),
                        "email = {{email}} OR 'managers' IN ({{groups}})"),
                table("claim_days", List.of("day_id", "claim_id", "amount"),
                        "EXISTS (SELECT 1 FROM claims c WHERE c.claim_id = claim_days.claim_id AND c.email = {{email}})"),
                table("teams", List.of("team_id", "email"),
                        "EXISTS (SELECT 1 FROM teams t WHERE t.team_id = teams.team_id AND t.email = {{email}})"),
                table("notes", List.of("note_id", "content"), null)),
                "expressions", List.of());
        AccessShaper shaper = new AccessShaper(new SemanticLayerLoader(null, null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return manifest;
            }
        }, "postgres");
        AccessShapingService real = AccessShapingFixtures.sameSource();
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shapeForConnection(anyString(), any(), any(), any(), anyString(), any())).thenAnswer(call ->
                real.shape(call.getArgument(0), shaper, call.getArgument(1), call.getArgument(3), "t",
                        call.getArgument(5), "user1"));
        return new WriteRowRules(shaping);
    }

    private static Map<String, Object> table(String name, List<String> columns, String where) {
        return Map.of("name", name, "node_relation", Map.of("alias", name),
                "columns", columns.stream().map(c -> Map.<String, Object>of("name", c, "column", c)).toList(),
                "access_rules", where == null ? List.of()
                        : List.of(Map.of("type", "where", "enforcement", "mandatory", "expression", where)));
    }

    public static RequestAttributes person(String email, String group) {
        return RequestAttributes.of(Map.of("email", email, "groups", List.of(group)));
    }

    public static WriteRowRules.Held hold(DbSource source, String sql, RequestAttributes person) {
        return rules().hold(source, "user1", WriteBreakdown.extract(sql, "postgres").statements(),
                List.of("claims", "claim_days", "teams"), person);
    }
}
