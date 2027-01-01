package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ArchiveKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ConstantTable;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.FormatKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.KeyPlacement;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Paging;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.PagingKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordFormat;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StreamFile;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.PipelineView;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a save refuses an HTTP response format the run could not read (CSV with paging or a records path, an unknown
 * character set), a value table with no rows, rows of another width than its columns, or more rows than the limit, and an
 * uploaded file the Pipeline does not hold; a file uploaded to a saved Pipeline is kept as the UTF-8 text of its one entry,
 * the save fills its name, size and sha256 from what was uploaded, and an upload that cannot be read is refused.
 * Rule: DP-C3, DP-I27
 */
class PipelineStoredSourceSaveChecksTest extends PipelineServiceTestBase {

    @Autowired PipelineFileStore files;

    private static final List<Column> COLUMNS = List.of(Column.of("code", NeutralType.TEXT, 20, null, null, null, null));

    private PipelineSaveRequest request(String name, PipelineSourceKind kind, HttpSource http, Stream s) {
        return new PipelineSaveRequest(name, kind, targetId, null, "0 0 2 * * *", false,
                new PipelineDefinition(http, null, List.of(s)), null, null, null, null, null);
    }

    private static Stream stream(StreamFile file, ConstantTable constants) {
        return new Stream("origin_rows", SyncMode.FULL_REFRESH_OVERWRITE, null, null, COLUMNS, null, null, null, null,
                null, null, null, null, null, null, null, null, null, file, constants);
    }

