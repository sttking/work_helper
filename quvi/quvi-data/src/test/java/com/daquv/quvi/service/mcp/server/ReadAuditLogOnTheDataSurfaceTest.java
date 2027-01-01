package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.AuditLogController;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — on the data surface, {@code ReadAuditLog} is offered only to a person who reads the Audit Log: a
 * reader finds it on the list with the operator tools' own definition, a person with no reading role neither finds it nor gets an
 * answer from calling it, and a Universe Admin reads only lines whose Actor or Target is a person of its own Universe —
 * the same range as the screen. Each call, refused or not, is one {@code tool.ReadAuditLog} line under the person.
 *
 * <p>The tool, its operator-tool handler, the Audit Log controller and the database are real; Tool Policy and the tool's own
 * Audit Log lines are stubbed, so its own lines do not land among the lines it reads.
 *
 * Rule: AU-C4
 */
class ReadAuditLogOnTheDataSurfaceTest extends BaseIntegrationTest {

    // 다른 시험이 만들지 않는 Universe — 행은 시험 transaction 과 함께 걷힌다.
    private static final long MINE = 987_670_001L;
    private static final long THEIRS = 987_670_002L;

    private static final String ADMIN = "ral-admin";
    private static final String COLLEAGUE = "ral-colleague";
    private static final String STRANGER = "ral-stranger";

    @Autowired private UserRepository userRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private AuditLogController auditLogController;

    private McpAuditLogReadToolService tool;
    private String tag;
    private final List<String> ownLines = new ArrayList<>();

    @BeforeEach
    void setUp() {
        userRepository.save(userIn(ADMIN, MINE));
        userRepository.save(userIn(COLLEAGUE, MINE));
        userRepository.save(userIn(STRANGER, THEIRS));
        tag = "ral-" + System.nanoTime();
        line(COLLEAGUE, "colleague-wrote", true);
        line(STRANGER, "stranger-wrote", true);
        line("access-admin-elsewhere", COLLEAGUE, true);
        line(STRANGER, "stranger-blocked", false);

        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        AuditLogService audit = mock(AuditLogService.class);
        doAnswer(i -> ownLines.add(i.getArgument(1) + " " + i.getArgument(3)))
                .when(audit).recordAs(any(), anyString(), any(), anyBoolean(), any(), any());
        tool = new McpAuditLogReadToolService(auditLogController, policy, audit);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aReaderFindsTheOperatorToolsDefinitionOnTheList() {
        actAs(ADMIN, Set.of(QuviRole.AUDITOR));

        JsonNode listed = tool.listTools(ADMIN).path("tools");

        assertThat(listed).hasSize(1);
        assertThat(listed.path(0).path("name").asText()).isEqualTo("ReadAuditLog");
        assertThat(listed.path(0).path("description").asText()).startsWith("Reads the Audit Log");
        assertThat(listed.path(0).path("inputSchema").path("properties").has("view")).isTrue();
    }

    @Test
    void aPersonWithNoReadingRoleDoesNotFindIt_andIsRefusedTheCall() {
        actAs(ADMIN, Set.of());

        assertThat(tool.listTools(ADMIN).path("tools")).isEmpty();
        JsonNode answer = tool.callTool(ADMIN, Map.of("target", tag), ADMIN);

        assertThat(answer.path("isError").asBoolean()).isTrue();
        assertThat(answer.path("content").path(0).path("text").asText()).doesNotContain(COLLEAGUE);
        assertThat(ownLines).containsExactly("tool.ReadAuditLog false");
    }

    @Test
    void aUniverseAdminReadsOnlyTheLinesOfItsOwnUniversePeople() {
        actAs(ADMIN, Set.of(QuviRole.UNIVERSE_ADMIN));

        List<String> targets = targetsOf(tool.callTool(ADMIN, Map.of("target", tag, "view", "all"), ADMIN));

        assertThat(targets).containsExactlyInAnyOrder("colleague-wrote", COLLEAGUE);
        assertThat(ownLines).containsExactly("tool.ReadAuditLog true");
    }

    @Test
    void anAuditorReadsEveryLine() {
        actAs(ADMIN, Set.of(QuviRole.AUDITOR));

        List<String> targets = targetsOf(tool.callTool(ADMIN, Map.of("target", tag, "view", "all"), ADMIN));

        assertThat(targets).containsExactlyInAnyOrder("colleague-wrote", "stranger-wrote", COLLEAGUE,
                "stranger-blocked");
    }

    private static List<String> targetsOf(JsonNode answer) {
        assertThat(answer.path("isError").asBoolean()).isFalse();
        JsonNode response;
        try {
            response = JsonMappers.DEFAULT.readTree(answer.path("content").path(0).path("text").asText());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        List<String> targets = new ArrayList<>();
        response.path("data").path("body").path("lines").forEach(l -> targets.add(l.path("target").asText()));
        return targets;
    }

    private void line(String actor, String target, boolean allowed) {
        auditLogRepository.save(AuditLog.builder().actor(actor).action("tool.ral-write").target(target)
                .allowed(allowed).requestSummary(tag).build());
    }

    private void actAs(String userId, Set<QuviRole> roles) {
        UserFixtures.setAuthentication(userRepository.findLive(userId).orElseThrow(), roles);
    }

    private static User userIn(String userId, Long universeId) {
        User user = User.builder().userId(userId).userPwd("").userNm(userId).build();
        user.assignUniverse(universeId);
        return user;
    }
}
