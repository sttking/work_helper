package com.daquv.quvi.controller;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.setup.SetupService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: boundary — {@code POST /setup/tables} 의 HTTP 계약: 본문 칸의 타입이 틀리면 서비스에 닿기 전에
 * 입력 오류(400)로 거절하고, 맞으면 세 칸이 그대로 서비스에 간다. 본문을 타입 없는 Map 으로 받아 캐스트하던 동안에는
 * 틀린 원소가 들여오기 깊숙한 곳에서 ClassCastException 으로 터져 분류되지 않은 500 이 났다.
 */
@DisplayName("설치 흐름 테이블 들여오기 — 요청 본문 계약")
class SetupTablesRequestContractTest {

    private final SetupService setupService = mock(SetupService.class);
    private MockMvc mockMvc;
    private User authedUser;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new SetupController(setupService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        authedUser = UserFixtures.createUser("user1");
        UserFixtures.setAuthentication(authedUser);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("세 칸이 타입대로 서비스에 간다")
    void wellTypedBody_reachesService() throws Exception {
        mockMvc.perform(post("/setup/tables").contentType(MediaType.APPLICATION_JSON).content("""
                        {"tableNames":["ORDERS","CUSTOMERS"],
                         "tableComments":{"ORDERS":"주문"},
                         "domainNote":"온라인 쇼핑몰"}"""))
                .andExpect(status().isOk());

        verify(setupService).importTables(eq("user1"), eq(List.of("ORDERS", "CUSTOMERS")),
                eq(Map.of("ORDERS", "주문")), eq("온라인 쇼핑몰"));
    }

    @Test
    @DisplayName("tableNames 에 null 원소가 있으면 400 이고 서비스에 닿지 않는다")
    void nullTableName_isInputError() throws Exception {
        mockMvc.perform(post("/setup/tables").contentType(MediaType.APPLICATION_JSON).content("""
                        {"tableNames":["ORDERS",null]}"""))
                .andExpect(status().isBadRequest());

        verify(setupService, never()).importTables(anyString(), any(), any(), any());
    }

    @Test
    @DisplayName("tableComments 의 값이 문자열이 아닌 객체면 400 이고 서비스에 닿지 않는다")
    void nonStringComment_isInputError() throws Exception {
        mockMvc.perform(post("/setup/tables").contentType(MediaType.APPLICATION_JSON).content("""
                        {"tableNames":["ORDERS"],"tableComments":{"ORDERS":{"text":"주문"}}}"""))
                .andExpect(status().isBadRequest());

        verify(setupService, never()).importTables(anyString(), any(), any(), any());
    }

    @Test
    @DisplayName("tableNames 가 배열이 아니면 400 이고 서비스에 닿지 않는다")
    void tableNamesNotArray_isInputError() throws Exception {
        mockMvc.perform(post("/setup/tables").contentType(MediaType.APPLICATION_JSON).content("""
                        {"tableNames":{"ORDERS":true}}"""))
                .andExpect(status().isBadRequest());

        verify(setupService, never()).importTables(anyString(), any(), any(), any());
    }
}
