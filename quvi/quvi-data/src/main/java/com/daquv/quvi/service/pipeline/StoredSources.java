package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.ConstantTable;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordFormat;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StreamFile;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.StringReader;
import java.util.List;

/**
 * 정의 안에서 읽는 원천 — 사람이 올린 파일과 정의에 적은 값 표. 레코드를 2000 개씩 JSON 배열 글로 쪽마다
 * 넘긴다. 받은 쪽은 HTTP 원천의 쪽과 같은 길(원본 보관·모양 읽기·바꾸기)을 지난다.
 */
@Component
@RequiredArgsConstructor
public class StoredSources {

    static final int PAGE_RECORDS = 2000;

    private final PipelineFileStore files;

    /** @return 넘긴 쪽 수. 레코드가 없어도 빈 배열 한 쪽은 넘긴다 */
    public int fetchFile(Long pipelineId, StreamFile file, HttpSourceFetcher.PageSink sink) {
        if (file == null || file.fileId() == null) throw new PipelineRunFailure("Stream 에 올린 파일이 연결되어 있지 않습니다.");
        String text = files.read(pipelineId, file.fileId());
        if (text == null) {
            throw new PipelineRunFailure("올린 파일 " + (file.name() == null ? file.fileId() : file.name())
                    + " 이(가) 없거나 열 수 없습니다 — 다시 올려 정의에 연결하세요.");
        }
        RecordFormat format = file.format() == null ? new RecordFormat(null, null, null, null, null, null, null)
                : file.format();
        switch (format.kindOrJson()) {
            case JSON -> {
                sink.page(1, text);
                return 1;
            }
            case CSV -> {
                Pager pager = new Pager(sink);
                RecordDecoder.csv(text, format, pager::add);
                return pager.finish();
            }
            case XML -> {
                if (file.recordsPath() == null || file.recordsPath().isBlank()) {
                    throw new PipelineRunFailure("XML 파일의 레코드 경로가 없습니다.");
                }
                Pager pager = new Pager(sink);
                RecordDecoder.xml(new StringReader(text), file.recordsPath(), pager::add);
                return pager.finish();
            }
            default -> throw new PipelineRunFailure("알 수 없는 형식입니다.");
        }
    }

    public int fetchConstants(ConstantTable table, HttpSourceFetcher.PageSink sink) {
        if (table == null) throw new PipelineRunFailure("Stream 에 값 표가 없습니다.");
        List<String> columns = table.columnsOrEmpty();
        Pager pager = new Pager(sink);
        for (List<String> row : table.rowsOrEmpty()) {
            ObjectNode record = JsonNodeFactory.instance.objectNode();
            for (int i = 0; i < columns.size(); i++) {
                String v = i < row.size() ? row.get(i) : null;
                if (v == null) record.putNull(columns.get(i));
                else record.put(columns.get(i), v);
            }
            pager.add(record);
        }
        return pager.finish();
    }

    private static final class Pager {
        private final HttpSourceFetcher.PageSink sink;
        private ArrayNode buffer = JsonNodeFactory.instance.arrayNode();
        private int page;

        Pager(HttpSourceFetcher.PageSink sink) {
            this.sink = sink;
        }

        void add(JsonNode record) {
            buffer.add(record);
            if (buffer.size() >= PAGE_RECORDS) flush();
        }

        private void flush() {
            sink.page(++page, buffer.toString());
            buffer = JsonNodeFactory.instance.arrayNode();
        }

        int finish() {
            if (buffer.size() > 0 || page == 0) flush();
            return page;
        }
    }
}
