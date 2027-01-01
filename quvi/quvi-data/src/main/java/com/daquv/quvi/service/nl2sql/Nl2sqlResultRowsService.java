package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.dto.nl2sql.Nl2sqlSqlItem;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.approval.PermitService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService.ItemIndexEntry;
import com.daquv.quvi.service.sql.SqlExecutor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * 한 SQL 항목의 행 — 결과 저장소는 첫 page 만 보관하므로, 창 안이면 저장본을, 창 밖이면 그 항목의 문장을 다시
 * 읽어 준다. 다시 돌릴 수 없는 항목(첨부·조립)은 행을 전부 보관하므로 늘 저장본이다.
 *
 * <p>transaction 을 걸지 않는다 — 다시 읽기는 원격 DB 를 오래 붙잡을 수 있고, 그동안 quvi DB 연결을 쥐고 있지 않게.
 */
@Service
@RequiredArgsConstructor
public class Nl2sqlResultRowsService {

    private static final String CHANNEL_TABLE_PAGE = "table-page";
    private static final String CHANNEL_DOWNLOAD = "download";
    private static final Runnable NO_ADMISSION = () -> { };

    private final Nl2sqlResultStorageService storage;
    private final UniverseService universeService;
    private final DbBrowseService dbBrowseService;
    private final PermitService permits;

    /** 행 경로 한 page — 소유자 또는 운영자. 행은 열람자 판정으로 가린다. */
    public Nl2sqlResultPageDto page(String workflowId, int index, int offset, int limit) {
        return page(workflowId, index, offset, limit, false);
    }

    /**
     * 질문한 사람이 채팅 화면에서 여는 표 page — 그 사람의 Permit 가 그 결과에 쥐어져 있으면 Hide from users·Hide on screens
     * 컬럼을 원본으로 낸다. 그 밖의 호출({@link #page} 들)은 Permit 를 보지 않는다.
     */
    public Nl2sqlResultPageDto pageForAsker(String workflowId, int index, int offset, int limit) {
        return page(workflowId, index, offset, limit, true);
    }

    private Nl2sqlResultPageDto page(String workflowId, int index, int offset, int limit, boolean asker) {
        storage.verifyRowsAccess(workflowId, index);
        Optional<Long> permit = asker ? liftingPermit(workflowId, index) : Optional.empty();
        Nl2sqlResultPageDto page = pageOf(workflowId, index, offset, limit, permit.isPresent());
        // 한 page 가 한 번의 열람이다 — 어느 행이 가리지 않은 채 나갔는지가 감사가 묻는 것이라 page 마다 한 줄이다.
        permit.ifPresent(id -> permits.recordUse(id, AuthContext.getCurrentUserId(), workflowId, index,
                CHANNEL_TABLE_PAGE));
        return page;
    }

    private Nl2sqlResultPageDto pageOf(String workflowId, int index, int offset, int limit, boolean lifted) {
        ItemIndexEntry entry = entryOf(workflowId, index);
        int safeOffset = Math.max(0, offset);
        int safeLimit = storage.pageLimit(limit);
        if (!beyondWindow(workflowId, index, entry, (long) safeOffset + safeLimit)) {
            return lifted ? storage.getPageLifted(workflowId, index, safeOffset, safeLimit)
                    : storage.getPage(workflowId, index, safeOffset, safeLimit);
        }
        // 창이 첫 page 보다 짧아도(소스가 앞 행만 줬거나 임계를 올리기 전에 저장했다) 첫 page 는 답 시점의 행이다 —
        // 창 끝에서 짧은 page 로 끊고 hasMore 로 잇는다. 첫 page 가 아니면서 창을 넘는 구간은 한 행만 넘어도
        // 짧게 끊지 않고 그 구간을 통째로 다시 읽는다.
        int window = window(workflowId, index);
        if (safeOffset == 0 && window > 0) {
            return lifted ? storage.getPageLifted(workflowId, index, 0, window)
                    : storage.getPage(workflowId, index, 0, window);
        }
        List<Object[]> rows = new ArrayList<>(safeLimit);
        String sql = storage.readCanonicalSql(workflowId, index);
        DbBrowseService.StoredStatement statement = lifted
                ? dbBrowseService.prepareLiftedStoredStatement(connectionOf(entry), AuthContext.getCurrentUserId(), sql)
                : dbBrowseService.prepareStoredStatement(connectionOf(entry), AuthContext.getCurrentUserId(), sql,
                        null, true);
        boolean more = statement.read(safeOffset, safeLimit, collect(rows));
        return withAccess(storage.rereadPage(workflowId, index, safeOffset, safeLimit, rows, more), statement);
    }

