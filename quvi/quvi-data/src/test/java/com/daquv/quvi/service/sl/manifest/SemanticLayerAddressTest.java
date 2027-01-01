package com.daquv.quvi.service.sl.manifest;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sl.manifest.SemanticLayerAddress.Kind;

/**
 * Purpose: invariant — a component's address has one spelling: the Semantic Layer's own name, percent-encoded as UTF-8
 *          under the Universe's id, a Semantic Column beneath the Semantic Table that has it. What is not that spelling
 *          is no address, so one component is never cited by two strings.
 *
 * Rule: MSF-DC6
 */
class SemanticLayerAddressTest {

    @Test
    void theFourShapesAreWrittenAndReadBack() {
        assertThat(SemanticLayerAddress.table(3, "Orders")).isEqualTo("quvi-data://3/tables/Orders");
        assertThat(SemanticLayerAddress.column(3, "Orders", "amount"))
                .isEqualTo("quvi-data://3/tables/Orders/columns/amount");
        assertThat(SemanticLayerAddress.expression(3, "net_sales")).isEqualTo("quvi-data://3/expressions/net_sales");
        assertThat(SemanticLayerAddress.join(3, "orders_customers")).isEqualTo("quvi-data://3/joins/orders_customers");

        var column = SemanticLayerAddress.parse("quvi-data://3/tables/Orders/columns/amount").orElseThrow();
        assertThat(column.kind()).isEqualTo(Kind.COLUMN);
        assertThat(column.universeId()).isEqualTo(3);
        assertThat(column.table()).isEqualTo("Orders");
        assertThat(column.name()).isEqualTo("amount");
        assertThat(SemanticLayerAddress.parse("quvi-data://3/expressions/net_sales").orElseThrow().kind())
                .isEqualTo(Kind.EXPRESSION);
        assertThat(SemanticLayerAddress.parse("quvi-data://3/joins/orders_customers").orElseThrow().kind())
                .isEqualTo(Kind.JOIN);
    }

    @Test
    void aNameWithSpacesSlashesHangulAndPlusRoundTrips() {
        for (String name : List.of("Sales Orders", "a/b", "주문 내역", "x+y", "100%", "a?b#c")) {
            String address = SemanticLayerAddress.column(7, name, name);

            var parsed = SemanticLayerAddress.parse(address).orElseThrow();
            assertThat(parsed.table()).as(address).isEqualTo(name);
            assertThat(parsed.name()).as(address).isEqualTo(name);
        }
        assertThat(SemanticLayerAddress.table(1, "Sales Orders")).isEqualTo("quvi-data://1/tables/Sales%20Orders");
    }

    @Test
    void whatIsNotTheCanonicalSpellingIsNoAddress() {
        for (String uri : List.of(
                "quvi-data://3/tables/Sales Orders",
                "quvi-data://3/tables/Sales+Orders",
                "quvi-data://3/tables/%6Frders",
                "quvi-data://3/tables/orders%2f",
                "quvi-data://3/tables/",
                "quvi-data://3/tables/Orders/",
                "quvi-data://3/tables/Orders/columns",
                "quvi-data://3/tables/Orders/columns/",
                "quvi-data://3/tables/Orders/rows/amount",
                "quvi-data://3/tables/Orders/columns/amount/x",
                "quvi-data://3/views/Orders",
                "quvi-data://sales/tables/Orders",
                "quvi-data:///tables/Orders",
                "quvi-data://3/tables/%ZZ",
                "quvi-file://export/x",
                "skill://x/SKILL.md")) {
            assertThat(SemanticLayerAddress.parse(uri)).as(uri).isEmpty();
        }
        assertThat(SemanticLayerAddress.parse(null)).isEmpty();
    }
}
