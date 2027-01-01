package com.daquv.quvi.service.savedsql;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.dto.savedsql.SavedSqlResponse;
import com.daquv.quvi.dto.savedsql.SavedSqlSaveRequest;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.SavedSqlVisibility;
import com.daquv.quvi.entity.SignalKind;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseShareGate;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.signal.SignalEventRecorder;
import com.daquv.quvi.service.user.UserNameService;
import com.daquv.quvi.util.Utf8Text;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 사용자가 DB 화면에서 이름 붙여 저장한 SQL.
 *
 * <p>저장소는 {@code quvi_sql_bookmark} 를 보고서와 공유하고 {@code source} 로 갈린다. 이 서비스의
 * 모든 조회는 <b>source=USER 를 함께 건다</b> — 그러지 않으면 보고서가 자동 생성한 dataset 바인딩이
 * 사용자 목록에 새거나, 사용자가 지우면 보고서가 참조를 잃는다.
 *
 * <p>보관하는 SQL 은 편집기 관문의 이름 해소·Code Mapping 을 마친 셰이핑 전 본문이다 — 화면이 Semantic Layer 이름으로 쓴
 * 문장을 보내도 그 형태로 고정해 둔다. <b>이 서비스는 실행 표면을 갖지 않는다</b> — 저장물을
 * 다시 돌리는 것은 SQL 편집기 하나뿐이고, 목록에서 항목을 열면 편집기로 실려 거기서 전개·Code Mapping·
 * 셰이핑을 한 벌로 받는다. 여기에 실행을 되살리면 사람이 쓴 SQL 이 후처리가 다른 두 자리에서
 * 돌아간다.
 *
 * <p><b>목록은 Universe 로도 갈리지만 삭제는 소유자+source 만 본다.</b> 옮겨간 뒤에도 옛 Universe 의 저장물을
 * 지울 수 있어야 하기 때문이다. 수정은 보관 형태를 풀 Semantic Layer 가 그 Universe 의 것이라 지금 선 Universe 의 것만 받는다.
 *
 * <p><b>공유는 보이는 축만 넓히고 쓰는 축은 넓히지 않는다.</b> 범위에 열린 저장물은 그 범위의
 * 모두에게 보이지만 고치고 지우는 것은 여전히 소유자뿐이다 — 남이 말없이 고치면 내가 이름 붙여
 * 둔 것이 다른 문장이 되고, 되돌릴 이력이 없다. 예외는 {@link #unshare} 하나다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SavedSqlService {

    private final SavedSqlRepository bookmarkRepository;
    private final UserNameService userNameService;
    private final TextStoreService textStoreService;
    private final SettingService settingService;
    private final UniverseShareGate universeShareGate;
    private final DbSourceService dbConnectionService;
    private final SignalEventRecorder signalEventRecorder;
    private final WorkflowRepository workflowRepository;
    private final SelfStandingSqlGuard selfStandingSqlGuard;
    private final SavedSqlBindingService savedSqlBindingService;
    private final DbBrowseService dbBrowseService;
    private final StatementSourcePlanner statementSourcePlanner;

    @Transactional
    public SavedSqlResponse save(SavedSqlSaveRequest request, String userId) {
        String title = requireTitle(request);
        String sql = requireSql(request);
        Long universeId = settingService.requireUniverseIdOf(userId);
        // 출처 turn 은 화면이 아는 값이다 — 여기서 유도할 수 있는 것이 아니라, 안 실려 오면 그 저장물은 turn 출처가 없는 것이다.
        // 자기 turn 이 아니면 받지 않고, 대조도 거른 id 로 한다 — 받은 id 로 대조하면 남의 turn 문장과 맞는지가 거절 여부로 새 나간다.
        String workflowId = TurnOrigin.ownOrNull(workflowRepository, request.getWorkflowId(), userId, universeId);
        selfStandingSqlGuard.requireSelfStanding(userId, workflowId, request.getSourceIndex(), sql);
        // 실행 좌표 — 화면이 그때 보고 있던 소스를 그대로 박는다. 지목이 없으면 소스가 하나일 때 그것을, 여럿이면 문장이 읽는
        // semantic table 이 가리키는 소스를 박고, 그것이 한 소스로 좁혀지지 않을 때만 비워 둔다 — 기본 좌표(첫 소스)를 박으면
        // 나중 실행이 엉뚱한 소스에서 성공한다. 빈 행은 화면의 지목 입구로 채운다.
        Long coordinate = expansionSource(dbConnectionService.savedCoordinateForTurn(userId, request.getUniverseSourceId()),
                sql, userId, universeId);
        String stored = dbBrowseService.storedForm(userId, coordinate, sql);

        SavedSql saved = bookmarkRepository.save(SavedSql.builder()
                .userId(userId)
                .universeId(universeId)
                .universeSourceId(coordinate)
                .title(title)
                .source(SavedSqlSource.USER)
                .workflowId(workflowId)
                .sqlEdited(Boolean.TRUE.equals(request.getSqlEdited()))
                .build());
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK,
                String.valueOf(saved.getBookmarkId()), SavedSqlBindingService.FIELD_SQL_TEMPLATE, stored);
        if (saved.getWorkflowId() != null) {
            signalEventRecorder.record(
                    SignalKind.savedSql(Boolean.TRUE.equals(saved.getSqlEdited())),
                    saved.getWorkflowId(), universeId, userId);
        }
        return toResponse(saved, stored, true, null);
    }

    @Transactional
    public SavedSqlResponse update(Long id, SavedSqlSaveRequest request, String userId) {
        SavedSql bookmark = requireOwned(id, userId);
        String title = requireTitle(request);
        String sql = requireSql(request);
        // 고치기도 저장이다 — 여기서 빠지면 만들 때 거부된 조립 문장이 수정으로 들어와 다시 돌 때마다 빈 결과가 된다.
        // 대조할 turn 은 화면이 아니라 이 행이 든 출처 turn 이다.
        selfStandingSqlGuard.requireSelfStanding(userId, bookmark.getWorkflowId(), null, sql);
        // 보관 형태는 이 행의 Universe 의 Semantic Layer 로만 풀린다 — 옮겨간 뒤 고치면 지금 선 Universe 의 이름으로 풀려 다른 것을
        // 가리킨다. 그래서 고치기는 공유처럼 지금 선 Universe 의 것만 받는다(지우기는 이 조건을 걸지 않는다).
        if (!Objects.equals(bookmark.getUniverseId(), settingService.universeIdOf(userId))) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        // 이 행이 박은 좌표에서 푼다 — 고치는 화면이 지금 보는 소스가 아니라 이 문장이 다시 돌 소스다.
        String stored = dbBrowseService.storedForm(userId,
                expansionSource(bookmark.getUniverseSourceId(), sql, userId, bookmark.getUniverseId()), sql);

        bookmark.setTitle(title);
        // 문장을 고치면 출처 turn 과도 갈린다 — 플래그가 저장 때 값에 머물면 Prospector 가 고친 문장을 "그대로 둔 것" 으로 읽는다.
        // 플래그만으로는 모자란다: 어느 turn 을 볼지는 신호 장부가 정하므로, 처음 갈릴 때 고친 신호를 한 번 더 적는다.
        if (bookmark.getWorkflowId() != null && diverges(readSql(id), sql, stored)) {
            boolean firstDivergence = !Boolean.TRUE.equals(bookmark.getSqlEdited());
            bookmark.markSqlEdited();
            if (firstDivergence) {
                signalEventRecorder.record(SignalKind.savedSql(true),
                        bookmark.getWorkflowId(), bookmark.getUniverseId(), userId);
            }
        }
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, String.valueOf(id),
                SavedSqlBindingService.FIELD_SQL_TEMPLATE, stored);
        return toResponse(bookmark, stored, true, null);
    }

    @Transactional
    public void delete(Long id, String userId) {
        savedSqlBindingService.purge(requireOwned(id, userId));
    }

    /**
     * 이 저장물을 범위 전체에 연다. 이후 그 범위에 선 사람의 목록에 함께 뜨고, 그들이 여는 것은
     * <b>같은 행</b>이라 소유자가 고치면 모두의 것이 함께 바뀐다.
     */
    @Transactional
    public SavedSqlResponse share(Long id, String userId) {
        requireSharer(userId);
        SavedSql bookmark = requireOwned(id, userId);
        // 여는 것은 지금 선 Universe 의 것만이다 — 행은 만든 때의 Universe 에 열리므로, 옮겨간 뒤 옛 것을 열면
        // 이제 서 있지 않은 Universe 의 공용 목록에 올라간다. 내리기와 수정·삭제는 이 조건을 걸지 않는다.
        if (!Objects.equals(bookmark.getUniverseId(), settingService.universeIdOf(userId))) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        bookmark.shareToUniverse();
        return toResponse(bookmark, readSql(id), true, null);
    }

    /**
     * 공용 목록에서 내린다 — 행은 소유자의 개인 저장물로 남는다.
     *
     * <p><b>이 서비스에서 소유자가 아닌 사람에게 열리는 유일한 쓰기다.</b> 소유자가 계정과 함께
     * 사라져도 공유물은 목록에 남는데, 여기까지 소유자에 묶으면 그것을 치울 사람이 아무도 없다.
     * 그래도 삭제로는 넓히지 않는다: 지우는 것은 되돌릴 수 없고, 내리는 것은 다시 열면 된다.
     *
     * <p>남의 개인 저장물은 여기서도 <b>없는 것</b>이다 — 역할을 재기 전에 "이미 공용인가" 를
     * 먼저 물어서, 이 표면이 남의 목록을 들여다보는 창이 되지 않게 한다.
     */
    @Transactional
    public SavedSqlResponse unshare(Long id, String userId) {
        SavedSql bookmark = bookmarkRepository.findById(id)
                .filter(b -> b.resolveSource() == SavedSqlSource.USER)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (!Objects.equals(bookmark.getUserId(), userId)) {
            if (bookmark.resolveVisibility() != SavedSqlVisibility.UNIVERSE
                    || !Objects.equals(bookmark.getUniverseId(), settingService.universeIdOf(userId))) {
                throw new BusinessException(ExceptionMessage.NOT_FOUND);
            }
            requireSharer(userId);
        }
        bookmark.makePersonal();
        return toResponse(bookmark, readSql(id),
                Objects.equals(bookmark.getUserId(), userId), null);
    }

    /**
     * 지금 선 Universe 에서 이 사람에게 보이는 것 — 자기 것과 범위에 열린 것. 저장 SQL 은 그
     * Universe 의 물리 이름으로 쓰인 문장이라, 옮겨간 뒤에도 목록에 남으면 화면이 두 Universe 를
     * 동시에 보여준다 — 옆의 테이블 목록·보고서는 이미 갈렸는데 이 목록만 안 갈리는 형태다.
     *
     * <p>공용을 앞에 세운다. 시간순으로 섞으면 목록이 자란 뒤 범위가 함께 쓰라고 올려 둔 것이
     * 남의 개인 메모 사이에 묻힌다.
     */
    public List<SavedSqlResponse> list(String userId) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) {
            return List.of();
        }
        List<SavedSql> visible = new ArrayList<>(bookmarkRepository.findVisibleToUser(
                universeId, userId, SavedSqlSource.USER.name(), SavedSqlVisibility.UNIVERSE.name()));
        if (visible.isEmpty()) {
            return List.of();
        }
        // 안정 정렬이라 각 무리 안에서는 쿼리가 준 최신순이 그대로 남는다.
        visible.sort(Comparator.comparingInt(
                (SavedSql b) -> b.resolveVisibility() == SavedSqlVisibility.UNIVERSE ? 0 : 1));

        Map<String, Map<String, String>> texts = textStoreService.readBatchMultiField(
                TextStoreEntityType.SQL_BOOKMARK,
                visible.stream().map(b -> String.valueOf(b.getBookmarkId())).collect(Collectors.toList()),
                List.of(SavedSqlBindingService.FIELD_SQL_TEMPLATE));
        Map<String, String> ownerNames = userNameService.namesOrIds(
                visible.stream().map(SavedSql::getUserId).toList());
        return visible.stream()
                .map(b -> {
                    boolean mine = Objects.equals(b.getUserId(), userId);
                    return toResponse(b, texts
                                    .getOrDefault(String.valueOf(b.getBookmarkId()), Collections.emptyMap())
                                    .get(SavedSqlBindingService.FIELD_SQL_TEMPLATE),
                            mine, mine ? null : ownerNames.get(b.getUserId()));
                })
                .collect(Collectors.toList());
    }

    /**
     * 공유를 여는 역할인가. 이 목록은 범위 전원의 눈에 걸려서, 아무나 밀어 올릴 수 있으면 "공용" 이
     * 개인 메모의 합이 되고 그때는 다시 좁힐 방법이 없다. 역할 집합 자체는 보고서 공유와 한
     * 자리에서 판정한다({@link UniverseShareGate}).
     */
    private void requireSharer(String userId) {
        universeShareGate.requireSharer(userId,
                "Saved SQL 을 Universe 에 공유하는 것은 운영자만 할 수 있습니다.");
    }

    private String readSql(Long id) {
        return textStoreService.read(TextStoreEntityType.SQL_BOOKMARK, String.valueOf(id),
                SavedSqlBindingService.FIELD_SQL_TEMPLATE);
    }

    /**
     * 소유자 + source=USER 를 함께 검증한다. 보고서가 만든 행을 이 표면으로 지우거나 고치면 보고서가
     * dataset 참조를 잃으므로, 못 찾은 것과 같게 다룬다.
     */
    private SavedSql requireOwned(Long id, String userId) {
        SavedSql bookmark = bookmarkRepository.findByBookmarkIdAndUserId(id, userId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (bookmark.resolveSource() != SavedSqlSource.USER) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        return bookmark;
    }

    // 좌표가 빈 행도 보관 형태는 하나다 — 문장이 읽는 semantic table 의 소스에서 푼다. 저장은 그 소스를 행의 좌표로도 박고,
    // 수정은 행이 박은 좌표를 바꾸지 않아 풀기에만 쓴다. 유도되지 않는 문장(소스가 갈린 문장)은 한 소스의 관문으로 풀 수 없다.
    private Long expansionSource(Long coordinate, String sql, String userId, Long universeId) {
        return coordinate != null ? coordinate : statementSourcePlanner.deriveBinding(sql, userId, universeId);
    }

    // 보관 형태를 고정하기 전에 저장된 행은 쓴 그대로를 들고 있다 — 받은 문장과도 대조해야 손대지 않은 저장이 고친 것으로 읽히지 않는다.
    private static boolean diverges(String previous, String sent, String stored) {
        return !Objects.equals(previous, sent) && !Objects.equals(previous, stored);
    }

    private static String requireTitle(SavedSqlSaveRequest request) {
        String title = request != null && request.getTitle() != null ? request.getTitle().trim() : "";
        if (title.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이름을 입력하세요.");
        }
        return Utf8Text.truncateToBytes(title, SavedSql.MAX_TITLE);
    }

    private static String requireSql(SavedSqlSaveRequest request) {
        String sql = request != null && request.getSql() != null ? request.getSql().trim() : "";
        if (sql.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "저장할 SQL 이 없습니다.");
        }
        return sql;
    }

    private static SavedSqlResponse toResponse(SavedSql bookmark, String sql,
                                               boolean mine, String ownerName) {
        return new SavedSqlResponse(bookmark.getBookmarkId(), bookmark.getTitle(), sql,
                bookmark.getUniverseSourceId(),
                bookmark.resolveVisibility() == SavedSqlVisibility.UNIVERSE, mine, ownerName,
                bookmark.getCreatedAt(), bookmark.getUpdatedAt());
    }
}