    /**
     * data 표면의 행 page — 물은 사람이면 {@link #page} 와 같고, 다른 사람이면 {@link #allRowsAsViewer} 와 같은 규칙으로 창 안이라도
     * 문장을 그 사람의 신원으로 다시 읽는다. 역할로 넓히지 않는다 — 운영자에게도 저장본은 물은 사람의 Access Rule 로 거른 행이다.
     * 다시 읽은 page 의 {@code rowCount} 는 없다: 그 항목의 행 수는 물은 사람의 결과다.
     */
    public Nl2sqlResultPageDto pageAsViewer(String workflowId, int index, int offset, int limit) {
        String me = AuthContext.getCurrentUserId();
        if (storage.isOwnedBy(workflowId, me)) {
            return page(workflowId, index, offset, limit);
        }
        ItemIndexEntry entry = rereadableBy(workflowId, index, me);
        return rereadAsViewer(workflowId, index, entry, me, Math.max(0, offset), storage.pageLimit(limit));
    }

    /** {@link #leadingRows(String, int, int, Runnable)} 의 data 표면 판 — 누구의 행인지는 {@link #pageAsViewer} 와 같다. */
    public Nl2sqlResultPageDto leadingRowsAsViewer(String workflowId, int index, int limit, Runnable admit) {
        String me = AuthContext.getCurrentUserId();
        if (storage.isOwnedBy(workflowId, me)) {
            return leadingRows(workflowId, index, limit, admit);
        }
        ItemIndexEntry entry = rereadableBy(workflowId, index, me);
        admit.run();
        return rereadAsViewer(workflowId, index, entry, me, 0, Math.max(1, limit));
    }

    private Nl2sqlResultPageDto rereadAsViewer(String workflowId, int index, ItemIndexEntry entry, String userId,
                                               int offset, int limit) {
        List<Object[]> rows = new ArrayList<>();
        DbBrowseService.StoredStatement statement = dbBrowseService.prepareStoredStatement(connectionOf(entry), userId,
                storage.readCanonicalSql(workflowId, index), null, true);
        boolean more = statement.read(offset, limit, collect(rows));
        Nl2sqlResultPageDto page = withAccess(storage.rereadPage(workflowId, index, offset, limit, rows, more),
                statement);
        // 이 사람의 결과가 몇 행인지는 끝까지 읽어야 안다 — 물은 사람의 행 수를 실으면 남의 결과 크기가 나가고 틀리기도 하다.
        page.setRowCount(null);
        return page;
    }

    /**
     * 그 항목의 앞 {@code limit} 행을 한 시점의 행으로 — page 상한에 깎이지 않는다. 행은 {@link #page} 처럼 가린다.
     * 창 안이면 저장본을, 창을 넘으면 문장을 <b>한 번</b> 다시 읽는다 — page 를 이어 붙이면 page 마다 문장이 다시 돌고
     * ({@code ORDER BY} 없는 문장은 page 사이에 행이 겹치거나 빠진다), 원격 DB 의 일이 행 수의 제곱으로 는다.
     */
    public Nl2sqlResultPageDto leadingRows(String workflowId, int index, int limit) {
        return leadingRows(workflowId, index, limit, NO_ADMISSION);
    }

