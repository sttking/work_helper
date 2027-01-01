package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.service.pipeline.RecordTransformer.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — 한 레코드 안의 변환은 quvi-data 가 그 레코드 위에서 평가한다: 칸 식은 같은 레코드의 경로로 값을 만들고(조건·잇기·상수),
 * 행 조건이 참이 아닌 레코드는 싣지 않고 격리하지도 않은 채 세며, 빈 글을 NULL 로 읽는 Stream 은 모든 칸과 식에서 그렇게 읽는다.
 * 잇기는 SQL 대로 한쪽이 NULL 이면 NULL 이라, NULL 이 든 자연키는 key 칸의 빈 값으로 격리된다. 수와 견주는 글은 수로 읽고, 수로
 * 읽히지 않으면 모름(NULL)이다. 고른 연산 밖의 식은 저장 때 거른다.
 * Rule: DP-I25
 */
class PipelineRecordTransformTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static Column computed(String name, NeutralType type, String expression) {
        return new Column(name, type, type == NeutralType.TEXT ? 100 : null, null, null, null, null, null, null, null,
                expression);
    }

    @Test
    void aColumnExpressionComputesItsValueFromTheSameRecord() {
        RecordTransformer t = new RecordTransformer(JSON, List.of(
                computed("entity_kind", NeutralType.TEXT,
                        "CASE WHEN region.value = 'Aggregates' THEN 'aggregate' ELSE 'country' END"),
                computed("id", NeutralType.TEXT, "indicator_code || '|' || country_code || '|' || data_year"),
                computed("license_type", NeutralType.TEXT, "'CC BY-4.0'"),
                computed("topic", NeutralType.TEXT, "\"topics.0.value\""),
                Column.of("first_topic", NeutralType.TEXT, 100, null, null, "topics.0.value", null)),
                List.of("id"), List.of(), null, null, false, false);

        Page page = t.httpPage("[{\"region\":{\"value\":\"Aggregates\"},\"indicator_code\":\"NY.GDP\","
                + "\"country_code\":\"WLD\",\"data_year\":2020,\"topics\":[{\"value\":\"Economy\"}]},"
                + "{\"region\":{\"value\":\"Asia\"},\"indicator_code\":\"NY.GDP\",\"country_code\":\"KOR\","
                + "\"data_year\":2021,\"topics\":[]}]", 1);

        assertThat(page.bad()).isEmpty();
        assertThat(page.records().get(0).values())
                .containsExactly("aggregate", "NY.GDP|WLD|2020", "CC BY-4.0", "Economy", "Economy");
        assertThat(page.records().get(1).values())
                .containsExactly("country", "NY.GDP|KOR|2021", "CC BY-4.0", null, null);
    }

    @Test
    void substringCountsFromOneAndCutsAtTheTextEndsAsInSql() {
        RecordTransformer t = new RecordTransformer(JSON, List.of(
                computed("a", NeutralType.TEXT, "SUBSTRING(s, 2, 3)"),
                computed("b", NeutralType.TEXT, "SUBSTRING(s FROM 4)"),
                computed("c", NeutralType.TEXT, "SUBSTRING(s, 0, 2)"),
                computed("d", NeutralType.TEXT, "SUBSTRING(missing, 1)")),
                List.of(), List.of(), null, null, false, false);

        Page page = t.httpPage("[{\"s\":\"abcdef\"}]", 1);

        assertThat(page.records().get(0).values()).containsExactly("bcd", "def", "a", null);
    }

    @Test
    void aNaturalKeyWithAMissingPartIsQuarantinedAsAKeyWithoutValue() {
        RecordTransformer t = new RecordTransformer(JSON, List.of(
                computed("id", NeutralType.TEXT, "indicator_code || '|' || country_code")),
                List.of("id"), List.of(), null, null, false, false);

        Page page = t.httpPage("[{\"indicator_code\":\"NY.GDP\"}]", 1);

        assertThat(page.records()).isEmpty();
        assertThat(page.bad()).singleElement().satisfies(bad -> assertThat(bad.column()).isEqualTo("id"));
    }

    @Test
    void aRecordTheRowFilterRejectsIsCountedNotQuarantinedEvenWhenItWouldNotConvert() {
        RecordTransformer t = new RecordTransformer(JSON, List.of(
                Column.of("value", NeutralType.DECIMAL, null, 18, 4, null, null)),
                List.of(), List.of(), null, "value IS NOT NULL AND kind <> 'skip'", false, false);

        Page page = t.httpPage("[{\"value\":1.5,\"kind\":\"a\"},{\"value\":null,\"kind\":\"a\"},"
                + "{\"value\":\"not a number\",\"kind\":\"skip\"},{\"value\":2,\"kind\":null}]", 1);

        assertThat(page.fetched()).isEqualTo(4);
        assertThat(page.filtered()).isEqualTo(3);
        assertThat(page.bad()).isEmpty();
        assertThat(page.records()).singleElement().satisfies(r -> assertThat(r.values()[0]).hasToString("1.5000"));
    }

    @Test
    void aStreamThatReadsBlankTextAsNullDoesSoInEveryColumnAndExpression() {
        List<Column> columns = List.of(
                Column.of("capital_city", NeutralType.TEXT, 100, null, null, null, null),
                computed("unit", NeutralType.TEXT, "COALESCE(unit_name, 'none')"));
        String body = "[{\"capital_city\":\"\",\"unit_name\":\"  \"}]";

        Page asIs = new RecordTransformer(JSON, columns, List.of(), List.of(), null, null, false, false)
                .httpPage(body, 1);
        Page blankAsNull = new RecordTransformer(JSON, columns, List.of(), List.of(), null, null, true, false)
                .httpPage(body, 1);

        assertThat(asIs.records().get(0).values()).containsExactly("", "  ");
        assertThat(blankAsNull.records().get(0).values()).containsExactly(null, "none");
    }

    @Test
    void anExpressionOutsideTheChosenOperationsIsRefused() {
        for (String text : List.of("SELECT 1", "price % 2", "upper_case(name)", "a IN (SELECT b FROM t)", "")) {
            assertThatThrownBy(() -> RecordExpression.parse(text)).as(text)
                    .isInstanceOf(RecordExpression.Invalid.class);
        }
        assertThat(RecordExpression.parse("CASE kind WHEN 'A' THEN NULLIF(TRIM(name), '') END").paths())
                .containsExactly("kind", "name");
    }

    @Test
    void aNumberSentAsTextComparesAsANumberAndOtherTextAgainstANumberIsUnknown() {
        RecordExpression big = RecordExpression.parse("qty > 9");

        assertThat(big.holds(JSON.createObjectNode().put("qty", "10"), false)).isTrue();
        assertThat(big.holds(JSON.createObjectNode().put("qty", 10), false)).isTrue();
        assertThat(big.holds(JSON.createObjectNode().put("qty", "n/a"), false)).isFalse();
        assertThat(RecordExpression.parse("NOT qty > 9").holds(JSON.createObjectNode().put("qty", "n/a"), false))
                .isFalse();
        assertThat(RecordExpression.parse("code = '010'").holds(JSON.createObjectNode().put("code", "10"), false))
                .isFalse();
    }

    @Test
    void aContentHashKeyIsTheSameLowerHexOnEveryRunAndNullHashesToNull() {
        // md5('abc') · sha256('abc') — the well-known digests of the UTF-8 bytes
        RecordTransformer t = new RecordTransformer(JSON, List.of(
                computed("md5", NeutralType.TEXT, "MD5(a || b)"),
                computed("sha", NeutralType.TEXT, "SHA256(a || b)"),
                computed("none", NeutralType.TEXT, "MD5(missing)")),
                List.of(), List.of(), null, null, false, false);

        Page page = t.httpPage("[{\"a\":\"a\",\"b\":\"bc\"}]", 1);

        assertThat(page.bad()).isEmpty();
        assertThat(page.records().get(0).values()).containsExactly("900150983cd24fb0d6963f7d28e17f72",
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", null);
    }

    @Test
    void sameContentRecordsAreNumberedInReceivedOrderAcrossPagesAndAFilteredOrQuarantinedRecordStillCounts() {
        RecordTransformer t = new RecordTransformer(JSON, List.of(
                computed("n", NeutralType.INTEGER, "OCCURRENCE(a, b)"),
                computed("again", NeutralType.TEXT, "CASE WHEN a = 'x' THEN 'skip' ELSE OCCURRENCE(a, b) || '' END"),
                Column.of("amount", NeutralType.INTEGER, null, null, null, "amount", null)),
                List.of(), List.of(), null, "keep IS NULL", false, false);

        Page one = t.httpPage("[{\"a\":\"x\",\"b\":null,\"amount\":\"1\"},"
                + "{\"a\":\"x\",\"b\":null,\"amount\":\"oops\"},"
                + "{\"a\":\"x\",\"b\":null,\"amount\":\"3\",\"keep\":\"no\"},"
                + "{\"a\":\"y\",\"b\":null,\"amount\":\"4\"}]", 1);
        Page two = t.httpPage("[{\"a\":\"x\",\"b\":null,\"amount\":\"5\"}]", 2);

        assertThat(one.records().stream().map(r -> r.values()[0]).toList()).containsExactly(1, 1);
        assertThat(one.bad()).singleElement().satisfies(b -> assertThat(b.column()).isEqualTo("amount"));
        assertThat(one.filtered()).isEqualTo(1);
        // the quarantined second record took number 2, so the next same-content record is 3
        assertThat(two.records().get(0).values()[0]).isEqualTo(3);
        // a call site a CASE skips still counts; another call site with the same arguments counts its own
        assertThat(two.records().get(0).values()[1]).isEqualTo("skip");
    }

    @Test
    void anOccurrenceKeyDoesNotRepeatForNullVersusEmptyOrForJoinedLookAlikes() {
        RecordTransformer t = new RecordTransformer(JSON, List.of(
                computed("n", NeutralType.INTEGER, "OCCURRENCE(a, b)")), List.of(), List.of(), null, null, false, false);

        Page page = t.httpPage("[{\"a\":\"ab\",\"b\":\"c\"},{\"a\":\"a\",\"b\":\"bc\"},"
                + "{\"a\":\"a\",\"b\":null},{\"a\":\"a\",\"b\":\"\"},{\"a\":\"a\",\"b\":null}]", 1);

        assertThat(page.records().stream().map(r -> r.values()[0]).toList()).containsExactly(1, 1, 1, 1, 2);
    }

    @Test
    void occurrenceIsRefusedWhereThereIsNoStreamToCountInAndWithoutArguments() {
        assertThatThrownBy(() -> RecordExpression.parse("OCCURRENCE(a) = 1", false, false))
                .isInstanceOf(RecordExpression.Invalid.class);
        for (String text : List.of("OCCURRENCE()", "OCCURRENCE(OCCURRENCE(a))", "MD5()", "MD5(a, b)", "SHA256(a, b)")) {
            assertThatThrownBy(() -> RecordExpression.parse(text)).as(text).isInstanceOf(RecordExpression.Invalid.class);
        }
        assertThat(RecordExpression.parse("MD5(t || OCCURRENCE(a, b))").paths()).containsExactly("t", "a", "b");
    }
}
