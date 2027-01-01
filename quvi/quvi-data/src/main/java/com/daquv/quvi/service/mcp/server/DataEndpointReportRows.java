package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.report.ReportDataStorageService;
import com.daquv.quvi.service.report.ReportDatasetMasker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 옮긴 보고서가 마지막으로 보여 주던 행 — 그 dataset 이 된 Data Endpoint 의 첫 남긴 결과가 된다. 소유자의 canonical 스냅샷만 읽고, 그 보고서의
 * 소유자가 endpoint 의 소유자일 때만 준다. 보는 사람 칸·값 칸은 읽지 않는다.
 *
 * <p>계약: 남긴 결과 칸의 {@link #MARK} 표시가 어느 보고서의 어느 dataset 인지 가리킨다. 표시는 옮기는 쪽이 endpoint 와 함께 적고, 처음 읽을
 * 때 이 class 가 행으로 바꾼다. 행은 endpoint 가 내보내는 것과 같이 가장 센 쪽(일반 사용자용)으로 가려 나간다.
 */
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class DataEndpointReportRows {

    /** 남긴 결과 칸이 표시일 때의 키 — 결과의 칸({@code fingerprint}·{@code payload})과 겹치지 않는다. */
    static final String MARK = "seedFrom";

    /**
     * @param columns 표시를 적을 때 그 dataset 이 가졌던 열 이름 — 그 사이 dataset 번호가 다른 열을 가리키게 됐는지 가린다. 모르면 null
     */
    record Source(long reportId, int dataset, List<String> columns) {
    }

    /** @param total 보고서가 저장한 전체 행 수 — {@code rows} 는 그 앞부분일 수 있다. @param writtenAt 모르면 null */
    record Rows(SqlResult rows, long total, Instant writtenAt, List<Map<String, Object>> accessRules,
                List<String> notices) {
    }

    private final ReportRepository reports;
    private final ReportDataStorageService storage;
    private final ReportDatasetMasker masker;
    private final ObjectMapper objectMapper;

    /** 남긴 결과 칸의 글이 표시면 그것이 가리키는 곳. */
    Optional<Source> sourceOf(String kept) {
        JsonNode mark = markOf(kept);
        if (mark == null || !mark.path("reportId").canConvertToLong() || !mark.path("dataset").canConvertToInt()) {
            return Optional.empty();
        }
        List<String> columns = null;
        if (mark.path("columns").isArray()) {
            columns = new ArrayList<>();
            for (JsonNode name : mark.path("columns")) {
                columns.add(name.asText());
            }
        }
        return Optional.of(new Source(mark.path("reportId").asLong(), mark.path("dataset").asInt(), columns));
    }

    /** 남긴 결과 칸의 글이 이 class 가 읽을 표시인가 — 정의를 고치면 이 표시는 버린다. */
    boolean isMark(String kept) {
        return markOf(kept) != null;
    }

    private JsonNode markOf(String kept) {
        if (kept == null || kept.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(kept);
            return node.path(MARK).isObject() ? node.get(MARK) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * @param limit 읽을 앞 행 수 — 보고서가 저장한 행은 다 읽지 않는다
     * @return 읽을 행이 없으면 비어 있다: 그 보고서가 소유자의 것이 아니거나 지워졌거나, 그 dataset 의 저장된 행이 없거나 열이 달라졌다
     */
    Optional<Rows> read(Source source, String owner, int limit) {
        Optional<Report> report = reports.findById(source.reportId());
        if (report.isEmpty() || !owner.equals(report.get().getUserId())) {
            return Optional.empty();
        }
        ReportDatasetPageDto page = storage.getDatasetPage(source.reportId(), source.dataset(), 0, limit);
        if (page.getTotalRows() <= 0 || page.getRows() == null || page.getRows().isEmpty()) {
            return Optional.empty();
        }
        if (source.columns() != null
                && !source.columns().equals(page.getColumns().stream().map(ColumnHeader::name).toList())) {
            return Optional.empty();
        }
        ReportDatasetPageDto masked = masker.forViewer(page, false);
        return Optional.of(new Rows(new SqlResult(masked.getColumns(), masked.getRows()), masked.getTotalRows(),
                storage.snapshotWrittenAt(source.reportId()), masked.getAccessRules(),
                storage.readOwnerNotices(source.reportId())));
    }
}
