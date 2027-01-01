package com.daquv.quvi.service.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.SettingService;

/**
 * Purpose: invariant — 에이전트가 저장한 보고서는 에이전트가 넘긴 계정 가운데 이 Universe 의 계정에게만
 * 더해져 열리고(소유자는 뺀다), 에이전트가 넘긴 계정이 이 Universe 의 것이 아니면 아무것도 저장하지 않는다. 열기가 실패해도 저장은
 * 남고 실패가 표시된다. 덮어쓰기는 그 Trigger 의 앞 보고서가 아직 쓸 수 있을 때만 그 보고서를 갱신한다. 기다림이 끝난 뒤 끝난
 * 저장도 같은 표시와 열기를 받는다.
 *
 * Rule: CR-I29
 */
class AgentReportServiceTest {

    private static final String OWNER = "owner";
    private static final Long UNIVERSE = 7L;
    private static final String TRIGGER = "trigger-1";

    private final ReportService reportService = mock(ReportService.class);
    private final ReportCrudService crud = mock(ReportCrudService.class);
    private final ReportAgentMark mark = mock(ReportAgentMark.class);
    private final SettingService settings = mock(SettingService.class);
    private final Map<String, Object> draft = Map.of("suggested_title", "t", "view_draft_id", "d");
    private AgentReportService service;

    @BeforeEach
    void setUp() {
        service = new AgentReportService(reportService, crud, mark, new PublicBaseUrl("https://q.example"), settings);
        when(settings.universeIdOf(OWNER)).thenReturn(UNIVERSE);
        when(crud.memberIds(UNIVERSE)).thenReturn(Set.of(OWNER, "u2", "u3"));
        when(reportService.draftView(any(), eq(OWNER))).thenReturn(Map.of("template_source", "{}"));
        when(reportService.saveWithBookmark(any(), eq(OWNER)))
                .thenReturn(CompletableFuture.completedFuture(Map.of("reportId", 55L, "title", "t")));
        when(crud.shareToUsersAdding(anyLong(), any(), any())).thenAnswer(inv -> inv.getArgument(1));
    }

    @Test
    void theAgentsAccountsAreAddedToTheMembersOnly_andTheOwnerIsLeftOut() {
        AgentReportService.Saved saved = service.save(OWNER, TRIGGER, draft, false, List.of("u3", OWNER));

        assertThat(saved.sharedWith()).containsExactly("u3");
        assertThat(saved.shareFailed()).isFalse();
        verify(mark).mark(55L, TRIGGER);
    }

    @Test
    void anAgentNamedAccountOutsideTheUniverseSavesNothing() {
        assertThatThrownBy(() -> service.save(OWNER, TRIGGER, draft, false, List.of("u3", "stranger")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("stranger");

        verify(reportService, never()).saveWithBookmark(any(), any());
    }

    @Test
    void aFailedOpeningLeavesTheSavedReportAndSaysSo() {
        doThrow(new IllegalStateException("boom")).when(crud).shareToUsersAdding(anyLong(), any(), any());

        AgentReportService.Saved saved = service.save(OWNER, TRIGGER, draft, false, List.of("u3"));

        assertThat(saved.reportId()).isEqualTo(55L);
        assertThat(saved.shareFailed()).isTrue();
        assertThat(saved.sharedWith()).isEmpty();
    }

    @Test
    void outsideATriggerNothingIsOpenedBeyondWhatTheAgentNames() {
        AgentReportService.Saved saved = service.save(OWNER, null, draft, false, null);

        assertThat(saved.sharedWith()).isEmpty();
        verify(crud, never()).shareToUsersAdding(anyLong(), any(), any());
    }

    @Test
    void replacePreviousUpdatesTheTriggersLastReportOnlyWhileItIsStillTheOwners() {
        when(mark.latestOf(TRIGGER)).thenReturn(44L);
        when(reportService.replaceWithBookmark(eq(44L), any(), eq(OWNER)))
                .thenReturn(CompletableFuture.completedFuture(Map.of("reportId", 44L, "title", "t")));

        assertThat(service.save(OWNER, TRIGGER, draft, true, null).replaced()).isTrue();

        when(crud.requireWritable(eq(44L), any())).thenThrow(new BusinessException(com.daquv.quvi.exception.ExceptionMessage.NOT_FOUND));
        assertThat(service.save(OWNER, TRIGGER, draft, true, null).replaced()).isFalse();
    }

    @Test
    void aSaveThatOutlivesTheWaitIsStillMarkedAndOpenedWhenItFinishes() {
        CompletableFuture<Map<String, Object>> slow = new CompletableFuture<>();
        when(reportService.saveWithBookmark(any(), eq(OWNER))).thenReturn(slow);
        service.saveTimeoutMillis = 10;

        assertThatThrownBy(() -> service.save(OWNER, TRIGGER, draft, false, List.of("u3")))
                .isInstanceOf(AgentReportService.SaveTimedOutException.class);
        verify(mark, never()).mark(anyLong(), any());

        slow.complete(Map.of("reportId", 56L, "title", "t"));

        verify(mark).mark(56L, TRIGGER);
        verify(crud).shareToUsersAdding(eq(56L), any(), any());
    }
}
