package com.daquv.quvi.controller;

import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCollectionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCrudService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingPortabilityService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — 매핑 id 로 부른 검색 시험은 그 매핑 행이 속한 version 에서 돈다. 요청이 같은 Universe 의 다른
 * version 을 실어 와도 그 version 의 값으로 시험하지 않는다.
 *
 * Rule: CM-C6
 */
class CodeMappingSearchTestVersionTest {

    private final CodeMappingCrudService crudService = mock(CodeMappingCrudService.class);
    private final CodeMappingService searchService = mock(CodeMappingService.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new CodeMappingController(crudService, mock(CodeMappingCollectionService.class), searchService,
                                mock(UniverseScopeGuard.class), mock(CodeMappingPortabilityService.class),
                                mock(ContextVersionResolver.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        when(crudService.versionIdOfMapping(9L)).thenReturn(71L);
        when(searchService.searchTest(anyLong(), anyString(), anyInt(), anyLong())).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aSearchEvalRunsInTheMappingsVersion_notTheOneTheRequestNames() throws Exception {
        mockMvc.perform(get("/semantic-layer/code-mappings/9/search-test")
                        .param("query", "서울").param("versionId", "70"))
                .andExpect(status().isOk());

        verify(searchService).searchTest(eq(9L), eq("서울"), anyInt(), eq(71L));
    }
}
