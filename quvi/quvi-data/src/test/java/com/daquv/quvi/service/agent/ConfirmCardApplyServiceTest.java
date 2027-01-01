package com.daquv.quvi.service.agent;

import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.dbbrowse.AgentWriteService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sql.write.WriteTrail;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 확인 카드의 [적용] 은 누른 사람으로, 확인을 요구하는 그 도구에만, 그 Universe 의 쓸 수 있는 Branch 에만
 * 실행되고, 실행되는 호출만 confirm 이 실행으로 읽힌다. 확인을 요구하지 않는 도구, main, 남의 Universe 의 version 은 아무것도
 * 실행하지 않고 거절한다. 누른 한 번은 Audit Log 의 tool 줄 하나다 — 도구에 닿으면 dispatcher 가, 닿기 전에 막히면 이 service 가
 * 같은 tool 줄로 남긴다. Version 밖 카드는 세운 뒤 그 Branch 가 병합·닫혀도 지금 main 위에서 적용된다.
 *
 * 카드의 [취소]는 쓰기 문장의 카드만 여기서 줄을 남기고, 다른 카드는 부른 쪽의 공통 입구가 남기게 남겨 둔다.
 *
 * 쓰기 문장의 카드가 남기는 결정의 줄은 사람에게 물은 길을 적는다 — MCP 의 사람 결정(form elicitation 의 답)은 그 길을 적고, 콘솔
 * agent 확인 카드만 비워 둔다.
 *
 * Rule: MSF-C16, DN-C7, AU-I3, AU-C9
 */
class ConfirmCardApplyServiceTest {

    private static final Long UNIVERSE = 1L;
    private static final Long BRANCH = 7L;
    private static final String PERSON = "editor-1";

