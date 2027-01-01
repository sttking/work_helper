package com.daquv.quvi.controller;

import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseAssignmentService;
import com.daquv.quvi.service.universe.UniverseCrudService;
import com.daquv.quvi.service.universe.UniverseDeletionService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: boundary — {@code POST /universes/{id}/assignment-condition} 의 본문 계약: 조건을 내리는 것은 명시한
 * 빈 문자열뿐이고, {@code condition} 키가 없거나 null 인 본문은 거절된다. 그 본문이 service 에 닿으면 null 이
 * "조건을 내려라" 로 읽혀, 잘못된 요청 하나가 조건 배정이 기대는 조건을 200 과 함께 지운다.
 */
@DisplayName("Assignment Condition 저장 — 본문 계약")
class UniverseAssignmentConditionSaveContractTest {

    private final UniverseAssignmentService assignmentService = mock(UniverseAssignmentService.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new UniverseController(
                        mock(UniverseSourceViewService.class), mock(UniverseService.class),
                        mock(SettingService.class), mock(UniverseScopeGuard.class),
                        mock(UniverseCrudService.class), mock(UniverseDeletionService.class), assignmentService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("condition 키가 없는 본문은 거절되고 조건을 건드리지 않는다")
    void missingKey_isRejected() throws Exception {
        mockMvc.perform(post("/universes/7/assignment-condition")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"conditon\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        verify(assignmentService, never()).save(any(), any());
    }

    @Test
    @DisplayName("condition 이 null 인 본문도 거절된다")
    void nullValue_isRejected() throws Exception {
        mockMvc.perform(post("/universes/7/assignment-condition")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"condition\":null}"))
                .andExpect(status().isBadRequest());

        verify(assignmentService, never()).save(any(), any());
    }

    @Test
    @DisplayName("명시한 빈 문자열은 조건을 내리라는 요청으로 넘어간다")
    void explicitEmpty_reachesRemoval() throws Exception {
        mockMvc.perform(post("/universes/7/assignment-condition")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"condition\":\"\"}"))
                .andExpect(status().isOk());

        verify(assignmentService).save(7L, "");
    }
}
