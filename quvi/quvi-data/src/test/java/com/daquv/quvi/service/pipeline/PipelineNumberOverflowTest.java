package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ColumnHandling;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NumberOverflow;
import com.daquv.quvi.service.pipeline.RecordTransformer.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — a decimal with more fraction digits than its column's scale is quarantined unless the column chose a
 * policy: round loads it at the scale half up, round-or-null does that at or above the column's floor and loads null
 * below it. Integer digits beyond the precision, and a rounded value that no longer fits it, are quarantined under every
 * policy. A record in which a value was rounded or nulled out is counted once under each, only when it loads.
 * Rule: DP-I26
 */
class PipelineNumberOverflowTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SENT = "{\"items\":[{\"v\":%s}]}";

    private static Column decimal(NumberOverflow overflow, String floor) {
        return new Column("v", NeutralType.DECIMAL, null, 31, 12, null, null, null, null, null, null, overflow,
                floor == null ? null : new BigDecimal(floor));
    }

    private static Page page(Column c, String value) {
        return new RecordTransformer(JSON, List.of(c), "items").httpPage(SENT.formatted(value), 1);
    }

    @Test
    void withNoPolicyAnOverflowingValueIsQuarantinedAndNothingIsRounded() {
        Page page = page(decimal(null, null), "3.12447292479246E-7");

        assertThat(page.records()).isEmpty();
        assertThat(page.bad()).singleElement().satisfies(bad -> {
            assertThat(bad.column()).isEqualTo("v");
            assertThat(bad.reason()).contains("소수 자릿수 12").doesNotContain("3.12");
        });
    }

    @Test
    void roundLoadsTheValueAtTheScaleHalfUpAndCountsTheRecord() {
        Page page = page(decimal(NumberOverflow.ROUND, null), "0.1234567890125");

        assertThat(page.bad()).isEmpty();
        assertThat(page.records()).singleElement().satisfies(r -> {
            assertThat(r.values()[0]).isEqualTo(new BigDecimal("0.123456789013"));
            assertThat(r.rounded()).isTrue();
            assertThat(r.nulledOut()).isFalse();
        });
    }

    @Test
    void roundOrNullRoundsAtOrAboveTheFloorAndNullsBelowIt() {
        Column c = decimal(NumberOverflow.ROUND_OR_NULL, "0.0005");

        assertThat(page(c, "0.0005000000000004").records().get(0).values()[0]).isEqualTo(new BigDecimal("0.000500000000"));
        assertThat(page(c, "-0.0005000000000004").records().get(0).values()[0]).isEqualTo(new BigDecimal("-0.000500000000"));
        Page below = page(c, "3.12447292479246E-7");
        assertThat(below.bad()).isEmpty();
        assertThat(below.records()).singleElement().satisfies(r -> {
            assertThat(r.values()[0]).isNull();
            assertThat(r.nulledOut()).isTrue();
            assertThat(r.rounded()).isFalse();
        });
    }

    @Test
    void aValueThatAlreadyFitsIsNeitherRoundedNorNulledWhateverThePolicy() {
        Page page = page(decimal(NumberOverflow.ROUND_OR_NULL, "0.0005"), "0.000000000001000");

        assertThat(page.records()).singleElement().satisfies(r -> {
            assertThat(r.values()[0]).isEqualTo(new BigDecimal("0.000000000001"));
            assertThat(r.rounded()).isFalse();
            assertThat(r.nulledOut()).isFalse();
        });
    }

    @Test
    void integerDigitsBeyondThePrecisionAndARoundingCarryPastItAreQuarantinedNotCut() {
        Column narrow = new Column("v", NeutralType.DECIMAL, null, 5, 2, null, null, null, null, null, null,
                NumberOverflow.ROUND, null);

        assertThat(page(narrow, "1234.5").bad()).hasSize(1);
        assertThat(page(narrow, "999.996").bad()).singleElement()
                .satisfies(bad -> assertThat(bad.reason()).contains("DECIMAL(5,2)"));
        assertThat(page(narrow, "999.994").records().get(0).values()[0]).isEqualTo(new BigDecimal("999.99"));
    }

    @Test
    void integerDigitsBeyondThePrecisionAreQuarantinedEvenBelowTheFloor() {
        Column narrow = new Column("v", NeutralType.DECIMAL, null, 5, 2, null, null, null, null, null, null,
                NumberOverflow.ROUND_OR_NULL, new BigDecimal("10000"));

        Page beyond = page(narrow, "-1234.567");
        assertThat(beyond.records()).isEmpty();
        assertThat(beyond.bad()).singleElement()
                .satisfies(bad -> assertThat(bad.reason()).contains("DECIMAL(5,2)"));
        Page fits = page(narrow, "123.456");
        assertThat(fits.bad()).isEmpty();
        assertThat(fits.records()).singleElement().satisfies(r -> {
            assertThat(r.values()[0]).isNull();
            assertThat(r.nulledOut()).isTrue();
        });
    }

    @Test
    void aQuarantinedRecordIsNotCountedAsRoundedAndAnEncryptedColumnLoadsTheRoundedText() {
        Column rounded = decimal(NumberOverflow.ROUND, null);
        Column other = Column.of("qty", NeutralType.INTEGER, null, null, null, null, null);
        Page page = new RecordTransformer(JSON, List.of(rounded, other), "items")
                .httpPage("{\"items\":[{\"v\":0.1234567890125,\"qty\":\"x\"},{\"v\":0.1234567890125,\"qty\":2}]}", 1);

        assertThat(page.bad()).hasSize(1);
        assertThat(page.records()).singleElement().satisfies(r -> assertThat(r.rounded()).isTrue());

        Column encrypted = new Column("v", NeutralType.DECIMAL, null, 31, 12, null, null, ColumnHandling.ENCRYPTED, "k",
                1L, null, NumberOverflow.ROUND, null);
        assertThat(page(encrypted, "0.1234567890125").records().get(0).values()[0]).isEqualTo("0.123456789013");
    }

    @Test
    void plainWritesANumberWithoutAnExponentAndKeepsItsDigitsAsReceived() {
        Column text = new Column("t", NeutralType.TEXT, 60, null, null, null, null, null, null, null, "PLAIN(v)");
        String body = "{\"items\":[{\"v\":3.12447292479246E-7},{\"v\":1.50},{\"v\":\"1E+2\"},{\"v\":0.000},{\"v\":null},"
                + "{\"v\":-2.5E-3}]}";

        Page page = new RecordTransformer(JSON, List.of(text), "items").httpPage(body, 1);

        assertThat(page.bad()).isEmpty();
        assertThat(page.records()).extracting(r -> r.values()[0])
                .containsExactly("0.000000312447292479246", "1.5", "100", "0", null, "-0.0025");
    }

    @Test
    void plainOnAValueThatIsNotANumberQuarantinesTheRecordWithoutQuotingIt() {
        Column text = new Column("t", NeutralType.TEXT, 60, null, null, null, null, null, null, null, "PLAIN(v)");

        Page page = new RecordTransformer(JSON, List.of(text), "items").httpPage("{\"items\":[{\"v\":\"n/a\"}]}", 1);

        assertThat(page.records()).isEmpty();
        assertThat(page.bad()).singleElement().satisfies(bad -> assertThat(bad.reason()).doesNotContain("n/a"));
    }
}
