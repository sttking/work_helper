package com.daquv.quvi.service.nl2sql;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.nl2sql.Nl2sqlSqlItem;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.service.sql.TableExportWriter;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.util.ContentDispositions;

/**
 * 응답 항목 하나의 행 전부를 파일로 — REST 경로와 결과 파일 링크가 같은 파일을 낸다.
 *
 * <p>계약: 권한·존재 검사와 경로 판정은 이 method 안에서, 스트림을 열기 전에 끝난다 — 연 뒤의 예외는 상태 코드로 못
 * 돌려준다. 그래서 요청 thread 에서 부른다.
 *
 * <p>조회 목적의 산출물 관문이 이 class 의 파일 method 모두에 선다 — REST·결과 파일 링크·알림 응답 화면이 이들을 지난다.
 * 대화의 파일 도구(SaveResultToFile·WriteFile)가 결과의 행을 파일로 쓰는 길은 이들을 지나지 않고, 데이터 표면이 그 행을 한 번에
 * 읽을 때({@link Nl2sqlResultRowsService#leadingRows(String, int, int, Runnable)}) 같은 관문을 지난다.
 */
@Service
public class Nl2sqlRowsFileService {

    public static final String CSV = "csv";
    public static final String XLSX = "xlsx";

    private final Nl2sqlResultRowsService nl2sqlResultRowsService;
    private final InquiryPurposeGate inquiryPurposeGate;

    @Autowired
    public Nl2sqlRowsFileService(Nl2sqlResultRowsService nl2sqlResultRowsService,
                                 InquiryPurposeGate inquiryPurposeGate) {
        this.nl2sqlResultRowsService = nl2sqlResultRowsService;
        this.inquiryPurposeGate = inquiryPurposeGate;
    }

    public Nl2sqlRowsFileService(Nl2sqlResultRowsService nl2sqlResultRowsService) {
        this(nl2sqlResultRowsService, InquiryPurposeGate.OPEN);
    }

    public record RowsFile(MediaType contentType, String filename, StreamingResponseBody body) {

