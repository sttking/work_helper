package com.daquv.quvi.service;

import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: invariant — 연결의 표시 라벨은 <b>전 카탈로그를 함께 놓고</b> 정해진다. 화면이 보는 목록이
 * 무엇이든(활성만/전체/한 Universe 의 소스만) 같은 연결은 같은 문자열로 불린다.
 *
 * <p>이 잠금이 없으면 중복 해소가 목록 범위에 좌우된다 — 겹치는 좌표 둘 중 하나만 활성인 화면에서는
 * 한정자가 빠지고, 둘 다 보이는 화면에서는 붙어, 같은 연결이 화면마다 다른 이름을 갖는다.
 *
 * Rule: DB-I9
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("연결 표시 라벨 — 범위는 카탈로그 전체")
class DbSourceLabelScopeTest {

    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private SettingService settingService;
    @Mock private UniverseService universeService;
    @Mock private CheckpointVersionService versions;

    @InjectMocks private DbSourceService service;

    @Test
    @DisplayName("활성만 보는 목록도 비활성까지 포함한 카탈로그 기준으로 갈린다")
    void activeOnlyList_stillUsesCatalogWideDisambiguation() {
        DbSource active = connection(1L, "sales", "ACTIVE");
        DbSource inactive = connection(2L, "hr", "DEACTIVE");
        given(dbConnectionRepository.findAll()).willReturn(List.of(active, inactive));

        List<DbSourceResponseDto> activeOnly = service.getActiveConnections("someone");

        assertThat(activeOnly).hasSize(1);
        assertThat(activeOnly.get(0).getLabel())
                .as("활성 하나만 보이더라도 비활성과 좌표가 겹치므로 schema 로 갈린 이름을 유지한다")
                .isEqualTo("postgresql://h:5432/db?schema=sales");
    }

    @Test
    @DisplayName("활성화 응답의 라벨도 목록이 부르는 이름과 같다")
    void activateResponse_carriesTheCatalogLabel() {
        DbSource sales = connection(1L, "sales", "DEACTIVE");
        DbSource hr = connection(2L, "hr", "ACTIVE");
        given(dbConnectionRepository.findAll()).willReturn(List.of(sales, hr));
        given(dbConnectionRepository.findById(1L)).willReturn(Optional.of(sales));
        given(dbConnectionRepository.save(sales)).willReturn(sales);

        DbSourceResponseDto response = service.activateConnection("someone", 1L);

        assertThat(response.getLabel()).isEqualTo("postgresql://h:5432/db?schema=sales");
    }

    @Test
    @DisplayName("겹치지 않는 좌표에는 한정자가 붙지 않는다")
    void distinctCoordinates_keepPlainLabel() {
        given(dbConnectionRepository.findAll()).willReturn(List.of(
                connection(1L, "sales", "ACTIVE"),
                DbSource.builder().id(2L).dbType(DbType.MYSQL)
                        .host("h").port(3306).databaseName("other").schemaName("app")
                        .status("ACTIVE").build()));

        assertThat(service.labelsByConnectionId())
                .containsEntry(1L, "postgresql://h:5432/db")
                .containsEntry(2L, "mysql://h:3306/other");
    }

    private DbSource connection(Long id, String schema, String status) {
        return DbSource.builder()
                .id(id).dbType(DbType.POSTGRESQL)
                .host("h").port(5432).databaseName("db").schemaName(schema)
                .status(status)
                .build();
    }
}
