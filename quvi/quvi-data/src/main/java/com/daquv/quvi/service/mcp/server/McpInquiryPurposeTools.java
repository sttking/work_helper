package com.daquv.quvi.service.mcp.server;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;

import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeOption;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeUndeclaredDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/**
 * 조회 목적의 사람 쪽 화면을 화면 도구로 — 자기 Universe 의 설정 읽기, 목적 고르기, 선언 없이 받은 자기 조회 읽기, 나중에
 * 선언하기(고르기·선언은 사람에게 물은 뒤 쓴다). 모두 quvi-data 의 {@code /inquiry-purpose} 가 부르는 {@link InquiryPurposeService} 를
 * 같은 사람으로 부른다 — 무엇을 고를 수 있는지, 누구의 조회를 선언할 수 있는지와 거절은 그 서비스가 정한다.
 *
 * <p>고른 목적은 여기서 실리지 않는다: 고르기는 기록에 한 줄을 남기고 그 목적(과 그것이 실릴 Request Attribute 이름)을 돌려줄 뿐이고,
 * 그 사람의 다음 조회에 목적을 싣는 것은 부른 쪽(로그인을 아는 쪽)의 일이다 — web_quvi 가 그 세션에 들고 싣는 것과 같다(IP-I4).
 */
public final class McpInquiryPurposeTools {

    public static final String GET = "GetInquiryPurpose";
    public static final String CHOOSE = "ChooseInquiryPurpose";
    public static final String LIST_UNDECLARED = "ListUndeclaredInquiries";
    public static final String DECLARE = "DeclareInquiryPurpose";

    /** {@link McpScreenTool#role} — 로그인이 든 고르기는 이 둘의 결과여야 해서 client 가 이름이 아니라 이 값으로 찾는다. */
    public static final String ROLE_POLICY = "inquiry-purpose-policy";
    public static final String ROLE_CHOICE = "inquiry-purpose-choice";

    static final String ARG_PAGE = "page";
    static final String ARG_SIZE = "size";
    static final String ARG_CODE = "code";
    static final String ARG_REASON = "reason";
    static final String ARG_KEYS = "keys";

    // 사람의 id 칸은 payload 에 두지 않는다 — 신원은 token 에서만 오고, 이 목록과 선언은 부른 사람 자신의 것이다.
    static final String FIELD_USER_ID = "userId";

    private McpInquiryPurposeTools() {}

    /** 쪽 인자 — quvi-data 의 목록 문과 같이 0 부터 세고, 크기는 서비스가 상한을 둔다. */
    static ObjectNode pageProperties(ObjectNode schema, int defaultSize) {
        ObjectNode properties = (ObjectNode) schema.get("properties");
        properties.putObject(ARG_PAGE).put("type", "integer").put("minimum", 0)
                .put("description", "Which page, counted from 0; 0 when absent.");
        properties.putObject(ARG_SIZE).put("type", "integer").put("minimum", 1)
                .put("description", "Rows per page; " + defaultSize + " when absent.");
        return schema;
    }

    static int intOr(Map<String, Object> arguments, String name, int fallback) {
        Integer value = McpSavedSqlTools.optionalInt(arguments, name);
        return value == null ? fallback : value;
    }

    static String reason(Map<String, Object> arguments) {
        return Strings.blankToNull(McpToolSupport.stringArg(arguments, ARG_REASON));
    }

    // 사유를 받지 않는 목적이면 서비스가 버린다 — 남지 않을 글을 카드에 보이지 않는다.
    private static McpCard withReason(McpCard card, InquiryPurposeOption option, Map<String, Object> arguments,
                                      McpPersonDecision.Words w) {
        return option.reason() == InquiryPurposeOption.Reason.NONE ? card
                : card.line(w.of("이용 사유", "Reason"), reason(arguments));
    }

