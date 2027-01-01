package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueLinkRequest;
import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.IssueService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — CreateBranch 는 main 위의 대화만 agent 가 지은 이름의 Branch 로 옮긴다. 이미 Branch 위면 아무것도
 *          만들지 않고 그 Branch 를 알리고, 이름이 규칙을 어기거나 겹치면 대화는 main 에 남는다. 받은 Issue 는 새 Branch 에 연결된다
 *          — merge 가 닫지 않는 VOC Issue 는 빼고.
 *
 * Rule: SV-I27
 */
class CreateBranchHandlerTest {

    private final LayerVersionRepository versions = mock(LayerVersionRepository.class);
    private final IssueService issues = mock(IssueService.class);
    private final SettingService settings = mock(SettingService.class);
    private final CreateBranchHandler handler = new CreateBranchHandler(versions, issues, settings);
    private final List<String> opened = new ArrayList<>();
    private AgentState state;

    @BeforeEach
    void onMain() throws Exception {
        state = new AgentState();
        state.setUserId("op");
        state.setVersionId(1L);
        state.setBranchOpener((name, description) -> { opened.add(name + "|" + description); return 9L; });
        when(settings.universeIdOf("op")).thenReturn(3L);
    }

    private String call(Object... kv) throws Exception {
        Map<String, Object> args = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            args.put((String) kv[i], kv[i + 1]);
        }
        return whenSuccess("CreateBranch", handler.execute(state, "CreateBranch", args));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void opensTheNamedBranch_andLinksTheIssue() throws Exception {
        authenticate(Set.of(QuviRole.SL_EDITOR));
        String response = call("name", "fix-revenue", "description", "매출 식을 고친다", "issueId", 14);

        assertThat(response).contains("\"created\":true").contains("fix-revenue").contains("\"linkedIssue\":14");
        assertThat(opened).containsExactly("fix-revenue|매출 식을 고친다");
        assertThat(state.getVersionId()).isEqualTo(9L);
        ArgumentCaptor<IssueLinkRequest> link = ArgumentCaptor.forClass(IssueLinkRequest.class);
        verify(issues).link(any(), eq(14L), link.capture());
        assertThat(link.getValue().type()).isEqualTo("BRANCH");
        assertThat(link.getValue().refId()).isEqualTo("9");
    }

    // 연결은 화면에서 Issue 를 다루는 역할만 한다 — Branch 는 열리고 연결만 빠진다.
    @Test
    void withoutAnIssueRoleTheBranchOpensButTheIssueIsNotLinked() throws Exception {
        authenticate(Set.of(QuviRole.AUDITOR));

        String response = call("name", "fix-revenue", "issueId", 14);

        assertThat(response).contains("\"created\":true").contains("linkError").doesNotContain("linkedIssue");
        assertThat(state.getVersionId()).isEqualTo(9L);
        verify(issues, never()).link(any(), any(), any());
    }

    // merge 는 VOC Issue 를 닫지 않는다 — 연결하면 모델은 merge 가 그것을 닫는다고 운영자에게 잘못 말한다.
    @Test
    void aVocIssueIsNotLinked_andTheMergeIsNotSaidToCloseIt() throws Exception {
        authenticate(Set.of(QuviRole.SL_EDITOR));
        when(issues.get(any(IssueService.Actor.class), eq(14L))).thenReturn(new IssueDto(14L, 3L, "매출이 틀려요",
                IssueKind.VOC.name(), "OPEN", null, null, null, null, null, null, null, null, null,
                List.of(), null, null, null, null, null));

        String response = call("name", "fix-revenue", "issueId", 14);

        assertThat(response).contains("\"created\":true").contains("linkError").contains("VOC")
                .doesNotContain("linkedIssue").doesNotContain("merging closes");
        assertThat(state.getVersionId()).isEqualTo(9L);
        verify(issues, never()).link(any(), any(), any());
    }

    // 사람 없는 run 의 opener 는 겹치는 이름에 번호를 붙인다 — 모델이 다음에 부를 이름은 실제로 열린 것이어야 한다.
    @Test
    void theNameReportedIsTheOneThatOpened() throws Exception {
        LayerVersion numbered = mock(LayerVersion.class);
        when(numbered.getBranchName()).thenReturn("fix-revenue-2");
        when(versions.findById(9L)).thenReturn(Optional.of(numbered));

        assertThat(call("name", "fix-revenue")).contains("\"branch\":\"fix-revenue-2\"");
    }

    @Test
    void namesOutsideTheRuleAreRejectedAndNothingOpens() throws Exception {
        for (String bad : new String[]{"Fix Revenue", "main", "fix--revenue", "매출", "-fix", "a".repeat(61)}) {
            assertThat(call("name", bad)).as(bad).contains(ToolResponse.INVALID_ARGUMENT);
        }
        assertThat(call()).contains(ToolResponse.MISSING_ARGUMENT);
        assertThat(opened).isEmpty();
        assertThat(state.getVersionId()).isEqualTo(1L);
    }

    @Test
    void aTakenNameLeavesTheConversationOnMain() throws Exception {
        state.setBranchOpener((name, description) -> {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이미 활성 상태인 Branch 가 존재합니다: " + name);
        });

        assertThat(call("name", "fix-revenue")).contains(ToolResponse.INVALID_ARGUMENT).contains("fix-revenue");
        assertThat(state.getBranchOpener()).isNotNull();
        assertThat(state.getVersionId()).isEqualTo(1L);
    }

    @Test
    void onABranchNothingIsCreated_andTheBranchIsNamed() throws Exception {
        state.setBranchOpener(null);
        state.setVersionId(5L);
        LayerVersion current = mock(LayerVersion.class);
        when(current.getBranchName()).thenReturn("add-join");
        when(versions.findById(5L)).thenReturn(Optional.of(current));

        String response = call("name", "fix-revenue", "issueId", 14);

        assertThat(response).contains("\"created\":false").contains("add-join");
        assertThat(state.getVersionId()).isEqualTo(5L);
        verify(issues, never()).link(any(), any(), any());
    }

    private static void authenticate(Set<QuviRole> roles) {
        User user = User.builder().userId("op").build();
        QuviUserDetails details = new QuviUserDetails(user, roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
