package com.daquv.quvi.service.sql.mask;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.MaskFormat;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — masker 는 <b>사본</b>을 만들고 원본 캐리어를 건드리지 않으며, 가려진 원본 값이
 * 사본 어디에도 남지 않는다. agent 는 원본을 보고 남는 기록만 가려진다는 계약이 이 두 문장에 걸려
 * 있다 — 사본이 아니라 in-place 로 바뀌면 다음 반복의 도구 결과와 respondent 입력이 함께 가려져
 * 답이 무너지고, 사본에 원본이 한 값이라도 남으면 저장분이 그것을 그대로 싣는다.
 *
 * <p>Masking Format이 남기는 조각도 함께 잠근다 — 부분 Masking 은 남긴 만큼 값을 흘리므로, 형식이 조용히
 * 넓어지면(예: HEAD_TAIL 이 두 글자씩 남기면) 아무 에러 없이 더 샌다.
 *
 * Rule: DM-A5, DM-A6, DM-A7, DM-C7, DM-I3
 */
class SensitiveMaskerTest {

    /** ssn 은 뒤 4자리만, name 은 전부 Masking. dept 는 평문 컬럼이다. */
    private static SensitiveMasker.Catalog catalog() {
        return SensitiveMasker.catalog(manifest(
                element("ssn", true, "LAST4"),
                element("name", true, null),
                element("dept", false, null)));
    }

