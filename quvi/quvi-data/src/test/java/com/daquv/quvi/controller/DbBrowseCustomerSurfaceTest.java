package com.daquv.quvi.controller;

import com.daquv.quvi.dto.dbbrowse.DbBrowseSourceDto;
import com.daquv.quvi.dto.dbbrowse.DbBrowseTablesDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — 고객이 닿는 {@code /db-browse} 응답은 소스를 <b>binding 과 이름</b>으로만
 * 가리킨다. 접속 좌표(host:port)도, 물리 접속을 여는 카탈로그 전역 연결 id 도 나가지 않는다.
 *
 * <p>지목을 connectionId 로 <b>받지</b> 않는 것은 이미 잠겨 있다(그 값은 호출자 범위와 대조할 대상이
 * 없다). 여기서 잠그는 것은 반대 방향이다 — 내주지도 않는다. 같은 소스를 운영자 콘솔도 목록으로 보는데
 * ({@code /universes/{id}/sources}) 두 표면이 한 DTO 를 나눠 쓰면 운영자 쪽 필요로 필드를 하나 더 다는
 * 순간 그것이 고객 브라우저까지 간다.
 */
@DisplayName("DB 탐색 고객 표면 — 소스는 binding 과 이름으로만 가리킨다")
class DbBrowseCustomerSurfaceTest {

    private final DbBrowseService dbBrowseService = mock(DbBrowseService.class);
    private MockMvc mockMvc;
    private User authedUser;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new DbBrowseController(dbBrowseService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        authedUser = UserFixtures.createCustomerUser();
        UserFixtures.setAuthentication(authedUser);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("소스 목록은 binding·이름·활성 여부만 내준다 — 좌표도 연결 id 도 없다")
    void sources_carryNameOnly() throws Exception {
        when(dbBrowseService.listSources(authedUser.getUserId())).thenReturn(List.of(
                new DbBrowseSourceDto(51L, "sales_db", true),
                new DbBrowseSourceDto(52L, "analytics_ds", false)));

        String body = mockMvc.perform(get("/db-browse/sources"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].universeSourceId").value(51))
                .andExpect(jsonPath("$.data[0].name").value("sales_db"))
                .andExpect(jsonPath("$.data[0].active").value(true))
                .andExpect(jsonPath("$.data[1].active").value(false))
                .andExpect(jsonPath("$.data[0].dbConnectionId").doesNotExist())
                .andExpect(jsonPath("$.data[0].label").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        // 좌표를 담을 자리가 이름 뒤에 새로 생겨도 걸리게 응답 전체를 본다.
        assertThat(body).doesNotContain("://");
    }

    @Test
    @DisplayName("테이블 목록이 알려주는 소스도 binding 하나뿐이다 — 연결 id 는 나가지 않는다")
    void tables_carryBindingOnly() throws Exception {
        when(dbBrowseService.listTables(authedUser.getUserId(), null, null)).thenReturn(
                new DbBrowseTablesDto(51L, "POSTGRESQL", "sales_db", "public", List.of(), Map.of()));

        mockMvc.perform(get("/db-browse/tables"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.universeSourceId").value(51))
                .andExpect(jsonPath("$.data.schema").value("public"))
                .andExpect(jsonPath("$.data.connectionId").doesNotExist())
                .andExpect(jsonPath("$.data.dbConnectionId").doesNotExist());
    }
}
