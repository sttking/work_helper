package com.daquv.quviagent.runtime.tool;

import java.util.List;
import java.util.Map;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;

/**
 * 모델이 사람에게 묻는 내장 도구 — quvi-data 의 {@code AskUserQuestion} 과 이름·인자·한도·설명이 같다. 호출은 답이 올 때까지 같은
 * 턴 안에서 멈추고, 사람의 답 글이 도구 결과가 되어 턴이 이어진다. 거절된 호출은 아무것도 묻지 않는다.
 */
public final class AskUserQuestionTool implements ToolHandler {

    public static final String NAME = "AskUserQuestion";

    // quvi-data 의 seed/tools.yaml 의 AskUserQuestion 과 글자까지 같다 — 고치면 그쪽과 함께.
    static final String DESCRIPTION = "Asks the user and stops there — nothing is changed. You get no further step until"
            + " the user answers, then continue from that answer. Other tools called in the same response still run, so"
            + " call it alone, after the work your tools can do. Ask only what decides the result but your tools cannot"
            + " determine (which of several candidates is meant, a definition or criterion, a preference with no safe"
            + " default) — not what you can check with your tools or answer by stating your assumption. Ask several"
            + " things in one call. Put the recommended option first with \"(Recommended)\" at the end of its label. Do"
            + " not use it to ask again for data or a condition the user has said they do not have.";

    static final String PARAMETERS = "{\"type\":\"object\",\"required\":[\"questions\"],\"properties\":{\"questions\":"
            + "{\"type\":\"array\",\"minItems\":1,\"maxItems\":4,\"items\":{\"type\":\"object\",\"required\":[\"header\","
            + "\"question\"],\"properties\":{\"header\":{\"type\":\"string\",\"maxLength\":12,\"description\":\"Shown above"
            + " the question — one word for what is asked\"},\"question\":{\"type\":\"string\",\"description\":\"One"
            + " sentence the user can answer from this question alone\"},\"options\":{\"type\":\"array\",\"minItems\":2,"
            + "\"maxItems\":4,\"description\":\"Omit for an open question answered in the user's own words. The user can"
            + " always write their own answer, so do not include 'Other'\",\"items\":{\"type\":\"object\",\"required\":"
            + "[\"label\"],\"properties\":{\"label\":{\"type\":\"string\",\"description\":\"1–5 words; when chosen, it is"
            + " the answer as is\"},\"description\":{\"type\":\"string\",\"description\":\"What this choice means, and"
            + " what changes if it is chosen\"}}}},\"multiSelect\":{\"type\":\"boolean\",\"default\":false,"
            + "\"description\":\"Several options can be chosen. Only with options\"}}}}}}";

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Args(List<UserQuestion> questions) {
    }

    public static ToolDefinition definition() {
        Map<String, Object> schema;
        try {
            schema = JsonMappers.DEFAULT.readValue(PARAMETERS, new TypeReference<Map<String, Object>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        return ToolDefinition.builder().name(NAME).description(DESCRIPTION).parameters(schema).build();
    }

    // 모델이 익힌 같은 이름의 도구에는 이 도구에 없는 칸이 있다 — 물을 말은 그대로라 넘긴다.
    @Override
    public boolean judgesUndeclaredArguments(String toolName) {
        return true;
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        List<UserQuestion> questions;
        try {
            Args args = arguments == null ? null : JsonMappers.DEFAULT.convertValue(arguments, Args.class);
            questions = args == null ? null : args.questions();
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.ARGS_PARSE_ERROR,
                    "questions must be a list of {header, question, options, multiSelect}.");
        }
        String invalid = UserQuestions.invalidReason(questions);
        if (invalid != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, invalid);
        }
        Answer answer = control.ask(toolCallId, UserQuestions.normalized(questions));
        if (answer == null) {
            return ToolResponse.error(ToolResponse.INTERRUPTED, control.stopCause().interrupted() + " The person gave no answer.");
        }
        return answer.asToolResult();
    }
}
