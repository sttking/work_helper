package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ConstantTable;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.FormatKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordFormat;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StreamFile;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * invariant — a Stream of a Pipeline whose source is an uploaded file or a value table loads the same way an HTTP Stream
 * does: the file is read from the text it was kept as (CSV lines or XML records), the table from the definition, both are
 * kept as raw pages of JSON records, and a replay loads the same rows from that raw without opening the file again. A file
 * that is gone fails the Stream instead of loading an empty table.
 * Rule: DP-I27
 */
class PipelineStoredSourceRunTest {

    private static final Long PIPELINE = 10L;

    private final PipelineRunHarness h = new PipelineRunHarness();
    private final Map<String, String> files = new HashMap<>();
    private final PipelineFileStore store;

    PipelineStoredSourceRunTest() throws SQLException {
        TextStoreService text = mock(TextStoreService.class);
        doAnswer(inv -> files.put(inv.getArgument(1) + "|" + inv.getArgument(2), inv.<String>getArgument(3)))
                .when(text).write(any(TextStoreEntityType.class), anyString(), anyString(), any());
        when(text.read(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(inv -> files.get(inv.getArgument(1) + "|" + inv.getArgument(2)));
        StoredValueCipher cipher = mock(StoredValueCipher.class);
        when(cipher.seal(any())).thenAnswer(inv -> inv.getArgument(0));
        when(cipher.open(any())).thenAnswer(inv -> inv.getArgument(0));
        store = new PipelineFileStore(text, cipher, PipelineRunHarness.JSON);
        h.runner.setStoredSources(new StoredSources(store));
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    private static List<Column> columns() {
        return List.of(Column.of("code", NeutralType.TEXT, 10, null, null, null, null),
                Column.of("qty", NeutralType.INTEGER, null, null, null, null, null));
    }

    private static PipelineDefinition definition(Stream s) {
        return new PipelineDefinition(null, null, List.of(s));
    }

    private static Stream withFile(StreamFile file) {
        return PipelineRunHarness.stream("origin", SyncMode.FULL_REFRESH_OVERWRITE, columns(), null, null).withFile(file);
    }

    @Test
    void aValueTableLoadsItsRowsWithNullsAndAReplayLoadsThemFromRaw() throws SQLException {
        h.pipeline.setSourceKind(PipelineSourceKind.TABLE);
        Stream base = PipelineRunHarness.stream("region", SyncMode.FULL_REFRESH_OVERWRITE, columns(), null, null);
        Stream s = new Stream(base.table(), base.syncMode(), null, null, base.columns(), null, null, null, null, null,
                null, null, null, null, null, null, null, null, null,
                new ConstantTable(List.of("code", "qty"), List.of(List.of("a", "1"), java.util.Arrays.asList("b", null))));

        PipelineRun run = h.run(definition(s));
        assertThat(run.getState()).as(run.getFailureReason()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code || ':' || COALESCE(CAST(qty AS VARCHAR), 'null') FROM demo.region ORDER BY code"))
                .containsExactly("a:1", "b:null");

        PipelineRun replay = h.replay(definition(s), run);
        assertThat(replay.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code FROM demo.region ORDER BY code")).containsExactly("a", "b");
    }

    @Test
    void anUploadedCsvLoadsInPagesAndAReplayNeedsNoFile() throws SQLException {
        h.pipeline.setSourceKind(PipelineSourceKind.FILE);
        StringBuilder csv = new StringBuilder("code,qty\n");
        int rows = StoredSources.PAGE_RECORDS * 2 + 5;
        for (int i = 0; i < rows; i++) csv.append("c").append(i).append(',').append(i).append('\n');
        PipelineFileStore.Meta meta = store.write(PIPELINE, "origin.csv", csv.toString(), "user1");
        Stream s = withFile(new StreamFile(meta.fileId(), meta.name(), meta.bytes(), meta.sha256(),
                new RecordFormat(FormatKind.CSV, null, null, null, null, null, null), null));

        PipelineRun run = h.run(definition(s));

        assertThat(run.getState()).as(run.getFailureReason()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT COUNT(*) FROM demo.origin")).containsExactly(String.valueOf(rows));
        assertThat(h.result(run, "origin").getRawPages()).isEqualTo(3);

        files.clear();
        PipelineRun replay = h.replay(definition(s), run);
        assertThat(replay.getState()).as(replay.getFailureReason()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT COUNT(*) FROM demo.origin")).containsExactly(String.valueOf(rows));
    }

    @Test
    void anUploadedXmlLoadsItsRecordElements() throws SQLException {
        h.pipeline.setSourceKind(PipelineSourceKind.FILE);
        PipelineFileStore.Meta meta = store.write(PIPELINE, "corp.xml",
                "<result><list><code>x1</code><qty>7</qty></list><list><code>x2</code><qty>8</qty></list></result>", "user1");
        Stream s = withFile(new StreamFile(meta.fileId(), meta.name(), meta.bytes(), meta.sha256(),
                new RecordFormat(FormatKind.XML, null, null, null, null, null, null), "result.list"));

        PipelineRun run = h.run(definition(s));

        assertThat(run.getState()).as(run.getFailureReason()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code || qty FROM demo.origin ORDER BY code")).containsExactly("x17", "x28");
    }

    @Test
    void aFileThatIsGoneFailsTheStreamAndLoadsNothing() throws SQLException {
        h.pipeline.setSourceKind(PipelineSourceKind.FILE);
        Stream s = withFile(new StreamFile("gone", "origin.csv", 1L, "x",
                new RecordFormat(FormatKind.CSV, null, null, null, null, null, null), null));

        PipelineRun run = h.run(definition(s));

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.result(run, "origin").getFailureReason()).contains("올린 파일");
    }
}
