package com.daquv.quviagent.ops;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.license.DeploymentLicense;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llmsetting.LlmRegistry;
import com.daquv.quviagent.mcpregistry.McpServers;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.store.WorkflowRecords;

/**
 * quring 이 지금 어떤 상태인가 — 모델이 등록돼 있는가, 등록한 MCP Server 가 닿는가, License 가 서비스하는가, 최근 턴이 죽고 있는가.
 * {@code docker logs} 로 읽던 것을 부를 때 읽는다. 아무것도 바꾸지 않는다.
 */
public final class GetAgentStatusTool implements ToolHandler {

    public static final String NAME = "GetAgentStatus";

    private final StatusSources sources;
    private final String person;
    private final Predicate<String> systemAdmin;

    /** 상태를 읽는 곳들 — 시험이 하나씩 바꿀 수 있게 묶는다. */
    public record StatusSources(LlmRegistry models, McpServers servers, DeploymentLicense license, AgentInstance instance,
                                QuringLogs logs, WorkflowRecords records, ProcessLimits processes, Clock clock) {
    }

    public GetAgentStatusTool(StatusSources sources, String person, Predicate<String> systemAdmin) {
        this.sources = sources;
        this.person = person;
        this.systemAdmin = systemAdmin;
    }

    public static ToolDefinition definition() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of());
        schema.put("properties", Map.of());
        return ToolDefinition.builder().name(NAME)
                .description("Reads this agent's operating state now — read-only, for a System Admin. models: how many LLM "
                        + "models are registered, which one is the default (none means a conversation's turn ends "
                        + "answering that no model is registered) and each model's name and provider type. mcpServers: "
                        + "each registered MCP Server and whether its own metadata can be read — state ok, or how far a "
                        + "read got (unreached: no connection; http: it answered an error; malformed: it answered "
                        + "something unreadable; viaPc: only conversations reach it, "
                        + "through a person's PC, so it is not read here). ok does not mean a person has consented to it, nor that its tools "
                        + "work. license: whether this deployment is served and, when it is not, why. failedTurns: "
                        + "turns that failed in the last hour and in the last five minutes, from the turn record. "
                        + "processes: the processes and threads this server's container uses against its limit — level ok, high "
                        + "(from 70%) or critical (from 90%); limit null means none is set. At the limit no thread or command can "
                        + "start and conversations stop opening. zombies are ended processes nobody collected, with the most common "
                        + "names; they hold places under the limit. The log has the same warning: GetAgentLog agent with grep "
                        + "'process-limit'. "
                        + "instance: the instance that answered. logs: how many events each log source holds now and "
                        + "whether the web door pushes its lines. What the start imported (models, conversations) is in the "
                        + "log: GetAgentLog agent with grep 'import'. Where several instances run, "
                        + "this is the one that answered. A reading that failed is named in unread, not left out.")
                .parameters(schema).build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (person == null || !systemAdmin.test(person)) {
            return OpsArguments.refused(NAME);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        List<String> unread = new ArrayList<>();
        out.put("instance", Map.of("instanceId", sources.instance().instanceId(), "bootId", sources.instance().bootId()));
        try {
            LlmRegistry.Snapshot snapshot = sources.models().current();
            Map<String, Object> models = new LinkedHashMap<>();
            models.put("registered", snapshot.models().size());
            models.put("defaultModel", snapshot.defaultModel().map(m -> m.name()).orElse(null));
            List<Map<String, Object>> list = new ArrayList<>();
            snapshot.models().forEach(m -> list.add(Map.of("name", m.name(), "provider",
                    m.provider() == null ? "" : m.provider().modelType())));
            models.put("list", list);
            out.put("models", models);
        } catch (RuntimeException e) {
            unread.add("models");
        }
        try {
            List<Map<String, Object>> servers = new ArrayList<>();
            sources.servers().reach().forEach(r -> servers.add(Map.of("name", r.name(), "state", r.state())));
            out.put("mcpServers", servers);
        } catch (RuntimeException e) {
            unread.add("mcpServers");
        }
        Map<String, Object> license = new LinkedHashMap<>();
        license.put("serving", sources.license().serving());
        String refusal = sources.license().refusal();
        if (refusal != null) {
            license.put("refusal", refusal);
        }
        out.put("license", license);
        try {
            LocalDateTime now = LocalDateTime.ofInstant(sources.clock().instant(), ZoneOffset.UTC);
            Map<String, Object> failed = new LinkedHashMap<>();
            failed.put("lastHour", sources.records().countFailed(now.minus(Duration.ofHours(1)), null));
            failed.put("lastFiveMinutes", sources.records().countFailed(now.minus(Duration.ofMinutes(5)), null));
            out.put("failedTurns", failed);
        } catch (RuntimeException e) {
            unread.add("failedTurns");
        }
        Map<String, Object> processes = processes();
        if (processes == null) {
            unread.add("processes");
        } else {
            out.put("processes", processes);
        }
        Map<String, Object> logs = new LinkedHashMap<>();
        logs.put("held", sources.logs().held());
        logs.put("webPush", sources.logs().webIntakeOn());
        out.put("logs", logs);
        out.put("unread", unread);
        return ToolResponse.success(out);
    }

    private Map<String, Object> processes() {
        ProcessLimits.Usage usage = sources.processes().usage().orElse(null);
        if (usage == null) {
            return null;
        }
        Map<String, Object> processes = new LinkedHashMap<>();
        processes.put("level", usage.level().wire());
        processes.put("used", usage.used());
        processes.put("limit", usage.limit());
        processes.put("percent", usage.percent());
        processes.put("jvmThreads", sources.processes().jvmThreads());
        ProcessLimits.Zombies zombies = sources.processes().zombies().orElse(null);
        processes.put("zombies", zombies == null ? null : zombies.count());
        processes.put("zombiesByName", zombies == null ? null : zombies.byName());
        return processes;
    }
}
