package com.daquv.quvi.service.sl.columnlabel;

import com.daquv.quvi.dto.columnlabel.ColumnLabelCreateRequest;
import com.daquv.quvi.dto.columnlabel.ColumnLabelDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelGroupDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelLens;
import com.daquv.quvi.dto.columnlabel.ColumnLabelSummaryDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelHistoryDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelUpdateRequest;
import com.daquv.quvi.dto.common.PageResponseDto;
import com.daquv.quvi.entity.ColumnLabel;
import com.daquv.quvi.entity.ColumnLabelHistoryAction;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ColumnLabelQueryRepository;
import com.daquv.quvi.repository.ColumnLabelRepository;
import com.daquv.quvi.service.agent.NodeConfigResolver;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelHistoryService.Snapshot;
import com.daquv.quvi.util.ListSort;
import com.daquv.quvi.util.PageBounds;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ColumnLabelManagementService {

    /** {@code status} 의 렌즈 — 따로 저장된 상태가 아니라 ACTIVE 중 게이트가 얼린 것만 본다. */
    public static final String AUTO_GATE_LENS = "AUTO_GATE";
    public static final int PAGE_MAX = 200;

    // 확정자·갱신 시각은 비어 있을 수 있다 — 페이지 질의가 문자열 JPQL 이라 NULLS LAST 를 받는다.
    public static final ListSort<ListSort.Property> PAGE_SORT = ListSort.of("column", Sort.Direction.ASC, Map.of(
            "column", ListSort.Property.of("columnName"),
            "label", ListSort.Property.of("label"),
            "type", ListSort.Property.of("displayType"),
            "reviewer", ListSort.Property.nullable("reviewedBy"),
            "updated", ListSort.Property.nullable("updatedAt")));

    // 값은 "Column 수로 정렬하는가" — 문구 순이 기본이고, Column 수 순은 같은 수끼리 문구 순이다.
    public static final ListSort<Boolean> GROUP_SORT = ListSort.of("label", Sort.Direction.ASC,
            Map.of("label", false, "columns", true));

    private final ColumnLabelRepository columnLabelRepository;
    private final ColumnLabelQueryRepository columnLabelQueryRepository;
    // 스코프 해소는 런타임 경로와 같은 자리를 지난다 — 규칙이 갈리면 화면과 실제가 어긋난다.
    private final ColumnLabelService columnLabelService;
    private final UniverseService universeService;
    private final ColumnLabelHistoryService historyService;
    private final NodeConfigResolver nodeConfigResolver;

    // ==================== Read ====================

    @Transactional(readOnly = true)
    public List<ColumnLabelDto> getColumnLabelsByStatus(String statusFilter) {
        PromptStatus status = PromptStatus.valueOf(statusFilter);
        return columnLabelRepository
                .findByStatusAndUniverseId(status, currentScope().universeId())
                .stream().map(this::toDto).toList();
    }

    /**
     * 운영 화면의 한 페이지. {@code query} 는 컬럼·라벨의 부분 문자열(대소문자 무시, 비우면 전부) —
     * 페이지를 서버가 자르므로 거르기도 서버가 해야 total 이 화면의 행과 맞는다.
     */
    @Transactional(readOnly = true)
    public PageResponseDto<ColumnLabelDto> getColumnLabelPage(String statusFilter, String query, int page, int size) {
        return getColumnLabelPage(statusFilter, query, null, page, size);
    }

    /**
     * {@code sort} 는 요청에 실려 온 {@code 열,방향} 그대로다 — 모르는 값은 열 이름순. {@code statusFilter} 는 쉼표로 이은
     * 상태({@link ColumnLabelLens#parse}) — 비우면 전부.
     */
    @Transactional(readOnly = true)
    public PageResponseDto<ColumnLabelDto> getColumnLabelPage(String statusFilter, String query, String sort,
                                                              int page, int size) {
        return labelPage(currentUserId(), statusFilter, query, sort, page, size);
    }

    /** {@link #getColumnLabelPage} 를 그 사람의 Universe 로 — agent 경로에는 요청 스레드의 로그인 사용자가 없다. */
    @Transactional(readOnly = true)
    public PageResponseDto<ColumnLabelDto> labelPage(String userId, String statusFilter, String query, String sort,
                                                     int page, int size) {
        Long universeId = columnLabelService.resolveScope(userId).universeId();
        Set<ColumnLabelLens> lenses = ColumnLabelLens.parse(statusFilter);
        ListSort.Resolved<ListSort.Property> resolved = PAGE_SORT.resolve(sort);
        PageRequest pageable = pageRequest(page, size);
        // 같은 이름의 행이 여럿일 수 있다 — 질의가 id 까지 걸어야 페이지 경계에서 행이 겹치거나 빠지지 않는다.
        List<ColumnLabelDto> content = columnLabelQueryRepository.find(universeId, lenses, query, resolved,
                (int) pageable.getOffset(), pageable.getPageSize()).stream().map(this::toDto).toList();
        long total = columnLabelQueryRepository.count(universeId, lenses, query);
        return PageResponseDto.from(new PageImpl<>(content, pageable, total), resolved.param());
    }

    /** 호출자 Universe 의 active main 에서 LABEL Node 가 켜져 있나 — 꺼져 있으면 새 Column Label 이 쌓이지 않는다. */
    @Transactional(readOnly = true)
    public boolean isLabelNodeOn() {
        return nodeConfigResolver.resolve(currentScope().universeId(), null, Set.of(AgentType.NL2SQL)).stream()
                .anyMatch(step -> step.getNodeType() == NodeType.LABEL);
    }

    /** 렌즈마다의 행 수. 검색어는 목록과 같이 걸어, 숫자를 눌러 거른 목록의 건수가 그 숫자와 맞는다. */
    @Transactional(readOnly = true)
    public ColumnLabelSummaryDto getSummary(String query) {
        return labelCounts(currentUserId(), query);
    }

    @Transactional(readOnly = true)
    public ColumnLabelSummaryDto labelCounts(String userId, String query) {
        return columnLabelQueryRepository.countByStatus(columnLabelService.resolveScope(userId).universeId(), query);
    }

    /**
     * 라벨 문구로 묶은 한 쪽 — 같은 문구가 붙은 Column 들을 한 번에 본다. 고른 상태·검색어에 맞는 행이 있는 묶음만 서고,
     * 묶음 안에는 그 문구의 모든 행이 선다.
     */
    @Transactional(readOnly = true)
    public PageResponseDto<ColumnLabelGroupDto> getLabelGroupPage(String statusFilter, String query, String sort,
                                                                  int page, int size) {
        return labelGroupPage(currentUserId(), statusFilter, query, sort, page, size);
    }

    @Transactional(readOnly = true)
    public PageResponseDto<ColumnLabelGroupDto> labelGroupPage(String userId, String statusFilter, String query,
                                                               String sort, int page, int size) {
        Long universeId = columnLabelService.resolveScope(userId).universeId();
        Set<ColumnLabelLens> lenses = ColumnLabelLens.parse(statusFilter);
        ListSort.Resolved<Boolean> resolved = GROUP_SORT.resolve(sort);
        PageRequest pageable = pageRequest(page, size);
        List<String> labels = columnLabelQueryRepository.findLabels(universeId, lenses, query,
                resolved.column(), resolved.ascending(), (int) pageable.getOffset(), pageable.getPageSize());
        long total = columnLabelQueryRepository.countLabels(universeId, lenses, query);
        Map<String, List<ColumnLabel>> byLabel = columnLabelQueryRepository.findByLabels(universeId, labels).stream()
                .sorted(GROUP_ROW_ORDER)
                .collect(Collectors.groupingBy(r -> groupKeyOf(r.getLabel(), labels), LinkedHashMap::new,
                        Collectors.toList()));
        List<ColumnLabelGroupDto> groups = new ArrayList<>();
        for (String label : labels) {
            groups.add(new ColumnLabelGroupDto(label,
                    byLabel.getOrDefault(label, List.of()).stream().map(this::toDto).toList()));
        }
        return PageResponseDto.from(new PageImpl<>(groups, pageable, total), resolved.param());
    }

    /**
     * 행을 붙일 묶음 키 — DB 가 GROUP BY 로 돌려준 키 중 하나다. 대소문자·끝 공백을 가리지 않는 collation(MSSQL·MySQL 기본)
     * 에서는 {@code Amount}·{@code amount} 가 한 묶음이고 키는 그중 하나라, 문구 그대로 맞추면 다른 표기의 행이 묶음에서 빠진다.
     */
    static String groupKeyOf(String label, List<String> keys) {
        if (keys.contains(label)) return label;
        String folded = foldLabel(label);
        return keys.stream().filter(k -> foldLabel(k).equals(folded)).findFirst().orElse(label);
    }

    private static String foldLabel(String s) {
        return s == null ? "" : s.stripTrailing().toLowerCase(Locale.ROOT);
    }

    // 묶음 안의 행 — ACTIVE 가 위, 내린 것이 아래, 같은 상태 안에서는 쓰이는 순서(사람이 정한 것, 그다음 최근 것)대로.
    private static final List<PromptStatus> STATUS_ORDER =
            List.of(PromptStatus.ACTIVE, PromptStatus.PENDING, PromptStatus.REJECTED, PromptStatus.DEACTIVE);
    private static final Comparator<ColumnLabel> GROUP_ROW_ORDER = Comparator
            .comparing((ColumnLabel r) -> STATUS_ORDER.indexOf(r.getStatus()))
            .thenComparing(ColumnLabel.PRECEDENCE.reversed());

    private static PageRequest pageRequest(int page, int size) {
        return PageBounds.of(Math.max(0, page), Math.max(1, Math.min(PAGE_MAX, size)));
    }

    @Transactional(readOnly = true)
    public List<ColumnLabelHistoryDto> getHistory(String columnName, int limit) {
        return history(currentUserId(), columnName, limit);
    }

    @Transactional(readOnly = true)
    public List<ColumnLabelHistoryDto> history(String userId, String columnName, int limit) {
        return historyService.recent(columnLabelService.resolveScope(userId).universeId(), columnName, limit);
    }

    @Transactional(readOnly = true)
    public ColumnLabelDto getColumnLabel(Long id) {
        ColumnLabel entity = columnLabelRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        return toDto(entity);
    }

    // ==================== Create ====================

    /**
     * 새 라벨은 언제나 <b>지금 선 Universe</b> 에 속한다. 요청이 실어 온 {@code universeId} 는 보지
     * 않는다 — 라벨은 그 소스 스키마의 어휘라 다른 Universe 에 꽂을 이유가 없고, System Admin 이라고 달라질
     * 이유도 없다(System Admin 이 Universe Admin 과 갈리는 자리는 Universe 밖이다).
     */
    @Transactional
    public ColumnLabelDto createColumnLabel(ColumnLabelCreateRequest request) {
        Long universeId = currentScope().universeId();

        ColumnLabel entity = ColumnLabel.builder()
                .columnName(request.getColumnName())
                .label(request.getLabel())
                .displayType(request.getDisplayType())
                .universeId(universeId)
                .status(PromptStatus.ACTIVE)
                .build();
        // 화면에서 운영자가 정한 라벨은 고정과 같다 — 확정자를 남겨야 PRECEDENCE 가 agent 행 위에 세운다.
        String actor = AuthContext.getCurrentUserId();
        entity.approve(actor);

        entity = columnLabelRepository.save(entity);
        historyService.record(ColumnLabelHistoryAction.CREATED, Snapshot.NONE, entity, actor);
        log.info("ColumnLabel 생성: id={}, columnName={}", entity.getId(), entity.getColumnName());
        return toDto(entity);
    }

    // ==================== Update ====================

    @Transactional
    public ColumnLabelDto updateColumnLabel(Long id, ColumnLabelUpdateRequest request) {
        ColumnLabel entity = columnLabelRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        Snapshot before = Snapshot.of(entity);

        // 소속 Universe 는 안 바꾼다 — 재배정은 한 라벨을 남의 Universe 로 옮기는 일이고, 그런 이동을
        // 정당화하는 자리가 없다(System Admin 도 마찬가지). 옛 global 행의 귀속은 마이그레이션 소관이다.
        entity.update(request.getLabel(), request.getDisplayType(),
                request.getStatus() != null ? PromptStatus.valueOf(request.getStatus()) : null);
        // 운영자가 문구나 상태를 정한 ACTIVE 행은 고정된 행이다 — auto-gate 표지가 남으면 agent 행으로 순위가
        // 매겨지고 게이트 렌즈에 계속 검토할 것으로 뜨며, agent 의 고정은 옆에 ACTIVE 를 하나 더 만든다.
        String actor = AuthContext.getCurrentUserId();
        if (entity.isActive() && (request.getLabel() != null || request.getStatus() != null)) {
            entity.approve(actor);
        }

        entity = columnLabelRepository.save(entity);
        historyService.record(ColumnLabelHistoryAction.EDITED, before, entity, actor);
        log.info("ColumnLabel 수정: id={}", id);
        return toDto(entity);
    }

    // ==================== Delete ====================

    @Transactional
    public void deleteColumnLabel(Long id) {
        ColumnLabel entity = columnLabelRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        transition(entity, ColumnLabel::deactivate, ColumnLabelHistoryAction.DEACTIVATED,
                AuthContext.getCurrentUserId());
        log.info("ColumnLabel 삭제(비활성화): id={}", id);
    }

    // ==================== Bulk ====================
    // 요청이 실어 온 id 는 호출자 Universe 의 행으로만 좁혀 잡는다 — 컨트롤러는 일괄 경로에 행별 게이트를
    // 두지 않으므로 여기가 그 게이트다. 남의 Universe 의 id 는 없는 id 처럼 건너뛴다.
    // 화면과 확인 카드가 같은 core 를 지난다 — 카드에는 요청 스레드의 로그인 사용자가 없어 행위자를 인자로 받는다.

    /** 일괄 연산 하나 — 받는 상태({@code from})가 아닌 행은 바꾸지 않고 건너뛴다. */
    public enum BulkAction {
        APPROVE(EnumSet.of(PromptStatus.PENDING, PromptStatus.REJECTED), PromptStatus.ACTIVE,
                ColumnLabelHistoryAction.APPROVED),
        REJECT(EnumSet.of(PromptStatus.PENDING, PromptStatus.ACTIVE), PromptStatus.REJECTED,
                ColumnLabelHistoryAction.REJECTED),
        DEACTIVATE(EnumSet.of(PromptStatus.ACTIVE, PromptStatus.REJECTED), PromptStatus.DEACTIVE,
                ColumnLabelHistoryAction.DEACTIVATED);

        private final Set<PromptStatus> from;
        private final PromptStatus to;
        private final ColumnLabelHistoryAction historyAction;

        BulkAction(Set<PromptStatus> from, PromptStatus to, ColumnLabelHistoryAction historyAction) {
            this.from = from;
            this.to = to;
            this.historyAction = historyAction;
        }

        public Set<PromptStatus> from() {
            return from;
        }

        public PromptStatus to() {
            return to;
        }

        private void apply(ColumnLabel label, String actor) {
            switch (this) {
                case APPROVE -> label.approve(actor);
                case REJECT -> label.reject(actor);
                case DEACTIVATE -> label.deactivate();
            }
        }
    }

    @Transactional
    public int bulkApprove(List<Long> ids) {
        return bulk(currentUserId(), BulkAction.APPROVE, ids).size();
    }

    @Transactional
    public int bulkReject(List<Long> ids) {
        return bulk(currentUserId(), BulkAction.REJECT, ids).size();
    }

    @Transactional
    public int bulkDeactivate(List<Long> ids) {
        return bulk(currentUserId(), BulkAction.DEACTIVATE, ids).size();
    }

    /** @return 바뀐 행, 바뀐 뒤의 모습으로 */
    @Transactional
    public List<ColumnLabelDto> bulk(String userId, BulkAction action, List<Long> ids) {
        List<ColumnLabelDto> changed = new ArrayList<>();
        for (ColumnLabel label : ownLabels(userId, ids)) {
            if (action.from().contains(label.getStatus())) {
                changed.add(toDto(transition(label, l -> action.apply(l, userId), action.historyAction, userId)));
            }
        }
        log.info("ColumnLabel 벌크 {}: {}건", action, changed.size());
        return changed;
    }

    /** 호출자 Universe 의 행만 — 남의 Universe 의 id 와 없는 id 는 빠진다. */
    @Transactional(readOnly = true)
    public List<ColumnLabelDto> labelsById(String userId, List<Long> ids) {
        return ownLabels(userId, ids).stream().map(this::toDto).toList();
    }

    private List<ColumnLabel> ownLabels(String userId, List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return columnLabelRepository.findByIdInAndUniverseId(ids,
                columnLabelService.resolveScope(userId).universeId());
    }

    // ==================== 운영자 지시 (agent) ====================
    // 화면의 일괄 경로와 달리 행위자를 인자로 받는다 — agent 경로에는 요청 스레드의 로그인 사용자가 없다.
    // 판단은 운영자가 한다: 이 메서드들은 운영자가 대화에서 지목한 컬럼에만 불린다.

    @Transactional(readOnly = true)
    public List<ColumnLabelDto> labelsOf(String userId, List<String> columnNames) {
        Long universeId = columnLabelService.resolveScope(userId).universeId();
        List<String> lowerNames = columnNames.stream()
                .filter(n -> n != null && !n.isBlank())
                .map(SemanticService::normalizeColumnKey)
                .distinct()
                .toList();
        if (lowerNames.isEmpty()) {
            return List.of();
        }
        // 표기가 다른 행도 한 컬럼으로 묶어 PRECEDENCE 로 세운다 — 캐시가 그 순서로 고른다.
        return columnLabelRepository.findByLowerColumnNameInAndUniverseId(lowerNames, universeId).stream()
                .sorted(Comparator.comparing((ColumnLabel c) -> SemanticService.normalizeColumnKey(c.getColumnName()))
                        .thenComparing(ColumnLabel.PRECEDENCE.reversed()))
                .map(this::toDto).toList();
    }

    /**
     * {@link #pinLabel} 이 문구를 고쳐 쓸 행 — 운영자가 세운 ACTIVE 중 이기는 것. 비어 있으면 pin 은 새 행을 더한다.
     * 확인 카드가 이것을 고쳐 쓰이는 행으로 보인다.
     */
    @Transactional(readOnly = true)
    public Optional<ColumnLabelDto> pinTarget(String userId, String columnName) {
        Long universeId = columnLabelService.resolveScope(userId).universeId();
        return pinTarget(columnLabelRepository.findByLowerColumnNameInAndUniverseId(
                List.of(SemanticService.normalizeColumnKey(columnName)), universeId)).map(this::toDto);
    }

    private static Optional<ColumnLabel> pinTarget(List<ColumnLabel> rows) {
        return rows.stream()
                .filter(r -> r.isActive() && isOperatorReviewed(r))
                .max(ColumnLabel.PRECEDENCE);
    }

    /**
     * 그 컬럼의 라벨을 운영자 값으로 고정한다. 사람이 승인한 ACTIVE 는 {@link ColumnLabel#PRECEDENCE} 에서
     * agent 가 쌓은 것을 이기므로 옛 행을 지우지 않는다.
     *
     * <p>계약: 그 컬럼의 행이 하나도 없으면 던진다 — 표시 타입(displayType)을 정할 근거가 없다. 추측한
     * 타입은 차트가 그 컬럼을 metric 으로 오분류하게 만든다({@link ColumnLabelResolver}).
     */
    @Transactional
    public ColumnLabelDto pinLabel(String userId, String columnName, String label) {
        return pin(userId, columnName, label, null, target -> true).orElseThrow();
    }

    /**
     * 확인 카드가 보인 대로만 고정한다 — 지금 {@link #pinTarget} 이 카드가 고쳐 쓰일 행으로 보인 {@code shownTargetId}(새 행을
     * 더한다고 보였으면 null)가 아니면 아무것도 쓰지 않고 empty.
     *
     * @param displayType 새 행의 표시 타입. null 이면 그 컬럼의 앞선 행의 것을 이어받는다 — 앞선 행도 없으면
     *                    {@link #pinLabel(String, String, String)} 처럼 던진다. 고쳐 쓰는 행의 타입은 바꾸지 않는다
     */
    @Transactional
    public Optional<ColumnLabelDto> pinAsShown(String userId, String columnName, String label, String displayType,
                                               Long shownTargetId) {
        return pin(userId, columnName, label, displayType,
                target -> Objects.equals(target.map(ColumnLabel::getId).orElse(null), shownTargetId));
    }

    private Optional<ColumnLabelDto> pin(String userId, String columnName, String label, String displayType,
                                         Predicate<Optional<ColumnLabel>> targetAsShown) {
        Long universeId = columnLabelService.resolveScope(userId).universeId();
        List<ColumnLabel> rows = columnLabelRepository.findByLowerColumnNameInAndUniverseId(
                List.of(SemanticService.normalizeColumnKey(columnName)), universeId);
        if (rows.isEmpty() && displayType == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "No Column Label has been recorded for '" + columnName + "' yet");
        }
        Optional<ColumnLabel> target = pinTarget(rows);
        if (!targetAsShown.test(target)) {
            return Optional.empty();
        }
        ColumnLabel pinned = target.orElse(null);
        Snapshot before = pinned == null ? Snapshot.NONE : Snapshot.of(pinned);
        if (pinned == null) {
            ColumnLabel latest = rows.stream()
                    .max(Comparator.comparing(ColumnLabel::getUpdatedAt, Comparator.nullsFirst(Comparator.naturalOrder())))
                    .orElse(null);
            // 저장된 행이 있으면 표기는 운영자가 친 것이 아니라 그 행의 것 — 화면과 이력은 컬럼을 그 표기 그대로 묶는다.
            pinned = ColumnLabel.builder()
                    .columnName(latest == null ? columnName : latest.getColumnName())
                    .label(label)
                    .displayType(displayType != null ? displayType : latest.getDisplayType())
                    .universeId(universeId)
                    .build();
        } else {
            pinned.relabel(label, pinned.getDisplayType());
        }
        pinned.approve(userId);
        pinned = columnLabelRepository.save(pinned);
        historyService.record(ColumnLabelHistoryAction.PINNED, before, pinned, userId);
        log.info("ColumnLabel 운영자 고정: id={}, columnName={}", pinned.getId(), columnName);
        return Optional.of(toDto(pinned));
    }

    /** 그 컬럼의 ACTIVE 를 표기와 무관하게 전부 내린다 — 하나만 내리면 나란히 남은 다음 행이 같은 자리에 선다. */
    @Transactional
    public List<ColumnLabelDto> rejectActive(String userId, String columnName) {
        return reject(userId, columnName, row -> true);
    }

    /**
     * 그 컬럼의 ACTIVE 가운데 확인 카드가 보인 {@code shownIds} 만 내린다 — 카드를 보인 뒤 ACTIVE 가 된 행은 운영자가 보지
     * 않았으므로 남긴다.
     */
    @Transactional
    public List<ColumnLabelDto> rejectShown(String userId, String columnName, Collection<Long> shownIds) {
        return reject(userId, columnName, row -> shownIds.contains(row.getId()));
    }

    private List<ColumnLabelDto> reject(String userId, String columnName, Predicate<ColumnLabel> taken) {
        Long universeId = columnLabelService.resolveScope(userId).universeId();
        List<ColumnLabelDto> rejected = new ArrayList<>();
        for (ColumnLabel row : columnLabelRepository.findByLowerColumnNameInAndUniverseIdAndStatus(
                List.of(SemanticService.normalizeColumnKey(columnName)), universeId, PromptStatus.ACTIVE)) {
            if (!taken.test(row)) {
                continue;
            }
            ColumnLabel saved = transition(row, r -> r.reject(userId), ColumnLabelHistoryAction.REJECTED, userId);
            rejected.add(toDto(saved));
        }
        log.info("ColumnLabel 운영자 거절: columnName={}, {}건", columnName, rejected.size());
        return rejected;
    }

    private static boolean isOperatorReviewed(ColumnLabel row) {
        return row.getReviewedBy() != null && !ColumnLabel.AUTO_GATE_REVIEWER.equals(row.getReviewedBy());
    }

    // ==================== Helper ====================

    // 이력의 before 는 바꾸기 전에 떠야 하고 after 는 저장된 행이어야 한다 — 순서를 바꾸면 이력이 틀린다.
    private ColumnLabel transition(ColumnLabel label, Consumer<ColumnLabel> mutate,
                                   ColumnLabelHistoryAction action, String actor) {
        Snapshot before = Snapshot.of(label);
        mutate.accept(label);
        ColumnLabel saved = columnLabelRepository.save(label);
        historyService.record(action, before, saved, actor);
        return saved;
    }

    /** 계약: 행위자나 그 Universe 가 없으면 던진다 — 스코프 없는 라벨 조회·생성은 성립하지 않는다. */
    private ColumnLabelService.LabelScope currentScope() {
        return columnLabelService.resolveScope(currentUserId());
    }

    private static String currentUserId() {
        User user = AuthContext.getCurrentUser();
        if (user == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
        return user.getUserId();
    }

    private ColumnLabelDto toDto(ColumnLabel entity) {
        return ColumnLabelDto.builder()
                .id(entity.getId())
                .columnName(entity.getColumnName())
                .label(entity.getLabel())
                .displayType(entity.getDisplayType())
                .universeId(entity.getUniverseId())
                .universeName(universeService.nameOf(entity.getUniverseId()))
                .status(entity.getStatus() != null ? entity.getStatus().name() : null)
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .reviewedBy(entity.getReviewedBy())
                .reviewedAt(entity.getReviewedAt())
                .build();
    }
}
