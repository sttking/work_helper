package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ColumnHandling;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.service.pipeline.RecordTransformer.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — 칸 type 에 맞지 않는 값, 너무 긴 글, 자릿수를 넘는 소수, 값이 없는 key·cursor 칸은 null 로 바뀌거나 잘려 실리지 않고
 * 그 레코드가 통째로 격리되며, 격리는 칸·쪽·자리·이유와 레코드 원문을 남긴다. 같은 쪽의 다른 레코드는 실린다. 레코드 경로가 없는 쪽은
 * 격리할 레코드가 없어 실패한다. 격리 이유는 칸과 까닭을 들되 값을 옮겨 적지 않는다 — 이유는 agent 에게도 가고, 원문은 격리한
 * 레코드 곁에만 있다.
 * Rule: DP-I7
 */
class PipelineValueFitTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static RecordTransformer transformer(Column... columns) {
        return new RecordTransformer(JSON, List.of(columns), "response.items");
    }

    @Test
    void fittingValuesAreConvertedAndAnAbsentFieldIsNull() {
        RecordTransformer t = transformer(
                Column.of("name", NeutralType.TEXT, 5, null, null, "info.name", null),
                Column.of("price", NeutralType.DECIMAL, null, 6, 2, null, null),
                Column.of("day", NeutralType.DATE, null, null, null, null, null),
                Column.of("memo", NeutralType.TEXT, 10, null, null, null, null));

        Page page = t.httpPage("{\"response\":{\"items\":[{\"info\":{\"name\":\"사과\"},\"price\":\"12.5\","
                + "\"day\":\"20261201\"}]}}", 1);

        assertThat(page.bad()).isEmpty();
        assertThat(page.records().get(0).values())
                .containsExactly("사과", new BigDecimal("12.50"), LocalDate.of(2026, 12, 1), null);
    }

    @Test
    void aValueThatDoesNotConvertQuarantinesItsRecordNamingTheColumnAndPosition() {
        RecordTransformer t = transformer(Column.of("qty", NeutralType.INTEGER, null, null, null, null, null));

        Page page = t.httpPage("{\"response\":{\"items\":[{\"qty\":\"1\"},{\"qty\":\"many\"},{\"qty\":3}]}}", 3);

        assertThat(page.records()).extracting(r -> r.values()[0]).containsExactly(1, 3);
        assertThat(page.fetched()).isEqualTo(3);
        assertThat(page.bad()).singleElement().satisfies(bad -> {
            assertThat(bad.page()).isEqualTo(3);
            assertThat(bad.recordNo()).isEqualTo(2);
            assertThat(bad.column()).isEqualTo("qty");
            assertThat(bad.reason()).contains("'qty'").contains("INTEGER").doesNotContain("many");
            assertThat(bad.raw()).isEqualTo("{\"qty\":\"many\"}");
        });
    }

    @Test
    void aTooLongTextOrAnOverPreciseDecimalIsQuarantinedNotCut() {
        assertThat(transformer(Column.of("code", NeutralType.TEXT, 3, null, null, null, null))
                .httpPage("{\"response\":{\"items\":[{\"code\":\"ABCD\"}]}}", 1).bad()).hasSize(1);
        assertThat(transformer(Column.of("rate", NeutralType.DECIMAL, null, 5, 2, null, null))
                .httpPage("{\"response\":{\"items\":[{\"rate\":1.234}]}}", 1).bad()).hasSize(1);
    }

    @Test
    void anIntegerBeyondItsColumnsRangeIsQuarantinedNotWrapped() {
        // 99999999999999999999 읽기가 64비트로 접혀 7766279631452241919 로 실리던 일
        Page big = transformer(Column.of("n", NeutralType.BIGINT, null, null, null, null, null))
                .jsonLines("{\"n\":99999999999999999999}\n{\"n\":9223372036854775807}\n", 1);
        assertThat(big.records()).extracting(r -> r.values()[0]).containsExactly(Long.MAX_VALUE);
        assertThat(big.bad()).singleElement().satisfies(bad -> {
            assertThat(bad.column()).isEqualTo("n");
            assertThat(bad.reason()).doesNotContain("99999999999999999999");
        });

        // 2^32 + 5 는 32비트로 접으면 5 가 된다
        Page narrow = transformer(Column.of("n", NeutralType.INTEGER, null, null, null, null, null))
                .jsonLines("{\"n\":4294967301}\n{\"n\":99999999999999999999}\n{\"n\":2147483647}\n", 1);
        assertThat(narrow.records()).extracting(r -> r.values()[0]).containsExactly(Integer.MAX_VALUE);
        assertThat(narrow.bad()).hasSize(2);
    }

    @Test
    void aKeyOrCursorWithNoValueIsQuarantined() {
        RecordTransformer t = new RecordTransformer(JSON, List.of(
                Column.of("id", NeutralType.BIGINT, null, null, null, null, null),
                Column.of("memo", NeutralType.TEXT, 10, null, null, null, null)), List.of("id"), List.of(), null);

        Page page = t.jsonLines("{\"id\":1,\"memo\":\"a\"}\n{\"memo\":\"b\"}\n{\"id\":null}\n", 1);

        assertThat(page.records()).hasSize(1);
        assertThat(page.bad()).extracting(RecordTransformer.Bad::column).containsExactly("id", "id");
    }

    @Test
    void aDecimalWithMoreDigitsThanADoubleHoldsLoadsExactlyOrIsQuarantined() {
        Column amount = Column.of("amount", NeutralType.DECIMAL, null, 18, 4, null, null);

        Page exact = transformer(amount).jsonLines("{\"amount\":12345678901234.5678}\n", 1);
        assertThat(exact.records().get(0).values()[0]).isEqualTo(new BigDecimal("12345678901234.5678"));

        Page over = transformer(amount).httpPage("{\"response\":{\"items\":[{\"amount\":12345678901234.56789}]}}", 1);
        assertThat(over.records()).isEmpty();
        assertThat(over.bad()).singleElement().satisfies(bad -> assertThat(bad.reason()).contains("'amount'"));
    }

    @Test
    void aDayPastItsMonthsEndIsQuarantinedNotMovedToTheLastDay() {
        RecordTransformer t = transformer(
                Column.of("day", NeutralType.DATE, null, null, null, null, "yyyy-MM-dd"),
                Column.of("basic", NeutralType.DATE, null, null, null, null, null),
                Column.of("at", NeutralType.TIMESTAMP, null, null, null, null, "yyyy-MM-dd HH:mm"));

        Page page = t.httpPage("{\"response\":{\"items\":["
                + "{\"day\":\"2024-02-29\",\"basic\":\"20240229\",\"at\":\"2024-02-29 13:05\"},"
                + "{\"day\":\"2023-02-30\"},{\"basic\":\"20230231\"},{\"at\":\"2023-04-31 09:00\"}]}}", 1);

        assertThat(page.records()).singleElement().satisfies(r -> assertThat(r.values())
                .containsExactly(LocalDate.of(2024, 2, 29), LocalDate.of(2024, 2, 29),
                        LocalDateTime.of(2024, 2, 29, 13, 5)));
        assertThat(page.bad()).extracting(RecordTransformer.Bad::column).containsExactly("day", "basic", "at");
    }

    @Test
    void aMissingRecordPathFails() {
        assertThatThrownBy(() -> transformer(Column.of("a", NeutralType.TEXT, 5, null, null, null, null))
                .httpPage("{\"result\":{\"error\":\"key expired\"}}", 1))
                .isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("response.items");
    }

    @Test
    void aQuarantineReasonNamesTheColumnAndTheCauseButNeverTheValue() {
        RecordTransformer t = transformer(
                Column.of("day", NeutralType.DATE, null, null, null, null, "yyyyMMdd"),
                Column.of("code", NeutralType.TEXT, 3, null, null, null, null));

        Page page = t.httpPage("{\"response\":{\"items\":[{\"day\":\"secret-2026\",\"code\":\"a\"},"
                + "{\"day\":\"20261201\",\"code\":\"홍길동전\"}]}}", 1);

        assertThat(page.bad()).extracting(RecordTransformer.Bad::reason).satisfiesExactly(
                r -> assertThat(r).contains("'day'").contains("yyyyMMdd").doesNotContain("secret"),
                r -> assertThat(r).contains("'code'").contains("3자").doesNotContain("홍길동"));
        assertThat(page.bad().get(0).raw()).contains("secret-2026");
    }

    @Test
    void anEncryptedColumnsQuarantineReasonNamesTheColumnButNotItsValue() {
        RecordTransformer t = transformer(new Column("rrn", NeutralType.INTEGER, null, null, null, null, null,
                ColumnHandling.ENCRYPTED, "key1", 3L));

        Page page = t.httpPage("{\"response\":{\"items\":[{\"rrn\":\"900101-1234567\"}]}}", 1);

        assertThat(page.bad()).singleElement().satisfies(bad -> {
            assertThat(bad.column()).isEqualTo("rrn");
            assertThat(bad.reason()).contains("'rrn'").doesNotContain("900101").doesNotContain("1234567");
        });
    }
}
