package com.daquv.quviagent.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.license.DeploymentLicense;
import com.daquv.quviagent.llmsetting.LlmRegistry;
import com.daquv.quviagent.mcpregistry.McpServers;
import com.daquv.quviagent.store.WorkflowRecords;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * incident — ended ssh processes filled the server's process limit and it was seen only when no conversation opened any more
 * (2026-12-25). Nearing the limit is written to the log before it is reached, and the operating state tells how near it is and what fills it.
 *
 * Rule: OBS-I13
 */
class ProcessLimitsTest {

    @TempDir
    Path root;

    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(ProcessLimitWatch.class);
    private Instant now = Instant.parse("2026-12-25T00:00:00Z");
    private ProcessLimits limits;

    @BeforeEach
    void setUp() throws IOException {
        Files.createDirectories(root.resolve("cgroup"));
        Files.createDirectories(root.resolve("proc"));
        limits = new ProcessLimits(root.resolve("cgroup"), root.resolve("proc"));
        lines.start();
        logger.addAppender(lines);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(lines);
    }

    private void pids(Path dir, String current, String max) throws IOException {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("pids.current"), current + "\n");
        Files.writeString(dir.resolve("pids.max"), max + "\n");
    }

    private void pids(String current, String max) throws IOException {
        pids(root.resolve("cgroup"), current, max);
    }

    private void process(int pid, String name, char state) throws IOException {
        Path dir = Files.createDirectories(root.resolve("proc").resolve(String.valueOf(pid)));
        Files.writeString(dir.resolve("stat"), pid + " (" + name + ") " + state + " 1 1 1 0 -1");
    }

    private ProcessLimitWatch watch() {
        return new ProcessLimitWatch(limits, new Clock() {
            @Override
            public Instant instant() {
                return now;
            }

            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }
        });
    }

    private JsonNode status() throws Exception {
        GetAgentStatusTool tool = new GetAgentStatusTool(new GetAgentStatusTool.StatusSources(mock(LlmRegistry.class),
                mock(McpServers.class), mock(DeploymentLicense.class), new AgentInstance("a", "b"), mock(QuringLogs.class),
                mock(WorkflowRecords.class), limits, Clock.systemUTC()), "admin", person -> true);
        return new ObjectMapper().readTree(tool.execute(null, "c1", GetAgentStatusTool.NAME, Map.of())).path("data");
    }

    @Test
    void theStateTellsHowNearTheLimitIsAndWhatFillsIt() throws Exception {
        pids("18000", "19113");
        process(1, "java", 'S');
        process(20, "ssh", 'Z');
        process(21, "ssh", 'Z');
        process(22, "odd) name (", 'Z');

        JsonNode processes = status().path("processes");

        assertThat(processes.path("level").asText()).isEqualTo("critical");
        assertThat(processes.path("used").asLong()).isEqualTo(18000);
        assertThat(processes.path("limit").asLong()).isEqualTo(19113);
        assertThat(processes.path("percent").asInt()).isEqualTo(94);
        assertThat(processes.path("jvmThreads").asInt()).isPositive();
        assertThat(processes.path("zombies").asInt()).isEqualTo(3);
        assertThat(processes.path("zombiesByName").path("ssh").asInt()).isEqualTo(2);
        assertThat(processes.path("zombiesByName").path("odd) name (").asInt()).isEqualTo(1);
    }

    @Test
    void noLimitIsOkAndAPlaceThatCannotBeReadIsNamed() throws Exception {
        assertThat(status().path("unread").toString()).contains("processes");

        pids(root.resolve("cgroup/pids"), "500", "max");
        JsonNode read = status();
        assertThat(read.path("processes").path("level").asText()).isEqualTo("ok");
        assertThat(read.path("processes").path("limit").isNull()).isTrue();
        assertThat(read.path("unread").toString()).doesNotContain("processes");
    }

    @Test
    void theLogIsToldWhenTheLevelRisesAndOnlyNowAndThenWhileItStays() throws Exception {
        ProcessLimitWatch watch = watch();
        pids("69", "100");
        watch.look();
        assertThat(lines.list).isEmpty();

        process(20, "ssh", 'Z');
        pids("70", "100");
        watch.look();
        watch.look();
        pids("90", "100");
        watch.look();
        watch.look();
        assertThat(lines.list).extracting(ILoggingEvent::getLevel).isEqualTo(List.of(Level.WARN, Level.ERROR));
        assertThat(lines.list.get(0).getFormattedMessage()).startsWith("[process-limit] high — 70 of 100").contains("{ssh=1}");

        now = now.plus(ProcessLimitWatch.REPEAT);
        watch.look();
        pids("10", "100");
        watch.look();
        watch.look();
        assertThat(lines.list).extracting(ILoggingEvent::getLevel)
                .isEqualTo(List.of(Level.WARN, Level.ERROR, Level.ERROR, Level.INFO));
    }
}
