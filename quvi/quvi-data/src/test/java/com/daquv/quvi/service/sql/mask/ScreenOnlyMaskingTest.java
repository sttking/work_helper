package com.daquv.quvi.service.sql.mask;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.MaskLevel;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 화면에서만 가리는 컬럼은 운영자·일반 사용자 화면에서는 가려지고, 남는 기록(at-rest 암호화·trace 치환)
 * 판정에는 들어가지 않는다. 기록 판정에 섞이면 at-rest 키가 없는 배포가 이 단계를 켤 수 없고 운영자가 Trace 로 진단할 때 원본을
 * 못 본다. 화면 판정에서 빠지면 운영자 화면으로 원본이 나간다.
 */
class ScreenOnlyMaskingTest {

    private static final String SQL = "SELECT acno, dept FROM acct";

    private static Map<String, Object> manifest() {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("columns", List.of(
                element("acno", MaskLevel.HIDE_ON_SCREENS),
                element("dept", MaskLevel.NONE)));
        return Map.of("semantic_tables", List.of(model));
    }

    private static Map<String, Object> element(String column, MaskLevel level) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("column", column);
        e.put("mask_level", level.name());
        e.put("mask_format", "ACNO");
        return e;
    }

    private static SqlResult result() {
        return new SqlResult(List.of(new ColumnHeader("acno", ColumnType.VARCHAR),
                new ColumnHeader("dept", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{"110-123-456789", "sales"})));
    }

    @Test
    void screenOnlyColumnIsInTheScreenCatalogsButNotTheRecordsCatalog() {
        assertThat(SensitiveMasker.catalog(manifest())).as("records").isNull();
        assertThat(SensitiveMasker.operatorCatalog(manifest()).sensitive()).containsOnlyKeys("acno");
        assertThat(SensitiveMasker.userCatalog(manifest()).sensitive()).containsOnlyKeys("acno");
        assertThat(MaskLevel.HIDE_ON_SCREENS.masksRecords()).isFalse();
    }

    @Test
    void operatorScreensAreMasked_whileTheRecordsBookNeitherSealsNorRedacts() {
        MaskedValueRegistry registry = new MaskedValueRegistry();
        String wf = "wf-screen-only";
        SqlResult result = result();
        Map<String, String> trace = Map.of("acno", "acno", "dept", "dept");

        registry.collect(wf, SensitiveMasker.catalog(manifest()), SQL, trace, result);
        registry.forOperators().collect(wf, SensitiveMasker.operatorCatalog(manifest()), SQL, trace, result);

        assertThat(registry.holdsSensitive(wf)).as("저장분 at-rest 암호화 스위치").isFalse();
        assertThat(registry.redact(wf, "계좌 110-123-456789")).as("trace 치환").contains("110-123-456789");

        assertThat(registry.forOperators().holdsSensitive(wf)).isTrue();
        assertThat(registry.forOperators().masked(wf, SQL, result).rows().get(0))
                .containsExactly("1101234*****", "sales");
        assertThat(registry.forOperators().redact(wf, "계좌 110-123-456789")).doesNotContain("110-123-456789");

        registry.clear(wf);
        assertThat(registry.forOperators().holdsSensitive(wf)).isFalse();
    }
}
