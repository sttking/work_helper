package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 데이터 표면이 함께 내는 알림 도구(SendNotification)의 카탈로그 — 이름·설명·입력 스키마.
 *
 * <p>도구 정의는 seed 가 아니라 여기 산다 — 내부 agent 가 아니라 표면에 붙은 orchestrator(밖의 것과 quvi-data 의 것)가 부르는
 * 도구라 {@code quvi_tool} 행이 없다. 설명의 독자는 handler 코드를 못 보는 LLM 이라 값의 출처와 거절·보류 조건을 적는다.
 *
 * <p>받는 곳 이름은 부른 사람의 Universe 마다 다르다 — 그래서 스키마를 부를 때마다 그 이름들의 {@code enum} 으로 만든다.
 * 이름 밖의 값(주소)을 넣을 칸 자체가 없다.
 */
public final class McpNotificationCatalog {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private McpNotificationCatalog() {}

    public static final String TOOL_SEND_NOTIFICATION = "SendNotification";
    public static final String ARG_RECIPIENTS = "recipients";
    static final String ARG_WORKFLOW_ID = "workflowId";
    static final String ARG_INDEX = "index";
    static final String ARG_SUBJECT = "subject";
    static final String ARG_MESSAGE = "message";
    static final String ARG_FILE = "file";
    static final String ARG_FILE_NAME = "name";
    static final String ARG_FILE_CONTENT = "content";
    // quvi-data 의 Orchestrator 에게만 보인다 — 밖의 client 는 OpenInCanvas save 를 부를 수 없어 실을 보고서가 없다.
    public static final String ARG_REPORT_ID = "reportId";

    // 내용은 base64 로 밝힌 칸으로 받는다 — 파일을 자기 작업 공간에 둔 host 가 그 표시를 보고 모델을 거치지 않고 바이트를 넣는다.
    private static ObjectNode fileProperty() {
        ObjectNode props = MAPPER.createObjectNode();
        props.set(ARG_FILE_NAME, MAPPER.createObjectNode().put("type", "string")
                .put("description", "File name with its extension, as the recipients see it."));
        props.set(ARG_FILE_CONTENT, MAPPER.createObjectNode().put("type", "string").put("contentEncoding", "base64")
                .put("description", "The file's bytes."));
        ObjectNode file = MAPPER.createObjectNode().put("type", "object");
        file.set("properties", props);
        file.putArray("required").add(ARG_FILE_NAME).add(ARG_FILE_CONTENT);
        file.put("additionalProperties", false);
        return file.put("description", "Optional. One file you made. Mail recipients an operator allowed to receive files get "
                + "a link to it under the table; the others get the notification without it (`fileOmitted` in their "
                + "result). The link opens for people of your Universe signed in to this server, for 7 days, and gives the file "
                + "as sent: changing yours later does not change it. Do not paste file links into `message` yourself. "
                + "A file that cannot be taken is an error and nothing is sent.");
    }

    /** 기록에 남길 인자 — 파일은 이름만 남긴다. 파일이 없으면 받은 것 그대로. */
    static Map<String, Object> withoutFileContent(Map<String, Object> arguments) {
        if (arguments == null || arguments.get(ARG_FILE) == null) {
            return arguments;
        }
        Map<String, Object> kept = new LinkedHashMap<>(arguments);
        kept.put(ARG_FILE, arguments.get(ARG_FILE) instanceof Map<?, ?> file ? String.valueOf(file.get(ARG_FILE_NAME)) : "?");
        return kept;
    }

    /** quvi-data 의 Orchestrator 가 SendNotification 에 더하는 {@link #ARG_REPORT_ID} 칸. */
    public static Map<String, Object> reportProperty() {
        Map<String, Object> property = new LinkedHashMap<>();
        property.put("type", "integer");
        property.put("description", "Optional. The reportId OpenInCanvas save returned in this run. Every mail recipient gets a link "
                + "to the report under the table. Sending it opens the report to no one: only the people the report is already "
                + "shared with can open it. Only a report you saved with OpenInCanvas save can go. "
                + "Do not paste the report's address into `message` yourself.");
        return property;
    }

    /** 이 도구들의 이름 — 데이터 표면의 catalog 에 합쳐진다. */
    public static List<String> names() {
        return List.of(TOOL_SEND_NOTIFICATION);
    }

    /** @param recipients 부른 사람의 Universe 의 받는 곳 — 비면 도구를 내지 않는다(보낼 곳이 없는 도구는 부를 까닭이 없다) */
    static JsonNode listTools(List<NotificationSettings.Recipient> recipients) {
        ArrayNode tools = MAPPER.createArrayNode();
        if (recipients != null && !recipients.isEmpty()) {
            tools.add(tool(recipients));
        }
        ObjectNode result = MAPPER.createObjectNode();
        result.set("tools", tools);
        return result;
    }

