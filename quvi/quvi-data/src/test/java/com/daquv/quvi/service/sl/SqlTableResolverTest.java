package com.daquv.quvi.service.sl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;

/**
 * Purpose: refactor-safety — SQL 참조 table → semantic model 역매핑 동작(input refs → model set).
 *          name/tableName dual-index, case-insensitive, qualified-strip, unresolved 분류가 회귀
 *          신호로 남도록 behavior-level 로만 잠근다 (verify(mock).* 미사용).
 */
@ExtendWith(MockitoExtension.class)
class SqlTableResolverTest {

    private static final Long VERSION_ID = 42L;

    @Mock
    private SemanticTableRepository semanticTableRepository;

    @Mock
    private LayerVersionRepository layerVersionRepository;

    @Spy
    private ActiveMainManifestCache activeMainManifestCache = new ActiveMainManifestCache();

    @InjectMocks
    private SqlTableResolver resolver;

    private SemanticTable model(String name, String tableName) {
        SemanticTable m = mock(SemanticTable.class);
        lenient().when(m.getName()).thenReturn(name);
        lenient().when(m.getTableName()).thenReturn(tableName);
        return m;
    }

    private void givenTables(SemanticTable... models) {
        when(semanticTableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(models));
    }

    @Test
    @DisplayName("참조 table 이 model.name(=tableName, wrapping 없음)과 일치하면 매핑")
    void resolvesByNameWhenNoWrapping() {
        // Given
        givenTables(model("orders", "orders"), model("products", "products"));

        // When
        SqlTableResolver.Result result = resolver.resolve(VERSION_ID, Set.of("orders"));

        // Then
        assertThat(result.semanticTableNames()).containsExactly("orders");
        assertThat(result.unresolvedTables()).isEmpty();
    }

    @Test
    @DisplayName("wrapping(name != tableName)일 때 물리 tableName 으로 참조해도 canonical name 으로 매핑")
    void resolvesByPhysicalTableNameWhenWrapped() {
        // Given — 물리 SQL 은 T002M235 를 참조, model 의 canonical name 은 AcctTransaction
        givenTables(model("AcctTransaction", "T002M235"));

        // When
        SqlTableResolver.Result result = resolver.resolve(VERSION_ID, Set.of("T002M235"));

        // Then
        assertThat(result.semanticTableNames()).containsExactly("AcctTransaction");
        assertThat(result.unresolvedTables()).isEmpty();
    }

    @Test
    @DisplayName("매칭은 대소문자 무시")
    void matchesCaseInsensitively() {
        // Given
        givenTables(model("Orders", "ORDERS"));

        // When
        SqlTableResolver.Result result = resolver.resolve(VERSION_ID, Set.of("orders"));

        // Then
        assertThat(result.semanticTableNames()).containsExactly("Orders");
    }

    @Test
    @DisplayName("schema.table 로 qualified 된 참조는 qualifier 를 떼고 매핑")
    void stripsSchemaQualifier() {
        // Given
        givenTables(model("orders", "orders"));

        // When
        SqlTableResolver.Result result = resolver.resolve(VERSION_ID, Set.of("public.orders"));

        // Then
        assertThat(result.semanticTableNames()).containsExactly("orders");
        assertThat(result.unresolvedTables()).isEmpty();
    }

    @Test
    @DisplayName("어떤 model 에도 매핑되지 않는 table 은 unresolved 로 분류 (원본 식별자 보존)")
    void unmatchedTableGoesToUnresolved() {
        // Given
        givenTables(model("orders", "orders"));

        // When
        SqlTableResolver.Result result = resolver.resolve(VERSION_ID, Set.of("orders", "legacy_tmp"));

        // Then
        assertThat(result.semanticTableNames()).containsExactly("orders");
        assertThat(result.unresolvedTables()).containsExactly("legacy_tmp");
    }

    @Test
    @DisplayName("db.schema.table 3-part qualified 참조도 마지막 세그먼트로 매핑")
    void stripsMultiPartQualifier() {
        // Given
        givenTables(model("orders", "orders"));

        // When
        SqlTableResolver.Result result = resolver.resolve(VERSION_ID, Set.of("mydb.public.orders"));

        // Then
        assertThat(result.semanticTableNames()).containsExactly("orders");
        assertThat(result.unresolvedTables()).isEmpty();
    }

    @Test
    @DisplayName("토큰 충돌 시(한 model 의 name == 다른 model 의 tableName) 먼저 등장한 model 우선")
    void firstTableWinsOnTokenCollision() {
        // Given — "orders" 가 model A 의 name 이자 model B 의 물리 tableName (충돌). A 가 먼저 등장.
        givenTables(model("orders", "orders_phys"), model("OrderArchive", "orders"));

        // When
        SqlTableResolver.Result result = resolver.resolve(VERSION_ID, Set.of("orders"));

        // Then — putIfAbsent 로 먼저 인덱싱된 A 가 이긴다 (OrderArchive 아님)
        assertThat(result.semanticTableNames()).containsExactly("orders");
        assertThat(result.unresolvedTables()).isEmpty();
    }

    @Test
    @DisplayName("참조가 없으면 빈 결과")
    void emptyReferencesYieldEmptyResult() {
        // Given
        givenTables(model("orders", "orders"));

        // When
        SqlTableResolver.Result result = resolver.resolve(VERSION_ID, Set.of());

        // Then
        assertThat(result.semanticTableNames()).isEmpty();
        assertThat(result.unresolvedTables()).isEmpty();
    }
}