    /**
     * @param admit 권한·존재 검사가 끝난 뒤, 행을 읽기 전에 돈다 — 던지면 행을 읽지 않는다. 읽은 행이 파일이 되는 쪽의 관문(조회
     *              목적)이 여기 선다
     */
    public Nl2sqlResultPageDto leadingRows(String workflowId, int index, int limit, Runnable admit) {
        storage.verifyRowsAccess(workflowId, index);
        ItemIndexEntry entry = entryOf(workflowId, index);
        admit.run();
        int safeLimit = Math.max(1, limit);
        if (beyondWindow(workflowId, index, entry, safeLimit)) {
            List<Object[]> rows = new ArrayList<>();
            DbBrowseService.StoredStatement statement = dbBrowseService.prepareStoredStatement(connectionOf(entry),
                    AuthContext.getCurrentUserId(), storage.readCanonicalSql(workflowId, index), null, true);
            boolean more = statement.read(0, safeLimit, collect(rows));
            return withAccess(storage.rereadPage(workflowId, index, 0, safeLimit, rows, more), statement);
        }
        Nl2sqlResultPageDto first = null;
        boolean more = false;
        List<Object[]> rows = new ArrayList<>();
        while (rows.size() < safeLimit) {
            Nl2sqlResultPageDto page = storage.getPage(workflowId, index, rows.size(), safeLimit - rows.size());
            if (first == null) {
                first = page;
            }
            more = page.isHasMore();
            List<Object[]> pageRows = page.getRows() == null ? List.of() : page.getRows();
            rows.addAll(pageRows);
            if (pageRows.size() < page.getLimit()) {
                break;
            }
        }
        first.setLimit(safeLimit);
        first.setRows(rows);
        // 첫 page 의 hasMore 는 이어 읽은 page 가 있었다는 뜻일 뿐이다 — 붙인 행 뒤에 더 있는지는 마지막 page 가 안다.
        first.setHasMore(more);
        return first;
    }

    /** 흘리는 쪽 — 호출 thread 가 아닌 곳에서 돌 수 있다. */
    public interface RowStream {
        void stream(Consumer<List<Nl2sqlSqlItem.Column>> header, Consumer<List<Object[]>> sink);
    }

    /**
     * 그 항목의 행 전부 — 내려받기용. 권한 검사와 경로 판정은 <b>요청 thread 에서</b> 끝낸다(스트림을 연 뒤의 예외는
     * 상태 코드로 못 돌려준다). 창을 넘는 항목은 문장을 한 번 다시 실행해 전부 흘린다 — page 를 이어 붙이지 않는다.
     *
     * @throws BusinessException 소스가 앞 행만 준 항목 — 받은 행은 전체가 아니다. 흘리기 전에 던진다
     */
    public RowStream allRows(String workflowId, int index) {
        return allRows(workflowId, index, NO_ADMISSION);
    }

    /** @param admit {@link #allRowsForAsker(String, int, Runnable)} 와 같다 */
    public RowStream allRows(String workflowId, int index, Runnable admit) {
        return allRows(workflowId, index, false, admit);
    }

    /**
     * 질문한 사람이 채팅 화면에서 받는 행 전부 — {@link #pageForAsker} 와 같이 그 사람의 Permit 가 쥐어져 있으면 Hide from
     * users·Hide on screens 컬럼을 원본으로 낸다. 쓴 일은 요청 thread 에서, 흘리기 전에 한 줄 남긴다. 그 밖의 호출({@link #allRows}
     * 들)은 질문한 사람의 신원으로 와도 Permit 를 보지 않는다.
     */
    public RowStream allRowsForAsker(String workflowId, int index) {
        return allRowsForAsker(workflowId, index, NO_ADMISSION);
    }

    /**
     * @param admit 권한·존재 검사가 끝난 뒤, 문장을 다시 돌리기 전에 요청 thread 에서 돈다 — 던지면 원격 DB 에 아무것도 돌지 않고
     *              행도 쓴 일의 줄도 나가지 않는다. 받은 내려받기를 따로 남기는 관문(조회 목적)이 여기 선다
     */
    public RowStream allRowsForAsker(String workflowId, int index, Runnable admit) {
        return allRows(workflowId, index, true, admit);
    }

    private RowStream allRows(String workflowId, int index, boolean asker, Runnable admit) {
        storage.verifyRowsAccess(workflowId, index);
        boolean operator = MaskingViewer.currentIsOperator();
        ItemIndexEntry entry = entryOf(workflowId, index);
        // 저장본·다시 읽기를 가르기 전에 거부한다 — 다시 돌릴 수 없는 항목은 저장본으로 가서 받은 행을 전체처럼 쓴다.
        requireNotSourceCut(entry);
        Optional<Long> permit = asker ? liftingPermit(workflowId, index) : Optional.empty();
        boolean lifted = permit.isPresent();
        // 관문은 다시 읽기 전에 — 다시 읽기는 결과 행 상한을 세느라 문장을 원격 DB 에서 끝까지 돌린다. 거절할 내려받기에 그 일을 치르게
        // 하지 않는다. 관문이 거절한 내려받기가 Permit 를 쓴 줄로 남으면 감사가 일어나지 않은 해제를 쫓는다 — 쓴 일은 관문 뒤에 남긴다.
        admit.run();
        RowStream stream;
        if (!beyondWindow(workflowId, index, entry, Long.MAX_VALUE)) {
            stream = lifted ? (header, sink) -> storage.streamLiftedRows(workflowId, index, header, sink)
                    : (header, sink) -> storage.streamDisplayRows(workflowId, index, operator, header, sink);
        } else {
            stream = lifted ? rereadLifted(workflowId, index, entry, AuthContext.getCurrentUserId())
                    : reread(workflowId, index, entry, AuthContext.getCurrentUserId());
        }
        // 흘리는 thread 에는 신원이 없다 — 판정과 같은 요청 thread 에서 남긴다.
        permit.ifPresent(id -> permits.recordUse(id, AuthContext.getCurrentUserId(), workflowId, index,
                CHANNEL_DOWNLOAD));
        return stream;
    }

