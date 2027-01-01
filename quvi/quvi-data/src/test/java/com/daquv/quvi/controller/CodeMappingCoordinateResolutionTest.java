package com.daquv.quvi.controller;

import com.daquv.quvi.dto.codemapping.CodeMappingDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCollectionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCrudService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingPortabilityService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: incident — 2026-09-09, Code Mapping 화면이 열리자마자 "universeId는 필수입니다" 로 죽었다.
 * 화면은 좌표를 안 실어 보내는데(요청자 범위가 곧 좌표라서), controller 가 null 을 그대로 service 에
 * 넘겼고 service 는 null 을 400 으로 거절했다 — 사슬 전체에 해소하는 자리가 없었다.
 *
 * <p>여기서 잠그는 주장: <b>좌표를 안 실어 온 code mapping 목록·생성 요청은 400 이 아니라 요청자의
 * 설정된 Universe 의 active main 으로 해소된다</b>(생성은 그 뒤 service 의 쓰기 게이트가 main 이라 거부한다 —
 * 진입점이 branch 를 대신 고르지 않는다). 해소는 진입점(여기)의 몫이고 service 는 NotNull 계약을 유지한다.
 *
 * Rule: CM-C6
 */
@DisplayName("code mapping 진입점 — 안 실어 온 좌표를 요청자 범위로 해소한다")
class CodeMappingCoordinateResolutionTest {

    private final CodeMappingCrudService crudService = mock(CodeMappingCrudService.class);
    private final CodeMappingCollectionService collectionService = mock(CodeMappingCollectionService.class);
    private final CodeMappingService searchService = mock(CodeMappingService.class);
    private final UniverseScopeGuard scopeGuard = mock(UniverseScopeGuard.class);
    private final ContextVersionResolver contextVersionResolver = mock(ContextVersionResolver.class);
    private MockMvc mockMvc;
    private User authedUser;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new CodeMappingController(crudService, collectionService, searchService, scopeGuard,
                                mock(CodeMappingPortabilityService.class), contextVersionResolver))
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
    @DisplayName("좌표 없는 목록 요청은 요청자 범위의 active main 으로 해소되어 200 이다")
    void listWithoutUniverseId_resolvesToCallerScope() throws Exception {
        when(crudService.resolveUniverseIdByUser(authedUser.getUserId())).thenReturn(7L);
        when(crudService.resolveMainVersionId(7L)).thenReturn(70L);
        when(crudService.getMappings(authedUser.getUserId(), 70L)).thenReturn(List.of(
                CodeMappingDto.builder().id(1L).columnHint("status_cd").universeId(7L).build()));

        mockMvc.perform(get("/semantic-layer/code-mappings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].columnHint").value("status_cd"));
    }

    @Test
    @DisplayName("좌표 없는 생성 요청은 요청자의 active main 으로 풀려 service 에 닿는다 — branch 를 대신 고르지 않는다")
    void createWithoutVersion_resolvesToCallerActiveMain() throws Exception {
        when(contextVersionResolver.resolve(null)).thenReturn(70L);
        when(crudService.createMapping(eq(authedUser.getUserId()), any(), eq(70L)))
                .thenReturn(CodeMappingDto.builder().id(9L).columnHint("status_cd").universeId(7L).build());

        mockMvc.perform(post("/semantic-layer/code-mappings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"columnHint\":\"status_cd\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.universeId").value(7));

        verify(crudService).createMapping(eq(authedUser.getUserId()), any(), eq(70L));
    }

    @Test
    @DisplayName("versionId 를 실은 생성 요청은 그 version 의 범위를 재고 그대로 service 에 넘긴다")
    void createOnBranch_passesTheBranch() throws Exception {
        when(crudService.createMapping(eq(authedUser.getUserId()), any(), eq(71L)))
                .thenReturn(CodeMappingDto.builder().id(9L).columnHint("status_cd").versionId(71L).build());

        mockMvc.perform(post("/semantic-layer/code-mappings").param("versionId", "71")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"columnHint\":\"status_cd\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value(71));

        verify(scopeGuard).requireVersion(71L);
        verify(contextVersionResolver, never()).resolve(any());
    }

    /** 해소가 게이트를 무르게 하지 않는다 — 실어 온 좌표는 여전히 재고, 재기 전에 해소하지 않는다. */
    @Test
    @DisplayName("남의 universeId 를 실어 보내면 해소도 조회도 하지 않고 거절한다")
    void foreignUniverseId_isRejectedBeforeResolution() throws Exception {
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED))
                .when(scopeGuard).requireUniverse(8L);

        mockMvc.perform(get("/semantic-layer/code-mappings").param("universeId", "8"))
                .andExpect(status().is4xxClientError())
                .andExpect(jsonPath("$.success").value(false));

        verify(crudService, never()).resolveUniverseIdByUser(any());
        verify(crudService, never()).getMappings(any(), any());
    }

    /** body 의 universeId 는 service 에서 쿼리 좌표를 이긴다 — 게이트를 안 태우면 해소가 우회로가 된다. */
    @Test
    @DisplayName("생성 body 에 남의 universeId 를 실어도 거절한다")
    void foreignUniverseIdInBody_isRejected() throws Exception {
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED))
                .when(scopeGuard).requireUniverse(8L);

        mockMvc.perform(post("/semantic-layer/code-mappings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"columnHint\":\"status_cd\",\"universeId\":8}"))
                .andExpect(status().is4xxClientError());

        verify(crudService, never()).createMapping(any(), any(), any());
    }
}
