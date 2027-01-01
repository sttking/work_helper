package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.util.EnumSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: invariant — DB Source 목록은 System Admin 에게만 배포 전체를 보인다. Universe Admin·Semantic Layer
 * Editor 에게는 자기 Universe 가 묶은 활성 DB Source 만 보인다 — 응답이 접속 좌표와 계정을 실으므로, 넓게
 * 내주면 남의 Universe 가 어느 DB 에 어느 계정으로 붙는지가 그대로 드러난다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DbSourceListUniverseScopeTest {

    private static final String USER = "tester";

    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private SettingService settingService;
    @Mock private UniverseService universeService;

    @InjectMocks private DbSourceService service;

    private DbSourceController controller;

    @BeforeEach
    void setUp() {
        controller = new DbSourceController(service, universeService, null, null, null, null, null);
        given(dbConnectionRepository.findAll()).willReturn(List.of(
                connection(1L, "own", DbSource.STATUS_ACTIVE),
                connection(2L, "other", DbSource.STATUS_ACTIVE),
                connection(3L, "ownRetired", "DEACTIVE")));
        given(settingService.universeIdOf(USER)).willReturn(10L);
        given(universeService.dbSourceIdsOf(10L)).willReturn(List.of(1L, 3L));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void universeAdminSeesOnlyActiveDbSourcesOfItsOwnUniverse() {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        assertThat(listedIds()).containsExactly(1L);
    }

    @Test
    void semanticLayerEditorSeesOnlyActiveDbSourcesOfItsOwnUniverse() {
        authenticateAs(QuviRole.SL_EDITOR);

        assertThat(listedIds()).containsExactly(1L);
    }

    @Test
    void callerStandingInNoUniverseSeesNone() {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        given(settingService.universeIdOf(USER)).willReturn(null);

        assertThat(listedIds()).isEmpty();
    }

    @Test
    void systemAdminSeesEveryActiveDbSource() {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        assertThat(listedIds()).containsExactly(1L, 2L);
    }

    private List<Long> listedIds() {
        return controller.getConnections(false).getBody().getData().stream()
                .map(DbSourceResponseDto::getId)
                .toList();
    }

    private static DbSource connection(Long id, String database, String status) {
        return DbSource.builder()
                .id(id).dbType(DbType.POSTGRESQL)
                .host("h").port(5432).databaseName(database)
                .status(status)
                .build();
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