    /**
     * 결과 파일 링크로 여는 행 전부 — 그 답의 Universe 사람에게, 여는 사람의 권한으로. 물은 사람이면 {@link #allRows} 와
     * 같고, 다른 사람이면 창 안팎을 가리지 않고 문장을 그 사람의 신원으로 다시 실행한다. 계약: 링크의 서명은 부르는 쪽이 판정했다.
     */
    public RowStream allRowsAsViewer(String workflowId, int index) {
        return allRowsAsViewer(workflowId, index, NO_ADMISSION);
    }

    /** @param admit {@link #allRowsForAsker(String, int, Runnable)} 와 같다 */
    public RowStream allRowsAsViewer(String workflowId, int index, Runnable admit) {
        return allRowsAsViewer(workflowId, index, false, admit);
    }

    /**
     * 질문한 사람이 자기 화면에서 연 결과 파일 링크 — 그 사람이면 {@link #allRowsForAsker} 와 같이 Permit 를 보고, 다른 사람이면
     * {@link #allRowsAsViewer} 와 같다.
     *
     * @param admit {@link #allRowsForAsker(String, int, Runnable)} 와 같다
     */
    public RowStream allRowsForAskerAsViewer(String workflowId, int index, Runnable admit) {
        return allRowsAsViewer(workflowId, index, true, admit);
    }

    private RowStream allRowsAsViewer(String workflowId, int index, boolean asker, Runnable admit) {
        String me = AuthContext.getCurrentUserId();
        // 물은 사람도 Universe 를 본다 — 그 Universe 를 떠난 사람이 링크를 열면 창 밖 항목은 옛 Universe 의 DB Source 에
        // 그 사람의 신원으로 다시 돌아, 지금은 조회할 수 없는 행이 나간다. 행 경로(REST)는 소유자·운영자 규칙 그대로다.
        verifyAnsweredInUniverseOf(workflowId, me);
        if (storage.isOwnedBy(workflowId, me)) {
            // 링크를 연 사람이 물은 사람이라도 Permit 는 그 사람이 자기 화면에서 연 때만 선다 — 같은 신원으로 오는 위임 호출·알림은
            // 그 사람의 열람이 아니다.
            return allRows(workflowId, index, asker, admit);
        }
        ItemIndexEntry entry = rereadableEntry(workflowId, index);
        requireNotSourceCut(entry);
        admit.run();
        return reread(workflowId, index, entry, me);
    }

    /**
     * 알림 응답 화면이 근거 표 뒤에 잇는 행.
     *
     * @param start  {@code rows} 첫 행의 번호 — 저장본이면 근거 표 바로 뒤, 다시 읽었으면 0
     * @param reread 여는 사람의 신원으로 지금 다시 읽은 그 사람의 결과다 — 근거 표와 겹칠 수 있다
     * @param more   한 번에 읽는 상한에서 끊겨 뒤에 행이 더 있다
     * @param accessNotices 다시 읽었으면 여는 사람에게 새로 건 셰이핑의 고지, 아니면 빈 목록 — 저장본 길은 둘 다 규칙이 걸리지
     *                      않았거나 물은 사람 자신이다
     * @param accessRules   다시 읽은 문장에 들어간 Access Rule 의 사용자용 사본 — 없으면 {@code null}
     */
    public record Continued(List<Object[]> rows, int start, boolean reread, boolean more, List<String> accessNotices,
                            List<Map<String, Object>> accessRules) {
    }

