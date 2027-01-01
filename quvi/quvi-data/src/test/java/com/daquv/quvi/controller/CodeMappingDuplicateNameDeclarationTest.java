package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.codemapping.CodeValueDto;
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
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.EnumSet;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — 수기 쓰기(단건 추가·일괄 추가·행 수정) 요청은 "한 이름이 여러 코드를 갖는 것을 의도한다" 는 선언을
 * 실을 수 있고, 그 선언이 충돌 판정까지 닿는다. 선언하지 않으면 지금처럼 거부 판정을 받는다.
 */
class CodeMappingDuplicateNameDeclarationTest {

    private static final String ONE = "{\"name\":\"서울\",\"codeValue\":\"02\"}";

    private final CodeMappingCrudService crudService = mock(CodeMappingCrudService.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new CodeMappingController(crudService, mock(CodeMappingCollectionService.class),
                                mock(CodeMappingService.class), mock(UniverseScopeGuard.class),
                                mock(CodeMappingPortabilityService.class), mock(ContextVersionResolver.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        when(crudService.bulkCreateValues(anyLong(), anyList(), any(Boolean.class)))
                .thenReturn(List.of(CodeValueDto.builder().build()));
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createAdminUser(), EnumSet.of(QuviRole.SL_EDITOR));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void everyManualWritePath_carriesTheDeclarationToTheConflictCheck() throws Exception {
        mockMvc.perform(post("/semantic-layer/code-mappings/1/values?allowDuplicateName=true")
                .contentType(MediaType.APPLICATION_JSON).content(ONE)).andExpect(status().isOk());
        mockMvc.perform(post("/semantic-layer/code-mappings/1/values/bulk?allowDuplicateName=true")
                .contentType(MediaType.APPLICATION_JSON).content("[" + ONE + "]")).andExpect(status().isOk());
        mockMvc.perform(post("/semantic-layer/code-mappings/values/5?allowDuplicateName=true")
                .contentType(MediaType.APPLICATION_JSON).content(ONE)).andExpect(status().isOk());

        verify(crudService, times(2)).bulkCreateValues(eq(1L), anyList(), eq(true));
        verify(crudService).updateValue(eq(5L), any(), eq(true));
    }

    @Test
    void withoutTheDeclaration_theRequestIsJudgedAsNotIntendingIt() throws Exception {
        mockMvc.perform(post("/semantic-layer/code-mappings/1/values")
                .contentType(MediaType.APPLICATION_JSON).content(ONE)).andExpect(status().isOk());

        verify(crudService).bulkCreateValues(eq(1L), anyList(), eq(false));
    }
}
