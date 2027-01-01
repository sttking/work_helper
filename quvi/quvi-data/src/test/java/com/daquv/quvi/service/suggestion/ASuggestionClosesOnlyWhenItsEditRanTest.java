package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.agent.tool.ToolState;
import static org.mockito.Mockito.lenient;
import java.util.Set;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.repository.SignalEventRepository;
import com.daquv.quvi.service.signal.SignalPolicy;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.MainVersionNotWritableException;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.eval.EvalCrudService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — <b>판정 카드의 [반영] 은 그 편집이 Branch 에 실제로 쓰였을 때만 Suggestion 을 반영함으로 닫는다.</b> 편집
 * 도구가 함께 바뀌는 것을 보이며 확인을 요구하면 아무것도 쓰지 않고 열린 채 돌아오고, 도구가 거절하면 열린 채 남는다. 확인은
 * 사람이 누른 때에만 도구에 간다. main 에는 도구를 부르기 전에 거절한다. 편집은 쓰였는데 닫지 못하면 반영 중 표시가 남아,
 * 다시 누른 반영이 같은 편집을 또 쓰지 못한다.
 *
 * Rule: SG-I14, SG-I2
 */
class ASuggestionClosesOnlyWhenItsEditRanTest {

    private static final Long UNIVERSE = 1L;
    private static final Long BRANCH = 7L;
    private static final Long MAIN = 3L;
    private static final String ID = "wf-1:SQL_AGENT:0";

    private final AtomicReference<Suggestion> stored = new AtomicReference<>();
    private final AtomicBoolean applying = new AtomicBoolean();
    private final AtomicBoolean closeFails = new AtomicBoolean();
    private final List<Map<String, Object>> calls = new ArrayList<>();
    private String reply;
    private SuggestionApplyService service;
    private VersionWriteGuard guard;

    @BeforeEach
    void setUp() {
        stored.set(new Suggestion(Suggestion.Source.SQL_AGENT, 0, UNIVERSE, "wf-1", "asker", "EditTable",
                Map.of("tableName", "ACCT", "description", "계좌"), "ACCT", "사용자가 정의했다", null, List.of(),
                Suggestion.Status.PENDING, null, null, null, null, LocalDateTime.now()));
        SuggestionStore store = mock(SuggestionStore.class);
        when(store.find(any(), anyString(), any(), anyInt())).thenAnswer(inv -> Optional.of(stored.get()));
        doAnswer(inv -> {
            if (closeFails.get()) {
                throw new IllegalStateException("Suggestion 을 쓰지 못했다");
            }
            stored.set(inv.getArgument(0));
            return null;
        }).when(store).replace(any());
        when(store.isApplying(any())).thenAnswer(inv -> applying.get());
        when(store.tryMarkApplying(any())).thenAnswer(inv -> !applying.getAndSet(true));
        doAnswer(inv -> {
            applying.set(false);
            return null;
        }).when(store).clearApplying(any());

        SlVersionQueryService versions = mock(SlVersionQueryService.class);
        when(versions.findVersionById(anyLong())).thenReturn(Optional.empty());
        when(versions.findVersionById(BRANCH)).thenReturn(Optional.of(
                new LayerVersion(UNIVERSE, 2, "b", "op-branch", MAIN, LayerVersionStatus.ACTIVE, "op")));
        LayerVersion main = new LayerVersion(UNIVERSE, 1, "m", LayerVersion.MAIN_BRANCH_NAME, null, LayerVersionStatus.ACTIVE, "op");
        ReflectionTestUtils.setField(main, "versionId", MAIN);
        when(versions.findVersionById(MAIN)).thenReturn(Optional.of(main));
        when(versions.findMainVersion(UNIVERSE)).thenReturn(Optional.of(main));
        guard = mock(VersionWriteGuard.class);
        doThrow(new MainVersionNotWritableException(UNIVERSE, MAIN)).when(guard).checkWritable(MAIN);

        ToolHandler<ToolState> editTable = new ToolHandler<>() {
            @Override
            public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
                calls.add(arguments);
                return reply;
            }

            @Override
            public boolean canHandle(String toolName) {
                return "EditTable".equalsIgnoreCase(toolName);
            }
        };
        ToolCallGate gate = mock(ToolCallGate.class);
        when(gate.check(any(), any())).thenReturn(ToolCallGate.Decision.ALLOW);
        ComponentFactory factory = mock(ComponentFactory.class);
        when(factory.buildBotToolSurface(any())).thenReturn(new ToolSurface<>(List.of(),
                new ToolDispatcher<>(List.of(editTable), mock(AuditLogService.class), gate)));
        @SuppressWarnings("unchecked")
        ObjectProvider<ComponentFactory> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(factory);

