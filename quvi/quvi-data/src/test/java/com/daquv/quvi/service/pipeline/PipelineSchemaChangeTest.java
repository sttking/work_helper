package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Child;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordStep;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SchemaChangePolicy;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.pipeline.PipelineDefinitionStore.ShapeChanges;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — 매핑에 없는 field 는 매핑된 객체나 자식 테이블의 배열 원소 안에 있어도 실리지 않고 Pipeline 에 더해진 것으로 남는다. 한 field 의 값이 모두 칸 type 에 맞지 않거나, DB
 * 원천의 결과가 그 칸을 칸 type 이 담지 못하는 type 으로 주거나, field 가 어느 레코드에도 없으면, 정책이 stop(또는 비었으면)
 * Stream 이 그 field 를 말하며 실패하고, widen 이면 둘을 다 담는 type 으로 넓히거나 null 로 싣는다.
 * Rule: DP-I14
 */
class PipelineSchemaChangeTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 5, null, null, null, null),
            Column.of("qty", NeutralType.INTEGER, null, null, null, null, null));

    private static final RecordStep QTY_IS_ONE = PipelineRecordStepsRunTest.keepKeysWhere(List.of("code"),
            List.of(PipelineRecordStepsRunTest.asc("code")), "qty = 1");

    private static final RecordStep LATEST_BY_T = PipelineRecordStepsRunTest.latest(List.of("code"),
            List.of(PipelineRecordStepsRunTest.desc("t")));

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineSchemaChangeTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void aNewFieldIsNotLoadedAndIsShownAsAdded() throws SQLException {
        PipelineRun run = h.willFetch("{\"code\":\"a\",\"qty\":1,\"phone\":\"010\"}\n")
                .run(PipelineRunHarness.definition(stream(null)));

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT * FROM demo.sales")).containsExactly("a|1");
        assertThat(h.text.get(TextStoreEntityType.PIPELINE_SHAPE + "|10:sales|changes")).contains("phone");
    }

    @Test
    void aNewFieldInsideAMappedObjectIsShownByItsPathAndMaskedInAQuarantinedRecord() throws Exception {
        String record = "{\"code\":\"a\",\"user\":{\"name\":\"n1\",\"ssn\":\"900101\"}}";
        PipelineRun run = h.willFetch(record + "\n").run(PipelineRunHarness.definition(PipelineRunHarness.stream("sales",
                SyncMode.FULL_REFRESH_OVERWRITE, List.of(COLUMNS.get(0), at("user_name", "user.name")), null, null)));

        assertThat(run.getState()).as(String.valueOf(run.getFailureReason())).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code, user_name FROM demo.sales")).containsExactly("a|n1");
        List<String> added = new ObjectMapper().readValue(
                h.text.get(TextStoreEntityType.PIPELINE_SHAPE + "|10:sales|changes"), ShapeChanges.class).addedOrEmpty();
        assertThat(added).containsExactly("user.ssn");
        assertThat(PipelinePreview.maskPaths(new ObjectMapper(), record, added)).contains("n1").doesNotContain("900101");
    }

    @Test
    void aNewFieldInTheElementsOfAChildTablesArrayIsShownAndMaskedInEveryElement() throws Exception {
        Stream s = withLines(List.of(at("sku", "sku")));
        String record = """
                {"code":"a","data":{"lines":[
                  {"sku":"S1","notes":[{"memo":"m1","by":"user1"}]},
                  {"sku":"S2","ssn":"900101","notes":[]}]},"extra":{"x":1}}""";

        List<String> added = added(s, record);

        assertThat(added).containsExactlyInAnyOrder("data.lines[].notes[].by", "data.lines[].ssn", "extra");
        assertThat(PipelinePreview.maskPaths(new ObjectMapper(), record, added)).contains("S1", "S2", "m1")
                .doesNotContain("user1", "900101");
    }

    @Test
    void anAdditionIsNoLongerShownOnceTheSavedMappingReadsIt() {
        List<String> added = List.of("data.lines[].ssn", "data.lines[].card", "extra");

        assertThat(SourceShape.stillAdded(withLines(List.of(at("sku", "sku"), at("ssn", "ssn"))), false, added))
                .containsExactly("data.lines[].card", "extra");
    }

    @Test
    void aColumnThatReadsOnePositionOfAnArrayKnowsThatFieldAtEveryPosition() throws Exception {
        Stream s = PipelineRunHarness.stream("sales", SyncMode.FULL_REFRESH_OVERWRITE,
                List.of(at("card", "pays.0.card"), at("tag", "tags.1")), null, null);

        assertThat(added(s, "{\"pays\":[{\"card\":\"1\"},{\"card\":\"2\",\"cvv\":\"3\"}],\"tags\":[\"t0\",\"t1\",\"t2\"]}"))
                .containsExactly("pays[].cvv");
    }

    @Test
    void aNewFieldBesideTheOneARecordStepReadsIsShown() throws Exception {
        Stream s = PipelineRunHarness.stepped(stream(null), PipelineRecordStepsRunTest.latest(List.of("code"),
                List.of(PipelineRecordStepsRunTest.desc("meta.at"))));

        assertThat(added(s, "{\"code\":\"a\",\"qty\":1,\"meta\":{\"at\":1,\"by\":\"user1\"}}")).containsExactly("meta.by");
    }

    @Test
    void underStopAFieldWhoseEveryValueFailsFailsTheStream() throws SQLException {
        PipelineRun run = h.willFetch("{\"code\":\"a\",\"qty\":\"x1\"}\n{\"code\":\"b\",\"qty\":\"x2\"}\n")
                .run(PipelineRunHarness.definition(stream(null)));

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(run.getFailureReason()).contains("qty");
        assertThat(h.quarantined).isEmpty();
    }

    @Test
    void underWidenTheColumnTakesATypeThatHoldsBoth() throws SQLException {
        PipelineRun run = h.willFetch("{\"code\":\"a\",\"qty\":\"x1\"}\n{\"code\":\"b\",\"qty\":\"x2\"}\n")
                .run(PipelineRunHarness.definition(stream(SchemaChangePolicy.WIDEN)));

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code, qty FROM demo.sales ORDER BY code")).containsExactly("a|x1", "b|x2");
        assertThat(h.text.get(TextStoreEntityType.PIPELINE_SHAPE + "|10:sales|changes")).contains("qty", "TEXT");
    }

    @Test
    void anAbsentFieldStopsUnderStopAndLoadsNullUnderWiden() throws SQLException {
        PipelineRun stopped = h.willFetch("{\"code\":\"a\"}\n").run(PipelineRunHarness.definition(stream(null)));
        PipelineRun widened = h.willFetch("{\"code\":\"a\"}\n")
                .run(PipelineRunHarness.definition(stream(SchemaChangePolicy.WIDEN)));

        assertThat(stopped.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(stopped.getFailureReason()).contains("qty");
        assertThat(widened.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code, qty FROM demo.sales")).containsExactly("a|null");
    }

    @Test
    void aVanishedRowFilterFieldStopsAStreamWithRecordStepsThoughNoRecordReachesThem() throws SQLException {
        String renamed = "{\"code\":\"a\",\"qty\":1,\"used\":\"Y\"}\n";
        PipelineRun stopped = h.willFetch(renamed).run(PipelineRunHarness.definition(filteredAndStepped(null)));
        PipelineRun widened = h.willFetch(renamed)
                .run(PipelineRunHarness.definition(filteredAndStepped(SchemaChangePolicy.WIDEN)));

        assertThat(stopped.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(stopped.getFailureReason()).contains("use_yn");
        assertThat(widened.getState()).as(String.valueOf(widened.getFailureReason())).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code FROM demo.sales")).isEmpty();
    }

    @Test
    void aRowFilterThatLeavesOutEveryRecordIsNotAChangeOfShape() throws SQLException {
        PipelineRun run = h.willFetch("{\"code\":\"a\",\"qty\":1,\"use_yn\":\"N\"}\n")
                .run(PipelineRunHarness.definition(filteredAndStepped(null)));

        assertThat(run.getState()).as(String.valueOf(run.getFailureReason())).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code FROM demo.sales")).isEmpty();
    }

    @Test
    void aVanishedMappedFieldStopsAStreamWhoseRecordStepsLeaveNoRecord() throws SQLException {
        String renamed = "{\"code\":\"a\",\"quantity\":1}\n";
        PipelineRun stopped = h.willFetch(renamed).run(PipelineRunHarness.definition(keptWhereQtyIsOne(null)));
        PipelineRun widened = h.willFetch(renamed)
                .run(PipelineRunHarness.definition(keptWhereQtyIsOne(SchemaChangePolicy.WIDEN)));

        assertThat(stopped.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(stopped.getFailureReason()).contains("qty");
        assertThat(widened.getState()).as(String.valueOf(widened.getFailureReason())).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code FROM demo.sales")).isEmpty();
    }

    @Test
    void aVanishedFieldAColumnExpressionReadsStopsAStreamWhoseRecordStepsLeaveNoRecord() throws SQLException {
        Stream sales = PipelineRunHarness.stepped(PipelineRunHarness.stream("sales", SyncMode.FULL_REFRESH_OVERWRITE,
                List.of(COLUMNS.get(0), new Column("twice", NeutralType.INTEGER, null, null, null, null,
                        null, null, null, null, "qty * 2")), null, null), QTY_IS_ONE);

        PipelineRun run = h.willFetch("{\"code\":\"a\",\"quantity\":1}\n").run(PipelineRunHarness.definition(sales));

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(run.getFailureReason()).contains("qty");
    }

    @Test
    void recordStepsThatLeaveOutEveryRecordAreNotAChangeOfShape() throws SQLException {
        Stream numbered = PipelineRunHarness.stepped(PipelineRunHarness.stream("sales", SyncMode.FULL_REFRESH_OVERWRITE,
                        List.of(COLUMNS.get(0), COLUMNS.get(1),
                                Column.of("ord_no", NeutralType.INTEGER, null, null, null, null, null)), null, null),
                PipelineRecordStepsRunTest.number(List.of("code"), List.of(PipelineRecordStepsRunTest.asc("qty")), "ord_no"),
                QTY_IS_ONE);

        PipelineRun run = h.willFetch("{\"code\":\"a\",\"qty\":2}\n").run(PipelineRunHarness.definition(numbered));

        assertThat(run.getState()).as(String.valueOf(run.getFailureReason())).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code FROM demo.sales")).isEmpty();
    }

    @Test
    void aFieldOnlyAUnitedStreamGivesIsNotAbsentWhenTheStepsLeaveNoRecord() throws SQLException {
        Stream extra = PipelineRunHarness.stream("extra", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null);
        Stream sales = PipelineRunHarness.stepped(stream(null), PipelineRecordStepsRunTest.union("extra"), QTY_IS_ONE);

        PipelineRun run = h.willFetch("{\"code\":\"b\",\"qty\":2}\n").willFetch("{\"code\":\"a\"}\n")
                .run(PipelineRunHarness.definition(extra, sales));

        assertThat(run.getState()).as(String.valueOf(run.getFailureReason())).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code FROM demo.sales")).isEmpty();
    }

    @Test
    void aFieldOnlyTheRecordsTheStepsLeftOutHadIsNotAbsent() throws SQLException {
        PipelineRun run = h.willFetch("{\"code\":\"a\",\"t\":1,\"qty\":1}\n{\"code\":\"a\",\"t\":2}\n")
                .run(PipelineRunHarness.definition(latestWithTwice()));

        assertThat(run.getState()).as(String.valueOf(run.getFailureReason())).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code, qty, twice FROM demo.sales")).containsExactly("a|null|null");
    }

    @Test
    void aFieldNeitherTheFetchedNorTheLeftRecordsHaveStopsAStreamWithRecordSteps() throws SQLException {
        String renamed = "{\"code\":\"a\",\"t\":1,\"quantity\":1}\n{\"code\":\"a\",\"t\":2,\"quantity\":2}\n";
        PipelineRun mapped = h.willFetch(renamed).run(PipelineRunHarness.definition(PipelineRunHarness.stepped(
                stream(null), LATEST_BY_T)));
        PipelineRun computed = h.willFetch(renamed).run(PipelineRunHarness.definition(latestWithTwice()));

        assertThat(mapped.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(mapped.getFailureReason()).contains("칸 'qty'");
        assertThat(computed.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(computed.getFailureReason()).contains("칸 식", "qty");
    }

    @Test
    void underStopAResultColumnTurnedTextFailsTheStreamThoughItsValuesStillConvert() throws SQLException {
        PipelineRun run = h.willFetchWithColumns(List.of(new ColumnHeader("code", ColumnType.VARCHAR),
                        new ColumnHeader("qty", ColumnType.VARCHAR)), "{\"code\":\"a\",\"qty\":\"12\"}\n")
                .run(PipelineRunHarness.definition(stream(null)));

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(run.getFailureReason()).contains("qty", "VARCHAR", "INTEGER");
    }

    @Test
    void underWidenAResultColumnTurnedDecimalWidensInsteadOfQuarantining() throws SQLException {
        PipelineRun run = h.willFetchWithColumns(List.of(new ColumnHeader("code", ColumnType.VARCHAR),
                        new ColumnHeader("qty", ColumnType.DECIMAL, 10, 2)),
                        "{\"code\":\"a\",\"qty\":1.50}\n{\"code\":\"b\",\"qty\":2}\n")
                .run(PipelineRunHarness.definition(stream(SchemaChangePolicy.WIDEN)));

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.quarantined).isEmpty();
        assertThat(h.rows("SELECT code, qty FROM demo.sales ORDER BY code")).containsExactly("a|1.50", "b|2.00");
        assertThat(h.text.get(TextStoreEntityType.PIPELINE_SHAPE + "|10:sales|changes")).contains("qty", "DECIMAL");
    }

    @Test
    void aWholeNumberResultLoadsIntoAnIntegerColumnAsBefore() throws SQLException {
        PipelineRun run = h.willFetchWithColumns(List.of(new ColumnHeader("code", ColumnType.VARCHAR),
                        new ColumnHeader("qty", ColumnType.DECIMAL, 10, 0)), "{\"code\":\"a\",\"qty\":3}\n")
                .run(PipelineRunHarness.definition(stream(null)));

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code, qty FROM demo.sales")).containsExactly("a|3");
    }

    @Test
    void aReplayJudgesTheResultTypesItsRawWasFetchedWith() throws SQLException {
        PipelineRun first = h.willFetchWithColumns(List.of(new ColumnHeader("code", ColumnType.VARCHAR),
                        new ColumnHeader("qty", ColumnType.VARCHAR)), "{\"code\":\"a\",\"qty\":\"12\"}\n")
                .run(PipelineRunHarness.definition(stream(null)));
        PipelineRun replayed = h.replay(PipelineRunHarness.definition(stream(null)), first);

        assertThat(first.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(replayed.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(replayed.getFailureReason()).contains("qty", "VARCHAR");
    }

    @Test
    void underStopTheMappingPreviewProposesForADecimalResultLoadsThoughItsSampleHasFewerDecimals() throws Exception {
        List<ColumnHeader> result = List.of(new ColumnHeader("code", ColumnType.VARCHAR),
                new ColumnHeader("amt", ColumnType.DECIMAL, 15, 2));
        PipelinePreview.Shape preview = new PipelinePreview.Shape(result);
        for (String rec : List.of("{\"code\":\"a\",\"amt\":1000}", "{\"code\":\"b\",\"amt\":1.5}")) {
            preview.walk(new ObjectMapper().readTree(rec), "", null);
        }
        List<Column> mapping = preview.fields().stream()
                .map(f -> Column.of(f.path(), f.type(), f.length(), f.precision(), f.scale(), null, null)).toList();
        PipelineRun run = h.willFetchWithColumns(result, "{\"code\":\"a\",\"amt\":1000}\n{\"code\":\"b\",\"amt\":1.5}\n")
                .run(PipelineRunHarness.definition(PipelineRunHarness.stream("sales",
                        SyncMode.FULL_REFRESH_OVERWRITE, mapping, null, null)));

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code, amt FROM demo.sales ORDER BY code")).containsExactly("a|1000.00", "b|1.50");
    }

    private static Column at(String name, String path) {
        return Column.of(name, NeutralType.TEXT, 20, null, null, path, null);
    }

    // data.lines 를 자식 테이블로, 그 원소의 notes 를 손자 테이블로 싣는다.
    private static Stream withLines(List<Column> lineColumns) {
        return new Stream("sales", SyncMode.FULL_REFRESH_OVERWRITE, null, null, List.of(COLUMNS.get(0)), List.of("code"),
                null, null, null, null, null, null, null, List.of(new Child("data.lines", "sales_line", lineColumns,
                List.of(new Child("notes", "sales_line_note", List.of(at("memo", "memo")), null)))), null);
    }

    private static List<String> added(Stream s, String record) throws Exception {
        ObjectMapper json = new ObjectMapper();
        SourceShape shape = new SourceShape(json, s, s.columnsOrEmpty(), true, null, null,
                RecordStepChecks.fieldsOf(s, false));
        shape.records(List.of(json.readTree(record)));
        return shape.verdict(s.policyOrStop()).added();
    }

    private static Stream keptWhereQtyIsOne(SchemaChangePolicy policy) {
        return PipelineRunHarness.stepped(stream(policy), QTY_IS_ONE);
    }

    // qty 를 그대로 읽는 칸과 칸 식으로 읽는 칸을 함께 둔다.
    private static Stream latestWithTwice() {
        return PipelineRunHarness.stepped(PipelineRunHarness.stream("sales", SyncMode.FULL_REFRESH_OVERWRITE,
                List.of(COLUMNS.get(0), COLUMNS.get(1), new Column("twice", NeutralType.INTEGER, null, null, null, null,
                        null, null, null, null, "qty * 2")), null, null), LATEST_BY_T);
    }

    private static Stream filteredAndStepped(SchemaChangePolicy policy) {
        Stream s = stream(policy);
        return new Stream(s.table(), s.syncMode(), s.http(), s.statement(), s.columns(), s.keyColumns(), s.cursorColumn(),
                s.cursorInitial(), s.dateColumn(), s.schemaChangePolicy(), s.quarantineMaxCount(),
                s.quarantineMaxPercent(), s.rowDropLimitPercent(), s.children(), s.slicing(), s.adoptTable(),
                "use_yn = 'Y'", s.blankTextAsNull(), s.alsoSlicing(), s.file(), s.constants(),
                List.of(PipelineRecordStepsRunTest.latest(List.of("code"),
                        List.of(PipelineRecordStepsRunTest.desc("qty")))));
    }

    private static Stream stream(SchemaChangePolicy policy) {
        return PipelineRunHarness.policy(PipelineRunHarness.stream("sales", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS,
                null, null), policy);
    }
}
