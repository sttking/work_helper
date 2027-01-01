package com.daquv.quvi.service.setup;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseConfigService;
import com.daquv.quvi.service.universe.UniverseCrudService;
import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.dto.sl.SlImportRequest;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.io.SlImportService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.ConnectionTester;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.InOrder;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-08-27, 설치 3번째 칸이 409 "main version 은 직접 수정할 수 없습니다" 로
 *          죽었다. 들여오기를 활성 main 의 versionId 로 바로 불렀기 때문이다.
 *
 *          잠그는 주장: <b>설치의 테이블 들여오기는 Branch 를 파서 거기 넣고 병합한다.</b> 활성
 *          main 에 직접 쓰지 않는 것이 Semantic Layer 의 계약이고, 설치라고 예외를 두면 그 예외가
 *          "main 에 직접 쓰는 길이 있다" 는 선례가 된다.
 *
 *          함께: Branch 이름은 범위 안에서 유일해야 한다 — 언어모델 설정이 먼저 설치 Branch 를 파서
 *          병합했으면 그 행이 이력으로 남아 있고, 같은 이름이면 Branch 생성이 거절된다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SetupImportRoutingTest {

    private static final String USER = "wonho";
    private static final Long UNIVERSE_ID = 802L;
    private static final Long MAIN_VERSION_ID = 1542L;
    private static final Long BRANCH_VERSION_ID = 1543L;
    private static final Long CONNECTION_ID = 1567L;

    @Mock private SettingService settingService;
    @Mock private UniverseService universeService;
    @Mock private UniverseCrudService universeCrudService;
    @Mock private UniverseConfigService universeConfigService;
    @Mock private DbSourceService dbConnectionService;
    @Mock private ConnectionTester connectionTester;
    @Mock private SlVersionService slVersionService;
    @Mock private SlImportService slImportService;
    @Mock private SlBranchService slBranchService;
    @Mock private SlMergeService slMergeService;
    @Mock private SlVersionQueryService slVersionQueryService;
    @Mock private SemanticLayerService semanticLayerService;
    @Mock private InformationSchemaService informationSchemaService;
    @Mock private SeedLoader seedLoader;
    @Mock private AgentCustomContextService agentCustomContextService;

    @InjectMocks private SetupService setupService;

    private void universeIsSetUp(String... existingBranchNames) {
        when(settingService.assignedUniverseIdOf(USER)).thenReturn(UNIVERSE_ID);
        when(universeService.defaultDbConnectionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(DbSource.builder()
                        .id(CONNECTION_ID).dbType(DbType.POSTGRESQL)
                        .host("127.0.0.1").port(5432)
                        .schemaName("public").databaseName("quvi").build()));
        when(slVersionService.getMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(LayerVersionFixtures.withId(MAIN_VERSION_ID, "main"));
        when(slVersionQueryService.listVersions(UNIVERSE_ID)).thenReturn(
                Arrays.stream(existingBranchNames)
                        .map(name -> LayerVersion.builder().branchName(name).build())
                        .toList());
        when(slBranchService.createBranchForUniverse(anyLong(), anyString(), anyString(), anyString(), any()))
                .thenReturn(LayerVersionFixtures.withId(BRANCH_VERSION_ID, "setup"));
        when(semanticLayerService.getSemanticTables(any())).thenReturn(List.of());
        when(settingService.loadSetting(USER))
                .thenReturn(Setting.builder().userId(USER).build());
        when(seedLoader.countMissingForUniverse(UNIVERSE_ID)).thenReturn(0);
    }

    @Test
    void importGoesThroughABranchAndIsMerged() {
        universeIsSetUp();

        setupService.importTables(USER, List.of("orders", "customers"), null, null);

        InOrder order = inOrder(slBranchService, slImportService, slMergeService);
        order.verify(slBranchService).createBranchForUniverse(
                eq(UNIVERSE_ID), anyString(), anyString(), eq(USER), eq(null));
        order.verify(slImportService).importFromDb(eq(BRANCH_VERSION_ID), any(SlImportRequest.class));
        order.verify(slMergeService).merge(USER, BRANCH_VERSION_ID);
    }

    /** main 의 versionId 가 들여오기에 넘어가면 그것이 곧 그때의 버그다. */
    @Test
    void importNeverTargetsTheActiveMain() {
        universeIsSetUp();

        setupService.importTables(USER, List.of("orders"), null, null);

        ArgumentCaptor<Long> target = ArgumentCaptor.forClass(Long.class);
        verify(slImportService).importFromDb(target.capture(), any());
        assertThat(target.getValue())
                .isEqualTo(BRANCH_VERSION_ID)
                .isNotEqualTo(MAIN_VERSION_ID);
    }

    /** 목록 칸이 이미 받은 comment 가 들여오기에 그대로 실린다 — 빠지면 들여오기가 schema 전체 목록을 다시 훑는다. */
    @Test
    void tableCommentsFromTheListRideTheImportRequest() {
        universeIsSetUp();

        setupService.importTables(USER, List.of("orders", "customers"), Map.of("orders", "주문"), null);

        ArgumentCaptor<SlImportRequest> request = ArgumentCaptor.forClass(SlImportRequest.class);
        verify(slImportService).importFromDb(eq(BRANCH_VERSION_ID), request.capture());
        assertThat(request.getValue().getTableComments()).isEqualTo(Map.of("orders", "주문"));
    }

    @Test
    void branchNameIsUniqueWithinTheUniverse() {
        universeIsSetUp("main", "setup");

        setupService.importTables(USER, List.of("orders"), null, null);

        ArgumentCaptor<String> name = ArgumentCaptor.forClass(String.class);
        verify(slBranchService).createBranchForUniverse(
                anyLong(), name.capture(), anyString(), anyString(), any());
        assertThat(name.getValue()).isEqualTo("setup-2");
    }

    /**
     * 설명은 테이블과 <b>같은 Branch</b>에 실린다. 갈라 두면 설명 쓰기가 실패했을 때 "테이블은
     * 들어갔는데 설명은 없는" 상태가 커밋으로 남는다.
     */
    @Test
    void domainNoteRidesTheSameBranchAsTheTables() {
        universeIsSetUp();

        setupService.importTables(USER, List.of("orders"), null, "건설 자재 유통사의 사내 관리 시스템");

        ArgumentCaptor<Long> target = ArgumentCaptor.forClass(Long.class);
        verify(agentCustomContextService).createForOwnUniverseTrusted(
                eq(AgentCustomContextKind.MEMORY), anyString(),
                eq("건설 자재 유통사의 사내 관리 시스템"), target.capture());
        assertThat(target.getValue()).isEqualTo(BRANCH_VERSION_ID);
    }

    /** 빈 설명으로 memory 한 건을 만들면 모든 질문에 빈 지시가 실린다. */
    @Test
    void blankDomainNoteWritesNothing() {
        universeIsSetUp();

        setupService.importTables(USER, List.of("orders"), null, "   ");

        verify(agentCustomContextService, never()).createForOwnUniverseTrusted(
                any(), anyString(), anyString(), any());
    }

    @Test
    void emptySelectionNeverTouchesTheSemanticLayer() {
        universeIsSetUp();

        assertThatThrownBy(() -> setupService.importTables(USER, List.of(), null, null))
                .isInstanceOf(BusinessException.class);

        verify(slBranchService, never()).createBranchForUniverse(
                anyLong(), anyString(), anyString(), anyString(), any());
        verify(slImportService, never()).importFromDb(any(), any());
    }
}
