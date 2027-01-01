package com.daquv.quvi.controller;

import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseAssignmentService;
import com.daquv.quvi.service.universe.UniverseCrudService;
import com.daquv.quvi.service.universe.UniverseDeletionService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: boundary — {@code GET /universes/{id}/sources} 의 HTTP 계약: 소스 하나마다 저장 좌표(binding)와
 * 지목·접속에 쓰는 연결 id, 그리고 표시 라벨이 함께 나간다. 그리고 <b>요청이 실어 온 universeId 를 그대로
 * 믿지 않는다</b> — 자기 범위 밖을 물으면 거절한다.
 *
 * <p>이 응답은 타 Universe 의 소스 좌표와 접속 라벨을 그대로 내주므로, 범위 검사가 빠지면 Universe Admin 이
 * 남의 배선을 열람하게 된다.
 *
 * Rule: AR-C6
 */
@DisplayName("Universe 소스 목록 — 화면의 소스 축")
class UniverseSourcesControllerTest {

    private final UniverseSourceViewService sourceViewService = mock(UniverseSourceViewService.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private final SettingService settingService = mock(SettingService.class);
    private final UniverseScopeGuard scopeGuard = mock(UniverseScopeGuard.class);
    private final UniverseCrudService universeCrudService = mock(UniverseCrudService.class);
    private final UniverseDeletionService deletionService = mock(UniverseDeletionService.class);
    private final UniverseAssignmentService assignmentService = mock(UniverseAssignmentService.class);
    private MockMvc mockMvc;
    private User authedUser;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new UniverseController(
                        sourceViewService, universeService, settingService,
                        scopeGuard, universeCrudService, deletionService, assignmentService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        authedUser = UserFixtures.createAdminUser();
        UserFixtures.setAuthentication(authedUser, UserFixtures.OPERATOR_ROLES);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("자기 Universe 를 물으면 소스마다 binding·연결 id·라벨이 나간다")
    void ownUniverse_returnsSourceCoordinates() throws Exception {
        when(settingService.universeIdOf(authedUser.getUserId())).thenReturn(7L);
        when(sourceViewService.dbSourcesOf(7L)).thenReturn(List.of(
                UniverseSourceDto.builder()
                        .universeSourceId(51L).dbConnectionId(11L)
                        .label("postgresql://10.0.0.5:5432/sales_db")
                        .dbType("POSTGRESQL").connectionType("JDBC")
                        .defaultSchema("public").active(true).build(),
                UniverseSourceDto.builder()
                        .universeSourceId(52L).dbConnectionId(22L)
                        .label("bigquery://analytics_ds")
                        .dbType("BIGQUERY").connectionType("PROXY")
                        .active(true).build()));

        mockMvc.perform(get("/universes/7/sources"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].universeSourceId").value(51))
                .andExpect(jsonPath("$.data[0].dbConnectionId").value(11))
                .andExpect(jsonPath("$.data[0].label").value("postgresql://10.0.0.5:5432/sales_db"))
                .andExpect(jsonPath("$.data[0].defaultSchema").value("public"))
                .andExpect(jsonPath("$.data[1].connectionType").value("PROXY"));
    }

    @Test
    @DisplayName("남의 Universe 를 물으면 소스를 조회조차 하지 않는다")
    void otherUniverse_isRejectedBeforeLookup() throws Exception {
        when(settingService.universeIdOf(authedUser.getUserId())).thenReturn(7L);

        mockMvc.perform(get("/universes/8/sources"))
                .andExpect(status().is4xxClientError())
                .andExpect(jsonPath("$.success").value(false));

        verify(sourceViewService, never()).dbSourcesOf(any());
    }

    /**
     * 이 컨트롤러만 배포 전체를 보는 사람의 우회를 갖는다 — 여기 나가는 것은 고객 데이터가 아니라 <b>범위의 정체</b>
     * (이름과 소스 집합)이고, 조립·배정·해체를 하는 사람은 그것을 볼 수 있어야 그 일을 할 수 있다.
     * 범위 <i>안</i>의 정의·테스트·라벨에는 이 우회가 없다({@code UniverseScopeGuard}).
     */
    @Test
    @DisplayName("배포 전체를 보는 사람은 남의 Universe 의 소스도 본다 — 여기서만 그렇다")
    void deploymentWide_seesAnyUniverse() throws Exception {
        when(scopeGuard.isDeploymentWide()).thenReturn(true);
        when(sourceViewService.dbSourcesOf(8L)).thenReturn(List.of());

        mockMvc.perform(get("/universes/8/sources"))
                .andExpect(status().isOk());

        verify(sourceViewService).dbSourcesOf(8L);
    }

    /**
     * 목록이 무필터면 이 응답 자체가 "이 배포에 어떤 고객 범위들이 있는가" 의 목록이 된다 —
     * Universe Admin 에게는 자기가 선 것 하나만 나간다.
     */
    @Test
    @DisplayName("Universe Admin 의 Universe 목록은 자기가 선 것 하나뿐이다")
    void universeAdmin_listsOnlyItsOwnUniverse() throws Exception {
        when(settingService.universeIdOf(authedUser.getUserId())).thenReturn(7L);
        when(universeService.listAll()).thenReturn(List.of(universe(7L, "mine"), universe(8L, "theirs")));

        mockMvc.perform(get("/universes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].universeId").value(7));
    }

    private static Universe universe(Long id, String name) {
        Universe u = Universe.builder().name(name).build();
        ReflectionTestUtils.setField(u, "universeId", id);
        return u;
    }
}