    private static ObjectNode tool(List<NotificationSettings.Recipient> recipients) {
        ObjectNode props = MAPPER.createObjectNode();
        ObjectNode names = MAPPER.createObjectNode().put("type", "string");
        ArrayNode allowed = names.putArray("enum");
        recipients.forEach(r -> allowed.add(r.getName()));
        props.set(ARG_RECIPIENTS, MAPPER.createObjectNode().put("type", "array").put("minItems", 1)
                .put("uniqueItems", true).<ObjectNode>set("items", names)
                .put("description", recipientsDescription(recipients)));
        props.set(ARG_WORKFLOW_ID, MAPPER.createObjectNode().put("type", "string")
                .put("description", "`workflowId` of a stored answer of yours."));
        props.set(ARG_INDEX, MAPPER.createObjectNode().put("type", "integer").put("minimum", 0)
                .put("description", "`index` of an item in that answer's `sqls` that has no `error`. Its rows are the "
                        + "evidence table."));
        props.set(ARG_SUBJECT, MAPPER.createObjectNode().put("type", "string")
                .put("description", "One line. Line breaks become spaces."));
        props.set(ARG_MESSAGE, MAPPER.createObjectNode().put("type", "string")
                .put("description", "Text for the people receiving it, placed above the evidence table. In email the "
                        + "text may carry formatting as HTML: b, strong, i, em, u, s, sub, sup, span, font, code, small, "
                        + "p, div, ul, ol, li, blockquote, br, a with an http(s) href, and table, thead, tbody, tr, th, "
                        + "td (colspan, rowspan). Only these style properties are allowed: color, background-color, "
                        + "font-size, font-family, font-weight, font-style, text-decoration, text-align, line-height, "
                        + "margin-left, padding-left, text-indent, border, border-collapse, padding, width, "
                        + "vertical-align, white-space. Text or a tag placed in a table outside a cell closes the table. "
                        + "Plain line breaks are kept; **text** on one line is bold. Any other tag, and a tag carrying any "
                        + "other attribute or style value, is shown as written as a whole, not applied."));
        // 파일을 받는 곳이 없으면 칸을 내지 않는다 — 실어도 누구에게도 가지 않는다.
        if (recipients.stream().anyMatch(NotificationSettings.Recipient::isFiles)) {
            props.set(ARG_FILE, fileProperty());
        }
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");
        schema.set("properties", props);
        ArrayNode required = schema.putArray("required");
        required.add(ARG_RECIPIENTS);
        required.add(ARG_WORKFLOW_ID);
        required.add(ARG_INDEX);
        schema.put("additionalProperties", false);

        ObjectNode tool = MAPPER.createObjectNode();
        tool.put("name", TOOL_SEND_NOTIFICATION);
        tool.put("description",
                "Send a notification (email or Webhook) to named recipients of your Universe — it reaches people "
                + "outside this conversation and cannot be recalled. Use it only when the user asked to be notified "
                + "or the task says to notify. You pick recipients by name only; their addresses are set by an "
                + "operator and you cannot give one. The evidence is required: one table of a stored answer of yours, "
                + "whose rows go out below your `subject` and `message` (cut at the Universe's row limit), and an "
                + "email also links every row of it for recipients signed in to this server; a table with no rows is refused. Your `subject` and `message` go out as you write them. Before sending, "
                + "the server judges each recipient on its own: every SQL condition an operator set on that recipient "
                + "must hold (run as you; you cannot choose or skip them), the same SQL with the same rows is not sent "
                + "to the same recipient again within a set time, and each recipient has a daily cap. "
                + "Returns `results`, one per recipient: `status` `sent` (with `rows`, `truncated` when the table was "
                + "cut, and `reportedHeld` when it carried counts of notifications held back before it); `held`, which "
                + "is not an error and must not be retried — `reason` is `conditionNotMet`, `conditionCheckFailed`, "
                + "`conditionAwaitingApproval`, `duplicate` or `dailyCap`, it is counted, and the next notification "
                + "sent to that recipient reports the count; or `refused` with `reason` `channelNotReady`, "
                + "`addressNotAllowed` (the recipient has an address outside the deployment's allowed mail domains — "
                + "an operator must fix the recipient; do not retry) or `deliveryFailed` and a `detail`. An error means nothing was sent to anyone: a name that is not a "
                + "recipient of your Universe, a `workflowId` that is not a stored answer of yours, or an item that "
                + "is not a successful data SQL.");
        tool.set("inputSchema", schema);
        return tool;
    }

    // 이름만으로 고르기 어려우면 운영자가 쓴 설명을 함께 보인다 — 이름은 enum 이 이미 싣는다.
    private static String recipientsDescription(List<NotificationSettings.Recipient> recipients) {
        StringBuilder sb = new StringBuilder("Who receives it, by name. Each is judged and sent separately.");
        List<NotificationSettings.Recipient> described = recipients.stream()
                .filter(r -> r.getDescription() != null && !r.getDescription().isBlank()).toList();
        if (!described.isEmpty()) {
            sb.append(" What the operator wrote about them:");
            described.forEach(r -> sb.append(" `").append(r.getName()).append("`: ").append(r.getDescription().strip())
                    .append(';'));
            sb.setLength(sb.length() - 1);
            sb.append('.');
        }
        return sb.toString();
    }
}
