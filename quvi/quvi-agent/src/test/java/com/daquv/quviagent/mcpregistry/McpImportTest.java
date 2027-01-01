package com.daquv.quviagent.mcpregistry;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * invariant — the first start over an earlier quvi registers its enabled HTTP MCP Servers on quring by name and address,
 * asking before writes, and nothing else: WEBHOOK, STDIO and switched-off rows stay in quvi's table, the secret column is
 * never read, a second start changes nothing, a server that cannot be reached yet is tried again at the next start
 * without touching the ones already registered or bringing back one a person deleted meanwhile, and a registry a person already filled is left as it is. The log and the
 * Audit Log carry counts only.
 *
 * Rule: LLM-I27
 */
// 로그를 붙잡는다 — 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
@SpringBootTest
@Import(McpServersApiTest.Identity.class)
class McpImportTest {

    @Autowired
    private McpImport step;
    @Autowired
    private McpServersApiTest.Servers outside;
    @Autowired
    private JdbcTemplate jdbc;

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Logger logger;

    @BeforeEach
    void anEarlierQuvi() {
        forgetMarks();
        jdbc.update("DELETE FROM quring_mcp_server_scope");
        jdbc.update("DELETE FROM quring_mcp_server");
        jdbc.update("DELETE FROM quvi_mcp_server");
        jdbc.update("DELETE FROM quring_audit_log");
        outside.reset();
        row(1, "erp", "HTTP", "https://mcp.example.com/erp", true);
        row(2, "mes", "HTTP", "https://mes.example.com/mcp", true);
        row(3, "off", "HTTP", "https://off.example.com/mcp", false);
        row(4, "hook", "WEBHOOK", "https://hook.example.com/in", true);
        row(5, "local", "STDIO", "npx some-server", true);
        logs.start();
        logger = (Logger) LoggerFactory.getLogger(McpImport.class);
        logger.addAppender(logs);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(logs);
        forgetMarks();
        jdbc.update("DELETE FROM quring_mcp_server_scope");
        jdbc.update("DELETE FROM quring_mcp_server");
        jdbc.update("DELETE FROM quvi_mcp_server");
    }

    @Test
    void onlyTheEnabledHttpRowsAreRegisteredAskingBeforeWrites() {
        assertThat(step.run()).isTrue();

        assertThat(registered()).extracting(r -> r.get("NAME")).containsExactly("erp", "mes");
        assertThat(registered()).extracting(r -> r.get("ADDRESS")).containsExactly("https://mcp.example.com/erp",
                "https://mes.example.com/mcp");
        assertThat(registered()).extracting(r -> r.get("REGISTERED_BY")).containsOnly("first-start");
        assertThat(registered()).extracting(r -> r.get("ASKS_BEFORE_WRITES")).allMatch(v -> asTrue(v));
        // 옛 표는 읽기만 한다 — 다섯 줄이 그대로다.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_mcp_server", Integer.class)).isEqualTo(5);
    }

    @Test
    void theLogAndTheAuditLogCarryCountsOnly() {
        step.run();

        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains("registered 2 MCP Server(s)") && m.contains("3 earlier registration(s)"))
                .noneMatch(m -> m.contains("erp") || m.contains("mes") || m.contains("example.com"));
        List<String> audit = jdbc.queryForList("SELECT target FROM quring_audit_log WHERE verb = 'MCP_SERVER_CHANGED'",
                String.class);
        assertThat(audit).containsExactly("mcp-server:first-start:2");
    }

    @Test
    void aSecondStartChangesNothing() {
        step.run();
        List<String> before = jdbc.queryForList("SELECT server_nm FROM quring_mcp_server ORDER BY server_nm", String.class);
        jdbc.update("DELETE FROM quring_audit_log");

        assertThat(step.run()).isTrue();

        assertThat(jdbc.queryForList("SELECT server_nm FROM quring_mcp_server ORDER BY server_nm", String.class))
                .isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log", Integer.class)).isZero();
    }

    @Test
    void aServerThatCannotBeReachedYetIsTriedAgainAtTheNextStartAndTheOthersAreLeftAlone() {
        outside.answer = a -> a.getHost().startsWith("mes") ? null
                : new ProtectedResources.Metadata(a.toString(), List.of(), List.of());
        outside.unreadable = new ProtectedResources.Unreadable(ProtectedResources.Stage.UNREACHED, "no route");

        assertThat(step.run()).as("one server was not reached — not finished").isFalse();
        assertThat(registered()).extracting(r -> r.get("NAME")).containsExactly("erp");

        outside.reset();
        outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of(), List.of());

        assertThat(step.run()).isTrue();
        assertThat(registered()).extracting(r -> r.get("NAME")).containsExactly("erp", "mes");
    }

    @Test
    void aServerAPersonDeletedIsNotRegisteredAgainWhileAnotherIsStillUnreached() {
        outside.answer = a -> a.getHost().startsWith("mes") ? null
                : new ProtectedResources.Metadata(a.toString(), List.of(), List.of());
        outside.unreadable = new ProtectedResources.Unreadable(ProtectedResources.Stage.UNREACHED, "no route");
        assertThat(step.run()).isFalse();
        jdbc.update("DELETE FROM quring_mcp_server_scope");
        jdbc.update("DELETE FROM quring_mcp_server WHERE server_nm = 'erp'");

        assertThat(step.run()).isFalse();
        assertThat(registered()).isEmpty();

        outside.reset();
        outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of(), List.of());
        assertThat(step.run()).isTrue();
        assertThat(registered()).extracting(r -> r.get("NAME")).containsExactly("mes");
    }

    @Test
    void aRowThatCannotBeRegisteredIsLeftOutForGoodAndTheRestStillFinish() {
        row(6, "Bad_Name", "HTTP", "https://bad.example.com/mcp", true);
        row(7, "plain", "HTTP", "https://plain.example.com/mcp", true);
        outside.answer = a -> new ProtectedResources.Metadata(a.toString(), List.of(), List.of());

        assertThat(step.run()).isTrue();

        assertThat(registered()).extracting(r -> r.get("NAME")).containsExactly("erp", "mes", "plain");
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage).anyMatch(m -> m.contains("1 left out"));
    }

    @Test
    void aRegistryAPersonFilledIsLeftAsItIs() {
        jdbc.update("INSERT INTO quring_mcp_server (server_nm, address, asks_before_writes, quring_issued,"
                + " registered_by, registered_at) VALUES ('mine', 'https://mine.example.com/mcp', 0, 0, 'sam',"
                + " CURRENT_TIMESTAMP)");

        assertThat(step.run()).isTrue();

        assertThat(registered()).extracting(r -> r.get("NAME")).containsExactly("mine");
    }

    private List<Map<String, Object>> registered() {
        return jdbc.queryForList("SELECT server_nm AS name, address, asks_before_writes, registered_by"
                + " FROM quring_mcp_server ORDER BY server_nm");
    }

    private void forgetMarks() {
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'settings.firstImport.mcp.%'");
    }

    private static boolean asTrue(Object v) {
        return v instanceof Boolean b ? b : v instanceof Number n && n.intValue() == 1;
    }

    private void row(long id, String alias, String transport, String endpoint, boolean enabled) {
        jdbc.update("INSERT INTO quvi_mcp_server (id, alias, transport, endpoint, enabled) VALUES (?, ?, ?, ?, ?)",
                id, alias, transport, endpoint, enabled);
    }
}