    static List<String> keys(Map<String, Object> arguments) {
        if (!(arguments.get(ARG_KEYS) instanceof List<?> list)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_KEYS + "' is required: a list of `key`s "
                    + "from " + LIST_UNDECLARED);
        }
        List<String> keys = new ArrayList<>(list.size());
        for (Object key : list) {
            if (!(key instanceof String k)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_KEYS + "' is a list of strings");
            }
            keys.add(k);
        }
        return keys;
    }

    /** 이 사람이 선 Universe 의 조회 목적 설정 — 화면이 선언 단추를 세울지 정한다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class GetTool implements McpScreenTool {

        private final InquiryPurposeService inquiryPurpose;

        @Override
        public String name() {
            return GET;
        }

        @Override
        public String role() {
            return ROLE_POLICY;
        }

        @Override
        public String description() {
            return "For the web screen only. Reads the inquiry purpose settings of the Universe the person stands in: "
                    + "whether it takes inquiry purposes (`enabled`), when they are given (`timing`: AT_LOGIN, "
                    + "AT_EACH_INQUIRY or AFTER_THE_FACT), whether downloads count as inquiries (`countOutputs`), and the "
                    + "purposes to pick from (`options`, each with whether a reason is REQUIRED, OPTIONAL or NONE).";
        }

        @Override
        public ObjectNode inputSchema() {
            return McpSavedSqlTools.schema();
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            return JsonMappers.DEFAULT.valueToTree(inquiryPurpose.policyForUser(userId));
        }
    }

    /** 목적 하나를 고른다 — 기록에 한 줄이 더해진다. 그 목적을 다음 조회에 싣는 것은 부른 쪽이다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ChooseTool implements McpScreenTool {

        private final InquiryPurposeService inquiryPurpose;

        @Override
        public String name() {
            return CHOOSE;
        }

        @Override
        public String role() {
            return ROLE_CHOICE;
        }

        @Override
        public String description() {
            return "For the web screen only. Records the purpose (and a reason where that purpose asks for one) the "
                    + "person chose for their inquiries, after the person approves it, and returns that choice with the "
                    + "Request Attribute names it is to be carried under (`attributeName`, `reasonAttributeName`) and the "
                    + "Universe's `timing`. Choosing does not carry it: the caller carries it on the person's later "
                    + "requests, as the web screen does for its sign-in session.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = McpSavedSqlTools.textProperty(McpSavedSqlTools.schema(), ARG_CODE,
                    "The purpose — a `code` of an option from " + GET + ".");
            McpSavedSqlTools.textProperty(schema, ARG_REASON, "Why — required when the purpose asks for a reason, "
                    + "dropped when it asks for none. Up to " + InquiryPurposeService.MAX_REASON_LENGTH + " characters.");
            return McpSavedSqlTools.required(schema, ARG_CODE);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            InquiryPurposeOption option = inquiryPurpose.checkChoice(userId,
                    McpSavedSqlTools.text(arguments, ARG_CODE), reason(arguments));
            return withReason(McpCard.of(w, w.of("이제부터 " + McpSavedSqlTools.quoted(option.name()) + " 목적으로 조회합니다.",
                            "Makes your inquiries for the purpose " + McpSavedSqlTools.quoted(option.name()) + "."))
                    .say(w.of("고른 목적은 기록에 남습니다.", "The choice stays in the record.")), option, arguments, w);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            ObjectNode data = JsonMappers.DATE_AS_STRING.valueToTree(inquiryPurpose.choose(userId,
                    McpSavedSqlTools.text(arguments, ARG_CODE), reason(arguments)));
            data.remove(FIELD_USER_ID);
            data.put("timing", inquiryPurpose.policyForUser(userId).timing().name());
            return data;
        }
    }

    /** 나중에 선언하는 Universe 에서 이 사람이 선언 없이 받은 조회, 최근 것부터. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ListUndeclaredTool implements McpScreenTool {

        private static final int DEFAULT_SIZE = 50;

        private final InquiryPurposeService inquiryPurpose;

        @Override
        public String name() {
            return LIST_UNDECLARED;
        }

        @Override
        public String description() {
            return "Use it when the person asks which of their inquiries still need a purpose. Lists the person's own inquiries that no purpose was declared for yet — "
                    + "questions, SQL executions and downloads made in a Universe whose timing is AFTER_THE_FACT — newest "
                    + "first. Each has the `key` " + DECLARE + " takes, its `kind`, when it happened, the start of the "
                    + "question (`preview`) or the file format.";
        }

        @Override
        public ObjectNode inputSchema() {
            return pageProperties(McpSavedSqlTools.schema(), DEFAULT_SIZE);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            Page<InquiryPurposeUndeclaredDto> rows = inquiryPurpose.undeclaredOf(userId,
                    intOr(arguments, ARG_PAGE, 0), intOr(arguments, ARG_SIZE, DEFAULT_SIZE));
            // quvi-data 의 목록 문과 같은 모양이다.
            Map<String, Object> page = new LinkedHashMap<>();
            page.put("content", rows.getContent());
            page.put("totalElements", rows.getTotalElements());
            page.put("page", rows.getNumber());
            page.put("size", rows.getSize());
            ObjectNode data = JsonMappers.DATE_AS_STRING.valueToTree(page);
            data.path("content").forEach(item -> ((ObjectNode) item).remove(FIELD_USER_ID));
            return data;
        }
    }

    /** 선언 없이 받은 자기 조회 여럿에 목적 하나를 단다 — 기록에 한 줄이 더해지고 고칠 수 없다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class DeclareTool implements McpScreenTool {

        private final InquiryPurposeService inquiryPurpose;

        @Override
        public String name() {
            return DECLARE;
        }

        @Override
        public String description() {
            return "For the web screen only. Declares one purpose (and a reason where that purpose asks for one) for "
                    + "several of the person's own undeclared inquiries at once, after the person approves it. The "
                    + "declaration is a new line of the record and cannot be changed. If any key is not the person's own "
                    + "undeclared inquiry in this Universe, nothing is declared.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = McpSavedSqlTools.textProperty(McpSavedSqlTools.schema(), ARG_CODE,
                    "The purpose — a `code` of an option from " + GET + ".");
            McpSavedSqlTools.textProperty(schema, ARG_REASON, "Why — required when the purpose asks for a reason, "
                    + "dropped when it asks for none. Up to " + InquiryPurposeService.MAX_REASON_LENGTH + " characters.");
            ((ObjectNode) schema.get("properties")).putObject(ARG_KEYS).put("type", "array")
                    .put("minItems", 1).put("maxItems", InquiryPurposeService.MAX_DECLARED_KEYS)
                    .put("description", "The inquiries to declare — `key`s from " + LIST_UNDECLARED + ".")
                    .putObject("items").put("type", "string");
            return McpSavedSqlTools.required(schema, ARG_CODE, ARG_KEYS);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            List<String> keys = keys(arguments);
            InquiryPurposeOption option = inquiryPurpose.checkDeclaration(userId,
                    McpSavedSqlTools.text(arguments, ARG_CODE), reason(arguments), keys);
            int count = (int) keys.stream().distinct().count();
            return withReason(McpCard.of(w, w.of("조회 " + count + "건의 목적을 " + McpSavedSqlTools.quoted(option.name())
                                    + " 로 선언합니다.",
                            "Declares " + McpSavedSqlTools.quoted(option.name()) + " as the purpose of " + count
                                    + (count == 1 ? " inquiry." : " inquiries.")))
                    .warn(w.of("선언은 기록에 남고 고칠 수 없습니다.",
                            "The declaration stays in the record and cannot be changed.")), option, arguments, w);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            ObjectNode data = JsonMappers.DATE_AS_STRING.valueToTree(inquiryPurpose.declare(userId,
                    McpSavedSqlTools.text(arguments, ARG_CODE), reason(arguments), keys(arguments)));
            data.remove(FIELD_USER_ID);
            return data;
        }
    }
}
