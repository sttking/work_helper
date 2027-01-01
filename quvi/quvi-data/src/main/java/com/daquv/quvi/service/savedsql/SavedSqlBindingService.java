package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.dto.savedsql.SavedSqlDetailResponse;
import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveRequest;
import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveResponse;
import com.daquv.quvi.dto.savedsql.ParameterOrigin;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.SignalKind;
import com.daquv.quvi.entity.SavedSqlVisibility;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DataEndpointShareTargetRepository;
import com.daquv.quvi.repository.DataEndpointToolNameRepository;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.signal.SignalEventRecorder;
import com.daquv.quvi.service.sql.SqlTemplatePlaces;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import com.daquv.quvi.util.Utf8Text;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class SavedSqlBindingService implements UserDeletionParticipant {

    /** text_store 칸 — 저장 SQL 본문. 사용자 저장물과 보고서 생성물이 같은 칸을 쓴다. */
    public static final String FIELD_SQL_TEMPLATE = "sqlTemplate";

    private static final String FIELD_ORIGINAL_SQL = "originalSql";
    private static final String FIELD_ORIGINAL_QUESTION = "originalQuestion";
    // format field 의 새 거처. 컬럼은 VARCHAR(4000) 이고 Oracle 에서는 byte 라, 허용 값 목록을 들면 금방 넘친다.
    private static final String FIELD_FORMAT_FIELDS = "formatFields";
    private static final List<String> REPORT_SQL_FIELDS = List.of(FIELD_SQL_TEMPLATE, FIELD_ORIGINAL_SQL,
            FIELD_ORIGINAL_QUESTION, FIELD_FORMAT_FIELDS);

    /** Data Endpoint 가 든 저장 SQL — 템플릿·format field·실행 좌표. */
    public record EndpointSql(Long bookmarkId, String sqlTemplate, String formatFieldsJson, Long universeSourceId,
                              Long universeId) {
    }

    /** 보고서 생성물의 내용 — 보고서 번들이 Saved SQL 마다 싣는 것. {@code parameterOrigin} 은 칸이 없으면 null. */
    public record ReportSqlContent(String sqlTemplate, String originalSql, String originalQuestion,
                                   String formatFieldsJson, ParameterOrigin parameterOrigin) {
    }

    private final SavedSqlRepository bookmarkRepository;
    private final FormatFieldResolver formatFieldResolver;
    private final TextStoreService textStoreService;
    private final SettingService settingService;
    private final UniverseService universeService;
    private final SignalEventRecorder signalEventRecorder;
    private final SelfStandingSqlGuard selfStandingSqlGuard;
    private final WorkflowRepository workflowRepository;
    private final ReportRepository reportRepository;
    private final DbBrowseService dbBrowseService;
    private final StatementSourcePlanner statementSourcePlanner;
    private final DataEndpointToolNameRepository toolNameRepository;
    private final DataEndpointShareTargetRepository shareTargetRepository;

    @Transactional
    public SavedSqlBindingSaveResponse save(SavedSqlBindingSaveRequest request, String userId) {
        return save(request, userId, null);
    }

    /** {@code seatUniverseId} 가 null 이 아니면 사용자의 지금 Universe 대신 그 Universe 의 Saved SQL 로 만든다 — 보고서의 것을 대신 저장하는 자리용. */
    @Transactional
    public SavedSqlBindingSaveResponse save(SavedSqlBindingSaveRequest request, String userId,
                                                 Long seatUniverseId) {
        if (request.getSqlTemplate() == null || request.getSqlTemplate().isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "저장할 SQL 이 비어 있습니다.");
        }
        final Long universeId = seatUniverseId != null ? seatUniverseId : settingService.requireUniverseIdOf(userId);
        // 자기 turn 으로 걸러 낸 뒤에 대조한다 — 받은 id 로 바로 대조하면 남의 turn 문장과 맞는지가 거절 여부로 새 나간다.
        String workflowId = TurnOrigin.ownOrNull(workflowRepository, request.getWorkflowId(), userId, universeId);
        selfStandingSqlGuard.requireSelfStanding(userId, workflowId, request.getSourceIndex(), request.getOriginalSql());
        // 나중에 실행되는 것은 템플릿이다 — originalSql 만 보면 요청 본문이 둘을 달리 실어 올 때 적재 표를 읽는 템플릿이 들어온다.
        selfStandingSqlGuard.requireSelfStanding(userId, null, null, request.getSqlTemplate());
        Long coordinate = resolveSaveCoordinate(universeId, request.getUniverseSourceId());
        String stored = storedForm(userId, universeId, coordinate, request.getSqlTemplate());
        SavedSql bookmark = SavedSql.builder()
                .userId(userId)
                .universeId(universeId)
                .universeSourceId(coordinate)
                .source(SavedSqlSource.REPORT)
                .workflowId(workflowId)
                .sqlEdited(Boolean.TRUE.equals(request.getSqlEdited()))
                // 좌표를 정해 만드는 저장이라 처음부터 바로잡기 대상이 아니다 — 빠뜨리면 지금 정한 좌표가 나중에 움직인다.
                .coordinateChecked(Boolean.TRUE)
                .parameterOrigin(request.getParameterOrigin())
                .build();

        SavedSql saved = bookmarkRepository.save(bookmark);

        // originalSql 은 chip 의 문장과 대조하는 열쇠라 받은 그대로다 — 다시 도는 것은 템플릿뿐이다.
        writeReportSqlTexts(saved.getBookmarkId(), new ReportSqlContent(stored,
                request.getOriginalSql(), request.getOriginalQuestion(), request.getFormatFieldsJson(),
                request.getParameterOrigin()));

        if (saved.getWorkflowId() != null) {
            signalEventRecorder.record(
                    SignalKind.reportDataset(Boolean.TRUE.equals(saved.getSqlEdited())),
                    saved.getWorkflowId(), universeId, userId);
        }

        return new SavedSqlBindingSaveResponse(
                saved.getBookmarkId(),
                stored,
                saved.getCreatedAt()
        );
    }


    /**
     * 보고서 번들(가져오기·복사)이 실어 온 보고서 생성물을 받는 사람의 것으로 새로 만든다. 자립·파라미터 모양
     * 검사는 하지 않는다 — 번들은 통째로 받거나 통째로 거부해야 해서, 호출자가 행을 만들기 전에 전부 검사한다.
     *
     * @param universeSourceId 검사 없이 그대로 박힌다 — 호출자가 그 Universe 의 소스로 정한 값. null 이면 비워 둔다
     */
    @Transactional
    public Long createImportedReportSql(String userId, Long universeId, Long universeSourceId,
                                        ReportSqlContent content) {
        SavedSql saved = bookmarkRepository.save(SavedSql.builder()
                .userId(userId)
                .universeId(universeId)
                .universeSourceId(universeSourceId)
                .source(SavedSqlSource.REPORT)
                .parameterOrigin(content.parameterOrigin())
                .build());
        writeReportSqlTexts(saved.getBookmarkId(), content);
        return saved.getBookmarkId();
    }

    public ReportSqlContent reportSqlContentOf(SavedSql bookmark) {
        String id = String.valueOf(bookmark.getBookmarkId());
        Map<String, String> fields = textStoreService.readBatchMultiField(
                        TextStoreEntityType.SQL_BOOKMARK, List.of(id), REPORT_SQL_FIELDS)
                .getOrDefault(id, Collections.emptyMap());
        String formatFields = fields.get(FIELD_FORMAT_FIELDS);
        return new ReportSqlContent(fields.get(FIELD_SQL_TEMPLATE), fields.get(FIELD_ORIGINAL_SQL),
                fields.get(FIELD_ORIGINAL_QUESTION),
                formatFields != null ? formatFields : bookmark.getFormatFieldsJson(),
                parseOrigin(bookmark.getParameterOrigin()));
    }

    private void writeReportSqlTexts(Long bookmarkId, ReportSqlContent content) {
        String id = String.valueOf(bookmarkId);
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, id, FIELD_SQL_TEMPLATE, content.sqlTemplate());
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, id, FIELD_ORIGINAL_SQL, content.originalSql());
        // original_question 도 길이 무제한 — 컬럼이 아니라 text_store 에 저장.
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, id, FIELD_ORIGINAL_QUESTION,
                content.originalQuestion());
        // 컬럼이 아니라 text_store 칸이다 — 선언한 목록의 값이 VARCHAR(4000)(Oracle 에서는 byte)를 금방 넘는다.
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, id, FIELD_FORMAT_FIELDS,
                formatFieldsOrNone(content.formatFieldsJson()));
    }

    /**
     * 행에 박을 저장 시점 좌표. 지목이 있으면 그것, 없으면 유도한다.
     *
     * <p>지목을 받는 이유: 유도는 소스가 하나일 때만 답을 낸다. 그 입구가 없으면 소스를 여럿 든
     * 범위에서는 <b>좌표 없는 행만</b> 만들어지고, 그 행은 실행 시점에 거부되는데 되살릴 방법이 없다 —
     * 다시 저장해도 유도 결과는 같은 null 이다. 어디서 돌았는지 아는 호출자가 그것을 말해 줄 수 있어야
     * 그 막다른 길이 사라진다.
     *
     * <p>지목받은 binding 을 그대로 믿지는 않는다. 남의 Universe 의 binding 이면 이 Saved SQL 이 자기
     * 범위 밖 소스를 가리키게 되고, DB 제약도 타입도 그것을 잡지 않는다.
     */
    private Long resolveSaveCoordinate(Long universeId, Long designated) {
        if (designated == null) {
            return universeService.findSoleDbBindingIdForUniverse(universeId);
        }
        if (!Objects.equals(universeId, universeService.universeIdOfBinding(designated))) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "지목한 실행 좌표가 이 사용자의 Universe 에 묶인 DB Source 가 아닙니다: " + designated);
        }
        return designated;
    }

    /**
     * 이 Saved SQL 을 돌릴 DbSource. 저장 시점 좌표로 간다 — <b>사용자가 지금 선 Universe 도, 누가
     * 여느냐도 보지 않는다.</b> 저장물의 SQL 은 그 소스의 물리 이름으로 쓰여 있어서, 다른 소스로 보내면
     * 없는 테이블로 실패하거나(그나마 낫다) 이름이 우연히 같은 다른 데이터가 나온다.
     *
     * <p>좌표가 없는 행은 <b>저장물 자신의 Universe</b> 에서 유도한다 — DB Source 가 하나면 그것, 아니면 거절.
     * 실행하는 사람의 설정에서 유도하면 같은 저장물이 여는 사람마다 다른 소스로 간다.
     */
    private DbSource resolveTarget(SavedSql bookmark) {
        Long bindingId = bookmark.getUniverseSourceId();
        if (bindingId == null) {
            // 좌표 도입 이전의 행은 소스가 하나이던 시절에 저장됐고, 그때의 유도가 곧 정답이다. Universe 의 소스 구성은
            // 바뀌지 않으므로 이 유도는 누가 언제 돌려도 같은 답을 낸다.
            bindingId = universeService.findSoleDbBindingIdForUniverse(bookmark.getUniverseId());
            if (bindingId == null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "저장 시점 좌표가 없는 Saved SQL 이고 그 Universe 의 DB Source 가 하나가 아니라 어느 DB Source 에서"
                                + " 돌릴지 알 수 없습니다. 이 SQL 을 어느 DB Source 에서 돌릴지 지목해 다시 저장해야 합니다.");
            }
        }
        Long owner = universeService.universeIdOfBinding(bindingId);
        if (bookmark.getUniverseId() != null && !Objects.equals(owner, bookmark.getUniverseId())) {
            // 있을 수 없는 상태다. 조용히 유도로 내려가면 그 순간부터 다른 DB 로 가므로 여기서 멈춘다.
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Saved SQL 의 실행 좌표가 그 Universe 의 소스가 아닙니다 (bookmarkId="
                            + bookmark.getBookmarkId() + ")");
        }
        DbSource connection = universeService.dbConnectionForBinding(bindingId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Saved SQL 이 가리키는 DB Source 를 찾을 수 없습니다."));
        if (!connection.isActive()) {
            throw new BusinessException(ExceptionMessage.DB_CONNECTION_INACTIVE);
        }
        return connection;
    }

    public SavedSqlDetailResponse getBookmark(Long bookmarkId, String userId) {
        SavedSql bookmark = bookmarkRepository.findByBookmarkIdAndUserId(bookmarkId, userId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        return toDetailResponse(bookmark);
    }

    /**
     * 계정 삭제용 — 그 사람이 직접 저장한 <b>개인</b> SQL 을 지운다. 범위에 연 것은 남긴다(공용 목록의 몫).
     * 보고서가 만든 행(REPORT 출처)은 건드리지 않는다 — 보고서를 지우는 사슬이 거둔다.
     */
    @Override
    @Transactional
    public void purgeForUserDeletion(String userId) {
        for (SavedSql bookmark : bookmarkRepository.findByUserIdAndSource(userId, SavedSqlSource.USER.name())) {
            if (bookmark.resolveVisibility() == SavedSqlVisibility.PERSONAL) {
                purge(bookmark);
            }
        }
        // Data Endpoint 의 저장 SQL 은 여기서 지우지 않는다 — endpoint 의 질문 칸과 함께 McpDataEndpointStore 가 거둔다.
    }

    /**
     * 보고서 정리(report·chip 삭제)가 부르는 idempotent 삭제. 지우는 것은 <b>그 보고서가 만든 보고서
     * 생성물</b>뿐이다 — 보고서 행이 물고 있는 id 가 남의 것이거나, 같은 소유자의 다른 보고서가 만든
     * 것이거나, 사용자가 이름 붙여 저장한 것이면 남긴다(보고서 수명이 남의 질의를 지우면 안 된다).
     * 없는 id 는 no-op: 중복 id 를 모아 한 번에 지우므로 not-found 는 정상 경로다.
     */
    @Transactional
    public void deleteInternal(Long bookmarkId, String ownerUserId, Long reportId) {
        if (bookmarkId == null) return;
        bookmarkRepository.findById(bookmarkId).ifPresent(bookmark -> {
            if (!isReportOwnedBy(bookmark, ownerUserId) || !madeBy(bookmark, reportId)) {
                // 쓰기 입구가 막은 뒤에는 옛 행에서만 나온다 — 그 행을 찾을 수 있게 남긴다.
                log.warn("보고서 정리가 가리킨 저장된 SQL 이 그 보고서가 만든 보고서 생성물이 아니다 — 남긴다"
                        + " (bookmarkId={}, reportId={}, reportOwner={}, bookmarkOwner={}, source={}, madeByReport={})",
                        bookmarkId, reportId, ownerUserId, bookmark.getUserId(), bookmark.resolveSource(),
                        madeByReportId(bookmark));
                return;
            }
            purge(bookmark);
        });
    }

    /** 범위 해체용 — 소유자·출처를 가리지 않는다. 호출자가 범위 하나를 통째로 지우기로 결정한 자리에서만. */
    @Transactional
    public void deleteInUniverseTeardown(Long bookmarkId) {
        if (bookmarkId == null) return;
        bookmarkRepository.findById(bookmarkId).ifPresent(this::purge);
    }

    /**
     * 보고서 행에 앉힐 저장된 SQL 참조의 입구 검사 — 저장하는 보고서의 소유자가 가진 보고서 생성물이고,
     * 다른 보고서가 만든 것이 아니어야 한다. 호출자가 실어 온 id 를 그대로 앉히면 그 보고서를 지울 때
     * 그 id 가 가리키는 남의 행·사용자 저장물·같은 소유자의 다른 보고서 생성물이 함께 사라진다.
     * {@code null} 은 참조 없음이라 통과한다.
     *
     * @param reportId 앉힐 보고서. 아직 행이 없는 신규 저장이면 {@code null} — 어느 보고서가 만든
     *                 것으로 기록된 id 는 받지 않는다
     */
    public void requireReportOwned(Long bookmarkId, String ownerUserId, Long reportId) {
        if (bookmarkId == null) return;
        boolean accepted = bookmarkRepository.findById(bookmarkId)
                .filter(bookmark -> isReportOwnedBy(bookmark, ownerUserId))
                .filter(bookmark -> reportId != null ? madeBy(bookmark, reportId) : madeByReportId(bookmark) == null)
                .isPresent();
        if (!accepted) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 보고서가 참조할 수 없는 Saved SQL 입니다: " + bookmarkId);
        }
    }

    /**
     * 이 보고서가 만든 것으로 기록한다. 입구를 통과한 id 에만 부른다 — bookmark 는 보고서보다 먼저
     * 만들어져서 보고서 id 를 이 시점에야 안다.
     */
    @Transactional
    public void recordMadeByReport(Long bookmarkId, Long reportId) {
        if (bookmarkId == null) return;
        bookmarkRepository.setMadeByReportId(bookmarkId, reportId);
    }

    /** @return 소유자의 Saved SQL 이 아니면 던진다. 좌표가 비었으면 {@code null} */
    public Long coordinateOf(Long bookmarkId, String ownerUserId) {
        return bookmarkRepository.findByBookmarkIdAndUserId(bookmarkId, ownerUserId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND))
                .getUniverseSourceId();
    }

    /**
     * 보고서 생성물의 실행 좌표를 옮긴다 — 옛 저장이 기본 좌표에 박은 것을 그 SQL 의 소스로 바로잡는 자리만 쓴다.
     * 사용자가 이름 붙여 저장한 것은 옮기지 않는다: 그 좌표는 화면이 지목한 것이다.
     */
    @Transactional
    public void repointReportCoordinate(Long bookmarkId, String ownerUserId, Long universeSourceId) {
        SavedSql bookmark = bookmarkRepository.findById(bookmarkId)
                .filter(b -> isReportOwnedBy(b, ownerUserId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (!Objects.equals(bookmark.getUniverseId(), universeService.universeIdOfBinding(universeSourceId))) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "옮길 좌표가 이 Saved SQL 의 Universe 에 묶인 소스가 아닙니다: " + universeSourceId);
        }
        bookmark.repointTo(universeSourceId);
    }

    // 좌표 바로잡기 대상이 아니라는 표시 — 옛 저장이 기본 좌표에 박은 행을 한 번 본 뒤, 그리고 좌표를 정해 만드는 저장이
    // 처음부터 남긴다. 표시가 없는 행만 다시 유도로 옮겨질 수 있어, 만드는 길이 이것을 빠뜨리면 지금 정한 좌표가 나중에 움직인다.
    public boolean isCoordinateChecked(Long bookmarkId) {
        return Boolean.TRUE.equals(bookmarkRepository.coordinateCheckedOf(bookmarkId));
    }

    @Transactional
    public void markCoordinateChecked(Long bookmarkId) {
        bookmarkRepository.setCoordinateChecked(bookmarkId, Boolean.TRUE);
    }

    /** format field — text_store 칸이 있으면 그것, 없으면 이 칸이 생기기 전 행의 컬럼. */
    public String formatFieldsOf(SavedSql bookmark) {
        String stored = textStoreService.read(TextStoreEntityType.SQL_BOOKMARK,
                String.valueOf(bookmark.getBookmarkId()), FIELD_FORMAT_FIELDS);
        return stored != null ? stored : bookmark.getFormatFieldsJson();
    }

    /**
     * Data Endpoint 가 들 저장 SQL 을 만든다. 실행은 하지 않는다 — 돌려 보고 저장하는 것은 호출자다.
     *
     * @param universeSourceId 그 Universe 에 묶인 소스여야 한다. 아니면 던진다
     */
    @Transactional
    public Long saveEndpointSql(String userId, Long universeSourceId, String title, String sqlTemplate,
                                String formatFieldsJson) {
        selfStandingSqlGuard.requireSelfStanding(userId, null, null, sqlTemplate);
        Long universeId = settingService.requireUniverseIdOf(userId);
        Long coordinate = resolveSaveCoordinate(universeId, universeSourceId);
        SavedSql saved = bookmarkRepository.save(SavedSql.builder()
                .userId(userId)
                .universeId(universeId)
                .universeSourceId(coordinate)
                .title(trimTitle(title))
                .source(SavedSqlSource.ENDPOINT)
                .build());
        writeEndpointTexts(saved.getBookmarkId(), storedForm(userId, universeId, coordinate, sqlTemplate),
                formatFieldsJson);
        return saved.getBookmarkId();
    }

    /**
     * SQL 을 제 칸에 들던 Data Endpoint(endpoint 가 저장 SQL 을 쓰기 전에 만든 것)를 저장 SQL 행으로 옮긴다 — 기동 보정만 부른다. SQL 은 저장했던 그대로 두고
     * (관문을 다시 지나지 않는다) 파라미터는 없다. 옮긴 행이 곧 그 endpoint 다.
     *
     * @param createdAt endpoint 를 만든 때. null 이면 지금
     */
    @Transactional
    public Long adoptLegacyEndpointSql(String userId, Long universeId, Long universeSourceId, String title,
                                       String sql, String endpointId, LocalDateTime createdAt) {
        SavedSql saved = bookmarkRepository.save(SavedSql.builder()
                .userId(userId)
                .universeId(universeId)
                .universeSourceId(universeSourceId)
                .title(trimTitle(title))
                .source(SavedSqlSource.ENDPOINT)
                .endpointId(endpointId)
                .createdAt(createdAt)
                .build());
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, String.valueOf(saved.getBookmarkId()),
                FIELD_SQL_TEMPLATE, sql);
        return saved.getBookmarkId();
    }

    /** 정의 전체를 바꾼다 — 좌표도 새 SQL 의 것으로. 이 사람의 Data Endpoint 저장 SQL 이 아니면 던진다. */
    @Transactional
    public void updateEndpointSql(Long bookmarkId, String userId, Long universeSourceId, String title,
                                  String sqlTemplate, String formatFieldsJson) {
        selfStandingSqlGuard.requireSelfStanding(userId, null, null, sqlTemplate);
        SavedSql bookmark = requireEndpointOwned(bookmarkId, userId);
        Long coordinate = resolveSaveCoordinate(bookmark.getUniverseId(), universeSourceId);
        bookmark.repointTo(coordinate);
        bookmark.setTitle(trimTitle(title));
        writeEndpointTexts(bookmarkId, storedForm(userId, bookmark.getUniverseId(), coordinate, sqlTemplate),
                formatFieldsJson);
    }

    /** 이 사람의 Data Endpoint 저장 SQL. 없거나 남의 것이거나 다른 출처면 empty. */
    public Optional<EndpointSql> endpointSql(Long bookmarkId, String userId) {
        return bookmarkRepository.findByBookmarkIdAndUserId(bookmarkId, userId)
                .filter(b -> b.resolveSource() == SavedSqlSource.ENDPOINT)
                .map(b -> new EndpointSql(b.getBookmarkId(),
                        textStoreService.read(TextStoreEntityType.SQL_BOOKMARK, String.valueOf(bookmarkId),
                                FIELD_SQL_TEMPLATE),
                        formatFieldsOf(b), b.getUniverseSourceId(), b.getUniverseId()));
    }

    /** 없으면 no-op. */
    @Transactional
    public void deleteEndpointSql(Long bookmarkId, String userId) {
        if (bookmarkId == null) return;
        bookmarkRepository.findByBookmarkIdAndUserId(bookmarkId, userId)
                .filter(b -> b.resolveSource() == SavedSqlSource.ENDPOINT)
                .ifPresent(this::purge);
    }

    /** 계정 삭제용 — 그 사람의 Data Endpoint 저장 SQL 전부. 공유되지 않는 것이라 주인과 함께 간다. */
    @Transactional
    public void deleteAllEndpointSql(String userId) {
        bookmarkRepository.findByUserIdAndSource(userId, SavedSqlSource.ENDPOINT.name()).forEach(this::purge);
    }

    private SavedSql requireEndpointOwned(Long bookmarkId, String userId) {
        return bookmarkRepository.findByBookmarkIdAndUserId(bookmarkId, userId)
                .filter(b -> b.resolveSource() == SavedSqlSource.ENDPOINT)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    private void writeEndpointTexts(Long bookmarkId, String sqlTemplate, String formatFieldsJson) {
        String id = String.valueOf(bookmarkId);
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, id, FIELD_SQL_TEMPLATE, sqlTemplate);
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, id, FIELD_FORMAT_FIELDS,
                formatFieldsOrNone(formatFieldsJson));
    }

    /**
     * 다시 돌릴 템플릿의 보관 형태 — 저장 SQL 과 같은 관문의 이름 해소·Code Mapping 을 마친 셰이핑 전 본문이고, 파라미터·날짜 자리는
     * 풀지 않고 남긴다. 좌표가 빈 행은 템플릿이 읽는 semantic table 의 소스에서 풀고, 비활성 소스에서도 푼다 — 이름 해소는 DB 에
     * 닿지 않는다.
     *
     * @return 풀 소스가 유도되지 않거나(소스가 갈린 문장), 관문이 거부하거나 자리를 되돌리지 못하면 받은 그대로
     */
    private String storedForm(String userId, Long universeId, Long universeSourceId, String sqlTemplate) {
        if (sqlTemplate == null || sqlTemplate.isBlank()) {
            return sqlTemplate;
        }
        SqlTemplatePlaces places = SqlTemplatePlaces.hold(sqlTemplate);
        String body = places.sql();
        Long source = universeSourceId != null ? universeSourceId
                : statementSourcePlanner.deriveBinding(body, userId, universeId);
        Optional<DbSource> conn = source == null ? Optional.empty() : universeService.dbConnectionForBinding(source);
        if (conn.isEmpty()) {
            return sqlTemplate;
        }
        try {
            // 거부를 저장 거절로 올리지 않는다 — 이 저장물들은 제 실행 경로(소스가 갈린 문장을 나눠 도는 보고서 실행 등)로 이미 돌았고,
            // 그 경로가 받는 문장을 한 소스의 관문은 거부할 수 있다. 받은 그대로 두면 다시 돌 때 관문이 새로 푼다.
            Optional<String> stored = dbBrowseService.storedFormOn(conn.get(), userId, body)
                    .flatMap(places::release);
            if (stored.isEmpty()) {
                log.info("[bookmark] 보관 형태로 풀지 못해 받은 그대로 둔다 (universeSourceId={})", source);
            }
            return stored.orElse(sqlTemplate);
        } catch (RuntimeException e) {
            log.warn("[bookmark] 보관 형태로 풀다 실패해 받은 그대로 둔다 (universeSourceId={}): {}",
                    source, e.toString());
            return sqlTemplate;
        }
    }

    // "없음" 은 어느 저장 경로든 [] 하나다. 빈 문자열은 칸을 남기지 않아(text_store 는 빈 값을 쓰지 않는다) 읽을 때 옛 컬럼으로 떨어진다.
    private static String formatFieldsOrNone(String formatFieldsJson) {
        return formatFieldsJson == null || formatFieldsJson.isBlank() ? "[]" : formatFieldsJson;
    }

    private static String trimTitle(String title) {
        String t = title == null ? "" : title.trim();
        return Utf8Text.truncateToBytes(t, SavedSql.MAX_TITLE);
    }

    private static boolean isReportOwnedBy(SavedSql bookmark, String ownerUserId) {
        return Objects.equals(bookmark.getUserId(), ownerUserId)
                && bookmark.resolveSource() == SavedSqlSource.REPORT;
    }

    // 기록이 없는 행(이 기록이 생기기 전에 저장된 것)은 소유자 단위로 허용한다 — 이관하지 않는다.
    private boolean madeBy(SavedSql bookmark, Long reportId) {
        Long madeBy = madeByReportId(bookmark);
        return madeBy == null || madeBy.equals(reportId);
    }

    // 행이 아니라 DB 를 읽는다 — 같은 트랜잭션이 방금 UPDATE 문으로 적은 값을 올라와 있던 행은 모른다.
    private Long madeByReportId(SavedSql bookmark) {
        return bookmarkRepository.madeByReportIdOf(bookmark.getBookmarkId());
    }

    /** 소유·출처 검사를 하지 않는다 — 지워도 되는 행인지는 호출자가 가린 뒤 부른다. */
    @Transactional
    public void purge(SavedSql bookmark) {
        // 보고서의 참조는 여기서 비운다 — DB FK 는 NO ACTION 이라 FK 가 있는 배포에서는 삭제가 막히고, 없는 배포에서는 참조가 끊긴 채 남는다.
        reportRepository.findByBookmarkId(bookmark.getBookmarkId()).forEach(report -> report.detachSavedSql());
        textStoreService.deleteByEntity(TextStoreEntityType.SQL_BOOKMARK, String.valueOf(bookmark.getBookmarkId()));
        if (bookmark.getEndpointId() != null) {
            // Data Endpoint 의 질문 칸·도구 이름 선점·받는 사람 — 범위 해체처럼 endpoint 를 거치지 않고 행을 지우는 길에서도 함께 간다.
            textStoreService.deleteByEntity(TextStoreEntityType.REPORT_MCP_QUERY, bookmark.getEndpointId());
            toolNameRepository.deleteByBookmarkId(bookmark.getBookmarkId());
            shareTargetRepository.deleteByBookmarkId(bookmark.getBookmarkId());
        }
        bookmarkRepository.delete(bookmark);
    }

    /**
     * 이 Saved SQL 의 SQL 이 나갈 소스. 저장물을 <b>대신 실행하는</b> 소비자(리포트의 dataset 실행)가
     * 쓴다 — SQL 만 가져다 자기 좌표로 돌리면 같은 저장물이 소비처마다 다른 소스로 간다. 행은 소유자로 찾는다.
     */
    public DbSource resolveExecutionTarget(Long bookmarkId, String ownerId) {
        SavedSql bookmark = bookmarkRepository.findByBookmarkIdAndUserId(bookmarkId, ownerId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        return resolveTarget(bookmark);
    }

    /**
     * bookmark 의 날짜 템플릿을 바인딩한 resolved SQL 만 반환한다 — 실행은 하지 않는다.
     *
     * <p><b>이 서비스는 SQL 을 실행하지 않는다.</b> 호출자가 자기 실행 경로로 돌리며, 그 경로가
     * 셰이핑을 건다 — 저장물은 셰이핑 전 본문이라 실행하려는 자리가 곧 셰이핑을 걸어야 하는 자리다.
     * 리포트 실행 경로(refresh)는 이 SQL 을 federation 경로로 돌려야
     * federation(첨부 표 조인) 리포트가 main DB 직행으로 깨지지 않는다.
     */
    public String resolveBoundSql(Long bookmarkId, String userId) {
        return resolveBoundSql(bookmarkId, userId, null);
    }

    public String resolveBoundSql(Long bookmarkId, String userId, Map<String, String> overrides) {
        SavedSql bookmark = bookmarkRepository.findByBookmarkIdAndUserId(bookmarkId, userId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        String sqlTemplate = textStoreService.read(
                TextStoreEntityType.SQL_BOOKMARK, String.valueOf(bookmarkId), FIELD_SQL_TEMPLATE);
        return formatFieldResolver.resolve(sqlTemplate, formatFieldsOf(bookmark), overrides);
    }

    private SavedSqlDetailResponse toDetailResponse(SavedSql bookmark) {
        String bookmarkIdStr = String.valueOf(bookmark.getBookmarkId());
        return new SavedSqlDetailResponse(
                bookmark.getBookmarkId(),
                bookmark.getUserId(),
                textStoreService.read(TextStoreEntityType.SQL_BOOKMARK, bookmarkIdStr, FIELD_SQL_TEMPLATE),
                textStoreService.read(TextStoreEntityType.SQL_BOOKMARK, bookmarkIdStr, FIELD_ORIGINAL_SQL),
                formatFieldsOf(bookmark),
                textStoreService.read(TextStoreEntityType.SQL_BOOKMARK, bookmarkIdStr, FIELD_ORIGINAL_QUESTION),
                bookmark.getCreatedAt(),
                bookmark.getUpdatedAt(),
                originOf(bookmark, bookmark.getParameterOrigin())
        );
    }

    // 칸이 없는 행 — Data Endpoint 의 것은 그 endpoint 가 선언했고, 나머지는 분석이 만들었다.
    private static ParameterOrigin originOf(SavedSql bookmark, String stored) {
        ParameterOrigin origin = parseOrigin(stored);
        if (origin != null) return origin;
        return bookmark.resolveSource() == SavedSqlSource.ENDPOINT ? ParameterOrigin.DATA_ENDPOINT : ParameterOrigin.ANALYSIS;
    }

    /** 모르는 값은 칸이 없는 것과 같다 — null. */
    public static ParameterOrigin parseOrigin(String stored) {
        if (stored == null || stored.isBlank()) return null;
        try {
            return ParameterOrigin.valueOf(stored);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