    @SafeVarargs
    private static Map<String, Object> manifest(Map<String, Object>... elements) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("columns", List.of(elements));
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(model));
        return manifest;
    }

    private static Map<String, Object> element(String column, boolean sensitive, String maskFormat) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("column", column);
        e.put("mask_level", sensitive ? "HIDE_FROM_EVERYONE" : "NONE");
        e.put("mask_format", maskFormat);
        return e;
    }

    private static SqlResult carrier(List<ColumnHeader> columns, Object[]... rows) {
        return new SqlResult(columns, new ArrayList<>(List.of(rows)));
    }

    @Test
    void maskedCopyCarriesNoOriginalValue_andTheInputCarrierIsUntouched() {
        SqlResult original = carrier(
                List.of(new ColumnHeader("name", ColumnType.VARCHAR),
                        new ColumnHeader("dept", ColumnType.VARCHAR)),
                new Object[]{"홍길동", "영업"},
                new Object[]{"김철수", "재무"});

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(),
                "SELECT name, dept FROM emp",
                Map.of("name", "name", "dept", "dept"), original);

        assertThat(masked.result().rows())
                .as("민감 컬럼은 가려지고 평문 컬럼은 그대로다")
                .extracting(row -> row[0], row -> row[1])
                .containsExactly(tuple("***", "영업"), tuple("***", "재무"));
        assertThat(original.rows())
                .as("원본 캐리어는 변형되지 않는다 — agent 는 원본을 본다")
                .extracting(row -> row[0], row -> row[1])
                .containsExactly(tuple("홍길동", "영업"), tuple("김철수", "재무"));
        assertThat(masked.maskedValues())
                .as("가려진 원본 값이 문장 치환의 재료가 된다")
                .containsExactly(Map.entry("홍길동", "***"), Map.entry("김철수", "***"));
    }

    @Test
    void maskedColumnHeaderBecomesVarchar() {
        // 가린 값은 문자열이라 선언 타입이 그 컬럼을 더는 대변하지 않는다 — 헤더가 값에 대해
        // 거짓말하면 소비처(차트)가 가려진 컬럼을 metric 으로 읽는다.
        SqlResult original = carrier(
                List.of(new ColumnHeader("ssn", ColumnType.BIGINT),
                        new ColumnHeader("dept", ColumnType.VARCHAR)),
                new Object[]{9001011234567L, "영업"});

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(),
                "SELECT ssn, dept FROM emp", Map.of("ssn", "ssn", "dept", "dept"), original);

        assertThat(masked.result().columns().get(0).type()).isEqualTo(ColumnType.VARCHAR);
        assertThat(masked.result().columns().get(1).type()).isEqualTo(ColumnType.VARCHAR);
        assertThat(masked.result().rows().get(0)[0]).isEqualTo("*********4567");
    }

    @Test
    void maskFormatsKeepOnlyWhatTheyName() {
        assertThat(SensitiveMasker.maskValue("홍길동", MaskFormat.HEAD_TAIL))
                .isEqualTo("홍*동");
        assertThat(SensitiveMasker.maskValue("01012341234", MaskFormat.LAST4))
                .isEqualTo("*******1234");
        assertThat(SensitiveMasker.maskValue("홍길동", MaskFormat.FULL))
                .isEqualTo("***");
        // 남길 조각보다 짧은 값은 전부 가린다 — 안 그러면 짧은 값이 통째로 보인다.
        assertThat(SensitiveMasker.maskValue("김구", MaskFormat.HEAD_TAIL))
                .isEqualTo("***");
        assertThat(SensitiveMasker.maskValue("1234", MaskFormat.LAST4))
                .isEqualTo("***");
        assertThat(SensitiveMasker.maskValue(null, MaskFormat.FULL)).isNull();
    }

    @Test
    void deploymentWithoutSensitiveColumnsHasNoCatalog() {
        // catalog 가 null 이면 호출자가 Masking 경로 전체를 건너뛴다 — Masking 을 안 쓰는 배포가
        // 결과마다 사본을 뜨지 않게 하는 관문이다.
        assertThat(SensitiveMasker.catalog(manifest(element("dept", false, null)))).isNull();
        assertThat(SensitiveMasker.catalog(null)).isNull();
    }

    @Test
    void redactionSwapsLongerValuesFirst() {
        // 짧은 값이 긴 값의 부분 문자열이면 먼저 바꿔 버려 긴 값의 앞부분만 잘려 나간다.
        // 교대 패턴은 먼저 맞는 쪽을 택하므로 순서가 곧 결과다.
        Map<String, String> values = new LinkedHashMap<>();
        values.put("1234-5678", "**");
        values.put("1234-5678-9012", "***");

        assertThat(SensitiveMasker.redact("계좌 1234-5678-9012 입니다", values))
                .isEqualTo("계좌 *** 입니다");
    }

    @Test
    void redactionSkipsShortValues() {
        // 짧은 값을 문장에서 치환하면 그 값과 무관한 글자·숫자까지 함께 가려진다. 하한은 값의 모양으로만
        // 정한다 — 한 글자는 늘 제외, 숫자로만 되었으면 네 자리부터, 그 밖(글자·기호가 든 값)은 두 글자부터.
        // 표(행)는 자리로 가리므로 이 하한이 표를 새게 하지는 않는다.
        Map<String, String> values = new LinkedHashMap<>();
        values.put("1", "*");
        values.put("M", "*");
        values.put("100", "***");
        values.put("0.5", "***");
        values.put("-12", "***");
        values.put("김구", "***");

        String text = "총 1 건 · LIMIT 1 · gender = 'M' · 100 원 · 비율 0.5 · 증감 -12 · 김구 고객";

        assertThat(SensitiveMasker.redact(text, values))
                .as("한 글자·세 자리 이하 숫자는 건드리지 않고, 기호가 든 짧은 값과 두 글자 이름은 낱말 단위로 치환한다")
                .isEqualTo("총 1 건 · LIMIT 1 · gender = 'M' · 100 원 · 비율 *** · 증감 *** · *** 고객");
    }

    @Test
    void aTwoLetterNameIsSwappedOnlyAsAWholeWord() {
        // 두 글자 이름이 긴 낱말 한가운데서 걸리지 않게 막는 것은 하한이 아니라 낱말 경계다.
        assertThat(SensitiveMasker.redact("김구 고객과 김구름 고객", Map.of("김구", "***")))
                .isEqualTo("*** 고객과 김구름 고객");
        // 조사가 붙은 형태는 한 낱말이라 놓친다 — 낱말 경계 치환이 한국어에서 놓치는 자리다.
        assertThat(SensitiveMasker.redact("김구님의 잔액", Map.of("김구", "***")))
                .isEqualTo("김구님의 잔액");
    }

    @Test
    void redactionOnlySwapsWholeWords() {
        // 경계를 안 두면 계좌번호의 일부가 무관한 숫자열 안에서 걸린다.
        assertThat(SensitiveMasker.redact("코드 12345 는 그대로", Map.of("1234", "***")))
                .isEqualTo("코드 12345 는 그대로");
    }

    @Test
    void tooManyValuesDropTheBodyInsteadOfGivingUpOnRedaction() {
        // 치환을 건너뛰면 그 turn 의 기록이 통째로 원본으로 남는다 — 본문을 버리는 편이 낫다.
        Map<String, String> tooMany = new LinkedHashMap<>();
        for (int i = 0; i <= SensitiveMasker.MAX_REDACT_VALUES; i++) {
            tooMany.put("value-" + i, "***");
        }
        assertThat(SensitiveMasker.redact("주민번호는 value-1 입니다", tooMany))
                .isEqualTo(SensitiveMasker.OVERFLOW_MARKER);
    }

    @Test
    void collectionStopsOnceTheSetIsPastTheRedactionLimit() {
        // 넘친 집합은 어차피 본문을 통째로 버린다 — 큰 결과의 서로 다른 값을 전부 힙에 쌓고 저장소에 적을 이유가 없다.
        int distinct = SensitiveMasker.MAX_REDACT_VALUES * 3;
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < distinct; i++) {
            rows.add(new Object[]{"ssn-" + i});
        }
        SqlResult big = carrier(List.of(new ColumnHeader("ssn", ColumnType.VARCHAR)), rows.toArray(new Object[0][]));

        Map<String, String> values = SensitiveMasker.valuesUnderPlan(big, Map.of(0, MaskFormat.FULL));

        assertThat(values).hasSizeLessThan(distinct).hasSizeGreaterThan(SensitiveMasker.MAX_REDACT_VALUES);
        assertThat(SensitiveMasker.redact("ssn-1 입니다", values)).isEqualTo(SensitiveMasker.OVERFLOW_MARKER);
    }

    @Test
    void nothingToMaskReturnsTheSameCarrierReference() {
        SqlResult original = carrier(
                List.of(new ColumnHeader("dept", ColumnType.VARCHAR)), new Object[]{"영업"});

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(),
                "SELECT dept FROM emp", Map.of("dept", "dept"), original);

        assertThat(masked.result()).isSameAs(original);
        assertThat(masked.isEmpty()).isTrue();
    }
}
