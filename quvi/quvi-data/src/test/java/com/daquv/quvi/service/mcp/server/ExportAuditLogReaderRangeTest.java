package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.audit.AuditLogFile;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the Audit Log file hands out exactly the lines the Audit Log screen shows its reader: a Universe
 * Admin gets only lines whose Actor or Target is a person of its own Universe, an Auditor every line, and a person holding
 * no reading role is refused, both when asking for the file and when reading an address minted while they still held
 * one. The file holds every matching line as recorded, oldest first, under the one column list; a field added to lines
 * is added as the last column (the request's token id and acting client follow the Origin).
 *
 * <p>The tool, the signed address, the reader, the file and the database are real; only Tool Policy and the tool's own
 * Audit Log lines are stubbed, so the export's own lines do not land among the lines it exports.
 *
 * Rule: AU-C15
 */
class ExportAuditLogReaderRangeTest extends BaseIntegrationTest {

    // 다른 시험이 만들지 않는 Universe — 행은 시험 transaction 과 함께 걷힌다.
    private static final long MINE = 987_660_001L;
    private static final long THEIRS = 987_660_002L;

    private static final String ADMIN = "eal-admin";
    private static final String COLLEAGUE = "eal-colleague";
    private static final String STRANGER = "eal-stranger";

    @Autowired private UserRepository userRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private AuditLogFile auditLogFile;
    @PersistenceContext private EntityManager entityManager;

    private McpAuditLogExportToolService tool;
    private McpExportFiles files;
    private String tag;
    private final List<Long> recorded = new ArrayList<>();

    @BeforeEach
    void setUp() {
        userRepository.save(userIn(ADMIN, MINE));
        userRepository.save(userIn(COLLEAGUE, MINE));
        userRepository.save(userIn(STRANGER, THEIRS));
        tag = "eal-" + System.nanoTime();
        line(COLLEAGUE, "colleague-wrote", true);
        line(STRANGER, "stranger-wrote", true);
        line("access-admin-elsewhere", COLLEAGUE, true);
        line(STRANGER, "stranger-blocked", false);
        // 줄은 다른 transaction 이 남긴 것처럼 DB 에서 읽게 한다 — 손에 든 entity 의 시각은 DB 가 저장한 정밀도와 다르다.
        entityManager.flush();
        entityManager.clear();

        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        McpStatelessHandles handles = new McpStatelessHandles(
                new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null));
        AuditLogService ownLines = mock(AuditLogService.class);
        tool = new McpAuditLogExportToolService(auditLogFile, handles, policy, ownLines);
        files = new McpExportFiles(List.of(tool), handles, policy, ownLines);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aUniverseAdminGetsOnlyTheLinesOfItsOwnUniversePeople() {
        actAs(ADMIN, Set.of(QuviRole.UNIVERSE_ADMIN));

        List<Map<String, String>> rows = rowsOf(read(ADMIN, export(ADMIN)));

        assertThat(rows).extracting(r -> r.get("target")).containsExactly("colleague-wrote", COLLEAGUE);
    }

    @Test
    void anAuditorGetsEveryLineAsRecorded_oldestFirst_underTheOneColumnList() {
        actAs(ADMIN, Set.of(QuviRole.AUDITOR));

        String csv = read(ADMIN, export(ADMIN));
        List<Map<String, String>> rows = rowsOf(csv);

        assertThat(header(csv)).containsExactlyElementsOf(AuditLogFile.COLUMNS.stream().map(AuditLogFile.Column::name)
                .toList());
        assertThat(header(csv)).endsWith("clientIp", "channel", "requestId", "userAgent", "tokenId", "actingClient",
                "universeId");
        assertThat(rows).extracting(r -> Long.valueOf(r.get("auditLogId"))).containsExactlyElementsOf(recorded);
        assertThat(rows).extracting(r -> r.get("target"))
                .containsExactly("colleague-wrote", "stranger-wrote", COLLEAGUE, "stranger-blocked");
        assertThat(rows.get(3)).containsEntry("allowed", "false").containsEntry("actor", STRANGER)
                .containsEntry("requestSummary", tag).containsEntry("tokenId", "stranger-blocked-jti")
                .containsEntry("actingClient", "quring");
    }

    @Test
    void aPersonWithNoReadingRoleIsNotOfferedTheTool_andIsRefusedTheCall() {
        actAs(ADMIN, Set.of());

        assertThat(tool.listTools(ADMIN).path("tools")).isEmpty();
        JsonNode answer = tool.callTool(ADMIN, Map.of("target", tag), ADMIN);
        assertThat(answer.path("isError").asBoolean()).isTrue();
        assertThat(answer.path("content").path(0).path("type").asText()).isEqualTo("text");
    }

    @Test
    void anAddressMintedWhileAReaderGivesNoFileOnceTheRoleIsGone() {
        actAs(ADMIN, Set.of(QuviRole.AUDITOR));
        String uri = export(ADMIN);

        actAs(ADMIN, Set.of());
        McpSkillsResponder.Answer answer = files.read(ADMIN, uri);

        assertThat(answer.result()).isNull();
        assertThat(answer.errorMessage()).isNotBlank();
    }

    private String export(String userId) {
        JsonNode answer = tool.callTool(userId, Map.of("target", tag, "view", "all"), userId);
        JsonNode link = answer.path("content").path(0);
        assertThat(link.path("type").asText()).isEqualTo("resource_link");
        return link.path("uri").asText();
    }

    private String read(String userId, String uri) {
        McpSkillsResponder.Answer answer = files.read(userId, uri);
        assertThat(answer.errorMessage()).isNull();
        String blob = answer.result().path("contents").path(0).path("blob").asText();
        return new String(Base64.getDecoder().decode(blob), StandardCharsets.UTF_8).replace("﻿", "");
    }

    private static List<String> header(String csv) {
        return Arrays.asList(csv.split("\r\n")[0].split(",", -1));
    }

    // 이 시험의 값에는 쉼표·따옴표가 없다 — 칸을 쉼표로만 가른다.
    private static List<Map<String, String>> rowsOf(String csv) {
        String[] lines = csv.split("\r\n");
        List<String> names = header(csv);
        List<Map<String, String>> rows = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            String[] cells = lines[i].split(",", -1);
            Map<String, String> row = new LinkedHashMap<>();
            for (int c = 0; c < names.size(); c++) {
                row.put(names.get(c), cells[c]);
            }
            rows.add(row);
        }
        return rows;
    }

    private void line(String actor, String target, boolean allowed) {
        recorded.add(auditLogRepository.save(AuditLog.builder().actor(actor).action("tool.eal-write").target(target)
                .allowed(allowed).requestSummary(tag).tokenId(target + "-jti").actingClient("quring").build())
                .getAuditLogId());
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
