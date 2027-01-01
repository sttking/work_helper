package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.dbbrowse.AgentWriteService;
import com.daquv.quvi.service.report.MaskedHeadRunner;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.report.ReportDatasetSource;
import com.daquv.quvi.service.savedsql.FormatFieldResolver;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseShareGate;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — a Data Endpoint holding a statement that is not read-only is approved once, when it is made:
 * making it runs nothing and leaves it pending until a Universe Admin or System Admin approves it, and an approval of one
 * definition does not approve the edit that replaced it. Once approved, a call by anyone it is shared to runs at once, as
 * the caller, with no question — even where no person could be asked — and answers what it changed, never
 * confirmRequired. Every other check of the call still refuses it before anything runs: a person it is not shared with,
 * a pending one, an owner who lost the role, a value outside its declaration, a statement the write judgment refuses.
 * Rows changed over the result row cap answer as not applied. Its tool says first that each call changes data unasked.
 * ReadDataEndpoint, which a client may run without asking because it only reads, refuses such an endpoint — pending or
 * approved — and nothing runs.
 *
 * Rule: SX-C9, MSF-IR2, MSF-IR9, MSF-IR10, MSF-IR11, MSF-IR12
 */
class DataEndpointWriteIsApprovedOnceAndCalledUnaskedTest {

    private static final String ALICE = "alice";
    private static final String BOB = "bob";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String UPDATE = "UPDATE orders SET status = '{{status}}' WHERE id = {{id}}";
    private static final List<Object> PARAMETERS = List.of(
            Map.of("name", "status", "type", "STRING_ENUM", "values", List.of("open", "closed"), "default", "open"),
            Map.of("name", "id", "type", "INTEGER", "min", 1, "max", 999, "default", 1));

    private final Map<String, String> memory = new HashMap<>();
    private final Map<Long, Object[]> savedSql = new HashMap<>();
    private final EndpointRowsInMemory rows = new EndpointRowsInMemory();
    // 돈 쓰기 — 누가, 어떤 문장을.
    private final List<String> ran = new ArrayList<>();
    // 다음 실행에서 쓰기 판정이 거절하는가, 바꾼 행이 결과 행 상한을 넘는가.
    private boolean fenced;
    private boolean overCap;
    private final DbSource source = mock(DbSource.class);
    private final Set<String> operators = new HashSet<>(Set.of(ALICE));
    private McpDataEndpointService service;

