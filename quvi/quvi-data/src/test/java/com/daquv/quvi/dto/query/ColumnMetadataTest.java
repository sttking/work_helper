package com.daquv.quvi.dto.query;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.util.JsonMappers;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — {@code ColumnMetadata.skeletonFromColumnNames} 의 behavior-level
 *          계약: 출력 컬럼명 리스트 → column 만 채운 뼈대(type/label null), 순서 보존,
 *          null 입력 → 빈 리스트, null/blank 항목 제거. NO_EXECUTION 의 파싱 출력
 *          컬럼이 columnMetadata 로 변환되는 seam — 후속 SL/캐시 resolve 가 type/label 을 채운다.
 */
class ColumnMetadataTest {

    @Test
    @DisplayName("컬럼명 리스트 → column 만 채운 뼈대 (순서 보존, type/label null)")
    void skeletonFromColumnNames_buildsNameOnlySkeletonInOrder() {
        List<ColumnMetadata> cols =
                ColumnMetadata.skeletonFromColumnNames(List.of("id", "nm", "amount"));

        assertThat(cols).extracting(ColumnMetadata::getColumn)
                .containsExactly("id", "nm", "amount");
        assertThat(cols).allSatisfy(c -> {
            assertThat(c.getType()).isNull();
            assertThat(c.getLabel()).isNull();
        });
    }

    @Test
    @DisplayName("null 입력 → 빈 리스트 (NPE 없이)")
    void skeletonFromColumnNames_nullInput_returnsEmpty() {
        assertThat(ColumnMetadata.skeletonFromColumnNames(null)).isEmpty();
    }

    @Test
    @DisplayName("null/blank 항목은 제거된다")
    void skeletonFromColumnNames_filtersNullAndBlank() {
        List<ColumnMetadata> cols =
                ColumnMetadata.skeletonFromColumnNames(Arrays.asList("id", null, "  ", "nm"));

        assertThat(cols).extracting(ColumnMetadata::getColumn)
                .containsExactly("id", "nm");
    }

    @Test
    @DisplayName("걷어낸 칸(codeMappingKey)을 든 저장된 옛 응답도 읽힌다")
    void aStoredColumnMetadataCarryingARetiredKeyStillReads() throws Exception {
        ColumnMetadata read = JsonMappers.DEFAULT.readValue(
                "{\"column\":\"a\",\"label\":\"A\",\"codeMappingKey\":\"x\"}", ColumnMetadata.class);

        assertThat(read.getColumn()).isEqualTo("a");
        assertThat(read.getLabel()).isEqualTo("A");
    }
}