    private static ConstantTable table(int rows, int width) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < rows; i++) out.add(Arrays.asList(new String[width]));
        return new ConstantTable(List.of("code", "name"), out);
    }

    @Test
    void aValueTableWithRowsOfItsWidthSavesAndOneWithoutOrOverTheLimitIsRefused() {
        String admin = systemAdmin();
        actAs(admin);
        assertThatCode(() -> service.save(admin, null, request("tbl_ok", PipelineSourceKind.TABLE, null,
                stream(null, new ConstantTable(List.of("code", "name"), List.of(List.of("a", "b"))))))).doesNotThrowAnyException();

        assertThatThrownBy(() -> service.save(admin, null, request("tbl_empty", PipelineSourceKind.TABLE, null,
                stream(null, table(0, 2))))).isInstanceOf(BusinessException.class).hasMessageContaining("값 표에 줄이 없습니다");
        assertThatThrownBy(() -> service.save(admin, null, request("tbl_width", PipelineSourceKind.TABLE, null,
                stream(null, table(2, 1))))).isInstanceOf(BusinessException.class).hasMessageContaining("값 수가 칸 수");
        assertThatThrownBy(() -> service.save(admin, null, request("tbl_big", PipelineSourceKind.TABLE, null,
                stream(null, table(PipelineService.CONSTANT_MAX_ROWS + 1, 2)))))
                .isInstanceOf(BusinessException.class).hasMessageContaining(PipelineService.CONSTANT_MAX_ROWS + "줄까지");
    }

    @Test
    void anHttpResponseFormatTheRunCouldNotReadIsRefused() {
        String admin = systemAdmin();
        actAs(admin);
        RecordFormat csv = new RecordFormat(FormatKind.CSV, null, null, null, null, null, null);
        Paging paged = new Paging(PagingKind.PAGE, "page", 1, "size", 10, null, null);

        assertThatCode(() -> service.save(admin, null, request("http_csv", PipelineSourceKind.HTTP,
                http(csv, null, null), stream(null, null)))).doesNotThrowAnyException();
        assertThatThrownBy(() -> service.save(admin, null, request("http_csv_paged", PipelineSourceKind.HTTP,
                http(csv, null, paged), stream(null, null)))).isInstanceOf(BusinessException.class)
                .hasMessageContaining("쪽을 넘기지");
        assertThatThrownBy(() -> service.save(admin, null, request("http_csv_path", PipelineSourceKind.HTTP,
                http(csv, "items", null), stream(null, null)))).isInstanceOf(BusinessException.class)
                .hasMessageContaining("레코드 경로가 없습니다");
        assertThatThrownBy(() -> service.save(admin, null, request("http_charset", PipelineSourceKind.HTTP,
                http(new RecordFormat(FormatKind.XML, null, null, "NO-SUCH-SET", null, ArchiveKind.ZIP, null), "a.b", null),
                stream(null, null)))).isInstanceOf(BusinessException.class).hasMessageContaining("NO-SUCH-SET");
    }

    @Test
    void anUploadedFileIsKeptAsTextOfItsEntryAndTheSaveFillsItsFactsFromIt() throws IOException {
        String admin = systemAdmin();
        actAs(admin);
        PipelineView created = service.save(admin, null, request("file_pl", PipelineSourceKind.FILE, null,
                stream(null, null)));
        Long id = created.id();

        PipelineFileStore.Meta meta = service.uploadFile(admin, id, "dir/rows.csv.gz", gzip("code\n가\n"), null, null, null);
        assertThat(files.read(id, meta.fileId())).isEqualTo("code\n가\n");
        assertThat(meta.name()).isEqualTo("rows.csv.gz");

        StreamFile forged = new StreamFile(meta.fileId(), "forged.csv", 1L, "forged",
                new RecordFormat(FormatKind.CSV, null, null, null, null, null, null), null);
        PipelineView saved = service.save(admin, id, request("file_pl", PipelineSourceKind.FILE, null,
                stream(forged, null)));
        StreamFile kept = saved.definition().streamsOrEmpty().get(0).file();
        assertThat(kept.name()).isEqualTo("rows.csv.gz");
        assertThat(kept.sha256()).isEqualTo(meta.sha256()).isNotEqualTo("forged");
        assertThat(kept.bytes()).isEqualTo(meta.bytes());

        StreamFile elsewhere = new StreamFile("nosuchfile", null, null, null,
                new RecordFormat(FormatKind.CSV, null, null, null, null, null, null), null);
        assertThatThrownBy(() -> service.save(admin, id, request("file_pl", PipelineSourceKind.FILE, null,
                stream(elsewhere, null)))).isInstanceOf(BusinessException.class).hasMessageContaining("이 Pipeline 에 없습니다");
        assertThatThrownBy(() -> service.save(admin, null, request("file_new", PipelineSourceKind.FILE, null,
                stream(forged, null)))).isInstanceOf(BusinessException.class).hasMessageContaining("먼저 저장");
        StreamFile xmlNoPath = new StreamFile(meta.fileId(), null, null, null,
                new RecordFormat(FormatKind.XML, null, null, null, null, null, null), null);
        assertThatThrownBy(() -> service.save(admin, id, request("file_pl", PipelineSourceKind.FILE, null,
                stream(xmlNoPath, null)))).isInstanceOf(BusinessException.class).hasMessageContaining("recordsPath");
    }

    @Test
    void anUploadThatCannotBeReadIsRefusedAndKeepsNothing() {
        String admin = systemAdmin();
        actAs(admin);
        Long id = service.save(admin, null, request("file_bad", PipelineSourceKind.FILE, null, stream(null, null))).id();

        assertThatThrownBy(() -> service.uploadFile(admin, id, "x.csv", new byte[0], null, null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("비었습니다");
        assertThatThrownBy(() -> service.uploadFile(admin, id, "x.csv", new byte[]{(byte) 0xB0, (byte) 0xA1, 0x0A}, null,
                null, null)).isInstanceOf(BusinessException.class).hasMessageContaining("글자 집합");
        assertThatThrownBy(() -> service.uploadFile(admin, id, "x.csv", "a".getBytes(StandardCharsets.UTF_8), null,
                "NO-SUCH-SET", null)).isInstanceOf(BusinessException.class).hasMessageContaining("NO-SUCH-SET");
        // 첫 글자가 PK 인 CSV 는 ZIP 이 아니다 — 압축은 머리의 표지(PK\u0003\u0004)로 가린다.
        assertThat(files.read(id, service.uploadFile(admin, id, "pk.csv", "PK,name\n1,a\n".getBytes(StandardCharsets.UTF_8),
                null, null, null).fileId())).isEqualTo("PK,name\n1,a\n");
        // 한 가지 글자 집합으로 읽을 수 없으면 정한 다른 것으로 읽는다.
        assertThat(files.read(id, service.uploadFile(admin, id, "x.csv", new byte[]{(byte) 0xB0, (byte) 0xA1, 0x0A}, null,
                "UTF-8", "CP949").fileId())).isEqualTo("가\n");
    }

    private static HttpSource http(RecordFormat format, String recordsPath, Paging paging) {
        return new HttpSource("GET", "https://api.example.com/rows", null, null, null, KeyPlacement.NONE, null, null,
                recordsPath, paging, null, format);
    }

    private static byte[] gzip(String body) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(body.getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }
}