    @BeforeEach
    void setUp() {
        when(source.getResultRowCap()).thenReturn(100L);
        TextStoreService text = mock(TextStoreService.class);
        doAnswer(i -> memory.put(key(i.getArgument(0), i.getArgument(1), i.getArgument(2)), i.getArgument(3)))
                .when(text).write(any(), anyString(), anyString(), anyString());
        when(text.read(any(), anyString(), anyString()))
                .thenAnswer(i -> memory.get(key(i.getArgument(0), i.getArgument(1), i.getArgument(2))));
        when(text.readBatch(any(), anyList(), anyString())).thenAnswer(i -> {
            Map<String, String> found = new HashMap<>();
            for (String id : i.<List<String>>getArgument(1)) {
                String value = memory.get(key(i.getArgument(0), id, i.getArgument(2)));
                if (value != null) {
                    found.put(id, value);
                }
            }
            return found;
        });
        when(text.readBatchMultiField(any(), anyList(), anyList())).thenAnswer(i -> {
            Map<String, Map<String, String>> found = new HashMap<>();
            for (String id : i.<List<String>>getArgument(1)) {
                for (String field : i.<List<String>>getArgument(2)) {
                    String value = memory.get(key(i.getArgument(0), id, field));
                    if (value != null) {
                        found.computeIfAbsent(id, k -> new HashMap<>()).put(field, value);
                    }
                }
            }
            return found;
        });
        doAnswer(i -> {
            String prefix = i.getArgument(0) + "|" + i.getArgument(1) + "|";
            memory.keySet().removeIf(k -> k.startsWith(prefix));
            return null;
        }).when(text).deleteByEntity(any(), anyString());
        doAnswer(i -> memory.remove(key(i.getArgument(0), i.getArgument(1), i.getArgument(2))) != null)
                .when(text).deleteByField(any(), anyString(), anyString());

        SavedSqlBindingService bookmarks = mock(SavedSqlBindingService.class);
        when(bookmarks.saveEndpointSql(anyString(), any(), any(), anyString(), anyString())).thenAnswer(i -> {
            long id = rows.create(i.getArgument(0), i.getArgument(1), i.getArgument(2));
            savedSql.put(id, new Object[] {i.getArgument(0), new SavedSqlBindingService.EndpointSql(id,
                    i.getArgument(3), i.getArgument(4), i.getArgument(1), 1L)});
            return id;
        });
        doAnswer(i -> {
            Long id = i.getArgument(0);
            rows.repoint(id, i.getArgument(2), i.getArgument(3));
            savedSql.put(id, new Object[] {i.getArgument(1), new SavedSqlBindingService.EndpointSql(id,
                    i.getArgument(4), i.getArgument(5), i.getArgument(2), 1L)});
            return null;
        }).when(bookmarks).updateEndpointSql(any(), anyString(), any(), any(), anyString(), anyString());
        when(bookmarks.endpointSql(any(), anyString())).thenAnswer(i -> {
            Object[] row = savedSql.get((Long) i.getArgument(0));
            return row != null && row[0].equals(i.getArgument(1))
                    ? Optional.of((SavedSqlBindingService.EndpointSql) row[1]) : Optional.empty();
        });
        doAnswer(i -> {
            rows.remove(i.getArgument(0), i.getArgument(1));
            return savedSql.remove((Long) i.getArgument(0));
        }).when(bookmarks).deleteEndpointSql(any(), anyString());
        when(bookmarks.resolveExecutionTarget(any(), anyString())).thenReturn(source);

        McpDataEndpointSqlSource sqlSource = mock(McpDataEndpointSqlSource.class);
        when(sqlSource.resolve(anyString(), any())).thenAnswer(i -> new McpDataEndpointSqlSource.Resolved(
                (String) i.<Map<String, Object>>getArgument(1).get("sql"), null, null, null, false));
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), eq(7L))).thenReturn(Optional.of(source));
        ReportDatasetSource coordinates = mock(ReportDatasetSource.class);
        when(coordinates.forSave(anyString(), anyString(), any(), any(), any())).thenReturn(7L);
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(1L);

        service = new McpDataEndpointService(new McpDataEndpointStore(rows.repository, rows.toolNames, rows.shareTargets, text, bookmarks), sqlSource, connections,
                mock(MaskedHeadRunner.class), MAPPER, bookmarks, new FormatFieldResolver(MAPPER), coordinates,
                new TransactionTemplate(mock(PlatformTransactionManager.class)), settings, mock(LeaseService.class), 0L);
        service.setWrites(writes());
        UniverseShareGate gate = mock(UniverseShareGate.class);
        when(gate.isSharer(anyString())).thenAnswer(i -> operators.contains((String) i.getArgument(0)));
        ReportCrudService reports = mock(ReportCrudService.class);
        when(reports.memberIds(1L)).thenReturn(Set.of(ALICE, BOB));
        @SuppressWarnings("unchecked")
        ObjectProvider<ReportCrudService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(reports);
        when(provider.getObject()).thenReturn(reports);
        service.setSharing(gate, provider);
    }

    // 판정은 AgentWriteService 의 몫이다 — 여기서는 "쓰기인가" 와 "물을 사람이 있나" 를 가르고, 돈 실행만 기록한다.
    private AgentWriteService writes() {
        AgentWriteService writes = mock(AgentWriteService.class);
        when(writes.recognize(any(), anyString(), isNull(), anyString())).thenAnswer(i -> {
            String sql = i.getArgument(3);
            return sql.startsWith("UPDATE") ? Optional.of(new AgentWriteService.Write(source, i.getArgument(1), null,
                    sql, null, 2, "a write statement", null, null, false)) : Optional.empty();
        });
        when(writes.refusal(any(), anyBoolean(), anyString(), any())).thenAnswer(i -> (boolean) i.getArgument(1)
                ? null : new AgentWriteService.Response(AgentWriteService.Refusal.NO_ONE_TO_ASK,
                        "Not run — no person can be asked here.", null, null));
        when(writes.askFor(any(), anyString(), any())).thenReturn(
                new AgentWriteService.Ask(Map.of("statements", List.of()), List.of("orders"), null));
        when(writes.respond(any(), eq(AgentWriteService.Mode.APPROVED), anyString(), any())).thenAnswer(i -> {
            if (fenced) {
                return new AgentWriteService.Response(AgentWriteService.Refusal.FENCED,
                        "Not run — a table it touches has an Access Rule.", null, null);
            }
            AgentWriteService.Write write = i.getArgument(0);
            ran.add(i.getArgument(2) + ": " + write.sql());
            return overCap
                    ? new AgentWriteService.Response(null, "Rolled back — over the result row cap", null,
                            new SqlExecutor.WriteRun(List.of(150L), 0, new SQLException("over the cap")))
                    : new AgentWriteService.Response(null, "Run", null,
                            new SqlExecutor.WriteRun(List.of(1L), -1, null));
        });
        return writes;
    }

    @Test
    void makingAWriteEndpointRunsNothingAndKeepsItPendingUntilAPersonApproves() throws Exception {
        JsonNode made = create(McpPersonReach.FORM);

        assertThat(made.path("confirmRequired").asBoolean()).isTrue();
        assertThat(made.path("endpointWrite").asText()).isEqualTo("create");
        assertThat(made.path("resultRowCap").asLong()).isEqualTo(100L);
        assertThat(list().path(0).path("write").path("state").asText()).isEqualTo("PENDING");
        assertThat(ran).isEmpty();
    }

    @Test
    void anApprovedWriteRunsOnTheCallItself_asTheCaller_withoutAskingAnyone() throws Exception {
        String id = approvedEndpoint();

        JsonNode result = call(ALICE, id, Map.of("status", "closed", "id", 7), McpPersonReach.FORM);

        assertThat(result.path("isError").asBoolean()).isFalse();
        JsonNode body = MAPPER.readTree(textOf(result));
        assertThat(body.path("applied").asBoolean()).isTrue();
        assertThat(body.has("confirmRequired")).isFalse();
        assertThat(body.path("statements").path(0).path("rowsChanged").asLong()).isEqualTo(1L);
        assertThat(ran).containsExactly("alice: UPDATE orders SET status = 'closed' WHERE id = 7");
    }

    @Test
    void aCallWhereNoPersonCouldBeAskedRunsAsWell_theApprovalWasGivenWhenItWasMade() throws Exception {
        String id = approvedEndpoint();

        JsonNode result = call(ALICE, id, Map.of("status", "closed"), McpPersonReach.NONE);

        assertThat(result.path("isError").asBoolean()).isFalse();
        assertThat(ran).containsExactly("alice: UPDATE orders SET status = 'closed' WHERE id = 1");
    }

    @Test
    void aSharedWriteRunsAsWhoeverCallsIt_andTheyCannotChangeOrApproveIt() throws Exception {
        String id = approvedEndpoint();
        service.update(ALICE, Map.of("endpointId", id, "share", Map.of("visibility", "USERS", "users", List.of(BOB))),
                "wf");

        assertThat(call(BOB, id, Map.of("status", "closed"), McpPersonReach.NONE).path("isError").asBoolean()).isFalse();
        assertThat(service.callWrite(BOB, id, Map.of("status", "open")).committed()).isTrue();
        assertThat(ran).containsExactly("bob: UPDATE orders SET status = 'closed' WHERE id = 1",
                "bob: UPDATE orders SET status = 'open' WHERE id = 1");

        JsonNode changed;
        try (McpPersonReach.Scope ignored = McpPersonReach.open(McpPersonReach.FORM)) {
            changed = service.update(BOB, Map.of("endpointId", id, "sql", "UPDATE orders SET status = 'open'"), "wf");
        }
        assertThat(changed.path("isError").asBoolean()).isTrue();
        assertThat(textOf(changed)).contains("only the person who made this Data Endpoint");
        assertThatThrownBy(() -> service.approveCreate(BOB, id, 0L, "chat card"))
                .isInstanceOf(BusinessException.class);

        // 고친 쓰기는 다시 승인 전이다 — 그 응답도 공유 범위를 실어, 공유받은 사람들이 새 정의를 받는다는 것을 소유자가 안다.
        JsonNode edited;
        try (McpPersonReach.Scope ignored = McpPersonReach.open(McpPersonReach.FORM)) {
            edited = MAPPER.readTree(textOf(service.update(ALICE, Map.of("endpointId", id, "sql",
                    "UPDATE orders SET status = 'open' WHERE id = 1"), "wf"))).path("data");
        }
        assertThat(edited.path("endpointWrite").asText()).isEqualTo("create");
        assertThat(edited.path("share").path("visibility").asText()).isEqualTo("USERS");
        assertThat(edited.path("share").path("users").toString()).isEqualTo("[\"bob\"]");
        assertThat(call(BOB, id, Map.of(), McpPersonReach.NONE).path("isError").asBoolean())
                .as("고쳐 승인 전이 된 쓰기는 공유받은 사람도 부르지 못한다").isTrue();
        assertThat(ran).hasSize(2);
    }

    @Test
    void theReadToolRefusesAWriteEndpointWhetherPendingOrApproved_andRunsNothing() throws Exception {
        JsonNode made = create(McpPersonReach.FORM);
        String id = made.path("endpointId").asText();
        JsonNode whilePending = read(ALICE, id, Map.of());
        assertThat(whilePending.path("isError").asBoolean()).isTrue();
        assertThat(textOf(whilePending)).contains("changes data").contains("CallDataEndpoint");

        service.approveCreate(ALICE, id, made.path("pendingSince").asLong(), "form elicitation");
        JsonNode refused = read(ALICE, id, Map.of("status", "closed"));
        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(textOf(refused)).contains("changes data").contains("CallDataEndpoint").contains("nothing ran");
        assertThat(ran).isEmpty();

        // The call tool still makes the change it is for.
        assertThat(call(ALICE, id, Map.of("status", "closed"), McpPersonReach.FORM).path("isError").asBoolean())
                .isFalse();
        assertThat(ran).hasSize(1);
    }

    @Test
    void aPendingEndpointIsNeverCalled() throws Exception {
        String id = create(McpPersonReach.FORM).path("endpointId").asText();

        assertThat(call(ALICE, id, Map.of(), McpPersonReach.FORM).path("isError").asBoolean()).isTrue();
        assertThatThrownBy(() -> service.callWrite(ALICE, id, Map.of())).isInstanceOf(BusinessException.class);
        assertThat(ran).isEmpty();
    }

    @Test
    void aPersonItIsNotSharedWithIsRefusedAsIfItDidNotExist() throws Exception {
        String id = approvedEndpoint();

        JsonNode refused = call(BOB, id, Map.of(), McpPersonReach.FORM);
        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(textOf(refused)).contains("unknown endpointId");
        assertThatThrownBy(() -> service.callWrite(BOB, id, Map.of())).isInstanceOf(BusinessException.class);
        assertThat(ran).isEmpty();
    }

    @Test
    void aWriteWhoseOwnerLostTheRoleNoLongerRuns() throws Exception {
        String id = approvedEndpoint();
        operators.remove(ALICE);

        assertThat(call(ALICE, id, Map.of(), McpPersonReach.FORM).path("isError").asBoolean()).isTrue();
        assertThatThrownBy(() -> service.callWrite(ALICE, id, Map.of())).isInstanceOf(BusinessException.class);
        assertThat(ran).isEmpty();
    }

    @Test
    void aValueOutsideItsDeclarationRunsNothing() throws Exception {
        String id = approvedEndpoint();

        assertThat(call(ALICE, id, Map.of("status", "gone"), McpPersonReach.FORM).path("isError").asBoolean()).isTrue();
        assertThat(call(ALICE, id, Map.of("id", 1000), McpPersonReach.FORM).path("isError").asBoolean()).isTrue();
        assertThatThrownBy(() -> service.callWrite(ALICE, id, Map.of("status", "gone")))
                .isInstanceOf(BusinessException.class);
        assertThat(ran).isEmpty();
    }

    @Test
    void aStatementTheWriteJudgmentRefusesOnThisCallRunsNothing() throws Exception {
        String id = approvedEndpoint();
        fenced = true;

        JsonNode refused = call(ALICE, id, Map.of(), McpPersonReach.FORM);

        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(textOf(refused)).contains("Access Rule");
        assertThat(ran).isEmpty();
    }

    @Test
    void rowsChangedOverTheResultRowCapAnswerAsNotApplied() throws Exception {
        String id = approvedEndpoint();
        overCap = true;

        JsonNode result = call(ALICE, id, Map.of(), McpPersonReach.FORM);

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(MAPPER.readTree(textOf(result)).path("applied").asBoolean()).isFalse();
    }

    @Test
    void onlyAUniverseAdminOrSystemAdminSavesAWrite() throws Exception {
        operators.remove(ALICE);

        assertThat(createRaw(McpPersonReach.FORM).path("isError").asBoolean()).isTrue();
        assertThat(list()).isEmpty();
        assertThat(ran).isEmpty();
    }

    @Test
    void whereNoPersonCanBeAskedAWriteIsNotSaved() throws Exception {
        JsonNode refused = createRaw(McpPersonReach.NONE);

        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(list()).isEmpty();
    }

    @Test
    void anApprovalOfOneDefinitionDoesNotApproveTheEditThatReplacedIt() throws Exception {
        JsonNode made = create(McpPersonReach.FORM);
        String id = made.path("endpointId").asText();
        long askedSince = made.path("pendingSince").asLong();
        Thread.sleep(5);

        try (McpPersonReach.Scope ignored = McpPersonReach.open(McpPersonReach.FORM)) {
            service.update(ALICE, Map.of("endpointId", id, "sql", "UPDATE orders SET status = 'closed'"), "wf");
        }

        assertThatThrownBy(() -> service.approveCreate(ALICE, id, askedSince, "form elicitation"))
                .isInstanceOf(BusinessException.class);
        assertThat(list().path(0).path("write").path("state").asText()).isEqualTo("PENDING");
    }

    @Test
    void aWriteEndpointsToolSaysFirstThatEachCallChangesDataUnasked() throws Exception {
        JsonNode made;
        try (McpPersonReach.Scope ignored = McpPersonReach.open(McpPersonReach.FORM)) {
            made = MAPPER.readTree(textOf(service.save(ALICE, Map.of("question", "close an order", "sql", UPDATE,
                    "parameters", PARAMETERS, "tool", Map.of("title", "Close order",
                            "description", "Use it when an order is settled.")), "wf"))).path("data");
        }
        assertThat(service.toolsOf(ALICE)).isEmpty();
        service.approveCreate(ALICE, made.path("endpointId").asText(), made.path("pendingSince").asLong(),
                "form elicitation");

        String description = service.toolsOf(ALICE).get(0).path("description").asText();
        assertThat(description).startsWith("Changes data: each call runs it at once, as you, and asks no one");
        assertThat(description.indexOf("never to read rows"))
                .isLessThan(description.indexOf("Use it when an order is settled."));
    }

    @Test
    void declineRemovesThePendingEndpoint() throws Exception {
        JsonNode made = create(McpPersonReach.FORM);

        assertThat(service.declineCreate(ALICE, made.path("endpointId").asText(), made.path("pendingSince").asLong(),
                "not now", "chat card")).isTrue();
        assertThat(list()).isEmpty();
    }

    private String approvedEndpoint() throws Exception {
        JsonNode made = create(McpPersonReach.FORM);
        String id = made.path("endpointId").asText();
        service.approveCreate(ALICE, id, made.path("pendingSince").asLong(), "form elicitation");
        assertThat(list().path(0).path("write").path("state").asText()).isEqualTo("ACTIVE");
        return id;
    }

    private JsonNode create(McpPersonReach reach) throws Exception {
        return MAPPER.readTree(textOf(createRaw(reach))).path("data");
    }

    private JsonNode createRaw(McpPersonReach reach) {
        try (McpPersonReach.Scope ignored = McpPersonReach.open(reach)) {
            return service.save(ALICE, Map.of("question", "close an order", "sql", UPDATE, "parameters", PARAMETERS),
                    "wf");
        }
    }

    private JsonNode call(String userId, String id, Map<String, Object> params, McpPersonReach reach) {
        try (McpPersonReach.Scope ignored = McpPersonReach.open(reach)) {
            return service.run(userId, Map.of("endpointId", id, "params", params), "wf");
        }
    }

    private JsonNode read(String userId, String id, Map<String, Object> params) {
        return service.read(userId, Map.of("endpointId", id, "params", params), "wf");
    }

    private JsonNode list() throws Exception {
        return MAPPER.readTree(textOf(service.list(ALICE))).path("endpoints");
    }

    private static String textOf(JsonNode result) {
        return result.path("content").path(0).path("text").asText();
    }

    private static String key(TextStoreEntityType type, String id, String field) {
        return type + "|" + id + "|" + field;
    }
}
