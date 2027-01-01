package com.daquv.quvi.chat.service;

import com.daquv.quvi.chat.dto.ChatVocCreateRequest;
import com.daquv.quvi.chat.entity.ChatVoc;
import com.daquv.quvi.chat.repository.ChatVocRepository;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a VOC needs no text: one registered with no content still opens its VOC Issue, titled from the
 * question it objects to rather than a bare "VOC", and a VOC with text is titled from the first line of that text —
 * for a Notification's report, the text its reporter wrote, never the picked rows set before it.
 *
 * Rule: VOC-C1
 */
class ChatVocWithoutTextTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aVocWithNoTextOpensItsIssueTitledFromTheQuestion() {
        ChatVocRepository repository = mock(ChatVocRepository.class);
        WorkflowRepository workflows = mock(WorkflowRepository.class);
        SettingService settings = mock(SettingService.class);
        IssueService issues = mock(IssueService.class);
        TurnUniverseResolver resolver = mock(TurnUniverseResolver.class);
        ChatVocService service = new ChatVocService(repository, workflows, new TurnAccess(settings, resolver, workflows),
                mock(ChatTextStoreService.class), settings, mock(UniverseService.class), issues,
                mock(ApplicationEventPublisher.class));
        when(repository.save(any(ChatVoc.class))).thenAnswer(inv -> inv.getArgument(0));
        when(settings.universeIdOf("reporter")).thenReturn(5L);
        Workflow turn = Workflow.builder().workflowId("wf-1").sessionId("sess-1").userId("reporter").universeId(5L).build();
        when(workflows.findByWorkflowId("wf-1")).thenReturn(Optional.of(turn));
        UserFixtures.setAuthentication(UserFixtures.createUser("reporter"));

        service.create(new ChatVocCreateRequest("reporter", 5L, "wf-1", "sess-1", "[질문] 지난달 매출 얼마야?\n\n[답변] 1", ""));

        ArgumentCaptor<String> title = ArgumentCaptor.forClass(String.class);
        verify(issues).openVoc(eq(5L), eq("reporter"), any(), title.capture(), any(), any(), any(), any());
        assertThat(title.getValue()).isEqualTo("VOC — 지난달 매출 얼마야?");
    }

    @Test
    void theTitleIsTheFirstLineOfTheTextWhenThereIsText() {
        assertThat(ChatVocService.titleOf("Sales look too high\nReturns missing", "[Question] q"))
                .isEqualTo("Sales look too high");
        assertThat(ChatVocService.titleOf("", null)).isEqualTo("VOC");
    }

    @Test
    void aBracketAtTheStartOfFreeTextIsNotReadAsAReason() {
        assertThat(ChatVocService.titleOf("[Urgent] totals look wrong\nreturns missing", null))
                .isEqualTo("[Urgent] totals look wrong");
    }

    @Test
    void aListedReasonStillLeadsTheTitleOfAReportThatCarriesOne() {
        assertThat(ChatVocService.titleOf("[Reason] Right intent, but the data is wrong\n\nreturns missing", null))
                .isEqualTo("Right intent, but the data is wrong — returns missing");
    }

    @Test
    void aNotificationReportWithPickedRowsIsTitledFromWhatItsReporterWrote() {
        String rows = "[Reason] Right intent, but the data is wrong\n\n" + ChatVocService.PICKED_ROWS
                + "\nregion | sales\nEast | 10";
        String notification = "[Notification] to ops@acme.test · sent 2026-01-02 09:00";

        assertThat(ChatVocService.titleOf(rows + "\n\nreturns missing\nsecond line", notification))
                .isEqualTo("Right intent, but the data is wrong — returns missing");
        assertThat(ChatVocService.titleOf(rows, notification))
                .isEqualTo("Right intent, but the data is wrong — to ops@acme.test · sent 2026-01-02 09:00");
    }
}
