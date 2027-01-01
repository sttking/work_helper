package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssuePageDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.issue.QuFeedLookup;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — agent 가 읽는 Issue 는 System Admin 이어도 대화의 Universe 것뿐이고, 권한 거절은 NOT_AUTHORIZED 로
 *          돌아온다. view 가 받지 않는 인자나 목록이 모르는 필터 값은 "거르지 않음" 으로 읽히기 전에 거절되고, 모델 문맥을 넘는
 *          응답은 잘라 offset 으로 이어 읽으면 전부가 된다. 보낸 알림 view 도 같은 Universe·같은 역할 판정을 지난다. 목록은
 *          Issue 화면의 "나에게 맡겨진" view 를 그대로 준다 — 담당자 없이 운영자 차례인 열린 VOC 까지, 이 사람을 "me" 로 세워서.
 *
 * Rule: ISS-I1, ISS-C8
 */
class ReadIssuesHandlerTest {

    private final IssueService issues = mock(IssueService.class);
    private final SettingService settings = mock(SettingService.class);
    private final QuFeedLookup quFeed = mock(QuFeedLookup.class);
    private final ReadIssuesHandler handler = new ReadIssuesHandler(issues, settings, quFeed);
    private static final IssueService.Actor CONVERSATION_ACTOR = new IssueService.Actor("op", 3L, true);
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId("op");
        when(settings.universeIdOf("op")).thenReturn(3L);
        authenticate(Set.of(QuviRole.SL_EDITOR));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void System_Admin_이어도_Issue_는_대화의_Universe_것만_읽는다() throws Exception {
        authenticate(Set.of(QuviRole.SYSTEM_ADMIN, QuviRole.SL_EDITOR));
        doReturn(new IssuePageDto(List.of(), 4L, null)).when(issues).search(eq(CONVERSATION_ACTOR), any(), anyInt(), anyInt());
        doReturn(issue(9L, "b")).when(issues).get(CONVERSATION_ACTOR, 9L);

        JsonNode list = call();
        JsonNode one = call("view", "issue", "issueId", 9);

        assertThat(list.path("data").path("view").asText()).isEqualTo("list");
        assertThat(list.path("data").path("body").path("total").asLong()).isEqualTo(4L);
        assertThat(one.path("data").path("body").path("id").asLong()).isEqualTo(9L);
    }

    @Test
    void 서비스가_권한으로_거절하면_NOT_AUTHORIZED_다() throws Exception {
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED)).when(issues).get(CONVERSATION_ACTOR, 7L);

        JsonNode r = call("view", "issue", "issueId", 7);

        assertThat(r.path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
    }

    @Test
    void view_가_받지_않는_인자와_모르는_필터_값은_서비스에_닿기_전에_거절한다() throws Exception {
        JsonNode filterOnOne = call("view", "issue", "issueId", 9, "state", "OPEN");
        JsonNode idOnList = call("issueId", 9);
        JsonNode unknownDue = call("due", "tomorrow");
        JsonNode noId = call("view", "issue");

        assertThat(filterOnOne.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(filterOnOne.path("error").path("message").asText()).contains("state");
        assertThat(idOnList.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(unknownDue.path("error").path("message").asText()).contains("overdue", "week", "none");
        assertThat(noId.path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        verifyNoInteractions(issues);
    }

    @Test
    void 보낸_알림_view_도_대화의_Universe_것이고_Issue_를_읽는_역할만_읽는다() throws Exception {
        doReturn(JsonMappers.DEFAULT.createObjectNode().put("total", 2)).when(quFeed).search(eq(3L), any());

        JsonNode found = call("view", "sent", "values", List.of("A100"));
        JsonNode idOnSearch = call("view", "sent", "issueIds", List.of(9));
        authenticate(Set.of(QuviRole.ACCESS_ADMIN));
        JsonNode refused = call("view", "sentIssues", "issueIds", List.of(9));

        assertThat(found.path("data").path("body").path("total").asInt()).isEqualTo(2);
        assertThat(idOnSearch.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(refused.path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
    }

    @Test
    void 나에게_맡겨진_view_는_담당자_없이_운영자_차례인_열린_VOC_까지_화면의_검색으로_읽는다() throws Exception {
        doReturn(new IssuePageDto(List.of(issue(14L, "b")), 1L, "updated,desc")).when(issues).search(
                eq(CONVERSATION_ACTOR), eq(new IssueService.Search("OPEN", null, "op", null, null, null, null, null,
                        true, null)), eq(0), eq(20));

        JsonNode mine = call("assignee", "me", "state", "OPEN", "withOpenVoc", true);

        assertThat(mine.path("data").path("body").path("total").asLong()).isEqualTo(1L);
        assertThat(mine.path("data").path("body").path("content").path(0).path("id").asLong()).isEqualTo(14L);
    }

    @Test
    void 담당자_없이_준_withOpenVoc_은_거르지_않은_목록이_되기_전에_거절한다() throws Exception {
        JsonNode r = call("withOpenVoc", true, "state", "OPEN");

        assertThat(r.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(r.path("error").path("message").asText()).contains("assignee");
        verifyNoInteractions(issues);
    }

    @Test
    void 긴_응답은_잘라_싣고_nextOffset_으로_이어_읽으면_전부가_된다() throws Exception {
        doReturn(issue(5L, "x".repeat(ReadToolResponse.WINDOW * 2))).when(issues).get(CONVERSATION_ACTOR, 5L);

        JsonNode first = call("view", "issue", "issueId", 5);
        int total = first.path("data").path("totalChars").asInt();
        StringBuilder read = new StringBuilder(first.path("data").path("bodyText").asText());
        JsonNode page = first;
        while (!page.path("data").path("nextOffset").isNull()) {
            page = call("view", "issue", "issueId", 5, "offset", page.path("data").path("nextOffset").asInt());
            read.append(page.path("data").path("bodyText").asText());
        }

        assertThat(first.path("data").has("body")).isFalse();
        assertThat(first.path("data").path("bodyText").asText()).hasSize(ReadToolResponse.WINDOW);
        assertThat(read).hasSize(total);
        assertThat(JsonMappers.DATE_AS_STRING.readTree(read.toString()).path("body").asText())
                .hasSize(ReadToolResponse.WINDOW * 2);
    }

    private static IssueDto issue(Long id, String body) {
        return new IssueDto(id, 3L, "t", null, null, null, null, null, null, null, null, null, null, null, null, body,
                null, null, null, null);
    }

    private JsonNode call(Object... kv) throws Exception {
        Map<String, Object> args = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            args.put((String) kv[i], kv[i + 1]);
        }
        return JsonMappers.DATE_AS_STRING.readTree(whenSuccess("ReadIssues", handler.execute(state, "ReadIssues", args)));
    }

    private static void authenticate(Set<QuviRole> roles) {
        User user = User.builder().userId("op").build();
        QuviUserDetails details = new QuviUserDetails(user, roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
