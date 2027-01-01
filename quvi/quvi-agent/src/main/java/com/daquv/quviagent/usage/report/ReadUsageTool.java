package com.daquv.quviagent.usage.report;

import java.util.LinkedHashMap;
import java.util.Map;

import com.daquv.quviagent.apps.DeploymentReads;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/** 사용량을 읽는 도구 — 답과 문은 {@link UsageReport} 의 것이다. */
public final class ReadUsageTool implements ToolHandler {

    public static final String NAME = "ReadUsage";

    private final UsageReport usage;
    private final String person;

    public ReadUsageTool(UsageReport usage, String person) {
        this.usage = usage;
        this.person = person;
    }

    public static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("parts", Map.of("type", "array", "items", Map.of("type", "string", "enum", UsageReport.PARTS),
                "description", "now: each account's windows as last read. history: how full each account's windows were over "
                        + "the period. models: the tokens each model used over the period. Left out: now"));
        properties.put("from", Map.of("type", "string", "description", "For history and models: the start, a time with its "
                + "offset (2026-01-31T09:00:00Z). Left out: 7 days before `to`"));
        properties.put("to", Map.of("type", "string", "description", "The end, not included. Left out: now"));
        properties.put("bucket", Map.of("type", "string", "enum", UsageReport.BUCKETS, "description", "The step of the rows; "
                + "left out: 1h. History takes the highest value in it, models the sum; models are kept by the hour, so 5m "
                + "and 30m give them by 1h. At most " + UsageReport.MAX_BUCKETS + " steps and " + UsageReport.MAX_DAYS
                + " days in one read"));
        properties.put("timeZone", Map.of("type", "string", "description", "Where a day begins for bucket 1d, an IANA name "
                + "(Asia/Seoul). Left out: UTC"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        return ToolDefinition.builder().name(NAME)
                .description("Reads how much of their usage windows the Claude and Codex accounts of this deployment have used "
                        + "— now and over time — and the tokens each model used, the self-run loop's models included. "
                        + "Read-only. A window is five_hour or seven_day (Claude), primary or secondary (Codex); resetAt is "
                        + "when it frees up; limitedUntil is until when conversations are not given that account. What was "
                        + "not read is left out, never 0: a window or a row that is missing was not measured, and "
                        + "recordedSince is the first time still kept (absent: nothing is recorded yet). inputTokens "
                        + "includes cachedInputTokens. Tokens are those of conversation turns only and carry no cost: do not "
                        + "estimate one. A page or an app calls this tool too: when saving it as an app, declare it under the "
                        + "server name " + DeploymentReads.SERVER + "; whoever opens the app needs the Permission "
                        + UsagePermissions.USAGE_READ)
                .parameters(schema).build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        try {
            return ToolResponse.success(usage.read(person, arguments == null ? Map.of() : arguments));
        } catch (DeploymentReads.Refused e) {
            return ToolResponse.error(e.code(), e.getMessage());
        }
    }
}
