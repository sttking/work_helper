package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;

/**
 * Purpose: invariant — DB 탐색 화면이 지목하는 소스는 <b>그 사용자의 범위가 묶은 것</b>이어야 한다.
 * 지목이 없으면 기본 좌표로 가고, 범위 밖 좌표는 거절된다.
 *
 * <p>이 잠금이 필요한 이유: 화면이 소스를 고를 수 있게 되면서 요청이 좌표를 실어 보내게 됐다. 그 좌표를
 * 그대로 믿으면 chat 사용자가 자기 범위 밖 DB 를 읽는 통로가 열린다 — 대조가 성립하는 것은 binding 이
 * 자기가 속한 Universe 를 들고 있기 때문이고, 그래서 지목을 connectionId 로 받지 않는다.
 *
 * <p>지목한 소스가 저장물의 실행 좌표로도 그대로 박혀야 한다 — 화면이 본 DB 와 저장 SQL 이 나중에
 * 돌아갈 DB 가 갈리면 그 SQL 은 없는 테이블로 실패하거나 이름이 우연히 같은 다른 데이터를 낸다.
 * 박을 때 보는 것은 범위뿐이다 — 범위 안 소스는 비활성이어도 박히고, 비활성 거절은 연결을 여는 자리가 한다.
 *
 * Rule: UNI-C6, UNI-I5, UNI-I7
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DbBrowseSourceDesignationTest {

    private static final String USER = "user-1";
    private static final Long MY_UNIVERSE = 10L;
    private static final Long OTHER_UNIVERSE = 20L;

    /** 범위가 묶은 두 소스 — 화면이 하나만 보여주던 자리다. */
    private static final Long FIRST_BINDING = 101L;
    private static final Long SECOND_BINDING = 102L;
    private static final Long FOREIGN_BINDING = 201L;

    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private SettingService settingService;
    @Mock private BigQueryService bigQueryService;
    @Mock private UniverseService universeService;
    @Mock private JdbcTemplateResolver jdbcTemplateResolver;
    @Mock private ObjectProvider<QueryGuardExecuteDataSourceFactory> queryGuardExecuteDataSourceFactoryProvider;

    @InjectMocks private DbSourceService service;

    private final DbSource first = ConnectionFixtures.createConnection(1L, DbType.POSTGRESQL);
    private final DbSource second = ConnectionFixtures.createConnection(2L, DbType.MYSQL);

    private void twoSourceUniverse() {
        lenient().when(settingService.universeIdOf(USER)).thenReturn(MY_UNIVERSE);
        lenient().when(universeService.universeIdOfBinding(FIRST_BINDING)).thenReturn(MY_UNIVERSE);
        lenient().when(universeService.universeIdOfBinding(SECOND_BINDING)).thenReturn(MY_UNIVERSE);
        lenient().when(universeService.universeIdOfBinding(FOREIGN_BINDING)).thenReturn(OTHER_UNIVERSE);
        lenient().when(universeService.dbConnectionForBinding(FIRST_BINDING)).thenReturn(Optional.of(first));
        lenient().when(universeService.dbConnectionForBinding(SECOND_BINDING)).thenReturn(Optional.of(second));
        // 소스가 둘이라 "유일할 때만 답하는" 매핑 해석은 빈 값이다 — 기본 좌표는 범위의 첫 소스가 된다.
        lenient().when(universeService.findSoleDbConnectionForUniverse(MY_UNIVERSE))
                .thenReturn(Optional.empty());
        lenient().when(universeService.defaultDbConnectionForUniverse(MY_UNIVERSE))
                .thenReturn(Optional.of(first));
        lenient().when(universeService.universeSourceIdFor(MY_UNIVERSE, first.getId()))
                .thenReturn(FIRST_BINDING);
    }

    @Test
    @DisplayName("지목이 없으면 기본 좌표 — 소스를 여럿 든 범위에서도 화면이 열린다")
    void withoutDesignation_fallsBackToTheDefaultCoordinate() {
        twoSourceUniverse();

        assertThat(service.dbSourceForTurn(USER, null)).contains(first);
    }

    @Test
    @DisplayName("두 번째 소스를 지목하면 그쪽으로 간다 — 첫 소스만 보이던 것이 이 잠금의 대상이다")
    void designatingTheSecondSource_opensThatSource() {
        twoSourceUniverse();

        assertThat(service.dbSourceForTurn(USER, SECOND_BINDING)).contains(second);
    }

    @Test
    @DisplayName("범위 밖 binding 은 거절된다 — 화면이 실어 온 좌표를 그대로 믿지 않는다")
    void foreignBinding_isRefused() {
        twoSourceUniverse();

        assertThatThrownBy(() -> service.dbSourceForTurn(USER, FOREIGN_BINDING))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("httpStatus", ExceptionMessage.NOT_AUTHORIZED.getHttpStatus());
    }

    @Test
    @DisplayName("범위가 없는 행위자는 어떤 지목도 통과하지 못한다")
    void actorWithoutRange_cannotDesignateAnything() {
        lenient().when(settingService.universeIdOf(USER)).thenReturn(null);
        lenient().when(universeService.universeIdOfBinding(FIRST_BINDING)).thenReturn(MY_UNIVERSE);

        assertThatThrownBy(() -> service.dbSourceForTurn(USER, FIRST_BINDING))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("httpStatus", ExceptionMessage.NOT_AUTHORIZED.getHttpStatus());
    }

    @Test
    @DisplayName("범위 안이어도 비활성 소스는 열지 않는다 — 거절 사유는 '권한 없음'과 구분된다")
    void inactiveSource_isRefusedWithItsOwnSignal() {
        twoSourceUniverse();
        second.setStatus(DbSource.STATUS_DEACTIVE);

        assertThatThrownBy(() -> service.dbSourceForTurn(USER, SECOND_BINDING))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("httpStatus",
                        ExceptionMessage.DB_CONNECTION_INACTIVE.getHttpStatus());
    }

    @Test
    @DisplayName("저장물의 실행 좌표는 화면이 지목한 그 소스다")
    void savedCoordinate_isTheDesignatedSource() {
        twoSourceUniverse();

        assertThat(service.savedCoordinateForTurn(USER, SECOND_BINDING)).isEqualTo(SECOND_BINDING);
    }

    @Test
    @DisplayName("범위 안 소스를 지목하면 비활성이어도 저장물의 실행 좌표로 박힌다 — 비활성 거절은 실행 몫이다")
    void savedCoordinate_recordsAnInactiveDesignatedSourceInRange() {
        twoSourceUniverse();
        second.setStatus(DbSource.STATUS_DEACTIVE);

        assertThat(service.savedCoordinateForTurn(USER, SECOND_BINDING)).isEqualTo(SECOND_BINDING);
    }

    @Test
    @DisplayName("범위 밖 binding 을 지목하면 저장물의 실행 좌표로 받지 않는다")
    void savedCoordinate_refusesAForeignBinding() {
        twoSourceUniverse();

        assertThatThrownBy(() -> service.savedCoordinateForTurn(USER, FOREIGN_BINDING))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("httpStatus", ExceptionMessage.NOT_AUTHORIZED.getHttpStatus());
    }

    @Test
    @DisplayName("소스가 여럿인 범위에서 지목 없이 저장하면 좌표는 비어 남는다 — 기본 좌표를 박으면 엉뚱한 소스에서 성공한다")
    void savedCoordinate_withoutDesignation_isLeftEmptyWhenSourcesAreMany() {
        twoSourceUniverse();
        lenient().when(universeService.findSoleDbBindingIdForUniverse(MY_UNIVERSE)).thenReturn(null);

        assertThat(service.savedCoordinateForTurn(USER, null)).isNull();
        assertThat(service.bindingIdForTurn(USER, null)).as("실행의 출발점은 여전히 기본 좌표다").isEqualTo(FIRST_BINDING);
    }

    @Test
    @DisplayName("소스가 하나인 범위에서 지목 없이 저장하면 그 소스가 박힌다")
    void savedCoordinate_withoutDesignation_isTheSoleSource() {
        twoSourceUniverse();
        lenient().when(universeService.findSoleDbBindingIdForUniverse(MY_UNIVERSE)).thenReturn(FIRST_BINDING);

        assertThat(service.savedCoordinateForTurn(USER, null)).isEqualTo(FIRST_BINDING);
    }
}