    private final SlVersionQueryService versions = mock(SlVersionQueryService.class);
    private final VersionWriteGuard writeGuard = mock(VersionWriteGuard.class);
    private final UserRoleService roles = mock(UserRoleService.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final QuviRuntimeConfigurationProvider configs = mock(QuviRuntimeConfigurationProvider.class);
    private final ComponentFactory factory = mock(ComponentFactory.class);
    @SuppressWarnings("unchecked")
    private final ToolDispatcher<AgentState> handler = mock(ToolDispatcher.class);
    private ConfirmCardApplyService service;

    @BeforeEach
    void setUp() {
        when(factory.buildBotToolSurface(any())).thenReturn(new ToolSurface<>(List.of(), handler));
        @SuppressWarnings("unchecked")
        ObjectProvider<ComponentFactory> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(factory);
        SettingService settings = mock(SettingService.class);
        when(settings.requireUniverseIdOf(PERSON)).thenReturn(UNIVERSE);
        service = new ConfirmCardApplyService(versions, writeGuard, configs,
                provider, roles, settings, mock(UniverseScopeGuard.class), audit);

        LayerVersion branch = mock(LayerVersion.class);
        when(branch.getVersionId()).thenReturn(BRANCH);
        when(branch.getUniverseId()).thenReturn(UNIVERSE);
        when(branch.getStatus()).thenReturn(LayerVersionStatus.ACTIVE);
        when(versions.findVersionById(BRANCH)).thenReturn(Optional.of(branch));
        when(roles.rolesOfUserId(PERSON)).thenReturn(Set.of(QuviRole.SL_EDITOR));
        when(handler.handles(anyString())).thenReturn(true);
        when(handler.executeOnRequest(any(), any())).thenReturn("{\"success\":true,\"data\":{\"message\":\"Table updated successfully\"}}");
    }

    @Test
    void thePressRunsThatCallAsThePersonWithConfirm() {
        Object data = service.apply(BRANCH, "EditTable",
                Map.of("tableName", "TB_A", "newName", "Balance"), PERSON);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<AgentState> state = ArgumentCaptor.forClass(AgentState.class);
        ArgumentCaptor<ToolCall> call = ArgumentCaptor.forClass(ToolCall.class);
        verify(handler).executeOnRequest(state.capture(), call.capture());
        assertThat(state.getValue().getUserId()).isEqualTo(PERSON);
        assertThat(state.getValue().getVersionId()).isEqualTo(BRANCH);
        assertThat(state.getValue().confirms(true)).isTrue();
        assertThat(call.getValue().getName()).isEqualTo("EditTable");
        assertThat(call.getValue().getArguments()).containsEntry("newName", "Balance").containsEntry("confirm", true);
        assertThat(data).isInstanceOf(Map.class);
    }

    @Test
    void aToolThatAsksNoConfirmationIsRefused() {
        assertThatThrownBy(() -> service.apply(BRANCH, "AddJoin", Map.of("name", "j"), PERSON))
                .isInstanceOf(BusinessException.class);
        verify(handler, never()).executeOnRequest(any(), any());
    }

    @Test
    void mainAndAnotherUniversesVersionAreRefused() {
        LayerVersion branchOfAnotherUniverse = mock(LayerVersion.class);
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "main"))
                .when(writeGuard).rejectIfNotWritable(BRANCH);
        assertThatThrownBy(() -> service.apply(BRANCH, "EditTable", Map.of("tableName", "TB_A"), PERSON))
                .isInstanceOf(BusinessException.class);
        when(branchOfAnotherUniverse.getUniverseId()).thenReturn(2L);
        when(versions.findVersionById(8L)).thenReturn(Optional.of(branchOfAnotherUniverse));
        assertThatThrownBy(() -> service.apply(8L, "EditTable", Map.of("tableName", "TB_A"), PERSON))
                .isInstanceOf(BusinessException.class);
        verify(handler, never()).executeOnRequest(any(), any());
    }

    @Test
    void anAnalysisReviewPressRunsOnMainToo() {
        // 리뷰는 Version 밖 — 대화가 main 위에 서 있어도 누른 사람의 호출로 돈다
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "main"))
                .when(writeGuard).rejectIfNotWritable(BRANCH);

        service.apply(BRANCH, "SubmitAnalysisReview", Map.of("workflowId", "wf-1", "overall", "RELIABLE"), PERSON);

        ArgumentCaptor<ToolCall> call = ArgumentCaptor.forClass(ToolCall.class);
        verify(handler).executeOnRequest(any(), call.capture());
        assertThat(call.getValue().getName()).isEqualTo("SubmitAnalysisReview");
        assertThat(call.getValue().getArguments()).containsEntry("confirm", true);
    }

    @Test
    void aResourcesVersionRestorePressRunsOnMainToo() {
        // Resources Version 은 Version 축 밖 — 대화가 main 위에 서 있어도 누른 사람의 호출로 돈다
        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "main"))
                .when(writeGuard).rejectIfNotWritable(BRANCH);
        when(roles.rolesOfUserId(PERSON)).thenReturn(Set.of(QuviRole.UNIVERSE_ADMIN));

        service.apply(BRANCH, "EditResources", Map.of("area", "mcpServers", "op", "restore", "id", "e-1"), PERSON);

        ArgumentCaptor<ToolCall> call = ArgumentCaptor.forClass(ToolCall.class);
        verify(handler).executeOnRequest(any(), call.capture());
        assertThat(call.getValue().getName()).isEqualTo("EditResources");
        assertThat(call.getValue().getArguments()).containsEntry("op", "restore").containsEntry("confirm", true);
    }

    @Test
    void anOutsideVersionCardWhoseBranchWasMergedMeanwhileRunsOnTheCurrentMain() {
        // 2026-12-06 incident: 병합된 Branch 에 고정된 MCP 연결의 EditResources 승인이 "agent 에 붙어 있지 않다" 로 거절됐다 —
        // 병합이 그 Branch 의 배선·도구 행을 지워 그 위의 도구 면이 비었다
        Long merged = 9L;
        Long main = 3L;
        LayerVersion mergedBranch = mock(LayerVersion.class);
        when(mergedBranch.getVersionId()).thenReturn(merged);
        when(mergedBranch.getUniverseId()).thenReturn(UNIVERSE);
        when(mergedBranch.getStatus()).thenReturn(LayerVersionStatus.MERGED);
        when(versions.findVersionById(merged)).thenReturn(Optional.of(mergedBranch));
        LayerVersion currentMain = mock(LayerVersion.class);
        when(currentMain.getVersionId()).thenReturn(main);
        when(versions.getMainVersion(UNIVERSE)).thenReturn(currentMain);
        when(roles.rolesOfUserId(PERSON)).thenReturn(Set.of(QuviRole.UNIVERSE_ADMIN));
        @SuppressWarnings("unchecked")
        ToolDispatcher<AgentState> empty = mock(ToolDispatcher.class);
        QuviRuntimeConfiguration onMerged = mock(QuviRuntimeConfiguration.class);
        QuviRuntimeConfiguration onMain = mock(QuviRuntimeConfiguration.class);
        when(configs.buildPersonApplySurfaceConfiguration(PERSON, merged)).thenReturn(onMerged);
        when(configs.buildPersonApplySurfaceConfiguration(PERSON, main)).thenReturn(onMain);
        when(factory.buildBotToolSurface(onMerged)).thenReturn(new ToolSurface<>(List.of(), empty));
        when(factory.buildBotToolSurface(onMain)).thenReturn(new ToolSurface<>(List.of(), handler));

        service.apply(merged, "EditResources", Map.of("area", "mcpServers", "op", "restore", "id", "e-1"), PERSON);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<AgentState> state = ArgumentCaptor.forClass(AgentState.class);
        verify(handler).executeOnRequest(state.capture(), any());
        assertThat(state.getValue().getVersionId()).isEqualTo(main);
    }

    @Test
    void aPersonWhoCannotCallTheEditIsRefused() {
        when(roles.rolesOfUserId(PERSON)).thenReturn(Set.of(QuviRole.AUDITOR));

        assertThatThrownBy(() -> service.apply(BRANCH, "EditTable", Map.of("tableName", "TB_A"), PERSON))
                .isInstanceOf(BusinessException.class);
        verify(handler, never()).executeOnRequest(any(), any());
    }

    @Test
    void aPressRefusedBeforeTheToolRunsLeavesOneBlockedToolLine() {
        when(roles.rolesOfUserId(PERSON)).thenReturn(Set.of(QuviRole.AUDITOR));

        assertThatThrownBy(() -> service.apply(BRANCH, "EditTable", Map.of("tableName", "TB_A"), PERSON))
                .isInstanceOf(BusinessException.class);

        verify(audit).recordAs(eq(PERSON), eq("tool.EditTable"), eq("table TB_A"), eq(false), anyString(), any());
    }

    @Test
    void aPressThatReachesTheToolIsLeftToTheToolLine() {
        service.apply(BRANCH, "EditTable", Map.of("tableName", "TB_A", "newName", "Balance"), PERSON);

        verifyNoInteractions(audit);
    }

    @Test
    void aDeclineOfACardThatCarriesNoWriteLeavesItsLineToTheCommonEntrance() {
        assertThat(service.decline("EditTable", Map.of("tableName", "TB_A"), "no", PERSON, null)).isFalse();

        verifyNoInteractions(audit);
    }

    @Test
    void aDeclineOfAWriteStatementCardIsRecordedHereAsItsWriteLine() {
        AgentWriteService writes = mock(AgentWriteService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<AgentWriteService> writeProvider = mock(ObjectProvider.class);
        when(writeProvider.getIfAvailable()).thenReturn(writes);
        service.setAgentWriteService(writeProvider);

        assertThat(service.decline("ExecuteSql", Map.of("sql", "DELETE FROM t"), "wrong table", PERSON, null))
                .isTrue();

        verify(writes).declined(eq(PERSON), any(), eq("DELETE FROM t"), eq("wrong table"), eq(WriteTrail.NONE));
    }

    @Test
    void aDeclineAnsweredByFormElicitationNamesItOnItsWriteLine() {
        AgentWriteService writes = mock(AgentWriteService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<AgentWriteService> writeProvider = mock(ObjectProvider.class);
        when(writeProvider.getIfAvailable()).thenReturn(writes);
        service.setAgentWriteService(writeProvider);

        service.decline("ExecuteSql", Map.of("sql", "DELETE FROM t"), "wrong table", PERSON, WriteTrail.VIA_FORM);

        verify(writes).declined(eq(PERSON), any(), eq("DELETE FROM t"), eq("wrong table"),
                eq(WriteTrail.via(WriteTrail.VIA_FORM)));
    }

    @Test
    void anApprovalAnsweredByFormElicitationNamesItAndAConsoleCardDoesNot() {
        Map<String, Object> write = Map.of("sql", "DELETE FROM t");

        service.apply(BRANCH, "ExecuteSql", write, PERSON);
        service.apply(BRANCH, "ExecuteSql", write, Map.of(), PERSON);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<AgentState> state = ArgumentCaptor.forClass(AgentState.class);
        verify(handler, times(2)).executeOnRequest(state.capture(), any());
        assertThat(state.getAllValues().get(0).writeTrail().via()).isEqualTo(WriteTrail.VIA_FORM);
        assertThat(state.getAllValues().get(1).writeTrail()).isEqualTo(WriteTrail.NONE);
    }
}
