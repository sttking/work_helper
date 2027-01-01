package com.daquv.quviagent.usage.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.event.OrchestratorEvent.ModelTokens;
import com.daquv.quviagent.apps.DeploymentReads;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.usage.AccountUsageHistory;
import com.daquv.quviagent.usage.ModelUsageHistory;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — usage is read only by a holder of its Permission, judged at each read, and a System Admin's role is not that
 * Permission; what was not measured is absent and never zero; no email, token or path of an account is in the answer.
 *
 * Rule: AGH-I45, PID-I16
 */
@SpringBootTest
class UsageReportTest {

    private static final String READER = "reader";
    private static final Instant T = Instant.parse("2026-12-19T15:10:00Z");

    @Autowired
    private UsageReport usage;
    @Autowired
    private AreaTools tools;
    @Autowired
    private AccountUsageHistory history;
    @Autowired
    private ModelUsageHistory models;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void fresh() {
        TestPermissions.clear(jdbc);
        for (String table : List.of("quring_account_usage", "quring_model_usage", "quring_session_model_usage",
                "quring_claude_account")) {
            jdbc.update("DELETE FROM " + table);
        }
        TestPermissions.grant(jdbc, READER, UsagePermissions.USAGE_READ);
    }

    private JsonNode read(Map<String, Object> arguments) {
        return JsonMappers.DEFAULT.valueToTree(usage.read(READER, arguments));
    }

    private static Map<String, Object> over(String part, String from, String to, String bucket) {
        return Map.of("parts", List.of(part), "from", from, "to", to, "bucket", bucket, "timeZone", "Asia/Seoul");
    }

    @Test
    void onlyAHolderOfThePermissionReadsAndIsOfferedTheTool() {
        TestPermissions.role(jdbc, "admin", "SYSTEM_ADMIN");

        assertThatThrownBy(() -> usage.read("admin", Map.of())).isInstanceOf(DeploymentReads.Refused.class)
                .hasMessageContaining(UsagePermissions.USAGE_READ).hasMessageContaining("Access Admin")
                .extracting(e -> ((DeploymentReads.Refused) e).code()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        assertThat(tools.definitions("admin")).extracting(ToolDefinition::getName).doesNotContain(ReadUsageTool.NAME);
        assertThat(tools.definitions(READER)).extracting(ToolDefinition::getName).contains(ReadUsageTool.NAME);

        jdbc.update("DELETE FROM quring_custom_role_permission");
        assertThatThrownBy(() -> usage.read(READER, Map.of())).isInstanceOf(DeploymentReads.Refused.class);
    }

    @Test
    void anAccountNotReadYetHasNoWindowAndNothingThatIsSecretOrPersonal() {
        jdbc.update("INSERT INTO quring_claude_account (name, orchestrator, config_dir, email, created_at, created_by)"
                + " VALUES ('one', 'claude', '/pool/secret-dir', 'someone@example.com', CURRENT_TIMESTAMP, 'test')");

        JsonNode now = read(Map.of()).path("now");

        assertThat(now.path("codex")).isEmpty();
        assertThat(now.path("claude").get(0).path("account").asText()).isEqualTo("one");
        assertThat(now.path("claude").get(0).path("windows")).isEmpty();
        assertThat(now.toString()).doesNotContain("example.com").doesNotContain("secret-dir");
    }

    @Test
    void aBucketHoldsTheHighestValueWithItsOwnResetAndAnUnmeasuredOneIsAbsent() {
        Instant reset = T.plus(1, ChronoUnit.DAYS);
        history.record("claude", "one", AccountUsageHistory.SEVEN_DAY, 90, reset, T);
        history.record("claude", "one", AccountUsageHistory.SEVEN_DAY, 3, reset.plus(7, ChronoUnit.DAYS), T.plusSeconds(600));
        history.record("claude", "one", AccountUsageHistory.SEVEN_DAY, 5, null, T.plusSeconds(3 * 3600));

        JsonNode hours = read(over("history", "2026-12-19T00:00:00Z", "2026-12-20T00:00:00Z", "1h")).path("history");

        assertThat(hours.path("recordedSince").asText()).isEqualTo("2026-12-19T15:10:00Z");
        assertThat(hours.path("series").get(0).path("rows").toString())
                .isEqualTo("[[\"2026-12-19T15:00:00Z\",90,\"" + reset + "\"],[\"2026-12-19T18:00:00Z\",5,null]]");
    }

    // boundary: 15:00Z is midnight in Seoul — the hour before and the hour after are two days there and one in UTC.
    @Test
    void aDayBeginsWhereTheReaderSays() {
        models.record("c", ModelTokens.call("native", "m", 10, 4, 1), Instant.parse("2026-12-19T14:30:00Z"));
        models.record("c", ModelTokens.call("native", "m", 20, 0, 2), Instant.parse("2026-12-19T15:30:00Z"));

        JsonNode series = read(over("models", "2026-12-18T15:00:00Z", "2026-12-20T15:00:00Z", "1d")).path("models")
                .path("series").get(0);

        assertThat(series.path("rows").toString())
                .isEqualTo("[[\"2026-12-18T15:00:00Z\",10,4,1],[\"2026-12-19T15:00:00Z\",20,0,2]]");
        assertThat(series.path("inputTokens").asLong()).isEqualTo(30);
        assertThat(series.path("outputTokens").asLong()).isEqualTo(3);
    }

    // boundary: tokens are kept by the hour, so a finer step would show an hour's sum as five minutes'.
    @Test
    void tokensAreNotGivenFinerThanTheyAreKept() {
        assertThat(read(over("models", "2026-12-19T00:00:00Z", "2026-12-20T00:00:00Z", "5m")).path("models").path("bucket")
                .asText()).isEqualTo("1h");
        assertThat(read(over("models", "2026-12-19T00:00:00Z", "2026-12-20T00:00:00Z", "5m")).path("models")
                .has("recordedSince")).as("nothing recorded yet").isFalse();
    }

    // boundary
    @Test
    void aPeriodLongerThanOneReadHoldsIsRefused() {
        assertThat(read(over("history", "2025-12-19T00:00:00Z", "2026-12-20T00:00:00Z", "1d")).has("history")).isTrue();
        for (Map<String, Object> wrong : List.of(over("history", "2025-12-18T00:00:00Z", "2026-12-20T00:00:00Z", "1d"),
                over("history", "2026-11-01T00:00:00Z", "2026-12-20T00:00:00Z", "5m"),
                over("history", "2026-12-20T00:00:00Z", "2026-12-20T00:00:00Z", "1h"),
                over("cost", "2026-12-19T00:00:00Z", "2026-12-20T00:00:00Z", "1h"),
                over("history", "yesterday", "2026-12-20T00:00:00Z", "1h"))) {
            assertThatThrownBy(() -> usage.read(READER, wrong)).as(wrong.toString())
                    .isInstanceOf(DeploymentReads.Refused.class)
                    .extracting(e -> ((DeploymentReads.Refused) e).code()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        }
    }
}
