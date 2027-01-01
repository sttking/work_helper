package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.codemapping.CollectionPreviewDto;
import com.daquv.quvi.dto.codemapping.CollectionResultDto;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — Code Mapping 에는 운영자와 Semantic Layer 역할(Editor·Approver·Maintainer)이 들어오고, 사람이
 * 누르는 수집과 수집 미리보기는 Semantic Layer Maintainer 만 한다 — 운영자라도 Maintainer 가 아니면 수집 문장이 고객
 * DB 에 닿기 전에 거절된다. 수동 수집은 PR 없이 active main 이 읽는 값을 바꾸고, 미리보기는 검토 전 문장을 Operator
 * 권한으로 돌린다 — 그 Operator 는 요청이 적은 계정이 아니라 누른 사람이다. Auditor 는 읽기만 열리고 쓰기는 거절되며,
 * 역할 없는 사람은 읽기도 못 한다.
 *
 * Rule: CM-A12, CM-C3, CM-C7
 */
@DisplayName("Code Mapping 역할 게이트 — 들어오는 사람과 수집하는 사람")
class CodeMappingRoleGateTest {

    private static final String PREVIEW_BODY = "{\"collectionQuery\":\"SELECT name, code FROM t\"}";

    private final CodeMappingCrudService crudService = mock(CodeMappingCrudService.class);
    private final CodeMappingCollectionService collectionService = mock(CodeMappingCollectionService.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new CodeMappingController(crudService, collectionService, mock(CodeMappingService.class),
                                mock(UniverseScopeGuard.class), mock(CodeMappingPortabilityService.class),
                                mock(ContextVersionResolver.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        when(crudService.resolveUniverseIdByUser(any())).thenReturn(7L);
        when(crudService.getMappings(any(), any())).thenReturn(List.of());
        when(collectionService.collect(anyLong())).thenReturn(CollectionResultDto.builder().build());
        when(collectionService.preview(any(), any(), any(), any())).thenReturn(CollectionPreviewDto.builder().build());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @EnumSource(value = QuviRole.class, names = {"UNIVERSE_ADMIN", "SYSTEM_ADMIN"})
    @DisplayName("Maintainer 가 아닌 운영자는 수집도 미리보기도 못 하고, 문장은 고객 DB 에 닿지 않는다")
    void operatorWithoutMaintainer_isRefusedCollection(QuviRole operator) throws Exception {
        signInAs(EnumSet.of(operator, QuviRole.SL_EDITOR, QuviRole.SL_APPROVER));

        collect().andExpect(status().isForbidden());
        preview().andExpect(status().isForbidden());

        verify(collectionService, never()).collect(anyLong());
        verify(collectionService, never()).preview(any(), any(), any(), any());
    }

    @Test
    @DisplayName("운영자가 아닌 Maintainer 도 수집하고 미리 본다")
    void maintainerAlone_collectsAndPreviews() throws Exception {
        signInAs(EnumSet.of(QuviRole.SL_MAINTAINER));

        collect().andExpect(status().isOk());
        preview().andExpect(status().isOk());
    }

    @Test
    @DisplayName("미리보기는 요청이 적은 Operator 가 아니라 누른 사람의 권한으로 돈다")
    void preview_runsAsTheCaller_notTheNamedOperator() throws Exception {
        signInAs(EnumSet.of(QuviRole.SL_MAINTAINER));

        mockMvc.perform(post("/semantic-layer/code-mappings/collection-preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"collectionQuery\":\"SELECT name, code FROM t\",\"collectionOperatorUserId\":\"sysadmin\"}"))
                .andExpect(status().isOk());

        verify(collectionService).preview(7L, null, "SELECT name, code FROM t", UserFixtures.createAdminUser().getUserId());
    }

    @Test
    @DisplayName("미리보기는 매핑이 편집되는 version 과 그 version 의 Universe 로 돈다")
    void preview_runsInTheVersionTheMappingIsEditedIn() throws Exception {
        signInAs(EnumSet.of(QuviRole.SL_MAINTAINER));
        when(crudService.universeIdOfVersion(42L)).thenReturn(9L);

        mockMvc.perform(post("/semantic-layer/code-mappings/collection-preview")
                        .param("versionId", "42")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PREVIEW_BODY))
                .andExpect(status().isOk());

        verify(collectionService).preview(9L, 42L, "SELECT name, code FROM t", UserFixtures.createAdminUser().getUserId());
    }

    @ParameterizedTest
    @EnumSource(value = QuviRole.class, names = {"SL_EDITOR", "SL_APPROVER", "SL_MAINTAINER", "UNIVERSE_ADMIN"})
    @DisplayName("운영자와 Semantic Layer 역할은 목록을 읽는다")
    void readers_listMappings(QuviRole role) throws Exception {
        signInAs(EnumSet.of(role));

        list().andExpect(status().isOk());
    }

    @Test
    @DisplayName("Auditor 는 목록·값·내보내기를 읽지만 쓰기와 수집은 거절된다")
    void auditor_readsButDoesNotWrite() throws Exception {
        signInAs(EnumSet.of(QuviRole.AUDITOR));

        list().andExpect(status().isOk());
        mockMvc.perform(get("/semantic-layer/code-mappings/schedule-preview").param("schedule", "0 0 3 * * *"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/semantic-layer/code-mappings/1/delete")).andExpect(status().isForbidden());
        mockMvc.perform(post("/semantic-layer/code-mappings/1/values")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        collect().andExpect(status().isForbidden());
        preview().andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("역할 없는 사람은 들어오지 못한다")
    void noRole_isRefused() throws Exception {
        signInAs(EnumSet.noneOf(QuviRole.class));
        list().andExpect(status().isForbidden());
    }

    private ResultActions list() throws Exception {
        return mockMvc.perform(get("/semantic-layer/code-mappings"));
    }

    private ResultActions collect() throws Exception {
        return mockMvc.perform(post("/semantic-layer/code-mappings/1/collect"));
    }

    private ResultActions preview() throws Exception {
        return mockMvc.perform(post("/semantic-layer/code-mappings/collection-preview")
                .contentType(MediaType.APPLICATION_JSON)
                .content(PREVIEW_BODY));
    }

    private static void signInAs(Set<QuviRole> roles) {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createAdminUser(), roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
