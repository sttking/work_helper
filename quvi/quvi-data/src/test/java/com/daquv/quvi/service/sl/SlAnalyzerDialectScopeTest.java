package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 저장된 SL 카탈로그를 읽는 방언은 <b>그 versionId 의 universe 기본 소스</b>가
 * 정한다. 부르는 사람의 커넥션은 답에 관여하지 않는다.
 *
 * <p>2026-08-26 실측 회귀: 방언을 로그인 사용자의 커넥션에서 뽑던 시절, 같은 versionId=1515 의
 * version 검증이 oracle 사용자에게 1건, bigquery 사용자에게 2건을 냈다
 * (versionId=1510 은 개수는 같고 구성원이 달랐다). 검증 결과가 보는 사람에 따라 달라지면
 * before/after 를 비교할 수 없다.
 *
 * Rule: UNI-I8
 */
@ExtendWith(MockitoExtension.class)
class SlAnalyzerDialectScopeTest {

    private static final Long VERSION_ID = 1515L;
    private static final Long UNIVERSE_ID = 7L;

    @Mock
    private UniverseService universeService;

    @Mock
    private LayerVersionRepository layerVersionRepository;

    @InjectMocks
    private SlAnalyzerContext context;

    @BeforeEach
    void resolveHintFromStubbedDefaultSource() {
        lenient().when(universeService.dialectHintForUniverse(any())).thenCallRealMethod();
    }

    @Test
    @DisplayName("version 의 universe 기본 소스 방언을 쓴다")
    void usesDialectOfVersionsUniverseSource() {
        givenVersionBoundTo(DbType.ORACLE);

        assertThat(context.resolveDialectForVersion(VERSION_ID)).isEqualTo("oracle");
    }

    @Test
    @DisplayName("소스 방언이 바뀌면 답도 바뀐다 — 같은 versionId 라도 답은 소스가 정한다")
    void followsTheSourceNotTheCaller() {
        givenVersionBoundTo(DbType.BIGQUERY);

        assertThat(context.resolveDialectForVersion(VERSION_ID)).isEqualTo("bigquery");
    }

    @Test
    @DisplayName("versionId 가 null 이면 postgres")
    void nullVersionId_fallsBackToPostgres() {
        assertThat(context.resolveDialectForVersion(null)).isEqualTo("postgres");
    }

    @Test
    @DisplayName("없는 version 이면 postgres — 예외로 분석을 접지 않는다")
    void unknownVersion_fallsBackToPostgres() {
        when(layerVersionRepository.findById(VERSION_ID)).thenReturn(Optional.empty());

        assertThat(context.resolveDialectForVersion(VERSION_ID)).isEqualTo("postgres");
    }

    @Test
    @DisplayName("universe 가 DB 소스를 안 물었으면 postgres")
    void universeWithoutDbSource_fallsBackToPostgres() {
        when(layerVersionRepository.findById(VERSION_ID)).thenReturn(Optional.of(layerVersion()));
        when(universeService.defaultDbConnectionForUniverse(UNIVERSE_ID)).thenReturn(Optional.empty());

        assertThat(context.resolveDialectForVersion(VERSION_ID)).isEqualTo("postgres");
    }

    private void givenVersionBoundTo(DbType dbType) {
        when(layerVersionRepository.findById(VERSION_ID)).thenReturn(Optional.of(layerVersion()));
        when(universeService.defaultDbConnectionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(DbSource.builder().dbType(dbType).build()));
    }

    private static LayerVersion layerVersion() {
        return LayerVersion.builder().universeId(UNIVERSE_ID).version(1).build();
    }
}