    /**
     * 물은 사람이거나 둘 다 규칙 없이 같은 문장을 읽으면 그 turn 의 저장본을 {@code from} 부터(창 끝에서 짧아진다, 다시 읽지
     * 않는다), 아니면 {@link #allRowsAsViewer} 처럼 여는 사람의 신원으로 다시 읽은 결과를 처음부터 준다 — 다시 읽은 결과는
     * 근거 표와 다른 행 집합이라 근거 표 길이만큼 건너뛰면 그 사람의 앞 행이 빠진다.
     *
     * @param limit 읽을 행 수 — page 상한에서 깎인다
     */
    public Continued continueAsViewer(String workflowId, int index, int from, int limit) {
        String me = AuthContext.getCurrentUserId();
        int safeLimit = storage.pageLimit(limit);
        if (storage.isOwnedBy(workflowId, me) || readsAsOwner(workflowId, index, me)) {
            Nl2sqlResultPageDto page = storage.noticedPage(workflowId, index, from, safeLimit);
            List<Object[]> rows = page.getRows() == null ? List.of() : page.getRows();
            return new Continued(rows, from, false, (long) from + rows.size() < page.getRowCount(), List.of(), null);
        }
        ItemIndexEntry entry = rereadableBy(workflowId, index, me);
        List<Object[]> rows = new ArrayList<>(safeLimit);
        DbBrowseService.StoredStatement statement = dbBrowseService.prepareStoredStatement(connectionOf(entry), me,
                storage.readCanonicalSql(workflowId, index), null, true);
        boolean more = statement.read(0, safeLimit, collect(rows));
        return new Continued(rows, 0, true, more, statement.accessNotices(), statement.accessRules());
    }

    // 저장본은 물은 사람의 권한으로 걸러진 행이다 — 그 문장에 둘 다 규칙이 걸리지 않을 때만 그대로 준다.
    // 판정은 여는 때의 권한이다: turn 뒤에 물은 사람의 규칙이 바뀌었으면 저장본은 그 전 범위다.
    private boolean readsAsOwner(String workflowId, int index, String me) {
        if (!storage.answeredInUniverseOf(workflowId, me)) {
            return false;
        }
        ItemIndexEntry entry = storage.readItemIndexEntry(workflowId, index)
                .filter(e -> e.rowCount() != null && e.rereadable()).orElse(null);
        String owner = storage.ownerOf(workflowId).orElse(null);
        if (entry == null || owner == null) {
            return false;
        }
        try {
            return dbBrowseService.readsAlike(connectionOf(entry), storage.readCanonicalSql(workflowId, index),
                    owner, me);
        } catch (BusinessException e) {
            return false;
        }
    }

    private ItemIndexEntry rereadableBy(String workflowId, int index, String userId) {
        verifyAnsweredInUniverseOf(workflowId, userId);
        return rereadableEntry(workflowId, index);
    }

    private void verifyAnsweredInUniverseOf(String workflowId, String userId) {
        if (!storage.answeredInUniverseOf(workflowId, userId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "이 답의 Universe 사람만 받을 수 있습니다.");
        }
    }

