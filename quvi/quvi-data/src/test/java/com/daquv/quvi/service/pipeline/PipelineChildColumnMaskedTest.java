package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Child;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ColumnHandling;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.UnpivotItem;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — in a preview and a quarantined record, the values of do-not-load and load-encrypted columns are masked
 * wherever they sit in the record, child tables' columns inside nested arrays included; loaded columns stay as they are.
 * The fields a column expression reads are found in the case the run finds them: lower case in a DB source's record,
 * as written in any other.
 * Rule: DP-I16
 */
class PipelineChildColumnMaskedTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void columnsOfChildTablesAreMaskedInsideTheirArrays() throws Exception {
        Stream s = new Stream("sales_order", null, null, null,
                List.of(column("order_no", null, ColumnHandling.LOAD), column("buyer", null, ColumnHandling.NOT_LOADED)),
                List.of("order_no"), null, null, null, null, null, null, null,
                List.of(new Child("data.lines", "sales_line",
                        List.of(column("sku", null, ColumnHandling.LOAD),
                                column("card", "pay.card", ColumnHandling.ENCRYPTED)),
                        List.of(new Child("notes", "sales_line_note",
                                List.of(column("memo", null, ColumnHandling.NOT_LOADED)), null)))),
                null);
        String record = """
                {"order_no":"A1","buyer":"user1","data":{"lines":[
                  {"sku":"S1","pay":{"card":"4111"},"notes":[{"memo":"m1"},{"memo":"m2"}]},
                  {"sku":"S2","pay":{"card":"5500"},"notes":[]}]}}""";

        var masked = json.readTree(PipelinePreview.maskPaths(json, record, PipelinePreview.sensitivePaths(s, false)));

        assertThat(masked.at("/order_no").asText()).isEqualTo("A1");
        assertThat(masked.at("/buyer").asText()).isNotEqualTo("user1");
        var lines = masked.at("/data/lines");
        assertThat(lines.get(0).at("/sku").asText()).isEqualTo("S1");
        assertThat(lines.get(1).at("/sku").asText()).isEqualTo("S2");
        assertThat(lines.get(0).at("/pay/card").asText()).isNotEqualTo("4111");
        assertThat(lines.get(1).at("/pay/card").asText()).isNotEqualTo("5500");
        assertThat(lines.get(0).at("/notes/0/memo").asText()).isNotEqualTo("m1");
        assertThat(lines.get(0).at("/notes/1/memo").asText()).isNotEqualTo("m2");
        assertThat(masked.toString()).doesNotContain("user1", "4111", "5500", "m1", "m2");
    }

    @Test
    void columnsReadThroughAnArrayPositionAreMasked() throws Exception {
        Stream s = new Stream("sales_order", null, null, null,
                List.of(column("order_no", null, ColumnHandling.LOAD),
                        column("card", "pays.0.card", ColumnHandling.ENCRYPTED),
                        column("tag", "tags.1", ColumnHandling.NOT_LOADED)),
                List.of("order_no"), null, null, null, null, null, null, null, null, null);
        String record = """
                {"order_no":"A1","pays":[{"card":"4111"},{"card":"5500"}],"tags":["t0","t1"]}""";

        var masked = json.readTree(PipelinePreview.maskPaths(json, record, PipelinePreview.sensitivePaths(s, false)));

        assertThat(masked.at("/pays/0/card").asText()).isNotEqualTo("4111");
        assertThat(masked.at("/pays/1/card").asText()).isEqualTo("5500");
        assertThat(masked.at("/tags/0").asText()).isEqualTo("t0");
        assertThat(masked.at("/tags/1").asText()).isNotEqualTo("t1");
        assertThat(masked.toString()).doesNotContain("4111", "t1");
    }

    @Test
    void fieldsAnUpperCaseExpressionReadsAreMaskedInADbSourceRecord() throws Exception {
        Stream s = new Stream("customer", null, null, null,
                List.of(column("id", null, ColumnHandling.LOAD), computed("ssn_enc", "TRIM(SSN)")),
                List.of("id"), null, null, null, null, null, null, null,
                List.of(new Child(null, "customer_phone", List.of(computed("phone", "TRIM(_VALUE)")), null,
                        List.of(new UnpivotItem("home", "home_phone")), null, null, null)),
                null);
        String record = """
                {"id":"1","ssn":"900101","home_phone":"5550100"}""";

        var masked = json.readTree(PipelinePreview.maskPaths(json, record, PipelinePreview.sensitivePaths(s, true)));

        assertThat(masked.at("/id").asText()).isEqualTo("1");
        assertThat(masked.toString()).doesNotContain("900101", "5550100");
    }

    @Test
    void fieldsAnExpressionReadsKeepTheirCaseInAnHttpSourceRecord() throws Exception {
        Stream s = new Stream("customer", null, null, null, List.of(computed("ssn_enc", "TRIM(\"SSN\")")),
                List.of("id"), null, null, null, null, null, null, null, null, null);
        String record = """
                {"SSN":"900101","ssn":"other"}""";

        var masked = json.readTree(PipelinePreview.maskPaths(json, record, PipelinePreview.sensitivePaths(s, false)));

        assertThat(masked.at("/SSN").asText()).isNotEqualTo("900101");
        assertThat(masked.at("/ssn").asText()).isEqualTo("other");
    }

    private static Column computed(String name, String expression) {
        return new Column(name, NeutralType.TEXT, 20, null, null, null, null, ColumnHandling.ENCRYPTED, "key", 1L,
                expression);
    }

    private static Column column(String name, String path, ColumnHandling handling) {
        return new Column(name, NeutralType.TEXT, 20, null, null, path, null, handling, null, null);
    }
}