        service = new SuggestionApplyService(new SuggestionReviewService(store, mock(SignalEventRepository.class),
                new SignalPolicy()), versions, mock(QuviRuntimeConfigurationProvider.class), provider,
                mock(EvalCrudService.class), mock(GoldSqlRunCheck.class), mock(EvalCaseRepository.class),
                mock(TextStoreService.class), guard, editor(),
                mock(PlatformTransactionManager.class));
    }

    @Test
    void aConfirmationPreviewLeavesItOpen_andThePressedConfirmationClosesIt() {
        reply = "{\"success\":true,\"data\":{\"confirmRequired\":true,\"dependents\":[\"X\"]}}";

        SuggestionApplyService.Applied preview = service.apply(UNIVERSE, ID, BRANCH, null, false, "op");

        assertThat(preview.confirmNeeded()).isTrue();
        assertThat(stored.get().status()).isEqualTo(Suggestion.Status.PENDING);
        assertThat(calls.get(0)).doesNotContainKey("confirm");

        reply = "{\"success\":true,\"data\":{\"message\":\"updated\"}}";
        SuggestionApplyService.Applied applied = service.apply(UNIVERSE, ID, BRANCH, null, true, "op");

        assertThat(applied.confirmNeeded()).isFalse();
        assertThat(calls.get(1)).containsEntry("confirm", true);
        assertThat(stored.get().status()).isEqualTo(Suggestion.Status.APPLIED);
        assertThat(stored.get().appliedBranch()).isEqualTo("op-branch");
        assertThat(stored.get().decidedBy()).isEqualTo("op");
    }

    // 쓰지 않고 끝난 누름은 그 Branch 의 쓴 사람으로 남지 않는다 — 남으면 Pull Request 의 제안자가 되어 승인하지 못한다.
    @Test
    void aPressThatWritesNothingDoesNotRecordThePresserAsAWriter() {
        reply = "{\"success\":true,\"data\":{\"confirmRequired\":true,\"dependents\":[\"X\"]}}";

        service.apply(UNIVERSE, ID, BRANCH, null, false, "op");

        verify(guard).checkWritable(any());
        verify(guard, never()).rejectIfNotWritable(any());
    }

    @Test
    void aRefusedEditLeavesItOpen() {
        reply = "{\"success\":false,\"error\":{\"code\":\"INVALID_ARGUMENT\",\"message\":\"stale\"}}";

        assertThatThrownBy(() -> service.apply(UNIVERSE, ID, BRANCH, null, false, "op"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("stale");
        assertThat(stored.get().status()).isEqualTo(Suggestion.Status.PENDING);
    }

    @Test
    void anEditThatRanButCouldNotCloseRefusesTheNextPress() {
        reply = "{\"success\":true,\"data\":{\"message\":\"updated\"}}";
        closeFails.set(true);

        assertThatThrownBy(() -> service.apply(UNIVERSE, ID, BRANCH, null, false, "op"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("다시 반영하지 마세요");
        closeFails.set(false);

        assertThatThrownBy(() -> service.apply(UNIVERSE, ID, BRANCH, null, false, "op"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("반영하고 있습니다");
        assertThat(calls).hasSize(1);
        assertThat(stored.get().status()).isEqualTo(Suggestion.Status.PENDING);
    }

    @Test
    void mainIsRefusedBeforeTheEditRuns() {
        reply = "{\"success\":true,\"data\":{}}";

        assertThatThrownBy(() -> service.apply(UNIVERSE, ID, MAIN, null, false, "op"))
                .isInstanceOf(MainVersionNotWritableException.class);
        assertThat(calls).isEmpty();
        assertThat(stored.get().status()).isEqualTo(Suggestion.Status.PENDING);
    }

    @Test
    void noVersionMeansMain_andIsRefusedTheSameWay() {
        reply = "{\"success\":true,\"data\":{}}";

        assertThatThrownBy(() -> service.apply(UNIVERSE, ID, null, null, false, "op"))
                .isInstanceOf(MainVersionNotWritableException.class);
        assertThat(calls).isEmpty();
    }

    // 반영하는 사람은 Semantic Layer Editor 다 — 역할이 그 편집 도구를 싣지 않으면 반영은 실행 전에 거절된다.
    private static UserRoleService editor() {
        UserRoleService roles = mock(UserRoleService.class);
        lenient().when(roles.rolesOfUserId(any())).thenReturn(QuviRole.expand(Set.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR)));
        return roles;
    }
}