    private ItemIndexEntry rereadableEntry(String workflowId, int index) {
        // 저장된 행은 물은 사람의 권한으로 걸러진 것이다 — 창 안이라도 남에게 그대로 주면 그 사람이 볼 수 없는 행이 나간다.
        ItemIndexEntry entry = entryOf(workflowId, index);
        if (!entry.rereadable()) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "다시 읽을 수 없는 결과라 물은 사람만 받을 수 있습니다.");
        }
        return entry;
    }

    /** 여는 사람이 {@link #allRowsAsViewer} 로 받을 수 있는가 — 거부될 링크를 내보이지 않게 같은 판정을 한다. */
    public boolean openableAsViewer(String workflowId, int index) {
        String me = AuthContext.getCurrentUserId();
        return storage.answeredInUniverseOf(workflowId, me)
                && !sourceCut(workflowId, index)
                && (storage.isOwnedBy(workflowId, me) || rereadable(workflowId, index));
    }

    /** 소스가 앞 행만 준 항목인가 — 행 전부가 아니라 내려받기가 거부된다. */
    public boolean sourceCut(String workflowId, int index) {
        return storage.readItemIndexEntry(workflowId, index).map(ItemIndexEntry::more).orElse(false);
    }

    private static void requireNotSourceCut(ItemIndexEntry entry) {
        if (entry.more()) {
            throw SqlExecutor.sourceCutRefusal();
        }
    }

    /** 그 항목을 남이 {@link #allRowsAsViewer} 로 받을 수 있는가 — 다시 돌릴 수 있고 행이 남은 항목이다. */
    public boolean rereadable(String workflowId, int index) {
        return storage.readItemIndexEntry(workflowId, index)
                .filter(e -> e.rowCount() != null)
                .map(ItemIndexEntry::rereadable)
                .orElse(false);
    }

    private RowStream reread(String workflowId, int index, ItemIndexEntry entry, String userId) {
        return reread(workflowId, index, entry, userId, false);
    }

    private RowStream rereadLifted(String workflowId, int index, ItemIndexEntry entry, String userId) {
        return reread(workflowId, index, entry, userId, true);
    }

    private RowStream reread(String workflowId, int index, ItemIndexEntry entry, String userId, boolean lifted) {
        // 소스가 앞 행만 준 항목은 답 때 이미 알려져 있다 — 문장을 읽기 전에, 스트림을 열기 전에 거부해야 상태 코드로 돌아간다.
        // 다시 읽은 결과가 이번에야 끊기면 흘리는 쪽(StoredStatement#stream)이 거부한다.
        requireNotSourceCut(entry);
        // 관문·Masking 판정은 여기(요청 thread)서 끝낸다 — 흘리는 thread 에는 신원도 권한 속성도 없고, 거부를
        // 상태 코드로 돌려줄 수 있는 것도 stream 을 열기 전뿐이다. 흘리는 쪽은 원격 DB 만 읽는다.
        DbBrowseService.StoredStatement statement = lifted
                ? dbBrowseService.prepareLiftedStoredStatement(connectionOf(entry), userId,
                        storage.readCanonicalSql(workflowId, index))
                : dbBrowseService.prepareStoredStatement(connectionOf(entry), userId,
                        storage.readCanonicalSql(workflowId, index), null, true);
        // 결과 행 상한의 셈도 여기서 한다 — 흘리는 쪽이 세다 거절하면 사람은 상한과 좁히는 법 대신 깨진 파일을 받는다.
        statement.requireUnderRowCap();
        List<Nl2sqlSqlItem.Column> columns = storage.readWireColumns(workflowId, index);
        return (header, sink) -> {
            header.accept(columns);
            statement.stream(batches(sink));
        };
    }

    /**
     * 그 항목의 행 전부를 가리지 않은 원본으로(내부 호출용 — 접근검사 없음). 사람에게 가지 않는 소비자(채점·재개)가
     * 쓴다. 창 밖 행은 {@code userId} 의 권한으로 다시 읽는다.
     *
     * @param versionId turn 이 돈 version — null 이면 main. 이 계약은 {@link DbBrowseService#readStoredStatement}.
     * @throws BusinessException 소스가 앞 행만 준 항목이거나, 창 밖을 다시 읽었는데 소스가 앞 행만 돌려주었을 때 — 행을
     *         전체로 쓰지 못한다
     */
    public SqlResult readAllRows(String workflowId, int index, String userId, Long versionId) {
        return readAllRows(workflowId, index, userId, versionId, new ArrayList<>());
    }

    /** @param rows 행을 붙일 목록 — 돌려주는 결과의 행이 이 목록이다 */
    public SqlResult readAllRows(String workflowId, int index, String userId, Long versionId, List<Object[]> rows) {
        ItemIndexEntry entry = storage.readItemIndexEntry(workflowId, index).orElse(null);
        if (entry != null) {
            requireNotSourceCut(entry);
        }
        if (entry == null || !beyondWindow(workflowId, index, entry, Long.MAX_VALUE)) {
            // 칸을 저장할 때의 타입으로 되읽는다 — 다시 읽은 행·힙의 결과와 같은 칸이어야 행 수가 판정을 바꾸지 않는다.
            return storage.readAllRowsAsWritten(workflowId, index, rows);
        }
        List<List<ColumnHeader>> header = new ArrayList<>(1);
        boolean cut = dbBrowseService.readStoredStatement(connectionOf(entry), userId,
                storage.readCanonicalSql(workflowId, index), versionId, 0, Integer.MAX_VALUE, false,
                new SqlExecutor.RowBatchHandler() {
                    @Override
                    public void onHeader(List<ColumnHeader> columns) {
                        header.add(columns);
                    }

                    @Override
                    public void onBatch(List<Object[]> batch) {
                        for (Object[] row : batch) rows.add(row);
                    }
                });
        // 소스가 앞 행만 돌려준 채로 전체로 읽으면 행 수와 그것으로 낸 판정이 오류 없이 틀린다.
        if (cut) {
            throw SqlExecutor.sourceCutRefusal();
        }
        return new SqlResult(header.isEmpty() ? List.of() : header.get(0), rows);
    }

    // Permit 는 그 결과를 질문한 사람 본인의 열람에만 선다(DM-O14 행 2). 원본 예외를 받은 열람자는 이미 더 넓게 읽는다 — 그때는
    // 쓴 것이 아니라 남기지도 않는다. 판정은 쓰는 때 저장소에서 읽고, 쓴 일은 이때 찾은 Permit 로 남긴다.
    private Optional<Long> liftingPermit(String workflowId, int index) {
        String me = AuthContext.getCurrentUserIdOrNull();
        if (me == null || !storage.isOwnedBy(workflowId, me) || MaskingViewer.currentView() == MaskingView.ORIGINAL) {
            return Optional.empty();
        }
        return permits.maskingReleasePermit(me, workflowId, index);
    }

    // 다시 읽은 행은 이 요청자에게 지금 건 셰이핑의 결과다 — 그 turn 의 답에 실린 고지(물은 사람·그때의 규칙)로는 말할 수 없다.
    private static Nl2sqlResultPageDto withAccess(Nl2sqlResultPageDto page, DbBrowseService.StoredStatement statement) {
        page.setAccessNotices(statement.accessNotices());
        page.setAccessRules(statement.accessRules());
        return page;
    }

    private ItemIndexEntry entryOf(String workflowId, int index) {
        return storage.readItemIndexEntry(workflowId, index)
                .filter(e -> e.rowCount() != null)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    /** {@code end}(배타) 까지 읽으려면 저장본 밖으로 나가야 하는가. */
    private boolean beyondWindow(String workflowId, int index, ItemIndexEntry entry, long end) {
        if (!entry.rereadable() || entry.rowCount() == null) {
            return false;
        }
        int window = window(workflowId, index);
        // 소스가 앞 행만 준 항목은 받은 행 수가 곧 창이다 — 그 뒤는 문장을 다시 읽어야 닿는다.
        return (entry.more() || entry.rowCount() > window) && end > window;
    }

    private int window(String workflowId, int index) {
        // 지금 임계만 보면 임계를 올린 뒤 옛 항목의 창 밖 구간을 저장본에서 읽어 짧게 준다 — 그 항목이 남긴 행 수로 잰다.
        // 임계를 내린 뒤라면 더 남긴 행도 지금 창 밖이다 — page 의 시점이 turn 의 나이에 따라 달라지지 않게.
        return Math.min(storage.getInlineThresholdRows(), storage.keptRows(workflowId, index));
    }

    // 좌표는 요청이 아니라 turn 이 든 binding 이다 — 열람자 범위 대조(designatedDbSource)를 쓰면 다른 Universe 의
    // turn 을 여는 운영자가 막힌다. 누가 읽을 수 있는지는 부르는 쪽(verifyRowsAccess·Universe 판정)이 이미 봤다.
    private DbSource connectionOf(ItemIndexEntry entry) {
        DbSource connection = universeService.dbConnectionForBinding(entry.universeSourceId())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "이 결과를 만든 DB Source 를 찾을 수 없어 다시 조회할 수 없습니다."));
        if (!connection.isActive()) {
            throw new BusinessException(ExceptionMessage.DB_CONNECTION_INACTIVE);
        }
        return connection;
    }

    private static SqlExecutor.RowBatchHandler collect(List<Object[]> rows) {
        return batches(rows::addAll);
    }

    private static SqlExecutor.RowBatchHandler batches(Consumer<List<Object[]>> sink) {
        return new SqlExecutor.RowBatchHandler() {
            @Override
            public void onHeader(List<ColumnHeader> columns) {
                // 컬럼은 turn 의 것을 쓴다 — 라벨·표시 type 이 첫 page 와 같아야 한다.
            }

            @Override
            public void onBatch(List<Object[]> batch) {
                sink.accept(batch);
            }
        };
    }
}