        public ResponseEntity<StreamingResponseBody> response() {
            return ResponseEntity.ok()
                    .contentType(contentType)
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDispositions.attachment(filename))
                    .body(body);
        }
    }

    /** @param format {@link #CSV} 또는 {@link #XLSX} */
    public RowsFile file(String workflowId, int index, String format) {
        Nl2sqlResultRowsService.RowStream rows = nl2sqlResultRowsService.allRows(workflowId, index,
                () -> admitOutput(workflowId, index, format));
        return of(rows, workflowId, index, format);
    }

    /**
     * 질문한 사람이 채팅 화면에서 받는 파일 — {@link Nl2sqlResultRowsService#allRowsForAsker} 와 같이 그 사람의 Permit 를 본다.
     *
     * @param format {@link #CSV} 또는 {@link #XLSX}
     */
    public RowsFile fileForAsker(String workflowId, int index, String format) {
        Nl2sqlResultRowsService.RowStream rows = nl2sqlResultRowsService.allRowsForAsker(workflowId, index,
                () -> admitOutput(workflowId, index, format));
        return of(rows, workflowId, index, format);
    }

    /**
     * 결과 파일 링크가 여는 파일 — 같은 파일을 여는 사람의 권한으로 준다({@link Nl2sqlResultRowsService#allRowsAsViewer}).
     *
     * @param format {@link #CSV} 또는 {@link #XLSX}
     */
    public RowsFile fileAsViewer(String workflowId, int index, String format) {
        Nl2sqlResultRowsService.RowStream rows = nl2sqlResultRowsService.allRowsAsViewer(workflowId, index,
                () -> admitOutput(workflowId, index, format));
        return of(rows, workflowId, index, format);
    }

    /**
     * 질문한 사람이 자기 화면에서 연 결과 파일 링크({@link Nl2sqlResultRowsService#allRowsForAskerAsViewer}).
     *
     * @param format {@link #CSV} 또는 {@link #XLSX}
     */
    public RowsFile fileForAskerAsViewer(String workflowId, int index, String format) {
        Nl2sqlResultRowsService.RowStream rows = nl2sqlResultRowsService.allRowsForAskerAsViewer(workflowId, index,
                () -> admitOutput(workflowId, index, format));
        return of(rows, workflowId, index, format);
    }

    // 권한·존재 검사가 끝난 뒤, Permit 를 쓴 줄을 남기기 전에 본다(행 쪽이 부른다) — 받지 못할 요청이 조회 한 줄로, 거절한 내려받기가
    // Permit 를 쓴 줄로 남지 않게. 신원이 없는 호출에는 고를 사람이 없어 보지 않는다.
    private void admitOutput(String workflowId, int index, String format) {
        String me = AuthContext.getCurrentUserIdOrNull();
        if (me != null) {
            inquiryPurposeGate.admitOutput(me, RequestAttributeContext.current(), workflowId, index,
                    XLSX.equals(format) ? XLSX : CSV);
        }
    }

    public boolean openableAsViewer(String workflowId, int index) {
        return nl2sqlResultRowsService.openableAsViewer(workflowId, index);
    }

    private static RowsFile of(Nl2sqlResultRowsService.RowStream rows, String workflowId, int index, String format) {
        return XLSX.equals(format) ? xlsx(rows, workflowId, index) : csv(rows, workflowId, index);
    }

    /**
     * 그 항목의 행 전부를 CSV 로 — 열람자 판정으로 가린다. 행이 첫 page 안에 다 든 항목·다시 돌릴 수 없는 항목은
     * 저장된 결과를, 넘는 항목은 문장을 한 번 다시 실행한 결과(내려받은 때의 행)를 준다.
     */
    private static RowsFile csv(Nl2sqlResultRowsService.RowStream rows, String workflowId, int index) {
        StreamingResponseBody body = out -> {
            Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
            // 엑셀이 UTF-8 로 열게 BOM 을 붙인다.
            writer.write('\uFEFF');
            rows.stream(
                    columns -> write(writer, TableExportWriter.Csv.line(columns.stream()
                            .map(c -> c.label() != null && !c.label().isBlank() ? c.label() : c.name())
                            .toArray())),
                    page -> {
                        for (Object[] row : page) {
                            write(writer, TableExportWriter.Csv.line(row));
                        }
                    });
            writer.flush();
        };
        return new RowsFile(new MediaType("text", "csv", StandardCharsets.UTF_8), workflowId + "-" + index + ".csv",
                body);
    }

    /**
     * CSV 의 xlsx 판 — 같은 행을 같은 판정으로 준다. 시트 행 한도를 넘는 항목은 writer 가 다음 시트로 잇는다.
     */
    private static RowsFile xlsx(Nl2sqlResultRowsService.RowStream rows, String workflowId, int index) {
        StreamingResponseBody body = out -> {
            TableExportWriter writer = TableExportWriter.of("xlsx", workflowId + "-" + index);
            try {
                rows.stream(
                        columns -> feed(writer, xlsxHeader(columns), null),
                        page -> feed(writer, null, page));
                writer.finish(out);
            } catch (RuntimeException | IOException e) {
                writer.discard();
                throw e;
            }
        };
        return new RowsFile(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
                workflowId + "-" + index + ".xlsx", body);
    }

    // 머리글은 CSV 와 같이 라벨이 있으면 라벨 — 값 판정(숫자 셀)은 writer 가 값의 type 으로 하므로 type 은 싣지 않는다.
    private static List<ColumnHeader> xlsxHeader(List<Nl2sqlSqlItem.Column> columns) {
        return columns.stream()
                .map(c -> new ColumnHeader(c.label() != null && !c.label().isBlank() ? c.label() : c.name(), null))
                .collect(Collectors.toList());
    }

    // writer 의 handler 계약은 checked 를 열어 두지만 xlsx 구현은 던지지 않는다 — Consumer 안이라 감싸서 넘긴다.
    private static void feed(TableExportWriter writer, List<ColumnHeader> header, List<Object[]> rows) {
        try {
            if (header != null) {
                writer.onHeader(header);
            }
            if (rows != null) {
                writer.onBatch(rows);
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void write(Writer writer, String text) {
        try {
            writer.write(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
