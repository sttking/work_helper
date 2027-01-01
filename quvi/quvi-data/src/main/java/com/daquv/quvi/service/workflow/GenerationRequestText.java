package com.daquv.quvi.service.workflow;

/**
 * {@link GenerationRequestFormatter} 가 쓰고 {@link GenerationRequestParser} 가 읽는 사람용 요청 글의 표식.
 * 옛 generation 기록도 이 글자로 저장돼 있어서, 값을 바꾸면 저장된 기록을 더는 되읽지 못한다.
 */
final class GenerationRequestText {

    static final String SEPARATOR = "==========";

    static final String SECTION_SYSTEM_PROMPT = "SYSTEM_PROMPT";
    static final String SECTION_MESSAGES = "MESSAGES";
    static final String SECTION_TOOLS = "TOOLS";
    static final String SECTION_TOOL_CHOICE = "TOOL_CHOICE";
    static final String SECTION_RESPONSE_FORMAT = "RESPONSE_FORMAT";

    static final String USER = "[USER]";
    static final String ASSISTANT = "[ASSISTANT]";
    static final String ASSISTANT_TOOL_CALLS = "[ASSISTANT_TOOL_CALLS]";
    static final String TOOL_RESULT = "[TOOL_RESULT]";
    static final String TOOL_RESULT_ID_PREFIX = " (id: ";
    static final String TOOL_RESULT_ID_SUFFIX = ")";

    static final String TOOL_CALL_LINE = "  tool: ";
    static final String TOOL_CALL_ARGS = ", arguments: ";

    private GenerationRequestText() {
    }
}
