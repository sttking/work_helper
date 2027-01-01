package com.daquv.quvi.service.nl2sql;

import java.io.IOException;
import java.io.Writer;
import java.util.List;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResponse;
import com.daquv.quvi.dto.nl2sql.Nl2sqlSqlItem;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.LargeFieldTruncator;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 응답 항목의 {@code result} 를 채운다 — 항목마다 행 전부 inline 이거나 전부 lazy(행 경로)다. 행이 결과 저장소에
 * 남은 항목에는 inline·lazy 와 무관하게 내려받기 경로를 함께 싣는다.
 *
 * <p>inline 임계는 <b>turn 전체의 행 합</b>과 <b>직렬화한 행의 글자 수 합</b> 둘에 건다. 마지막 항목부터 앞으로 채워
 * 어느 쪽이든 합이 임계를 넘는 항목부터 lazy 다 — 항목마다 걸면 한 응답이 항목 수만큼 커져 전송 상한을 넘고, 행 수만
 * 보면 넓은 행이 상한을 넘는다. 이미 저장소에만 있는(spill) 항목과 행을 저장하지 못한 항목도 행 수를 합에 더한다 —
 * inline 으로 싣지 않거나 lazy 로 물러설 수 없어도 합이 넘으면 그 앞은 lazy 다. 행을 저장하지 못한 항목은 행 경로가
 * 답하지 못하므로 inline 으로 남기되 글자 예산을 먼저 잡고, 그마저 넘으면 실패 항목으로 내보낸다.
 *
 * <p>프로세스 밖으로 나가는 모든 자리가 부른다. {@link Nl2sqlResponse#forDisplay} 가 돌려준 사본에 대고 부른다.
 */
@Component
public class Nl2sqlResultRefBuilder {

    private final DownloadLinkSigner signer;
    // web_quvi 의 바깥 주소 — 내려받기 링크는 사람이 브라우저로 연다.
    private final PublicBaseUrl publicBaseUrl;

    public Nl2sqlResultRefBuilder(DownloadLinkSigner signer, PublicBaseUrl publicBaseUrl) {
        this.signer = signer;
        this.publicBaseUrl = publicBaseUrl;
    }

    /** 행을 저장하지 못했고 글자 예산에도 들지 않는 항목의 code — 행이 남지 않은 것은 quvi 안의 실패다. */
    static final String TOO_LARGE_CODE = "INTERNAL_ERROR";

    @Value("${app.nl2sql.result-inline-threshold-rows:1000}")
    private int thresholdRows;

    @Value("${app.websocket.text-buffer-size:1048576}")
    private int frameSize = 1048576;

    // 기본은 임계를 따른다 — 운영 노브는 임계 하나. result-page-size 는 더 작은 페이지를 원할 때만 둔다.
    @Value("${app.nl2sql.result-page-size:${app.nl2sql.result-inline-threshold-rows:1000}}")
    private int defaultPageSize;

    // 행 경로의 limit 상한이 inline 임계다 — 그보다 큰 pageSize 를 광고하면 약속보다 적게 준다. 기동에서 막는다.
    @PostConstruct
    void checkPageSizeWithinThreshold() {
        if (defaultPageSize > thresholdRows) {
            throw new IllegalStateException("app.nl2sql.result-page-size(" + defaultPageSize
                    + ") 는 app.nl2sql.result-inline-threshold-rows(" + thresholdRows + ") 이하여야 한다");
        }
    }

    public static String rowsPath(String workflowId, int index) {
        return "/workflow/" + workflowId + "/sqls/" + index + "/rows";
    }

    private Nl2sqlSqlItem.Downloads downloads(String workflowId, Nl2sqlSqlItem item) {
        String base = publicBaseUrl.value();
        String rows = rowsPath(workflowId, item.getIndex());
        return new Nl2sqlSqlItem.Downloads(
                new Nl2sqlSqlItem.Files(base + "/files/rows/" + signer.rowsToken(workflowId, item.getIndex(), "csv"),
                        base + "/files/rows/" + signer.rowsToken(workflowId, item.getIndex(), "xlsx")),
                new Nl2sqlSqlItem.Files(rows + ".csv", rows + ".xlsx"));
    }

    public void apply(Nl2sqlResponse response) {
        if (response != null && response.getFiles() != null) {
            String base = publicBaseUrl.value();
            response.setFiles(response.getFiles().stream()
                    .map(f -> new Nl2sqlResponse.MadeFile(f.name(), f.sizeBytes(),
                            base + "/files/workspace/" + signer.workspaceToken(f.userId(), f.sessionId(),
                                    SessionWorkspaceService.OUTPUT_DIR + "/" + f.name()),
                            f.userId(), f.sessionId()))
                    .toList());
        }
        if (response == null || response.getSqls() == null) {
            return;
        }
        List<Nl2sqlSqlItem> items = response.getSqls();
        long chars = inlineCharBudget();
        // 행 경로가 답하지 못하는 항목이 먼저 글자를 잡는다 — 저장된 항목은 lazy 로 물러설 수 있다.
        for (int i = items.size() - 1; i >= 0; i--) {
            Nl2sqlSqlItem item = items.get(i);
            if (!inlineCandidate(item) || item.isRowsStored()) {
                continue;
            }
            long size = serializedChars(item.getCarrier().rows());
            if (size <= chars) {
                chars -= size;
            } else {
                item.setCarrier(null);
                item.setError(new Nl2sqlSqlItem.Error(TOO_LARGE_CODE,
                        "결과(" + item.getRowCount() + "행)가 응답에 싣기에 너무 크고 결과 저장소에도 남지 않아 보낼 수 없습니다."));
            }
        }
        int budget = thresholdRows;
        boolean overflowed = false;
        for (int i = items.size() - 1; i >= 0; i--) {
            Nl2sqlSqlItem item = items.get(i);
            if (!item.isSuccess() || item.getRowCount() == null) {
                item.setResult(null);
                continue;
            }
            String workflowId = item.getWorkflowId() != null ? item.getWorkflowId() : response.getWorkflowId();
            // 소스가 앞 행만 준 항목은 inline 으로 싣지 않는다 — inline 이면 뒤 행을 부를 행 경로가 응답에 없다.
            if (item.isLazy() || item.getCarrier() == null || (item.isMore() && item.isRowsStored())) {
                if (!overflowed && item.getRowCount() <= budget) {
                    budget -= item.getRowCount();
                } else {
                    overflowed = true;
                }
                item.setResult(lazy(workflowId, item));
                continue;
            }
            int rows = item.getCarrier().rowCount();
            if (!item.isRowsStored()) {
                if (!overflowed && rows <= budget) {
                    budget -= rows;
                } else {
                    overflowed = true;
                }
                item.setResult(new Nl2sqlSqlItem.Result(rows, item.getCarrier().rows(), null, null, item.isMore()));
                continue;
            }
            long size = !overflowed && rows <= budget ? serializedChars(item.getCarrier().rows()) : Long.MAX_VALUE;
            if (size <= chars) {
                budget -= rows;
                chars -= size;
                item.setResult(new Nl2sqlSqlItem.Result(rows, item.getCarrier().rows(), null, downloads(workflowId, item)));
            } else {
                overflowed = true;
                item.setResult(lazy(workflowId, item));
            }
        }
    }

    /**
     * 한 응답의 inline 행이 쓸 글자 수 — 발신 절단 목표(frame − 여유)의 절반. 나머지 절반은 행 밖의 본문(답의 글·SQL·분석
     * 근거)과 web_quvi 가 다시 싸는 envelope 몫이다.
     */
    private long inlineCharBudget() {
        return LargeFieldTruncator.frameLimit(frameSize) / 2;
    }

    private static boolean inlineCandidate(Nl2sqlSqlItem item) {
        return item.isSuccess() && item.getRowCount() != null && !item.isLazy() && item.getCarrier() != null
                && !(item.isMore() && item.isRowsStored());
    }

    // wire 와 같은 escaping 으로 센다 — 날짜는 wire 보다 긴 ISO 문자열이라 넉넉한 쪽이다. 세지 못하는 값이면 싣지 않는다.
    private static long serializedChars(List<Object[]> rows) {
        CharCounter counter = new CharCounter();
        try {
            JsonMappers.DATE_AS_STRING.writeValue(counter, rows);
        } catch (IOException e) {
            return Long.MAX_VALUE;
        }
        return counter.count;
    }

    private static final class CharCounter extends Writer {
        private long count;

        @Override
        public void write(char[] buf, int off, int len) {
            count += len;
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    private Nl2sqlSqlItem.Result lazy(String workflowId, Nl2sqlSqlItem item) {
        return new Nl2sqlSqlItem.Result(item.getRowCount(), null,
                new Nl2sqlSqlItem.Ref(rowsPath(workflowId, item.getIndex()), defaultPageSize),
                // 소스가 앞 행만 준 항목의 파일은 받은 행이 전체가 아니라 어느 쪽으로 열어도 거부된다 — 열리지 않을 자리를 싣지 않는다.
                item.isMore() ? null : downloads(workflowId, item), item.isMore());
    }
}
