package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.common.tool.ToolAccess;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.InquiryPurposeController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeChoiceDto;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeInquiryDto;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeQuestionDto;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeUndeclaredDto;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — ReadInquiryPurposes answers what the inquiry purpose record screen's own requests answered: the
 * choices with their filters and pages, the questions and other inquiries under chosen choices, and the inquiries
 * received without a purpose. It is loaded for exactly the roles that read the record (Universe Admin, System Admin,
 * Auditor); no argument names a Universe; a field the view does not take, a malformed date or id and an over-large page
 * are refused before the record is read.
 *
 * Rule: IP-C1, IP-A2
 */
class ReadInquiryPurposesHandlerTest {

    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 16, 9, 0);

    private final InquiryPurposeController record = mock(InquiryPurposeController.class);
    private final ReadInquiryPurposesHandler handler = new ReadInquiryPurposesHandler(record);
    private final AgentState state = new AgentState();

    @BeforeEach
    void setUp() {
        state.setUserId("user1");
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    private static Map<String, Object> page(List<?> content) {
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("content", content);
        page.put("totalElements", (long) content.size());
        page.put("page", 0);
        page.put("size", 50);
        return page;
    }

    @Test
    void choicesAreTheScreensPage_withItsFilters_withoutTheColumnsOnlyAFreshChoiceFills() throws Exception {
        when(record.choices(LocalDate.of(2026, 12, 1), null, null, "AUDIT", 0, 50)).thenReturn(ok(page(List.of(
                new InquiryPurposeChoiceDto(3L, "user1", "AUDIT", "Audit", "monthly check", "CHAT", "10.0.0.1", AT, 2L,
                        AT, "inquiryPurpose", "inquiryPurposeReason", null)))));

        JsonNode body = call("from", "2026-12-01", "code", "AUDIT", "userId", " ").path("data").path("body");

        assertThat(body.path("totalElements").asLong()).isEqualTo(1);
        JsonNode line = body.path("content").get(0);
        assertThat(line.path("questionCount").asLong()).isEqualTo(2);
        assertThat(line.path("code").asText()).isEqualTo("AUDIT");
        assertThat(line.has("attributeName")).isFalse();
        assertThat(line.has("declared")).isFalse();
    }

    @Test
    void inquiriesAreTheQuestionsAndTheOtherInquiriesUnderTheChoices() throws Exception {
        when(record.questions("3,4")).thenReturn(ok(List.of(
                new InquiryPurposeQuestionDto(3L, "wf-1", AT, "COMPLETED", "sales by region"))));
        when(record.inquiries("3,4")).thenReturn(ok(List.of(
                new InquiryPurposeInquiryDto(3L, "DOWNLOAD", "wf-1", "xlsx", AT))));

        JsonNode body = call("view", "inquiries", "choiceIds", List.of("3", "4")).path("data").path("body");

        assertThat(body.path("questions").get(0).path("workflowId").asText()).isEqualTo("wf-1");
        assertThat(body.path("otherInquiries").get(0).path("kind").asText()).isEqualTo("DOWNLOAD");
    }

    @Test
    void undeclaredIsTheScreensTab() throws Exception {
        when(record.undeclaredRecord(null, LocalDate.of(2026, 12, 16), "user2", 1, 20)).thenReturn(ok(page(List.of(
                new InquiryPurposeUndeclaredDto("Q:wf-2", "QUESTION", "wf-2", AT, "top customers", null, "user2")))));

        JsonNode body = call("view", "undeclared", "to", "2026-12-16", "userId", "user2", "page", 1, "size", 20)
                .path("data").path("body");

        assertThat(body.path("content").get(0).path("userId").asText()).isEqualTo("user2");
    }

    @Test
    void whatTheViewDoesNotTakeOrCannotReadIsRefusedBeforeTheRecord() throws Exception {
        JsonNode untaken = call("view", "inquiries", "choiceIds", List.of("3"), "code", "AUDIT");
        JsonNode badDate = call("from", "12/01");
        JsonNode badId = call("view", "inquiries", "choiceIds", List.of("3.5"));
        JsonNode noIds = call("view", "inquiries");
        JsonNode tooMany = call("view", "inquiries",
                "choiceIds", java.util.stream.IntStream.rangeClosed(1, 51).mapToObj(String::valueOf).toList());
        JsonNode bigPage = call("size", 201);

        for (JsonNode refused : List.of(untaken, badDate, badId, tooMany, bigPage)) {
            assertThat(refused.path("error").path("code").asText()).as(refused.toString()).isEqualTo("INVALID_ARGUMENT");
        }
        assertThat(noIds.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(untaken.path("error").path("message").asText()).contains("code");
        verifyNoInteractions(record);
    }

    @Test
    void itIsLoadedForTheRolesThatReadTheRecord_andNoArgumentPicksAUniverse() {
        for (QuviRole role : List.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN, QuviRole.AUDITOR)) {
            assertThat(ToolAccess.of("ReadInquiryPurposes", Set.of(role))).as(role.name())
                    .isEqualTo(ToolAccess.Access.LOAD);
        }
        for (QuviRole role : List.of(QuviRole.SL_EDITOR, QuviRole.ACCESS_ADMIN)) {
            assertThat(ToolAccess.of("ReadInquiryPurposes", Set.of(role))).as(role.name())
                    .isNotEqualTo(ToolAccess.Access.LOAD);
        }
    }

    private JsonNode call(Object... kv) throws Exception {
        UserFixtures.setAuthentication(UserFixtures.createUser("user1"), Set.of(QuviRole.AUDITOR));
        Map<String, Object> args = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            args.put((String) kv[i], kv[i + 1]);
        }
        return JsonMappers.DATE_AS_STRING.readTree(whenSuccess("ReadInquiryPurposes",
                handler.execute(state, "ReadInquiryPurposes", args)));
    }
}
