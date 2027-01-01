package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveRequest;
import com.daquv.quvi.dto.savedsql.SavedSqlSaveRequest;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DataEndpointShareTargetRepository;
import com.daquv.quvi.repository.DataEndpointToolNameRepository;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.signal.SignalEventRecorder;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.universe.UniverseShareGate;
import com.daquv.quvi.service.user.UserNameService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Saved SQL·Report dataset 은 저장하는 사람 자신의, 그 사람 Universe 의 turn 만 출처로 적는다. 화면이 보낸
 * workflowId 를 그대로 받으면 누구나 남의 turn 에 신호를 쌓아 Suggestion 순서를 밀고 Prospector 의 읽기를 부를 수 있었다.
 * 자립 문장 대조도 걸러 낸 turn 으로만 한다 — 받은 id 로 대조하면 남의 turn 문장을 맞혀 보고 거절 여부로 맞았는지 알 수 있었다.
 */
class SavedTurnOriginIsOwnTest {

    private static final String ASSEMBLY = "SELECT s.branch_id, t.target FROM sales s JOIN targets t ON s.branch_id = t.branch_id";

    @Test
    void onlyTheSaversOwnTurnInTheirUniverseIsTaken() {
        WorkflowRepository workflows = mock(WorkflowRepository.class);
        when(workflows.findByWorkflowId(anyString())).thenReturn(Optional.empty());
        when(workflows.findByWorkflowId("wf-mine")).thenReturn(Optional.of(turn("kim", 7L)));
        when(workflows.findByWorkflowId("wf-theirs")).thenReturn(Optional.of(turn("lee", 7L)));
        when(workflows.findByWorkflowId("wf-elsewhere")).thenReturn(Optional.of(turn("kim", 8L)));

        assertThat(TurnOrigin.ownOrNull(workflows, "wf-mine", "kim", 7L)).isEqualTo("wf-mine");
        assertThat(TurnOrigin.ownOrNull(workflows, "wf-theirs", "kim", 7L)).isNull();
        assertThat(TurnOrigin.ownOrNull(workflows, "wf-elsewhere", "kim", 7L)).isNull();
        assertThat(TurnOrigin.ownOrNull(workflows, "wf-unknown", "kim", 7L)).isNull();
        assertThat(TurnOrigin.ownOrNull(workflows, "  ", "kim", 7L)).isNull();
    }

    @Test
    void aSavedSqlIsCheckedOnlyAgainstTheSaversOwnTurn() {
        SavedSqlService service = new SavedSqlService(savedBookmarks(), mock(UserNameService.class),
                mock(TextStoreService.class), settings(), mock(UniverseShareGate.class), mock(DbSourceService.class),
                mock(SignalEventRecorder.class), workflows(), guard(),
                mock(SavedSqlBindingService.class),
                mock(DbBrowseService.class), mock(StatementSourcePlanner.class));

        assertThatThrownBy(() -> service.save(new SavedSqlSaveRequest("t", ASSEMBLY, "wf-mine", 1, null, null), "kim"))
                .isInstanceOf(BusinessException.class);
        assertThatCode(() -> service.save(new SavedSqlSaveRequest("t", ASSEMBLY, "wf-theirs", 1, null, null), "kim"))
                .doesNotThrowAnyException();
    }

    @Test
    void aReportDatasetIsCheckedOnlyAgainstTheSaversOwnTurn() {
        SavedSqlBindingService service = new SavedSqlBindingService(savedBookmarks(), mock(FormatFieldResolver.class),
                mock(TextStoreService.class), settings(), mock(UniverseService.class), mock(SignalEventRecorder.class),
                guard(), workflows(), mock(ReportRepository.class), mock(DbBrowseService.class),
                mock(StatementSourcePlanner.class), mock(DataEndpointToolNameRepository.class), mock(DataEndpointShareTargetRepository.class));

        assertThatThrownBy(() -> service.save(
                new SavedSqlBindingSaveRequest(ASSEMBLY, ASSEMBLY, "[]", null, null, "wf-mine", null, 1), "kim"))
                .isInstanceOf(BusinessException.class);
        assertThatCode(() -> service.save(
                new SavedSqlBindingSaveRequest(ASSEMBLY, ASSEMBLY, "[]", null, null, "wf-theirs", null, 1), "kim"))
                .doesNotThrowAnyException();
    }

    // 두 turn 모두 같은 조립 문장을 든다 — 거절이 갈리는 것은 누구의 turn 이냐뿐이다.
    private static SelfStandingSqlGuard guard() {
        Nl2sqlResultStorageService storage = mock(Nl2sqlResultStorageService.class);
        for (String turn : new String[]{"wf-mine", "wf-theirs"}) {
            when(storage.readDependentStatements(turn)).thenReturn(Set.of(1));
            when(storage.readStatements(turn)).thenReturn(Map.of(1, ASSEMBLY));
            when(storage.readCanonicalStatements(turn)).thenReturn(Map.of(1, ASSEMBLY));
        }
        return new SelfStandingSqlGuard(storage, mock(SemanticService.class));
    }

    private static WorkflowRepository workflows() {
        WorkflowRepository workflows = mock(WorkflowRepository.class);
        when(workflows.findByWorkflowId("wf-mine")).thenReturn(Optional.of(turn("kim", 7L)));
        when(workflows.findByWorkflowId("wf-theirs")).thenReturn(Optional.of(turn("lee", 7L)));
        return workflows;
    }

    private static SettingService settings() {
        SettingService settings = mock(SettingService.class);
        when(settings.requireUniverseIdOf("kim")).thenReturn(7L);
        return settings;
    }

    private static SavedSqlRepository savedBookmarks() {
        SavedSqlRepository bookmarks = mock(SavedSqlRepository.class);
        when(bookmarks.save(any(SavedSql.class))).thenAnswer(inv -> inv.getArgument(0));
        return bookmarks;
    }

    private static Workflow turn(String userId, Long universeId) {
        Workflow w = Workflow.builder().userId(userId).build();
        w.setUniverseId(universeId);
        return w;
    }
}
