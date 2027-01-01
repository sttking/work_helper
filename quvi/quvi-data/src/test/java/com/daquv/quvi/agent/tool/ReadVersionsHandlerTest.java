package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.controller.SemanticLayerController;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.ExportScope;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — agent 는 Pull Request 와 Branch 를 읽기만 하고, 읽는 범위는 늘 대화한 사람의 Universe 다(인자로
 *          다른 Universe 를 고를 수 없다). Semantic Layer 를 읽는 역할이 없으면 화면의 컨트롤러에 닿지 않고, view 가 받지 않는
 *          인자는 거절된다.
 *
 * Rule: SV-I28
 */
class ReadVersionsHandlerTest {

    private final SlVersionController versions = mock(SlVersionController.class);
    private final SettingService settings = mock(SettingService.class);
    private final IssueController issues = mock(IssueController.class);
    private final SemanticLayerController semanticLayer = mock(SemanticLayerController.class);
    private final ReadVersionsHandler handler = new ReadVersionsHandler(versions, settings, issues, semanticLayer);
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
    void 다른_Universe_를_건네도_대화한_사람의_Universe_를_읽는다() throws Exception {
        doReturn(ResponseEntity.ok(SuccessResponse.success(List.of(Map.of("versionId", 42)))))
                .when(versions).listPullRequests(3L);

        JsonNode r = call("view", "pullRequests", "universeId", 9);

        assertThat(r.path("success").asBoolean()).isTrue();
        assertThat(r.path("data").path("view").asText()).isEqualTo("pullRequests");
        assertThat(r.path("data").path("body").get(0).path("versionId").asInt()).isEqualTo(42);
    }

    @Test
    void Semantic_Layer_를_읽는_역할이_없으면_컨트롤러에_닿지_않는다() throws Exception {
        authenticate(Set.of(QuviRole.ACCESS_ADMIN));

        JsonNode r = call("view", "reviewStatus", "versionId", 42);

        assertThat(r.path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        verifyNoInteractions(versions);
    }

    @Test
    void 지금_선_Version_은_Semantic_Layer_가_비어도_도구들이_읽는_그_Version_이고_읽는_역할이_있어야_답한다() throws Exception {
        state.setVersionId(42L);

        assertThat(call("view", "activeBranch").path("data").path("body").path("versionId").asLong()).isEqualTo(42L);

        authenticate(Set.of(QuviRole.ACCESS_ADMIN));
        assertThat(call("view", "activeBranch").path("error").path("code").asText())
                .isEqualTo(ToolResponse.NOT_AUTHORIZED);
        verifyNoInteractions(versions);
    }

    @Test
    void view_가_받지_않는_인자는_거절한다() throws Exception {
        JsonNode versionOnMain = call("view", "main", "versionId", 42);
        JsonNode halfDiff = call("view", "diff", "fromVersionId", 41);

        assertThat(versionOnMain.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(versionOnMain.path("error").path("message").asText()).contains("versionId");
        assertThat(halfDiff.path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        verifyNoInteractions(versions);
    }

    @Test
    void 내_Pull_Request_는_대화한_사람의_Universe_에서_읽는다_Auditor_도_읽는다() throws Exception {
        authenticate(Set.of(QuviRole.AUDITOR));
        doReturn(ResponseEntity.ok(SuccessResponse.success(List.of(Map.of("versionId", 42)))))
                .when(versions).listMyPullRequests(3L);

        JsonNode r = call("view", "myPullRequests", "universeId", 9);

        assertThat(r.path("data").path("view").asText()).isEqualTo("myPullRequests");
        assertThat(r.path("data").path("body").get(0).path("versionId").asInt()).isEqualTo(42);
    }

    @Test
    void Branch_의_Issue_와_연결_선택지는_versionId_로_읽고_컨트롤러가_그_Version_의_범위를_잰다() throws Exception {
        doReturn(ResponseEntity.ok(SuccessResponse.success(List.of(Map.of("id", 5))))).when(issues).linked(71L);
        doReturn(ResponseEntity.ok(SuccessResponse.success(List.of(Map.of("id", 6))))).when(issues).linkChoices(71L);

        assertThat(call("view", "branchIssues", "versionId", 71).path("data").path("body").get(0).path("id").asInt())
                .isEqualTo(5);
        assertThat(call("view", "issueLinkChoices", "versionId", 71).path("data").path("body").get(0).path("id").asInt())
                .isEqualTo(6);
        assertThat(call("view", "branchIssues").path("error").path("code").asText())
                .isEqualTo(ToolResponse.MISSING_ARGUMENT);
        assertThat(call("view", "issueLinkChoices", "scope", "SL", "versionId", 71).path("error").path("code").asText())
                .isEqualTo(ToolResponse.INVALID_ARGUMENT);
    }

    @Test
    void 내보내기는_SL_과_GLOBAL_두_양식만_받고_Version_과_양식을_함께_받아야_읽는다() throws Exception {
        doReturn(ResponseEntity.ok(SuccessResponse.success(Map.of("exportedAt", "2026-12-17T09:00:00"))))
                .when(semanticLayer).exportVersion(71L, ExportScope.GLOBAL);

        JsonNode ok = call("view", "export", "versionId", 71, "scope", "global");
        assertThat(ok.path("data").path("body").path("exportedAt").asText()).isEqualTo("2026-12-17T09:00:00");
        verify(semanticLayer).exportVersion(71L, ExportScope.GLOBAL);

        for (JsonNode refused : List.of(call("view", "export", "versionId", 71, "scope", "ALL"),
                call("view", "export", "versionId", 71), call("view", "export", "scope", "SL"))) {
            assertThat(refused.path("error").path("code").asText()).isIn(ToolResponse.INVALID_ARGUMENT,
                    ToolResponse.MISSING_ARGUMENT);
        }
        verify(semanticLayer, times(1)).exportVersion(71L, ExportScope.GLOBAL);
    }

    @Test
    void 긴_몸은_windowChars_만큼씩_끊어_nextOffset_으로_잇고_범위_밖의_창은_거절한다() throws Exception {
        String big = "x".repeat(5_000);
        doReturn(ResponseEntity.ok(SuccessResponse.success(Map.of("blob", big)))).when(semanticLayer)
                .exportVersion(71L, ExportScope.SL);

        JsonNode first = call("view", "export", "versionId", 71, "scope", "SL", "windowChars", 2_000);
        assertThat(first.path("data").path("bodyText").asText()).hasSize(2_000);
        assertThat(first.path("data").path("nextOffset").asInt()).isEqualTo(2_000);
        JsonNode whole = call("view", "export", "versionId", 71, "scope", "SL", "windowChars", 200_000);
        assertThat(whole.path("data").has("body")).isTrue();

        for (int refused : new int[] {999, 200_001}) {
            assertThat(call("view", "export", "versionId", 71, "scope", "SL", "windowChars", refused)
                    .path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        }
    }

    private JsonNode call(Object... kv) throws Exception {
        Map<String, Object> args = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            args.put((String) kv[i], kv[i + 1]);
        }
        return JsonMappers.DATE_AS_STRING.readTree(whenSuccess("ReadVersions", handler.execute(state, "ReadVersions", args)));
    }

    private static void authenticate(Set<QuviRole> roles) {
        User user = User.builder().userId("op").build();
        QuviUserDetails details = new QuviUserDetails(user, roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
