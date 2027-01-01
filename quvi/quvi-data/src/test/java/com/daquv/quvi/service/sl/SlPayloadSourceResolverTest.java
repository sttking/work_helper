package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.universe.UniverseService;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — export payload 는 자기가 덮는 소스를 좌표로 밝히고, 짝짓기는 좌표가 완전히
 *          일치할 때만 자동이다. 근사 매칭은 하지 않는다 — 배포를 넘는 이동에서는 주소가 으레 다르고,
 *          "비슷한 소스" 에 붙는 것이 payload 를 남의 소스 model 에 얹는 사고 그 자체다.
 *          좌표가 갈리지 않으면(같은 좌표가 둘) 미해결로 두고 운영자가 짝짓는다.
 *
 * Rule: SL-IIMP5
 */
@DisplayName("import payload 의 소스 짝짓기")
class SlPayloadSourceResolverTest {

    private static final Long UNIVERSE = 7L;
    private static final Long CONN_SALES = 11L;
    private static final Long CONN_OPS = 12L;
    private static final Long BINDING_SALES = 101L;
    private static final Long BINDING_OPS = 102L;

    private final UniverseService universeService = mock(UniverseService.class);
    private final DbSourceService dbConnectionService = mock(DbSourceService.class);
    private final SlPayloadSourceResolver resolver =
            new SlPayloadSourceResolver(universeService, dbConnectionService);

    @Test
    @DisplayName("좌표가 그대로 맞으면 자동으로 짝지어진다")
    void exactCoordinate_matchesAutomatically() {
        givenUniverseWith(sales(), ops());

        SlPayloadSourceResolver.Resolution resolution = resolve(sourceJson("s1", "POSTGRESQL", "10.0.0.5", 5432, "sales"));

        assertThat(resolution.declared()).isTrue();
        assertThat(resolution.complete()).isTrue();
        assertThat(resolution.bindingByRef()).containsEntry("s1", BINDING_SALES);
    }

    @Test
    @DisplayName("주소 하나만 달라도 짝짓지 않는다 — 근사 매칭 없음")
    void nearMiss_isNotMatched() {
        givenUniverseWith(sales(), ops());

        SlPayloadSourceResolver.Resolution resolution =
                resolve(sourceJson("s1", "POSTGRESQL", "prod-db.internal", 5432, "sales"));

        assertThat(resolution.complete()).isFalse();
        assertThat(resolution.unresolved()).containsExactly("s1");
    }

    @Test
    @DisplayName("같은 좌표가 둘이면 가를 근거가 없어 미해결로 둔다")
    void ambiguousCoordinate_isLeftToOperator() {
        DbSource twin = connection(CONN_OPS, "10.0.0.5", 5432, "sales");
        givenUniverseWith(sales(), twin);

        SlPayloadSourceResolver.Resolution resolution = resolve(sourceJson("s1", "POSTGRESQL", "10.0.0.5", 5432, "sales"));

        assertThat(resolution.unresolved()).containsExactly("s1");
    }

    @Test
    @DisplayName("운영자가 지목하면 좌표 판정 대신 그것을 쓴다")
    void operatorMapping_winsOverCoordinate() {
        givenUniverseWith(sales(), ops());

        Map<String, Object> payload = payloadWith(sourceJson("s1", "POSTGRESQL", "prod-db.internal", 5432, "sales"));
        payload.put(SlPayloadSourceResolver.SOURCE_MAPPING_KEY, Map.of("s1", CONN_OPS));

        SlPayloadSourceResolver.Resolution resolution = resolver.resolve(
                UNIVERSE, resolver.read(payload), resolver.readOverrides(payload));

        assertThat(resolution.bindingByRef()).containsEntry("s1", BINDING_OPS);
    }

    @Test
    @DisplayName("소스를 안 밝힌 옛 payload 는 무진술이다 — 미해결이 아니다")
    void payloadWithoutSources_declaresNothing() {
        SlPayloadSourceResolver.Resolution resolution =
                resolver.resolve(UNIVERSE, resolver.read(Map.of("tables", List.of())), Map.of());

        assertThat(resolution.declared()).isFalse();
        assertThat(resolution.complete()).isTrue();
        assertThat(resolution.coveredBindings()).isEmpty();
    }

    // ===== Helpers =====

    private SlPayloadSourceResolver.Resolution resolve(Map<String, Object> source) {
        Map<String, Object> payload = payloadWith(source);
        return resolver.resolve(UNIVERSE, resolver.read(payload), Map.of());
    }

    private void givenUniverseWith(DbSource... connections) {
        List<Long> ids = List.of(connections).stream().map(DbSource::getId).toList();
        given(universeService.dbSourceIdsOf(UNIVERSE)).willReturn(ids);
        for (DbSource conn : connections) {
            lenient().when(dbConnectionService.findById(conn.getId())).thenReturn(Optional.of(conn));
        }
        lenient().when(universeService.universeSourceIdFor(any(), any())).thenReturn(null);
        lenient().when(universeService.universeSourceIdFor(UNIVERSE, CONN_SALES)).thenReturn(BINDING_SALES);
        lenient().when(universeService.universeSourceIdFor(UNIVERSE, CONN_OPS)).thenReturn(BINDING_OPS);
    }

    private static DbSource sales() {
        return connection(CONN_SALES, "10.0.0.5", 5432, "sales");
    }

    private static DbSource ops() {
        return connection(CONN_OPS, "10.0.0.9", 5432, "ops");
    }

    private static DbSource connection(Long id, String host, Integer port, String databaseName) {
        return DbSource.builder()
                .id(id)
                .dbType(DbType.POSTGRESQL)
                .host(host)
                .port(port)
                .databaseName(databaseName)
                .build();
    }

    private static Map<String, Object> sourceJson(String ref, String dbType, String host, Integer port, String databaseName) {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("ref", ref);
        source.put("dbType", dbType);
        source.put("host", host);
        source.put("port", port);
        source.put("databaseName", databaseName);
        return source;
    }

    private static Map<String, Object> payloadWith(Map<String, Object> source) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(SlPayloadSourceResolver.SOURCES_KEY, List.of(source));
        return payload;
    }
}
