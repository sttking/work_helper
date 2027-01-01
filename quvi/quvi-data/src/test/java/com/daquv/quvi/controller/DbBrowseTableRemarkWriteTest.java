package com.daquv.quvi.controller;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — 테이블 비고는 그 테이블을 보는 모두가 읽지만 쓰는 것은 admin 이상뿐이다.
 *
 * <p>web_quvi 는 이 경로를 chat 표면({@code /api/db-browse/**}, customer floor)으로 통과시킨다 — chat JS 가
 * CSRF 토큰을 싣지 않아 admin 경로로 둘 수 없기 때문이다. 그래서 등급 판정은 여기 한 곳뿐이다.
 */
@DisplayName("테이블 비고 쓰기 — admin 이상만")
class DbBrowseTableRemarkWriteTest {

    private static final String BODY = "{\"universeSourceId\":51,\"table\":\"orders\",\"remark\":\"주문 원장\"}";

    private final DbBrowseService dbBrowseService = mock(DbBrowseService.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new DbBrowseController(dbBrowseService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        when(dbBrowseService.saveTableRemark(anyString(), any())).thenReturn("주문 원장");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("customer 는 비고를 쓸 수 없다")
    void customer_forbidden() throws Exception {
        User customer = UserFixtures.createCustomerUser();
        UserFixtures.setAuthentication(customer);

        mockMvc.perform(post("/db-browse/table-remark").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("admin 은 비고를 쓴다")
    void admin_writes() throws Exception {
        User admin = UserFixtures.createAdminUser();
        UserFixtures.setAuthentication(admin, UserFixtures.OPERATOR_ROLES);

        mockMvc.perform(post("/db-browse/table-remark").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("주문 원장"));
    }
}
