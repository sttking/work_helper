package com.daquv.quvi.service.report;

import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.entity.ReportRowsMark;
import com.daquv.quvi.entity.ReportRowsMarkState;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.StoredRows;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ReportRowsMarkRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.report.ReportDataSlots.ValueSlot;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Report dataset rows의 분리 저장.
 *
 * <p>세 namespace:
 *   - {@code CUSTOM_REPORT_DATA} + entity_id=reportId(Long→String): 저장된 보고서. save / refresh.
 *     <b>소유자의 canonical 스냅샷</b>이며 소유자만 덮어쓴다.
 *   - {@code CUSTOM_REPORT_DATA_VIEWER} + entity_id="{reportId}:{userId}": 범위에 공유된 보고서를
 *     남이 열었을 때 그 사람 권한으로 다시 조회한 행. 사람마다 칸이 따로라, 나중에 연 사람이
 *     앞사람 것을 덮어쓰지 않는다. 칸마다 문장 지문이 등록돼({@link ReportDataSlots}) 소유자가 SQL 을 고치면
 *     읽는 쪽이 이 칸을 버린다.
 *   - {@code CUSTOM_REPORT_DATA_VALUES} + entity_id="{reportId}:{userId}:{idx}"(초안이면 "d{draftId}:…"): 화면이 값을
 *     넣어 다시 읽은 dataset 하나의 행. 사람·dataset 마다 칸이 따로이고 다른 값이 오면 바꿔 쓴다. 위 두 칸은 건드리지 않는다.
 *   - {@code CUSTOM_REPORT_DATA_DRAFT} + entity_id=draftId(String, "draft-xxx"): 저장 전 미리보기(렌더 미리보기·
 *     기간 방식 미리보기)와 chip SQL 편집이 실행한 행의 transient storage. draftId 는 화면이 보관하는 식별자 — 한 번의
 *     호출 단위인 workflowId 와는 다른 축. save 시점에 report namespace 로 마이그레이션되거나, save 안 하면
 *     마지막 쓰기로부터 유예 시간 뒤 정리({@code ReportRowsSweepScheduler})가 거둔다.
 *   어느 칸이 누구의 것이고 언제 어느 문장으로 쓰였나는 칸에 두지 않고 {@link ReportDataSlots} 가 든다.
 *
 * <p>field 구조 (두 namespace 공통):
 *   - {@code ds:{idx}:meta}: label / columnMetadata / rowCount JSON
 *   - {@code ds:{idx}:cols}: 캐리어 헤더({@code List<ColumnHeader>}) JSON — 0행이어도 스키마 보존
 *   - {@code ds:{idx}:row:{n}}: positional row-array({@code Object[]}) JSON
 *
 * <p><b>힙 한도를 넘은 dataset 의 행은 그 칸에 없다</b> — meta 의 {@code rowsRef} 가 가리키는
 * {@code CUSTOM_REPORT_DATA_ROWS} 칸에 {@code row:{n}} 으로 산다. 실행이 결과를 batch 로 흘려
 * 소유가 없는 칸({@code S:} 로 시작)에 쓰고, 저장이 그 칸을 저장하는 칸의 것({@link #ownerPrefix})으로
 * 옮긴다. 그래서 큰 결과는 쓰기·읽기 어느 쪽에서도 힙에 통째로 올라오지 않는다. 행 칸은 소유한 칸 하나만
 * 가리킨다 — 다른 칸에 저장되면 복사해 간다. 그래야 칸 하나를 지울 때 남의 행을 같이 지우지 않는다.
 * 더는 가리키지 않는 행 칸은 그 자리에서 지우지 않고 표시({@link ReportRowsMark})만 한다 — 정리
 * ({@code ReportRowsSweepScheduler})가 조각으로 나눠 거둔다.
 *
 * <p><b>⚠ durable store — 저장 포맷 version tolerant read</b>: 이 store 는 결과 캐시(단명)와 달리 리포트
 * 수명만큼 <b>영속</b>한다. 그래서 쓰기 포맷은 캐리어(헤더 슬롯 + positional 행)로 바꾸되, <b>읽기는
 * 배포 전 저장된 구 포맷(row-object JSON)을 그대로 읽어낼 수 있어야 한다</b>. 판별자는 <b>행 JSON 의
 * 첫 non-space 문자</b>다:
 * <ul>
 *   <li>{@code '['} → <b>신 포맷</b>(positional {@code Object[]} 배열). 헤더는 {@code ds:{idx}:cols} 슬롯.</li>
 *   <li>{@code '{'} → <b>구 포맷</b>(row-object). 배포 이전에 저장된 리포트. 헤더 슬롯이 없으므로 첫
 *       구-행의 keySet 에서 컬럼 순서를 유도해 positional 로 접는다(타입은 {@link ColumnType#OTHER}).</li>
 * </ul>
 * 이건 wire-legacy 가 아니라 <b>저장 포맷 version 문제</b>다 — 라이브 경로의 first-row keySet
 * 재구성 금지가 아니라, 이미 디스크에 영속된 바이트를 하위호환으로 읽어내는 경로다.
 * 저장은 항상 dataset 의 칸을 통째로 지우고 다시 쓰므로 한 dataset 이 두 포맷을 섞어 갖지 않는다(refresh/
 * save 시 신 포맷으로 재기입 — 칸 하나만 바꾸는 저장은 다른 칸의 포맷을 그대로 둔다).
 *
 * <p>모든 응답 경로(save/refresh/detail/render-preview)는 응답 본문에 rows 를
 * 인라인하지 않고 클라이언트(iframe)가 dataset 별 lazy-fetch 한다 — 그래서 데이터 크기와 무관하게
 * 응답이 가볍고 전송 한도에 걸리지 않는다.
 */
@Slf4j
@Service
public class ReportDataStorageService implements UserDeletionParticipant {

    /** 한 페이지에 싣는 행 수의 상한 — 화면이 한 번에 받아 가는 크기와 같다. 넘는 요청은 거절이 아니라 이 값으로 깎는다. */
    static final int MAX_PAGE_SIZE = 16000;

    static final String FIELD_DS_META_FMT = "ds:%d:meta";
    static final String FIELD_DS_COLS_FMT = "ds:%d:cols";
    static final String FIELD_DS_ROW_PREFIX_FMT = "ds:%d:row:";
    /** 답이 연 저장 전 초안의 문서와 화면 코드(JSON) — 답의 frame 은 초안 id 만 싣고, 화면이 이것을 받아 간다. */
    static final String FIELD_DRAFT_VIEW = "_view";
    /**
     * 그 실행에 권한 셰이핑이 걸렸다는 고지(JSON 문자열 목록)를 두는 컬럼의 크기(UTF-8 byte) — 소유자 칸은 보고서 행에, 사람 칸은 그 칸의
     * 등록 행에 둔다. 칸의 행과 함께 적는 이유는 두 번째 열람부터는 실행이 없어 셰이핑 사실을 다시 알 길이 없기 때문이다 — 다시 알아내려면
     * 규칙 엔진이 한 번 더 돈다.
     */
    public static final int ACCESS_NOTICES_MAX_BYTES = 1000;

    static final String FIELD_ROW_PREFIX = "row:";
    static final String META_ROWS_REF = "rowsRef";
    /** 아직 어느 칸의 것도 아닌 행 칸 — 실행이 흘리는 중이거나, 저장되지 못하고 버려진 것이다. */
    static final String SPOOL_PREFIX = "S:";
    private static final String VIEWER_TAG = "V";
    private static final DateTimeFormatter SPOOL_STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    private final TextStoreService textStoreService;
    private final TextStoreRepository textStoreRepository;
    private final ReportRowsMarkRepository markRepository;
    private final ReportDataSlots dataSlots;
    private final ObjectMapper objectMapper;

    /**
     * 한 dataset 의 행을 힙에 두는 상한. 넘는 결과는 저장소로 흘리고 앞부분만 든다 — 결과를 자르는 값이
     * 아니다. 큰 결과를 쓰는 화면은 페이지로 읽고, 힙에 남는 앞부분은 agent 의 표본과 렌더 확인에 쓰인다.
     */
    private final int inlineRowLimit;

    // 생성자로 받는다 — field 주입이면 손으로 만든 인스턴스는 0 을 들고 1 행 한도로 조용히 돈다.
    public ReportDataStorageService(TextStoreService textStoreService, TextStoreRepository textStoreRepository,
                                    ReportRowsMarkRepository markRepository, ReportDataSlots dataSlots,
                                    ObjectMapper objectMapper,
                                    @Value("${quvi.report.inline-row-limit:${quvi.custom-report.inline-row-limit:10000}}") int inlineRowLimit) {
        this.textStoreService = textStoreService;
        this.textStoreRepository = textStoreRepository;
        this.markRepository = markRepository;
        this.dataSlots = dataSlots;
        this.objectMapper = objectMapper;
        this.inlineRowLimit = inlineRowLimit;
    }

    /**
     * dataset rows + per-dataset meta 를 한 트랜잭션으로 일괄 영속화.
     *
     * <p>구조: 광역 {@link TextStoreService#deleteByEntity} 한 번 + per-field INSERT
     * 일괄 ({@link TextStoreService#insertBatchFields}). {@code writeBatchFields} 대신
     * insert-only 변종을 쓰는 이유는 fields.size() 가 dataset row 수에 비례해
     * 수만 개로 늘어나기 때문 — {@code writeBatchFields} 의 내부 DELETE-IN 은
     * deleteByEntity 직후라서 지울 row 가 0 이지만, IN-list 자체가 DB
     * parameter 한계(PG 65k bind, Oracle 1k IN-list)를 넘으면 single statement 가
     * 실패한다. insert-only 변종은 그 폭탄 자체를 제거.
     *
     * <p>null dataset (삭제된 slot) 은 skip. 다음 refresh 가 어차피 idx 를 새로 부여하므로
     * 잔여 row 가 남아도 dataset_N 매핑은 깨지지 않으나, 일관성을 위해 호출 측이 cleanup 가능.
     */
    @Transactional
    public void saveDatasets(Long reportId, List<DatasetInfo> datasets) {
        if (reportId == null) return;
        if (saveDatasetsInternal(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(reportId), datasets,
                "reportId=" + reportId)) {
            dataSlots.snapshotWritten(reportId, Instant.now());
        }
    }

    /**
     * 새 행을 하나도 얻지 못한 갱신의 저장 — 칸은 {@link #saveDatasets} 처럼 다시 쓰되 스냅샷 시각과 소유자 고지는 두어, 옛 행이
     * 지금 조회한 것으로 보이지 않고 그 행에 걸린 고지도 남는다.
     */
    @Transactional
    public void saveKeptDatasets(Long reportId, List<DatasetInfo> datasets) {
        if (reportId == null) return;
        saveDatasetsInternal(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(reportId), datasets,
                "reportId=" + reportId);
    }

    /**
     * 저장 전 미리보기·chip SQL 편집의 transient 저장. draftId namespace 사용.
     * save 가 이 행을 넘겨받아 report namespace 에 저장하고 draft 칸을 지운다({@code ReportService#tryMigrateFromDraft}).
     *
     * <p>처음 쓴 사람이 초안의 소유자가 된다 — lazy-fetch endpoint 가 그것으로 ownership 을 가른다. 소유자가 없는 쓰기({@code ownerUserId}
     * 가 비었다)는 아직 누구의 것도 아닌 초안에만 쓴다.
     *
     * @throws BusinessException NOT_AUTHORIZED — 이미 다른 사람이 소유한 draftId 다
     */
    @Transactional
    public void saveDatasetsByDraft(String draftId, String ownerUserId, List<DatasetInfo> datasets) {
        if (draftId == null || draftId.isBlank()) return;
        if (datasets == null || datasets.isEmpty()) {
            requireDraftWritableBy(draftId, ownerUserId);
            return;
        }
        dataSlots.claimDraft(draftId, blankToNull(ownerUserId), Instant.now());
        saveDatasetsInternal(TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT, draftId, datasets, "draftId=" + draftId);
    }

    /**
     * 답이 연 저장 전 초안의 문서를 그 초안 칸에 둔다. 소유자·쓰기 시각도 함께 적어, 저장되지 않은 초안은 행과 같이 정리가 거둔다.
     *
     * <p>함정: {@link #saveDatasetsByDraft} 는 칸을 비우고 다시 쓰므로 이 문서도 지운다 — 같은 초안의 행을 쓴 뒤에 부른다.
     *
     * @throws BusinessException NOT_AUTHORIZED — 이미 다른 사람이 소유한 draftId 다
     */
    @Transactional
    public void saveDraftView(String draftId, String ownerUserId, String view) {
        if (draftId == null || draftId.isBlank() || ownerUserId == null || ownerUserId.isBlank()) {
            throw new IllegalArgumentException("초안 id 와 소유자가 있어야 초안의 문서를 둘 수 있다");
        }
        dataSlots.claimDraft(draftId, ownerUserId, Instant.now());
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT, draftId, FIELD_DRAFT_VIEW, view);
    }

    /** {@link #saveDraftView} 가 둔 문서. 없거나(정리됨·행을 다시 써 지워짐) 문서가 없는 초안이면 null. 소유자 확인은 호출자 몫이다. */
    @Transactional(readOnly = true)
    public String readDraftView(String draftId) {
        if (draftId == null || draftId.isBlank()) return null;
        return textStoreService.read(TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT, draftId, FIELD_DRAFT_VIEW);
    }

    /**
     * 범위에 공유된 보고서를 남이 열었을 때, <b>그 사람 권한으로</b> 다시 조회한 행을 그 사람 칸에
     * 둔다. 소유자의 canonical 스냅샷({@code CUSTOM_REPORT_DATA})은 건드리지 않는다 — 한 슬롯을
     * 나눠 쓰면 나중에 연 사람의 행이 앞사람 것을 덮어써서, 보고서가 마지막에 연 사람의 권한으로
     * 보이게 된다.
     *
     * <p>{@code srcStamp} 는 이 행이 어느 문장에서 나왔는지의 지문이다 — 소유자가 SQL 을 고치면
     * 지문이 달라지고, 읽는 쪽이 그것만 보고 이 칸을 버린다. 무효화를 쓰는 자리마다 호출하는 대신
     * 읽는 자리 한 곳에서 판정하려는 것이다(빠뜨릴 자리가 없다).
     */
    @Transactional
    public void saveDatasetsForViewer(Long reportId, String viewerUserId, String srcStamp,
                                       List<String> notices, List<DatasetInfo> datasets) {
        if (reportId == null || viewerUserId == null || viewerUserId.isBlank()) return;
        String entityId = viewerEntityId(reportId, viewerUserId);
        String logSuffix = "reportId=" + reportId + ", viewer=" + viewerUserId;
        if (!saveDatasetsInternal(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, entityId, datasets, logSuffix)) {
            return;
        }
        // 빈 지문을 적으면 읽는 쪽이 값이 있다고 본다.
        dataSlots.viewerWritten(reportId, viewerUserId, blankToNull(srcStamp), noticesColumn(notices), Instant.now());
    }

    /** 이 사람 칸에 함께 사는 고지 문장. 없으면 빈 목록 — 셰이핑이 안 걸린 실행이다. */
    @Transactional(readOnly = true)
    public List<String> readViewerNotices(Long reportId, String viewerUserId) {
        if (reportId == null || viewerUserId == null || viewerUserId.isBlank()) return List.of();
        return parseNotices(dataSlots.viewerNotices(reportId, viewerUserId), "reportId=" + reportId + ", viewer=" + viewerUserId);
    }

    /**
     * 소유자 스냅샷을 만든 실행의 고지. {@link #saveDatasets} 뒤에 부른다 — 그 저장이 칸을 통째로 다시 쓰므로, 고지를 모르는
     * 경로가 행을 다시 쓰면 앞 실행의 고지도 함께 지워진다(남으면 지금 행에 걸리지 않은 고지가 뜬다).
     */
    @Transactional
    public void saveOwnerNotices(Long reportId, List<String> notices) {
        if (reportId == null || notices == null || notices.isEmpty()) return;
        dataSlots.ownerNotices(reportId, noticesColumn(notices));
    }

    /** 소유자 스냅샷에 함께 사는 고지 문장. 없으면 빈 목록이다. */
    @Transactional(readOnly = true)
    public List<String> readOwnerNotices(Long reportId) {
        if (reportId == null) return List.of();
        return parseNotices(dataSlots.ownerNotices(reportId), "reportId=" + reportId);
    }

    /** 소유자 스냅샷이 마지막으로 바뀐(저장·갱신) 시각. 그 시각을 적기 전에 쓴 스냅샷이거나 스냅샷이 없으면 null. */
    @Transactional(readOnly = true)
    public Instant snapshotWrittenAt(Long reportId) {
        if (reportId == null) return null;
        return dataSlots.snapshotWrittenAt(reportId);
    }

    /** 초안 칸의 마지막 쓰기 시각 — 초안의 행은 이보다 앞서 돌았다. 없으면 null. */
    @Transactional(readOnly = true)
    public Instant draftWrittenAt(String draftId) {
        if (draftId == null || draftId.isBlank()) return null;
        return dataSlots.draftWrittenAt(draftId);
    }

    /** 이 사람 칸이 그 사람 권한으로 다시 채워진 시각. 없으면 null. */
    @Transactional(readOnly = true)
    public Instant viewerSnapshotWrittenAt(Long reportId, String viewerUserId) {
        if (reportId == null || viewerUserId == null || viewerUserId.isBlank()) return null;
        return dataSlots.viewerWrittenAt(reportId, viewerUserId);
    }

    private List<String> parseNotices(String raw, String logSuffix) {
        if (raw == null || raw.isBlank()) return List.of();
        try {
            return objectMapper.readValue(raw, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            log.warn("고지 역직렬화 실패 - {}: {}", logSuffix, e.getMessage());
            return List.of();
        }
    }

    /**
     * 컬럼에 둘 값. 고지가 없으면 null. 고지는 {@code AccessNotices} 의 정해진 문장이라 컬럼을 넘으면 코드의 잘못이다 — 잘라 두면 사람이
     * 읽을 경고가 깨진 채 나가므로 쓰지 않고 던진다.
     */
    private String noticesColumn(List<String> notices) {
        if (notices == null || notices.isEmpty()) return null;
        String json;
        try {
            json = objectMapper.writeValueAsString(notices);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        if (Utf8Text.exceedsBytes(json, ACCESS_NOTICES_MAX_BYTES)) {
            throw new IllegalStateException("권한 셰이핑 고지가 컬럼(" + ACCESS_NOTICES_MAX_BYTES + " byte)을 넘는다: " + json);
        }
        return json;
    }

    /** 이 사람 칸에 지금 문장의 행이 이미 채워져 있나. 지문이 다르면 없는 것으로 친다. */
    @Transactional(readOnly = true)
    public boolean hasFreshViewerSnapshot(Long reportId, String viewerUserId, String srcStamp) {
        if (reportId == null || viewerUserId == null || viewerUserId.isBlank()) return false;
        String stored = dataSlots.viewerSrcStamp(reportId, viewerUserId);
        return stored != null && stored.equals(srcStamp);
    }

    @Transactional(readOnly = true)
    public ReportDatasetPageDto getDatasetPageForViewer(Long reportId, String viewerUserId,
                                                               int datasetIdx, int page, int size) {
        if (reportId == null || viewerUserId == null || viewerUserId.isBlank()) {
            return emptyPage(reportId, datasetIdx, Math.max(0, page), Math.max(1, Math.min(size, MAX_PAGE_SIZE)));
        }
        return readDatasetPage(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER,
                viewerEntityId(reportId, viewerUserId), reportId, datasetIdx, page, size);
    }

    @Transactional(readOnly = true)
    public List<DatasetInfo> getAllDatasetsForViewer(Long reportId, String viewerUserId) {
        if (reportId == null || viewerUserId == null || viewerUserId.isBlank()) return List.of();
        return readAllDatasets(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER,
                viewerEntityId(reportId, viewerUserId));
    }

    /** 이 보고서의 <b>모든</b> 사람 칸과 값 칸을 비운다. 공유를 내리거나 보고서를 지울 때 부르는 자리다. */
    @Transactional
    public void deleteViewerSnapshots(Long reportId) {
        if (reportId == null) return;
        List<String> ids = dataSlots.viewersOf(reportId).stream()
                .map(userId -> viewerEntityId(reportId, userId))
                .toList();
        dropRowsOfAll(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, ids);
        textStoreService.deleteByEntityIds(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, ids);
        dataSlots.forgetViewersOf(reportId);
        deleteValueRuns(String.valueOf(reportId));
    }

    /**
     * 이 사람의 칸을 모든 보고서에서 비운다 — 사용자 삭제가 부른다. 칸의 행은 그 사람 권한으로 돈 것이라,
     * 남겨 두면 같은 id 로 다시 만든 계정이 문장 지문만 맞으면 다시 돌지 않고 그 행을 받는다.
     */
    @Override
    @Transactional
    public void purgeForUserDeletion(String viewerUserId) {
        if (viewerUserId == null || viewerUserId.isBlank()) return;
        List<Long> reportIds = dataSlots.reportsViewedBy(viewerUserId);
        List<String> mine = reportIds.stream().map(reportId -> viewerEntityId(reportId, viewerUserId)).toList();
        // 칸만 지우면 칸이 가리키던 따로 둔 행은 표지 없이 남아 정리가 줍지 못한다 — 먼저 표지를 단다.
        dropRowsOfAll(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, mine);
        textStoreService.deleteByEntityIds(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, mine);
        reportIds.forEach(reportId -> dataSlots.forgetViewer(reportId, viewerUserId));
        List<ValueSlot> values = dataSlots.valuesOfUser(viewerUserId);
        List<String> valueIds = values.stream().map(ValueSlot::entityId).toList();
        dropRowsOfAll(TextStoreEntityType.CUSTOM_REPORT_DATA_VALUES, valueIds);
        textStoreService.deleteByEntityIds(TextStoreEntityType.CUSTOM_REPORT_DATA_VALUES, valueIds);
        values.forEach(dataSlots::forgetValue);
        // 그 사람의 초안도 — 남기면 같은 id 로 새로 만든 계정이 정리 전까지 그 초안을 제 것으로 연다.
        dataSlots.draftsOwnedBy(viewerUserId).forEach(this::deleteByDraft);
    }

    /** 초안의 값 칸 id 머리 — 보고서 id(숫자)와 겹치지 않는다. */
    public static final String DRAFT_VALUE_KEY = "d";

    /** 값 칸을 이 dataset 하나의 행으로 바꿔 쓴다 — 지문은 그 행을 낸 정의와 값이다. */
    @Transactional
    public void saveValueRun(ValueSlot slot, String stamp, DatasetInfo ds) {
        List<DatasetInfo> datasets = new ArrayList<>();
        for (int i = 0; i < slot.datasetIdx(); i++) {
            datasets.add(null);
        }
        datasets.add(ds);
        if (saveDatasetsInternal(TextStoreEntityType.CUSTOM_REPORT_DATA_VALUES, slot.entityId(), datasets,
                "values=" + slot.entityId())) {
            dataSlots.valueWritten(slot, blankToNull(stamp));
        }
    }

    /** 값 칸에 이 정의·값의 행이 이미 있나. */
    @Transactional(readOnly = true)
    public boolean hasFreshValueRun(ValueSlot slot, String stamp) {
        String stored = dataSlots.valueSrcStamp(slot);
        return stored != null && stored.equals(stamp);
    }

    /** 값 칸이 이 정의·값의 것일 때만 그 페이지. 다른 값의 칸이거나 읽는 동안 바뀌었으면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<ReportDatasetPageDto> getValueRunPage(ValueSlot slot, String stamp, Long reportId,
                                                          int page, int size) {
        if (!hasFreshValueRun(slot, stamp)) {
            return Optional.empty();
        }
        ReportDatasetPageDto read = readDatasetPage(TextStoreEntityType.CUSTOM_REPORT_DATA_VALUES, slot.entityId(),
                reportId, slot.datasetIdx(), page, size);
        // READ COMMITTED 에서는 한 트랜잭션이어도 문장마다 새 커밋을 본다 — 앞의 확인만으로는 그 뒤에 바뀐 칸의 행이 섞인다.
        return hasFreshValueRun(slot, stamp) ? Optional.of(read) : Optional.empty();
    }

    private void deleteValueRuns(String owner) {
        List<String> ids = dataSlots.valuesOf(owner).stream().map(ValueSlot::entityId).toList();
        dropRowsOfAll(TextStoreEntityType.CUSTOM_REPORT_DATA_VALUES, ids);
        textStoreService.deleteByEntityIds(TextStoreEntityType.CUSTOM_REPORT_DATA_VALUES, ids);
        dataSlots.forgetValuesOf(owner);
    }

    /** entityId 는 "{reportId}:{userId}" — userId 에 ':' 가 없으므로 앞부분만으로 보고서가 갈린다. */
    private static String viewerEntityId(Long reportId, String viewerUserId) {
        return reportId + ":" + viewerUserId;
    }

    /**
     * Draft owner 만 별도 갱신 없이 빠르게 조회 — verifyDraftOwnership 의 핫패스.
     */
    @Transactional(readOnly = true)
    public String readDraftOwner(String draftId) {
        if (draftId == null || draftId.isBlank()) return null;
        return blankToNull(dataSlots.draftOwner(draftId));
    }

    /**
     * 이 사람이 이 draftId 에 써도 되는가 — 아직 아무도 안 쓴 id 이거나 이 사람의 것이어야 한다. draftId 는 요청 본문으로도
     * 들어오고 8자리 hex 라 맞힐 수 있다: 막지 않으면 다시 쓰기가 남의 draft 를 비우고 소유자를 바꿔 단다.
     *
     * @throws BusinessException NOT_AUTHORIZED — 이미 다른 사람이 소유한 draftId 다
     */
    @Transactional(readOnly = true)
    public void requireDraftWritableBy(String draftId, String userId) {
        String owner = readDraftOwner(draftId);
        if (owner != null && !owner.equals(userId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /** 칸을 이 dataset 들로 통째로 다시 쓴다. 쓴 것이 없으면(빈 목록) false — 칸은 그대로다. */
    private boolean saveDatasetsInternal(TextStoreEntityType entityType, String entityId,
                                          List<DatasetInfo> datasets, String logSuffix) {
        if (datasets == null || datasets.isEmpty()) return false;

        String owner = ownerPrefix(entityType, entityId);
        // 다시 쓰기 전에 지금 가리키는 행 칸을 읽어 둔다 — 새 스냅샷이 안 가리키면 거둘 대상이다.
        Set<String> previous = rowsRefsOf(entityType, entityId);
        Set<String> referenced = new HashSet<>();
        Map<String, String> fields = new LinkedHashMap<>();
        for (int idx = 0; idx < datasets.size(); idx++) {
            DatasetInfo ds = datasets.get(idx);
            if (ds == null) continue;
            putDatasetFields(fields, idx, ds, owner, referenced, logSuffix);
        }

        // 기존 dataset rows 전체 cleanup (idx 가 줄어든 경우 잔여 row 제거)
        textStoreService.deleteByEntity(entityType, entityId);
        // deleteByEntity 가 (entityType, entityId) 의 모든 row 를 비웠으므로
        // 후속 쓰기는 INSERT 만. fields 가 수만 단위로 커도 IN-list 폭발 없음.
        textStoreService.insertBatchFields(entityType, entityId, fields);
        // 이전 스냅샷의 행 칸은 표시만 한다 — 위 교체와 같은 트랜잭션이라 교체가 실패하면 표시도 없다. 수백만 행을
        // 이 트랜잭션에서 지우면 같은 저장소의 다른 쓰기가 그 뒤에 줄을 선다(SL Branch merge 가 timeout 난다).
        for (String ref : previous) {
            if (!referenced.contains(ref)) markRows(ref, ReportRowsMarkState.DROP);
        }

        log.info("report dataset rows 저장 완료 - {}, datasetCount={}, storedApart={}",
                logSuffix, datasets.size(), referenced.size());
        return true;
    }

    /**
     * 보고서 정식 스냅샷에서 {@code slots} 의 칸(idx → dataset, null 불가)만 바꿔 쓴다 — 다른 chip 의 행은 읽지도 다시
     * 쓰지도 않는다. 칸을 지우는 데는 쓰지 않는다: 지울 때는 {@link #saveDatasets} 로 목록을 통째로 쓴다.
     */
    @Transactional
    public void saveDatasetSlots(Long reportId, Map<Integer, DatasetInfo> slots) {
        if (reportId == null || slots == null || slots.isEmpty()) return;
        TextStoreEntityType entityType = TextStoreEntityType.CUSTOM_REPORT_DATA;
        String entityId = String.valueOf(reportId);
        String logSuffix = "reportId=" + reportId;

        String owner = ownerPrefix(entityType, entityId);
        Map<Integer, String> previous = rowsRefsByIdx(entityType, entityId);
        Set<String> referenced = new HashSet<>();
        Map<String, String> fields = new LinkedHashMap<>();
        for (Map.Entry<Integer, DatasetInfo> e : slots.entrySet()) {
            putDatasetFields(fields, e.getKey(), e.getValue(), owner, referenced, logSuffix);
        }

        for (int idx : slots.keySet()) {
            // "ds:1:" 은 "ds:10:" 의 접두가 아니다 — 끝의 ':' 가 다른 칸을 막는다.
            textStoreService.deleteByFieldPrefix(entityType, entityId, "ds:" + idx + ":");
        }
        textStoreService.insertBatchFields(entityType, entityId, fields);
        // 전량 재기입이 하던 대로 앞 실행의 고지를 걷는다(snapshotWritten) — 남으면 바뀐 칸에 걸리지 않은 고지가 뜬다.
        dataSlots.snapshotWritten(reportId, Instant.now());

        Set<String> kept = new HashSet<>(referenced);
        previous.forEach((idx, ref) -> {
            if (!slots.containsKey(idx)) kept.add(ref);
        });
        for (String ref : previous.values()) {
            if (!kept.contains(ref)) markRows(ref, ReportRowsMarkState.DROP);
        }

        log.info("report dataset 칸 저장 완료 - {}, slots={}, storedApart={}",
                logSuffix, slots.keySet(), referenced.size());
    }

    private void putDatasetFields(Map<String, String> fields, int idx, DatasetInfo ds, String owner,
                                  Set<String> referenced, String logSuffix) {
        SqlResult rawData = ds.getRawData();
        List<ColumnHeader> cols = rawData != null ? rawData.columns() : Collections.emptyList();
        StoredRows stored = ds.getStoredRows();
        // 따로 사는 행은 이 칸에 다시 쓰지 않는다 — 힙에 든 것은 앞부분뿐이다.
        List<Object[]> rows = stored != null || rawData == null ? Collections.emptyList() : rawData.rows();

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("idx", idx);
        meta.put("label", ds.getLabel());
        meta.put("userQuestion", ds.getUserQuestion());
        meta.put("columnMetadata", ds.getColumnMetadata());
        if (stored != null) {
            String ref = claimRows(stored.ref(), owner);
            if (!ref.equals(stored.ref())) {
                ds.setRows(rawData, new StoredRows(ref, stored.totalRows()));
            }
            referenced.add(ref);
            meta.put(META_ROWS_REF, ref);
            meta.put("rowCount", stored.totalRows());
        } else {
            meta.put("rowCount", rows.size());
        }
        putMask(meta, META_MASK_OPERATORS, ds.getOperatorMask());
        putMask(meta, META_MASK_USERS, ds.getUserMask());
        if (ds.getAccessRules() != null && !ds.getAccessRules().isEmpty()) {
            meta.put(META_ACCESS_RULES, ds.getAccessRules());
        }
        fields.put(String.format(FIELD_DS_META_FMT, idx),
                serializeRequired(meta, logSuffix, "ds:" + idx + ":meta"));

        // 캐리어 헤더 슬롯 — 0행이어도 스키마를 보존한다. 신 포맷 판별의 앵커이기도 하다.
        fields.put(String.format(FIELD_DS_COLS_FMT, idx),
                serializeRequired(cols, logSuffix, "ds:" + idx + ":cols"));

        // 행은 positional Object[] 로 저장 — 헤더가 순서를 정한다.
        String rowPrefix = String.format(FIELD_DS_ROW_PREFIX_FMT, idx);
        for (int r = 0; r < rows.size(); r++) {
            fields.put(rowPrefix + r, serializeRow(rows.get(r), logSuffix, rowPrefix + r));
        }
    }

    /** 이 칸이 소유한 행 칸 id 의 앞부분. 칸 종류마다 머리글자가 달라 서로의 접두가 되지 않는다. */
    static String ownerPrefix(TextStoreEntityType entityType, String entityId) {
        String tag = switch (entityType) {
            case CUSTOM_REPORT_DATA -> "R";
            case CUSTOM_REPORT_DATA_DRAFT -> "D";
            case CUSTOM_REPORT_DATA_VIEWER -> VIEWER_TAG;
            case CUSTOM_REPORT_DATA_VALUES -> "P";
            default -> throw new IllegalArgumentException("dataset 칸이 아니다: " + entityType);
        };
        return tag + entityId + ":";
    }

    /**
     * 행 칸을 {@code owner} 의 것으로 만든다 — 이미 그 칸의 것이면 그대로, 소유가 없으면 옮기고, 다른 칸의
     * 것이면 복사한다. 어느 쪽도 행을 JVM 으로 읽지 않는다.
     */
    private String claimRows(String ref, String owner) {
        if (ref.startsWith(owner)) {
            // 이 칸이 이미 버린 행 칸을 다시 가리키려 한다 — 그 사이 다른 저장이 스냅샷을 바꿨고 이쪽은 옛 목록을 들고
            // 있다. 정리가 이미 지우고 있을 수 있어 행 수만 맞고 행은 빈 dataset 이 되므로, 늦게 온 저장이 진다.
            if (markRepository.existsByRowsRef(ref)) {
                throw new IllegalStateException("이미 거두는 중인 dataset 행 칸이다: " + ref);
            }
            return ref;
        }
        boolean spool = ref.startsWith(SPOOL_PREFIX);
        // 옮기거나 복사할 칸이 이미 거둘 대상이면 정리가 지우는 중일 수 있다 — 덜 옮긴 행을 새 스냅샷으로 삼지 않는다.
        // 실행 중인 칸은 열 때의 표시(open)를 든 채로 오는 것이 정상이다.
        ReportRowsMarkState mark = markRepository.findState(ref).orElse(null);
        if (mark == ReportRowsMarkState.DROP || (!spool && mark != null)) {
            throw new IllegalStateException("이미 거두는 중인 dataset 행 칸이다: " + ref);
        }
        String to = owner + newRowsToken();
        int moved = spool
                ? textStoreService.moveEntity(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS, ref, to)
                : textStoreService.copyEntity(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS, ref, to);
        if (moved == 0) {
            // 앞부분만 들고 저장하면 행 수는 N 인데 행은 없는 dataset 이 된다 — 조용히 그렇게 두지 않는다.
            throw new IllegalStateException("저장할 dataset 행 칸이 없다: " + ref);
        }
        if (spool) {
            forgetRows(ref);
        }
        return to;
    }

    /** 이 칸의 dataset 들이 지금 가리키는 행 칸. meta 만 읽는다. */
    private Set<String> rowsRefsOf(TextStoreEntityType entityType, String entityId) {
        return new HashSet<>(rowsRefsByIdx(entityType, entityId).values());
    }

    /** {@link #rowsRefsOf} 의 idx 별 판 — 행 칸이 따로 없는 dataset 은 빠진다. */
    private Map<Integer, String> rowsRefsByIdx(TextStoreEntityType entityType, String entityId) {
        Map<Integer, String> refs = new HashMap<>();
        for (int idx : scanPresentIndices(entityType, entityId)) {
            String ref = readMeta(entityType, entityId, String.format(FIELD_DS_META_FMT, idx), idx).rowsRef;
            if (ref != null) refs.put(idx, ref);
        }
        return refs;
    }

    /** 칸을 지우기 전에 부른다 — 그 칸이 가리키던 행 칸을 거둘 대상으로 표시한다. */
    private void dropRowsOf(TextStoreEntityType entityType, String entityId) {
        for (String ref : rowsRefsOf(entityType, entityId)) {
            markRows(ref, ReportRowsMarkState.DROP);
        }
    }

    /** {@link #dropRowsOf} 의 여러 칸 판 — 칸마다 묻지 않고 meta 를 묶어 읽어, 표시는 행 칸이 따로 있는 칸에만 남는다. */
    private void dropRowsOfAll(TextStoreEntityType entityType, List<String> entityIds) {
        Map<String, Map<String, String>> metas = textStoreService.readBatchByFieldPrefixAndSuffix(
                entityType, entityIds, "ds:", ":meta");
        Set<String> refs = new HashSet<>();
        metas.forEach((entityId, byField) -> byField.forEach((field, raw) -> {
            int idx = datasetIdxOf(field);
            if (idx < 0) return;
            String ref = parseMeta(raw, entityType, entityId, idx).rowsRef;
            if (ref != null) refs.add(ref);
        }));
        for (String ref : refs) {
            markRows(ref, ReportRowsMarkState.DROP);
        }
    }

    /** {@code ds:N:meta} 의 N. 모양이 다르면 -1. */
    private static int datasetIdxOf(String fieldName) {
        int firstColon = fieldName.indexOf(':');
        int secondColon = fieldName.indexOf(':', firstColon + 1);
        if (firstColon < 0 || secondColon < 0) return -1;
        try {
            return Integer.parseInt(fieldName.substring(firstColon + 1, secondColon));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void markRows(String ref, ReportRowsMarkState state) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (markRepository.mark(ref, state, now) == 0) {
            markRepository.insert(ref, state, now);
        }
    }

    private void forgetRows(String ref) {
        markRepository.forget(ref);
    }

    /** 실행 중인 결과의 행을 받을 빈 칸을 연다. 저장이 이 칸을 소유 칸으로 옮기고, 못 옮긴 칸은 묵으면 치운다. */
    @Transactional
    public String openRows() {
        String ref = SPOOL_PREFIX + newRowsToken();
        markRows(ref, ReportRowsMarkState.OPEN);
        return ref;
    }

    /** {@link #openRows} 로 연 칸에 행을 이어 쓴다. {@code startIndex} 는 이 batch 첫 행의 번호다. */
    @Transactional
    public void appendRows(String ref, int startIndex, List<Object[]> rows) {
        if (ref == null || rows == null || rows.isEmpty()) return;
        Map<String, String> fields = new LinkedHashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            String field = FIELD_ROW_PREFIX + (startIndex + i);
            fields.put(field, serializeRow(rows.get(i), "rowsRef=" + ref, field));
        }
        textStoreService.insertBatchFields(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS, ref, fields);
    }

    /** 저장하지 않기로 한 실행의 행 칸을 버린다 — 표시만 하고 정리가 거둔다. */
    @Transactional
    public void discardRows(String ref) {
        if (ref == null) return;
        markRows(ref, ReportRowsMarkState.DROP);
    }

    /**
     * 거둘 행 칸 — 버린 것 전부와, {@code openBefore} 전에 열고 저장되지 못한 것.
     *
     * @param limit 한 번에 낼 개수의 상한
     */
    @Transactional(readOnly = true)
    public List<String> rowsToSweep(Instant openBefore, int limit) {
        return markRepository.findDue(LocalDateTime.ofInstant(openBefore, ZoneOffset.UTC), PageRequest.of(0, limit));
    }

    /** 거둘 행 칸의 행을 최대 {@code limit} 개 지우고 지운 개수를 낸다 — 0 이면 비었다. 조각마다 커밋한다. */
    public int sweepRowsSlice(String ref, int limit) {
        return textStoreService.deleteFieldsSlice(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS, ref, limit);
    }

    /** 다 비운 행 칸의 표시를 지운다. */
    @Transactional
    public void finishSweep(String ref) {
        forgetRows(ref);
    }

    public int inlineRowLimit() {
        return Math.max(1, inlineRowLimit);
    }

    private static String newRowsToken() {
        return SPOOL_STAMP.format(Instant.now()) + ":" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    /**
     * 페이지 단위 dataset rows 조회. row:{n} 의 numeric 순서 유지 — 행 번호가 연속이라 이름을 직접 만든다.
     */
    @Transactional(readOnly = true)
    public ReportDatasetPageDto getDatasetPage(Long reportId, int datasetIdx, int page, int size) {
        if (reportId == null) {
            return emptyPage(reportId, datasetIdx, Math.max(0, page), Math.max(1, Math.min(size, MAX_PAGE_SIZE)));
        }
        return readDatasetPage(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(reportId),
                reportId, datasetIdx, page, size);
    }

    /**
     * 저장 전 draft 의 페이지 단위 조회. draftId namespace.
     */
    @Transactional(readOnly = true)
    public ReportDatasetPageDto getDatasetPageByDraft(String draftId, int datasetIdx,
                                                             int page, int size) {
        if (draftId == null || draftId.isBlank()) {
            return emptyPage(null, datasetIdx, Math.max(0, page), Math.max(1, Math.min(size, MAX_PAGE_SIZE)));
        }
        return readDatasetPage(TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT, draftId,
                null, datasetIdx, page, size);
    }

    private ReportDatasetPageDto readDatasetPage(TextStoreEntityType entityType, String entityId,
                                                        Long reportId, int datasetIdx,
                                                        int page, int size) {
        String rowPrefix = String.format(FIELD_DS_ROW_PREFIX_FMT, datasetIdx);
        String metaField = String.format(FIELD_DS_META_FMT, datasetIdx);
        String colsField = String.format(FIELD_DS_COLS_FMT, datasetIdx);

        DatasetMetaSnapshot metaSnap = readMeta(entityType, entityId, metaField, datasetIdx);
        // 캐리어 헤더 슬롯 — 신 포맷이면 존재, 구 포맷이면 부재(아래 tolerant read 가 행에서 유도).
        List<ColumnHeader> colsSlot = readColsSlot(entityType, entityId, colsField);

        int safePage = Math.max(0, page);
        // ⚠️ 페이지 크기를 16000 행으로 캡한다 — 한 페이지가 전송 한도를 넘지 않게 하려는 것이다.
        // 실효 한도는 경로마다 다르다: WS 프레임은 app.websocket.text-buffer-size(1MB),
        // HTTP 는 app.webclient.max-in-memory-size(128MB). 둘 중 작은 쪽이 실질 상한이므로
        // 행이 커지면 이 캡보다 프레임 한도가 먼저 걸린다.
        int safeSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        List<String> rowJsonList = metaSnap.rowsRef != null
                ? readRowPage(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS, metaSnap.rowsRef, FIELD_ROW_PREFIX,
                        safePage, safeSize, metaSnap.rowCount)
                : readRowPage(entityType, entityId, rowPrefix, safePage, safeSize, metaSnap.rowCount);
        SqlResult carrier = assembleCarrier(colsSlot, rowJsonList,
                rowsSource(entityType, entityId, datasetIdx, metaSnap.rowsRef));

        return ReportDatasetPageDto.builder()
                .reportId(reportId)
                .datasetIdx(datasetIdx)
                .label(metaSnap.label)
                .columnMetadata(metaSnap.columnMetadata)
                .page(safePage)
                .size(safeSize)
                .totalRows(metaSnap.rowCount)
                .operatorMask(metaSnap.operatorMaskOver(carrier.columns()))
                .userMask(metaSnap.userMaskOver(carrier.columns()))
                .columns(carrier.columns())
                .rows(carrier.rows())
                .accessRules(metaSnap.accessRules)
                .build();
    }

    // 행 이름을 정렬해 OFFSET 으로 건너뛰는 질의는 페이지마다 prefix 의 모든 행 이름을 정렬한다 — 번호로 직접 읽는다.
    // total 이 0 이면(옛 meta 에 rowCount 가 없다) 끝을 모르므로 자르지 않고, 없는 번호는 읽혀 오지 않을 뿐이다.
    private List<String> readRowPage(TextStoreEntityType entityType, String entityId, String rowPrefix,
                                     int page, int size, int total) {
        long from = (long) page * size;
        long to = total > 0 ? Math.min(from + size, total) : from + size;
        if (from >= to) {
            return Collections.emptyList();
        }
        List<String> fieldNames = new ArrayList<>((int) (to - from));
        for (long n = from; n < to; n++) {
            fieldNames.add(rowPrefix + n);
        }
        Map<String, String> rowJsons = textStoreService.readBatchMultiField(
                        entityType, List.of(entityId), fieldNames)
                .getOrDefault(entityId, Collections.emptyMap());
        List<String> rowJsonList = new ArrayList<>(fieldNames.size());
        for (String fn : fieldNames) {
            rowJsonList.add(rowJsons.get(fn));
        }
        return rowJsonList;
    }

    private ReportDatasetPageDto emptyPage(Long reportId, int datasetIdx, int page, int size) {
        return ReportDatasetPageDto.builder()
                .reportId(reportId)
                .datasetIdx(datasetIdx)
                .label(null)
                .columnMetadata(null)
                .page(page)
                .size(size)
                .totalRows(0)
                .columns(Collections.emptyList())
                .rows(Collections.emptyList())
                .build();
    }

    /**
     * 한 보고서의 모든 dataset 을 rawData 포함하여 한 번에 읽는다.
     *
     * <p>페이지 진입 / render-preview 가 storage 의
     * 마지막 snapshot 을 read-only 로 재사용할 때 사용. SQL 재실행 없이
     * 직전 save/refresh 시점의 rows 를 메모리에 복원한다 — 따로 사는 행({@code rowsRef})은 앞부분만
     * 올리고 {@link DatasetInfo#getStoredRows()} 에 좌표를 싣는다. 그 dataset 을 다시 저장하면 행은 옮겨
     * 가거나 그대로 남는다(다시 쓰지 않는다).
     *
     * <p>인덱스 슬롯 보존: ds:N:meta 가 존재하지 않는 idx 슬롯은 결과 List
     * 의 해당 자리에 null 을 두어 view spec 의 dataset_N 매핑 (label 기준이
     * 아닌 index 기준) 이 깨지지 않게 한다.
     *
     * @return 인덱스 순서대로 정렬된 List. 데이터가 없으면 빈 List.
     */
    @Transactional(readOnly = true)
    public List<DatasetInfo> getAllDatasets(Long reportId) {
        if (reportId == null) return List.of();
        return readAllDatasets(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(reportId));
    }

    /** 보고서 정식 스냅샷의 한 칸. 그 칸이 없으면 null. */
    @Transactional(readOnly = true)
    public DatasetInfo getDataset(Long reportId, int datasetIdx) {
        if (reportId == null) return null;
        String entityId = String.valueOf(reportId);
        if (!scanPresentIndices(TextStoreEntityType.CUSTOM_REPORT_DATA, entityId).contains(datasetIdx)) return null;
        return readSingleDatasetFull(TextStoreEntityType.CUSTOM_REPORT_DATA, entityId, datasetIdx);
    }

    @Transactional(readOnly = true)
    public List<DatasetInfo> getAllDatasetsByDraft(String draftId) {
        if (draftId == null || draftId.isBlank()) return List.of();
        return readAllDatasets(TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT, draftId);
    }

    /**
     * 지금 이 보고서 스냅샷에 행이 들어 있는 dataset idx.
     *
     * <p>행을 한 줄도 읽지 않는다 — "어느 슬롯이 비었나" 만 필요한 호출자가
     * {@link #getAllDatasets} 로 전량 역직렬화를 부르지 않게 하려는 자리다.
     */
    @Transactional(readOnly = true)
    public Set<Integer> presentDatasetIndices(Long reportId) {
        if (reportId == null) return Set.of();
        return scanPresentIndices(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(reportId));
    }

    /**
     * ds:N:meta field 이름만 스캔해 영속된 idx 집합을 낸다.
     */
    private Set<Integer> scanPresentIndices(TextStoreEntityType entityType, String entityId) {
        // prefix "ds:" 만 걸면 칸 안에 든 ds:N:row:M 이름이 행 수만큼 따라온다 — suffix 까지 DB 에서 건다.
        List<String> metaFields = textStoreRepository.findFieldNamesWithPrefixAndSuffix(
                entityType.code(), entityId, "ds:", ":meta");

        Set<Integer> presentIndices = new HashSet<>();
        for (String fn : metaFields) {
            int firstColon = fn.indexOf(':');
            int secondColon = fn.indexOf(':', firstColon + 1);
            if (firstColon < 0 || secondColon < 0) continue;
            try {
                presentIndices.add(Integer.parseInt(fn.substring(firstColon + 1, secondColon)));
            } catch (NumberFormatException ignored) {
                // malformed — skip
            }
        }
        return presentIndices;
    }

    /**
     * 한 칸이 행 밖에서 알려 주는 것 — 행 수와 가릴 판정. 행은 읽지 않는다.
     *
     * @param rowCount 칸에 든 행의 총수(행이 따로 사는 칸이어도 meta 의 총수다)
     */
    public record DatasetSummary(int rowCount, Map<Integer, MaskFormat> operatorMask,
            Map<Integer, MaskFormat> userMask) {
    }

    /**
     * {@link #getAllDatasets} 의 행 없는 판 — 열 때마다 모든 chip 의 행을 역직렬화하지 않고 "어느 칸이 있나·비었나·가리나"만
     * 판정하게 한다. 자리는 {@link #getAllDatasets} 와 같고(없는 idx 는 null), 데이터가 없으면 빈 목록이다.
     */
    @Transactional(readOnly = true)
    public List<DatasetSummary> getDatasetSummaries(Long reportId) {
        if (reportId == null) return List.of();
        return readAllSummaries(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(reportId));
    }

    @Transactional(readOnly = true)
    public List<DatasetSummary> getDatasetSummariesByDraft(String draftId) {
        if (draftId == null || draftId.isBlank()) return List.of();
        return readAllSummaries(TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT, draftId);
    }

    @Transactional(readOnly = true)
    public List<DatasetSummary> getDatasetSummariesForViewer(Long reportId, String viewerUserId) {
        if (reportId == null || viewerUserId == null || viewerUserId.isBlank()) return List.of();
        return readAllSummaries(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewerEntityId(reportId, viewerUserId));
    }

    private List<DatasetSummary> readAllSummaries(TextStoreEntityType entityType, String entityId) {
        Set<Integer> presentIndices = scanPresentIndices(entityType, entityId);
        int maxIdx = presentIndices.stream().mapToInt(Integer::intValue).max().orElse(-1);
        if (maxIdx < 0) return List.of();
        List<DatasetSummary> result = new ArrayList<>(maxIdx + 1);
        for (int i = 0; i <= maxIdx; i++) {
            if (!presentIndices.contains(i)) {
                result.add(null);
                continue;
            }
            DatasetMetaSnapshot meta = readMeta(entityType, entityId, String.format(FIELD_DS_META_FMT, i), i);
            List<ColumnHeader> cols = readColsSlot(entityType, entityId, String.format(FIELD_DS_COLS_FMT, i));
            result.add(new DatasetSummary(meta.rowCount(), meta.operatorMaskOver(cols), meta.userMaskOver(cols)));
        }
        return result;
    }

    private List<DatasetInfo> readAllDatasets(TextStoreEntityType entityType, String entityId) {
        Set<Integer> presentIndices = scanPresentIndices(entityType, entityId);
        int maxIdx = -1;
        for (int idx : presentIndices) {
            if (idx > maxIdx) maxIdx = idx;
        }

        if (maxIdx < 0) return List.of();

        List<DatasetInfo> result = new ArrayList<>(maxIdx + 1);
        for (int i = 0; i <= maxIdx; i++) {
            if (!presentIndices.contains(i)) {
                result.add(null);
                continue;
            }
            result.add(readSingleDatasetFull(entityType, entityId, i));
        }
        return result;
    }

    /**
     * 한 dataset 의 meta + 모든 rows 를 읽어 DatasetInfo 로 복원.
     *
     * <p>구현: {@link TextStoreService#readByFieldPrefixInIndexOrder} 로 prefix LIKE 단일
     * 쿼리. {@link TextStoreService#readBatchMultiField} 의 field 이름 IN clause read
     * 를 쓰면 row field 이름을 전부 나열해야 하고, 17k+ row dataset 에서는
     * {@link TextStoreService#IN_CHUNK} 단위로 쪼갠 쿼리가 수십 번 나간다.
     * prefix scan 은 (entity_type, entity_id, field_name) index 의 range scan 한 번이
     * 라 row 수에 비례한 cost — IN clause 보다 빠르고 안정적.
     */
    private DatasetInfo readSingleDatasetFull(TextStoreEntityType entityType, String entityId, int datasetIdx) {
        String metaField = String.format(FIELD_DS_META_FMT, datasetIdx);
        String colsField = String.format(FIELD_DS_COLS_FMT, datasetIdx);
        String rowPrefix = String.format(FIELD_DS_ROW_PREFIX_FMT, datasetIdx);

        DatasetMetaSnapshot metaSnap = readMeta(entityType, entityId, metaField, datasetIdx);
        List<ColumnHeader> colsSlot = readColsSlot(entityType, entityId, colsField);

        DatasetInfo ds = new DatasetInfo();
        ds.setLabel(metaSnap.label);
        ds.setColumnMetadata(metaSnap.columnMetadata);
        if (metaSnap.rowsRef != null) {
            List<String> head = readRowPage(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS, metaSnap.rowsRef,
                    FIELD_ROW_PREFIX, 0, inlineRowLimit(), metaSnap.rowCount);
            SqlResult carrier = assembleCarrier(colsSlot, head,
                    rowsSource(entityType, entityId, datasetIdx, metaSnap.rowsRef));
            ds.setRows(carrier, new StoredRows(metaSnap.rowsRef, metaSnap.rowCount));
            ds.setOperatorMask(metaSnap.operatorMaskOver(carrier.columns()));
            ds.setUserMask(metaSnap.userMaskOver(carrier.columns()));
            ds.setAccessRules(metaSnap.accessRules);
            return ds;
        }

        // 한 번의 prefix 읽기로 row:N 전부를 숫자 순서대로 — chunk 결합은 TextStoreService 몫이다.
        List<String> rowJsonList = new ArrayList<>(textStoreService.readByFieldPrefixInIndexOrder(
                entityType, entityId, rowPrefix).values());

        // userQuestion / sqlQuery / bookmarkId 는 storage 에 영속화 안 함 — 그
        // 정보는 entity / datasetsJson 에 있다. 여기서는 rawData(캐리어) 와 schema metadata 만 채움.
        // 이 칸에 행이 든 dataset 은 힙 한도 아래에서 쓰인 것이다(이전 배포에서 쓰인 것은 예외 — 다음 갱신이 옮긴다).
        SqlResult carrier = assembleCarrier(colsSlot, rowJsonList,
                rowsSource(entityType, entityId, datasetIdx, null));
        ds.setRows(carrier, null);
        ds.setOperatorMask(metaSnap.operatorMaskOver(carrier.columns()));
        ds.setUserMask(metaSnap.userMaskOver(carrier.columns()));
        ds.setAccessRules(metaSnap.accessRules);
        return ds;
    }

    /**
     * report 삭제 시 dataset rows 전체 cleanup. 사람 칸까지 함께 비운다 — 삭제 경로가 여럿이라
     * (소유자 삭제·범위 해체) 호출자마다 기억하게 두면 한 곳은 반드시 빠진다.
     */
    @Transactional
    public void deleteByReport(Long reportId) {
        if (reportId == null) return;
        dropRowsOf(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(reportId));
        textStoreService.deleteByEntity(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(reportId));
        deleteViewerSnapshots(reportId);
    }

    /**
     * draft 종료 / save 후 transient storage cleanup.
     */
    @Transactional
    public void deleteByDraft(String draftId) {
        if (draftId == null || draftId.isBlank()) return;
        dropRowsOf(TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT, draftId);
        textStoreService.deleteByEntity(TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT, draftId);
        dataSlots.forgetDraft(draftId);
        deleteValueRuns(DRAFT_VALUE_KEY + draftId);
    }

    /**
     * 마지막 쓰기가 {@code writtenBefore} 보다 앞선 draft 의 id — save 없이 떠난 draft 다.
     *
     * @param limit 한 번에 낼 개수의 상한
     */
    @Transactional(readOnly = true)
    public List<String> draftsToSweep(Instant writtenBefore, int limit) {
        return dataSlots.draftsWrittenBefore(writtenBefore, limit);
    }

    private DatasetMetaSnapshot readMeta(TextStoreEntityType entityType, String entityId, String metaField, int datasetIdx) {
        return parseMeta(textStoreService.read(entityType, entityId, metaField), entityType, entityId, datasetIdx);
    }

    private DatasetMetaSnapshot parseMeta(String raw, TextStoreEntityType entityType, String entityId, int datasetIdx) {
        if (raw == null || raw.isBlank()) {
            return new DatasetMetaSnapshot(null, null, 0);
        }
        try {
            Map<String, Object> meta = objectMapper.readValue(raw, new TypeReference<Map<String, Object>>() {});
            Map<Integer, MaskFormat> operatorMask = readMask(meta.get(META_MASK_OPERATORS));
            Map<Integer, MaskFormat> userMask = readMask(meta.get(META_MASK_USERS));
            if (operatorMask == null || userMask == null) {
                log.warn("dataset Masking 판정을 읽지 못해 모든 컬럼을 가린다 - entityType={}, entityId={}, idx={}",
                        entityType, entityId, datasetIdx);
            }
            // 꺼내기와 null 처리를 한 식으로 둔다 — Objects.toString(x, null) 은 x 가 null 이면 null 이다.
            return new DatasetMetaSnapshot(
                    Objects.toString(meta.get("label"), null),
                    Objects.toString(meta.get("columnMetadata"), null),
                    meta.get("rowCount") instanceof Number n ? n.intValue() : 0,
                    operatorMask == null ? Map.of() : operatorMask, userMask == null ? Map.of() : userMask,
                    Objects.toString(meta.get(META_ROWS_REF), null),
                    operatorMask == null || userMask == null,
                    readAccessRules(meta.get(META_ACCESS_RULES)));
        } catch (JsonProcessingException e) {
            log.warn("dataset meta 역직렬화 실패 — 모든 컬럼을 가린다 - entityType={}, entityId={}, idx={}, msg={}",
                    entityType, entityId, datasetIdx, e.getMessage());
            return new DatasetMetaSnapshot(null, null, 0, Map.of(), Map.of(), null, true, null);
        }
    }

    // 행·열·meta 용 — 빈 값으로 두면 읽는 쪽이 그 행을 건너뛰어 rowCount 와 행 수가 어긋난 스냅샷이 저장 성공으로 남는다.
    // 저장을 실패시켜 트랜잭션을 되돌리고 앞 스냅샷을 그대로 둔다.
    private String serializeRequired(Object value, String logSuffix, String fieldHint) {
        if (value == null) return "";
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("report dataset 저장 직렬화 실패 - " + logSuffix + ", field=" + fieldHint, e);
        }
    }

    // 행 하나마다 남기면 한 페이지(최대 MAX_PAGE_SIZE 행)가 같은 WARN 을 수천 줄 쓴다 —
    // 행 helper 는 세기만 하고, 칸을 아는 호출자가 끝에 한 줄로 남긴다.
    private static final class RowFailures {
        private int count;
        private String firstMessage;

        void add(JsonProcessingException e) {
            if (count++ == 0) firstMessage = e.getMessage();
        }
    }

    private static String rowsSource(TextStoreEntityType entityType, String entityId, int datasetIdx, String rowsRef) {
        String source = "entityType=" + entityType + ", entityId=" + entityId + ", idx=" + datasetIdx;
        return rowsRef != null ? source + ", rowsRef=" + rowsRef : source;
    }

    private String serializeRow(Object[] row, String logSuffix, String fieldHint) {
        return serializeRequired(row == null ? null : withoutBinary(row), logSuffix, fieldHint);
    }

    // report 행 칸은 text 만 담는다 — byte[] 를 그대로 넘기면 JSON writer 가 base64 로 부어 넣는다.
    // 결과 행 저장소·미리보기·내보내기와 같은 크기 표시로 바꾼다.
    private static Object[] withoutBinary(Object[] row) {
        Object[] out = null;
        for (int c = 0; c < row.length; c++) {
            if (row[c] instanceof byte[] bytes) {
                if (out == null) out = row.clone();
                out[c] = "<binary " + bytes.length + " bytes>";
            }
        }
        return out == null ? row : out;
    }

    private Map<String, Object> deserializeMapOrEmpty(String json, RowFailures failures) {
        if (json == null || json.isBlank()) return Collections.emptyMap();
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (JsonProcessingException e) {
            failures.add(e);
            return Collections.emptyMap();
        }
    }

    // ===== 캐리어 tolerant read (durable store 포맷 version) =====

    /** {@code ds:{idx}:cols} 슬롯 → 캐리어 헤더. 슬롯 부재(구 포맷)면 빈 리스트. */
    private List<ColumnHeader> readColsSlot(TextStoreEntityType entityType, String entityId, String colsField) {
        String raw = textStoreService.read(entityType, entityId, colsField);
        if (raw == null || raw.isBlank()) {
            return Collections.emptyList();
        }
        try {
            JsonNode arr = objectMapper.readTree(raw);
            return headersFromNode(arr);
        } catch (JsonProcessingException e) {
            log.warn("report cols 역직렬화 실패 - field={}, msg={}", colsField, e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 저장된 행 JSON 목록 + (선택적) 헤더 슬롯 → 캐리어 {@link SqlResult}. <b>durable store 포맷 version
     * tolerant read</b>: 각 행 JSON 의 첫 non-space 문자로 포맷을 판별한다 —
     * {@code '['} = 신 positional 배열, {@code '{'} = 구 row-object(배포 전 저장분).
     *
     * <p>헤더 결정: (1) {@code colsSlot} 이 있으면 그것이 권위(신 포맷). (2) 없으면(구 포맷) 첫 구-행의
     * keySet 에서 컬럼 순서를 유도하고 타입은 {@link ColumnType#OTHER}(구 데이터엔 소스 타입 정보 없음).
     * 라이브 경로의 금지 패턴이 아니라, 이미 영속된 바이트를 하위호환으로 읽는 저장-포맷 경로다.
     */
    private SqlResult assembleCarrier(List<ColumnHeader> colsSlot, List<String> rowJsonList, String rowsSource) {
        List<ColumnHeader> header = (colsSlot != null && !colsSlot.isEmpty())
                ? new ArrayList<>(colsSlot) : null;
        List<String> legacyOrder = null; // 구 포맷 헤더 유도 시 컬럼 이름 순서
        List<Object[]> rows = new ArrayList<>(rowJsonList.size());
        RowFailures failures = new RowFailures();

        for (String json : rowJsonList) {
            if (json == null || json.isBlank()) {
                continue; // 빈 슬롯 방어 — 직렬화 실패로 "" 가 저장된 행은 skip.
            }
            char c0 = firstNonSpace(json);
            if (c0 == '[') {
                // 신 포맷 — positional Object[].
                rows.add(parsePositionalRow(json, failures));
            } else {
                // 구 포맷 — row-object. 첫 행에서 컬럼 순서/헤더를 유도(없을 때만).
                Map<String, Object> m = deserializeMapOrEmpty(json, failures);
                if (legacyOrder == null) {
                    legacyOrder = (header != null)
                            ? columnNamesOf(header)          // colsSlot 존재 + 구-행(비정상 혼재) — 이름 매핑
                            : new ArrayList<>(m.keySet());   // 순수 구 포맷 — keySet 으로 유도
                    if (header == null) {
                        header = new ArrayList<>(legacyOrder.size());
                        for (String name : legacyOrder) {
                            header.add(new ColumnHeader(name, ColumnType.OTHER));
                        }
                    }
                }
                Object[] arr = new Object[legacyOrder.size()];
                for (int i = 0; i < legacyOrder.size(); i++) {
                    arr[i] = m.get(legacyOrder.get(i));
                }
                rows.add(arr);
            }
        }
        if (failures.count > 0) {
            log.warn("dataset row 역직렬화 실패 {}건 — 빈 행으로 읽었다 - {}, 첫 오류={}",
                    failures.count, rowsSource, failures.firstMessage);
        }
        return new SqlResult(header != null ? header : Collections.emptyList(), rows);
    }

    private Object[] parsePositionalRow(String json, RowFailures failures) {
        try {
            Object[] arr = objectMapper.readValue(json, Object[].class);
            return arr != null ? arr : new Object[0];
        } catch (JsonProcessingException e) {
            failures.add(e);
            return new Object[0];
        }
    }

    /**
     * 캐리어 헤더 JSON 배열 node → {@code List<ColumnHeader>}. 토큰(enum 이름)은 안전 valueOf, 미지 토큰은 OTHER.
     * {@code ds:N:cols} 슬롯과 render-preview 페이로드({@link ReportService})가 함께 쓴다 — 두 곳이 같은 헤더를
     * 읽어야 하니 파서를 따로 두지 않는다.
     */
    static List<ColumnHeader> headersFromNode(JsonNode arr) {
        List<ColumnHeader> cols = new ArrayList<>();
        if (arr == null || !arr.isArray()) {
            return cols;
        }
        for (JsonNode c : arr) {
            String name = c.path("name").asText(null);
            ColumnType type = parseColumnType(c.path("type"));
            Integer precision = c.has("precision") && !c.get("precision").isNull()
                    ? c.get("precision").asInt() : null;
            Integer scale = c.has("scale") && !c.get("scale").isNull()
                    ? c.get("scale").asInt() : null;
            cols.add(new ColumnHeader(name, type, precision, scale));
        }
        return cols;
    }

    private static ColumnType parseColumnType(JsonNode t) {
        if (t == null || t.isNull()) {
            return ColumnType.OTHER;
        }
        String s = t.asText(null);
        if (s == null || s.isBlank()) {
            return ColumnType.OTHER;
        }
        try {
            return ColumnType.valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return ColumnType.OTHER;
        }
    }

    private static List<String> columnNamesOf(List<ColumnHeader> header) {
        List<String> names = new ArrayList<>(header.size());
        for (ColumnHeader c : header) {
            names.add(c.name());
        }
        return names;
    }

    private static char firstNonSpace(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isWhitespace(c)) {
                return c;
            }
        }
        return ' ';
    }

    /**
     * @param rowsRef 행이 따로 사는 칸. null 이면 행은 이 칸의 {@code ds:{idx}:row:*} 에 있다
     * @param verdictUnreadable 판정이 적혀 있었으나 읽지 못했다 — 빈 판정("가릴 것 없음")으로 읽으면 원본이 모든
     *        열람자에게 나간다. 모든 열람자에게 모든 컬럼을 가리고, 다음 갱신이 판정을 다시 적는다
     * @param accessRules 이 행을 낸 문장에 들어간 Access Rule 의 사용자용 사본. 셰이핑이 없었으면 null
     */
    private record DatasetMetaSnapshot(String label, String columnMetadata, int rowCount,
            Map<Integer, MaskFormat> operatorMask, Map<Integer, MaskFormat> userMask, String rowsRef,
            boolean verdictUnreadable, List<Map<String, Object>> accessRules) {
        DatasetMetaSnapshot(String label, String columnMetadata, int rowCount) {
            this(label, columnMetadata, rowCount, Map.of(), Map.of(), null, false, null);
        }

        Map<Integer, MaskFormat> operatorMaskOver(List<ColumnHeader> columns) {
            return verdictUnreadable ? maskAll(columns) : operatorMask;
        }

        Map<Integer, MaskFormat> userMaskOver(List<ColumnHeader> columns) {
            return verdictUnreadable ? maskAll(columns) : userMask;
        }
    }

    private static Map<Integer, MaskFormat> maskAll(List<ColumnHeader> columns) {
        Map<Integer, MaskFormat> all = new LinkedHashMap<>();
        for (int c = 0; c < (columns == null ? 0 : columns.size()); c++) {
            all.put(c, MaskFormat.FULL);
        }
        return all;
    }

    private static final String META_MASK_OPERATORS = "maskOperators";
    private static final String META_MASK_USERS = "maskUsers";
    private static final String META_ACCESS_RULES = "accessRules";

    private static void putMask(Map<String, Object> meta, String key, Map<Integer, MaskFormat> mask) {
        if (mask == null || mask.isEmpty()) {
            return;
        }
        Map<String, String> out = new LinkedHashMap<>();
        mask.forEach((index, format) -> out.put(String.valueOf(index), format.token()));
        meta.put(key, out);
    }

    // 읽지 못한 항목은 버린다 — Masking 판정과 달리 덜 읽어도 행이 더 드러나지 않는다.
    private static List<Map<String, Object>> readAccessRules(Object raw) {
        if (!(raw instanceof List<?> stored)) {
            return null;
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : stored) {
            if (item instanceof Map<?, ?> rule) {
                Map<String, Object> copy = new LinkedHashMap<>();
                rule.forEach((key, value) -> copy.put(String.valueOf(key), value));
                out.add(copy);
            }
        }
        return out.isEmpty() ? null : out;
    }

    /**
     * 키가 없으면 빈 판정, 적혀 있으나 읽지 못하면 null. 위치를 못 읽은 항목 하나만 버려도 그 컬럼이 원본으로 나가므로
     * 그것도 읽지 못한 것이다.
     */
    private static Map<Integer, MaskFormat> readMask(Object raw) {
        if (raw == null) {
            return Map.of();
        }
        if (!(raw instanceof Map<?, ?> stored)) {
            return null;
        }
        Map<Integer, MaskFormat> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : stored.entrySet()) {
            try {
                out.put(Integer.valueOf(String.valueOf(entry.getKey())), MaskFormat.of(String.valueOf(entry.getValue())));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return out;
    }
}
