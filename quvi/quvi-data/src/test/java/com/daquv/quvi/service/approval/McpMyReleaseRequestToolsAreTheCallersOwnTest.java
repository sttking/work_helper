package com.daquv.quvi.service.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.chat.controller.ChatReleaseDecisionController;
import com.daquv.quvi.chat.controller.ChatReleaseRequestController;
import com.daquv.quvi.chat.service.ChatUiPolicyService;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.approval.ApprovalRequestPage;
import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.entity.ChatSurface;
import com.daquv.quvi.entity.CustomRole;
import com.daquv.quvi.entity.CustomRoleMember;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.mcp.server.McpMyRecordTools;
import com.daquv.quvi.service.mcp.server.McpScreenToolService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — the person's own Approval Request read tools, on the real Approval services, answer what the chat's
 * own requests answer for the same person: a person reads only the requests they made (another person's id is refused
 * exactly as an id that does not exist), the requests to decide go only to a person their Universe's Approval Rule names
 * as a decider and never include their own, and the capability is that person's own.
 *
 * Rule: MSF-SC8
 */
class McpMyReleaseRequestToolsAreTheCallersOwnTest extends ApprovalIntegrationTest {

    @Autowired
    ObjectMapper objectMapper;

    private McpScreenToolService tools;
    private ApprovalRequestService approvals;
    private ChatReleaseRequestController requesterRest;
    private ChatReleaseDecisionController deciderRest;
    private String requester;
    private String decider;
    private String bystander;
    private CustomRole role;
    private ApprovalRequestView request;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUpTheUniverse() {
        Long universeId = universe();
        requester = person(universeId);
        decider = person(universeId);
        bystander = person(universeId);
        role = customRole("deciders", decider);
        rule(universeId, ApprovalSource.BUILT_IN, ApproverKind.CUSTOM_ROLE, role.getCustomRoleId(), 30);
        approvals = requestService();
        request = approvals.request(requester, WORKFLOW, ITEM, "Needed for the month-end close", 5);
        requesterRest = new ChatReleaseRequestController(approvals);
        deciderRest = new ChatReleaseDecisionController(approvals, capability);

        ChatUiPolicyService uiPolicy = mock(ChatUiPolicyService.class);
        when(uiPolicy.policyFor(anyString(), any())).thenReturn(Map.of(ChatSurface.MY_RELEASE_REQUEST.key(), true,
                ChatSurface.RELEASE_DECISION.key(), true));
        ObjectProvider<ChatUiPolicyService> floors = mock(ObjectProvider.class);
        when(floors.getIfAvailable()).thenReturn(uiPolicy);
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface("quvi-data")).thenReturn(ToolCallGate.ALLOW_ALL);
        tools = new McpScreenToolService(List.of(
                new McpMyRecordTools.ListReleaseRequestsTool(approvals, capability, floors, objectMapper),
                new McpMyRecordTools.GetReleaseRequestTool(approvals, floors, objectMapper),
                new McpMyRecordTools.ListDecidableTool(approvals, floors, objectMapper)),
                policy, mock(AuditLogService.class));
    }

    @Test
    void aPersonReadsTheirOwnRequests_asTheChatRequestsGiveThem() {
        actAs(requester);

        JsonNode list = data("ListMyReleaseRequests", Map.of());
        JsonNode one = data("GetMyReleaseRequest", Map.of("id", request.id()));

        ApprovalRequestPage rest = requesterRest.mine(0, 20).getBody().getData();
        // 글로 견준다 — 글에서 다시 읽은 수는 int 마디라 record 의 long 마디와 같은 값이어도 다르다.
        assertThat(list.path("content").toString()).isEqualTo(json(rest.content()));
        assertThat(list.path("totalElements").asLong()).isEqualTo(rest.total()).isEqualTo(1);
        assertThat(list.path("capability").toString()).isEqualTo(json(deciderRest.capability().getBody().getData()));
        assertThat(one.toString()).isEqualTo(json(requesterRest.mineOne(request.id()).getBody().getData()));
        assertThat(one.path("reason").asText()).isEqualTo("Needed for the month-end close");
        assertThat(list.path("capability").path("hasRequested").asBoolean()).isTrue();
        assertThat(list.path("capability").path("canDecide").asBoolean()).isFalse();
    }

    @Test
    void anotherPersonsRequestIsRefusedLikeOneThatDoesNotExist() {
        actAs(decider);

        JsonNode foreign = tools.callTool(decider, "GetMyReleaseRequest", Map.of("id", request.id()), decider);
        JsonNode missing = tools.callTool(decider, "GetMyReleaseRequest", Map.of("id", request.id() + 1000), decider);

        assertThat(foreign.path("isError").asBoolean()).isTrue();
        assertThat(foreign).isEqualTo(missing);
        assertThat(data("ListMyReleaseRequests", Map.of()).path("content")).isEmpty();
    }

    @Test
    void theDeciderIsGivenOthersRequests_andTheRequesterAndABystanderAreGivenNone() {
        actAs(decider);
        JsonNode toDecide = data("ListDecidableReleaseRequests", Map.of());
        ApprovalRequestPage rest = deciderRest.decidable(0, 20).getBody().getData();
        assertThat(toDecide.path("content").toString()).isEqualTo(json(rest.content()));
        assertThat(toDecide.path("content")).hasSize(1);
        assertThat(toDecide.path("content").get(0).path("id").asLong()).isEqualTo(request.id());
        assertThat(toDecide.path("count").asLong())
                .isEqualTo(((Number) deciderRest.count().getBody().getData().get("count")).longValue()).isEqualTo(1);
        assertThat(data("ListMyReleaseRequests", Map.of()).path("capability").path("canDecide").asBoolean()).isTrue();

        actAs(requester);
        JsonNode own = data("ListDecidableReleaseRequests", Map.of());
        assertThat(own.path("content")).isEmpty();
        assertThat(own.path("count").asLong()).isZero();

        actAs(bystander);
        JsonNode other = data("ListDecidableReleaseRequests", Map.of());
        assertThat(other.path("content")).isEmpty();
        assertThat(other.path("totalElements").asLong()).isZero();
    }

    @Test
    void aPersonOfAnotherUniverseIsGivenNoneEvenWithTheSameRole() {
        String outsider = person(universe());
        customRoleMembers.save(CustomRoleMember.builder().customRoleId(role.getCustomRoleId()).userId(outsider)
                .grantedBy("test").build());
        actAs(outsider);

        assertThat(data("ListDecidableReleaseRequests", Map.of()).path("content")).isEmpty();
        assertThat(data("ListMyReleaseRequests", Map.of()).path("totalElements").asLong()).isZero();
    }

    private String json(Object restData) {
        return objectMapper.valueToTree(restData).toString();
    }

    // 요청 thread 의 신원(actAs)이 이 호출의 사람이다.
    private JsonNode data(String tool, Map<String, Object> arguments) {
        String person = AuthContext.getCurrentUserId();
        JsonNode result = tools.callTool(person, tool, arguments, person);
        assertThat(result.path("isError").asBoolean()).as(result.toString()).isFalse();
        try {
            return objectMapper.readTree(result.path("content").path(0).path("text").asText()).path("data");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
