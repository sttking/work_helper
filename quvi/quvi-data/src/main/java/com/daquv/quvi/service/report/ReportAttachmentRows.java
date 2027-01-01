package com.daquv.quvi.service.report;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 대화 첨부 표에서 온 보고서 데이터셋의 행. 첨부 표는 session 이 끝나면 사라져 보고서가 그 SQL 을 다시 돌릴
 * 곳이 없다 — 그래서 그 SQL 이 처음 돈 chat turn 에 남은 행을 쓴다. turn 결과는 session 과 무관하게 남으므로
 * 생성·수정·저장·갱신·공유 열람 어디서 불러도 같은 행이 나온다.
 *
 * <p>첨부 표를 읽는 SQL 은 이제 없다 — SQL 에이전트가 첨부를 보지 않는다. 첨부 표시는 그 전의 turn 에만 남아
 * 있어 이 판정은 그 turn 에서 온 데이터셋에만 참이 된다. 그런 데이터셋이 보고서에 남아 있는 동안은 지우지 않는다.
 *
 * <p>판정은 언제나 출처 turn 에서 다시 한다. 화면이 싣는 {@link DatasetInfo#getFromAttachment()} 를 믿으면
 * 공유 보고서가 여는 사람 권한 재실행 대신 소유자의 행을 내주는 통로가 된다.
 */
@Component
@RequiredArgsConstructor
public class ReportAttachmentRows {

    private final Nl2sqlResultStorageService resultStorage;

    /**
     * 이 데이터셋이 첨부 표 행이면 그 행과 turn 이 남긴 Masking 판정. empty 면 호출자는 평소대로 SQL 을
     * 실행한다. 예외면 판정하지 못한 것이다 — 이때 SQL 을 실행하면 안 된다.
     *
     * @param ownerUserId 보고서 소유자. 여는 사람이 아니다 — 출처 turn 은 소유자의 것이다
     */
    public Optional<FederationQueryExecutor.ShapedExecution> executionFor(DatasetInfo ds, String ownerUserId) {
        if (!isAttachment(ds, ownerUserId)) {
            return Optional.empty();
        }
        String workflowId = ds.getSourceWorkflowId();
        int index = ds.getSourceIndex();
        SqlResult rows = resultStorage.readAllRows(workflowId, index);
        return Optional.of(new FederationQueryExecutor.ShapedExecution(rows, false, Set.of(),
                resultStorage.readDisplayPlan(workflowId, index, true),
                resultStorage.readDisplayPlan(workflowId, index, false)));
    }

    /**
     * 출처 turn 이 {@code ownerUserId} 의 것이고, 그 항목이 첨부 표만 읽었고, 데이터셋 SQL 이 그 항목의
     * 문장 그대로인가.
     *
     * <p>함정: 문장 대조를 빼면 깨진다. chip SQL 을 고쳐도 출처 좌표는 그대로 남아서, 좌표만 보면 고친 SQL
     * 대신 옛 첨부 행이 조용히 나간다.
     *
     * <p>계약: 출처 turn 을 읽지 못하면 예외다 — {@code false} 는 "첨부가 아니다" 로만 쓴다. 판정 실패를
     * {@code false} 로 접으면 호출자가 첨부 표 SQL 을 고객 DB 로 돌리거나 첨부 표시를 지운 채 저장한다.
     */
    public boolean isAttachment(DatasetInfo ds, String ownerUserId) {
        if (ds == null || ds.getSourceWorkflowId() == null || ds.getSourceWorkflowId().isBlank()
                || ds.getSourceIndex() == null) {
            return false;
        }
        String workflowId = ds.getSourceWorkflowId();
        int index = ds.getSourceIndex();
        // 대부분의 데이터셋은 DB 항목이라 여기서 끝난다 — 소유·문장 조회는 첨부 항목에만 치른다.
        Nl2sqlResultStorageService.ItemMeta meta = resultStorage.readItemMeta(workflowId, index);
        if (meta == null || !meta.attachment() || meta.errorCode() != null) {
            return false;
        }
        if (!resultStorage.isOwnedBy(workflowId, ownerUserId)) {
            return false;
        }
        String target = normalize(ds.getSqlQuery());
        return !target.isEmpty()
                && (target.equals(normalize(resultStorage.readExecutableSql(workflowId, index)))
                || target.equals(normalize(resultStorage.readCanonicalSql(workflowId, index)))
                || target.equals(normalize(resultStorage.readGeneratedSql(workflowId, index))));
    }

    // 화면이 든 문장은 포매터를 지난 것이라 줄바꿈·들여쓰기·대소문자가 원문과 다를 수 있다.
    private static String normalize(String sql) {
        if (sql == null) {
            return "";
        }
        String s = sql.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}
