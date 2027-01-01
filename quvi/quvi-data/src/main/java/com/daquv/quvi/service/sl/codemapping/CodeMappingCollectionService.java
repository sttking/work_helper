package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.codemapping.CodeMappingSearchResultDto;
import com.daquv.quvi.dto.codemapping.CollectionPreviewDto;
import com.daquv.quvi.dto.codemapping.CollectionResultDto;
import com.daquv.quvi.dto.codemapping.CodeValueDto;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeAutoValue;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.DbRefusalText;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.analyze.SqlAnalyzer;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.util.InListChunks;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static com.daquv.quvi.service.sl.codemapping.CodeMappingStatusService.FAILED;
import static com.daquv.quvi.service.sl.codemapping.CodeMappingStatusService.SUCCESS;

/**
 * 수집 — 그 mapping 의 수집 쿼리를 돌려 version 들이 함께 쓰는 수집 값을 갈아 끼운다.
 *
 * <p>수집은 관측이지 편집이 아니다: 어느 version(active main 포함)에서 불러도 되고, 쓰는 곳은 (Universe, 쿼리,
 * 담당자) 의 수집 한 벌뿐이다. version 의 행(정의·수기 값)은 건드리지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CodeMappingCollectionService {

    private final CodeMappingRepository codeMappingRepository;
    private final CodeValueRepository codeValueRepository;
    private final CodeAutoValueRepository codeAutoValueRepository;
    private final CodeMappingStatusService codeMappingStatusService;
    private final SqlExecutor sqlExecutor;
    private final PhysicalSqlGateway physicalSqlGateway;
    private final DesignatedOperator designatedOperator;
    private final ApplicationEventPublisher eventPublisher;
    private final StatementSourcePlanner sourcePlanner;
    private final FederationSqlRunner federationSqlRunner;
    private final CodeCollectionLog collectionLog;
    private final CodeCollectionRepository codeCollectionRepository;
    private final AccessShapingService accessShapingService;
    private final UniverseService universeService;
    private final TransactionTemplate transaction;

    // 한 DB Source 에서 도는 수집 문장의 Query Guard — Query Guard 를 끈 배포에는 bean 이 없어 생성자 밖에서 받는다. null 이면
    // 판정하지 않는다. 나뉜 문장의 조각은 federation 추출 관문이 판정한다.
    private QueryGuardGateService queryGuardGate;

    @Autowired(required = false)
    void setQueryGuardGate(QueryGuardGateService queryGuardGate) {
        this.queryGuardGate = queryGuardGate;
    }

    /** 미리보기가 돌려주는 행 수 — 모양을 보는 자리라 전부 싣지 않는다. 전체 행 수는 따로 센다. */
    static final int PREVIEW_ROWS = 20;

    // 수집 값이 담길 때의 두 열 — 수집 쿼리의 별칭과 같은 이름이라 라인리지가 그대로 걸린다.
    private static final List<ColumnHeader> COLLECTED_COLUMNS = List.of(
            new ColumnHeader("name", ColumnType.VARCHAR), new ColumnHeader("code_value", ColumnType.VARCHAR));

    /** 사람이 누른 수집 — 기록에 누른 사람이 남는다. */
    public CollectionResultDto collect(Long mappingId) {
        return collect(mappingId, AuthContext.getCurrentUserIdOrNull());
    }

    /** @param by 누른 사람. 자동 수집이면 null — 기록이 둘을 가른다. */
    // 트랜잭션을 걸지 않는다 — 수집 쿼리가 고객 DB 에서 도는 내내 커넥션을 쥐면, 그 사이 REQUIRES_NEW 인 상태·기록이
    // 두 번째 커넥션을 요구해 동시에 눌린 수집들이 풀을 서로 막는다. 한 트랜잭션으로 묶는 것은 수집 값 교체뿐이다.
    public CollectionResultDto collect(Long mappingId, String by) {
        CodeMapping mapping = codeMappingRepository.findById(mappingId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        String collectionQuery = mapping.getCollectionQuery();
        String fingerprint = CodeAutoValueStore.fingerprintOf(mapping);
        if (fingerprint == null) {
            // 수집 상태를 건드리지 않는다 — 수집 쿼리가 없는 것은 직접 입력 매핑이라는 뜻이지 수집이
            // 실패한 것이 아니다. failed 로 남기면 멀쩡한 매핑이 목록에서 망가진 것으로 보인다.
            String msg = "수집 쿼리가 없는 직접 입력 매핑이라 수집할 것이 없습니다.";
            return CollectionResultDto.builder()
                    .success(false)
                    .message(msg)
                    .build();
        }
        Long universeId = mapping.getUniverseId();

        // 수집 결과가 수집 값으로 남으므로 좌표를 기본값으로 때우지 않는다 — 수집 쿼리는 소스의 물리 스키마를
        // 향해 쓰여 있어서, 엉뚱한 소스에서 돌면 실패가 아니라 다른 코드값이 들어온다. 읽는 테이블로 소스를
        // 유도하고(Gold 와 같은 모듈), 유도가 안 되면 멈추고 사람에게 되돌린다.
        StatementSourcePlanner.Plan plan;
        try {
            plan = sourcePlanner.plan(collectionQuery, mapping.getCollectionOperatorUserId(), universeId,
                    mapping.getVersionId());
        } catch (IllegalArgumentException e) {
            String msg = "수집 쿼리를 돌릴 소스를 정할 수 없습니다 — " + e.getMessage();
            // 사람이 누른 수집이면 거절만 하고 상태·기록에 쓰지 않는다 — 그 자리는 같은 수집 한 벌을 쓰는 매핑들이 함께 보는 곳이라
            // 누른 사람이 고칠 쿼리가 거기 실패로 남으면 안 된다. 자동 수집은 알릴 사람이 없어 남긴다.
            if (by != null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, msg);
            }
            Long failedId = codeMappingStatusService.ensureCollection(universeId, fingerprint);
            codeMappingStatusService.updateCollectionStatus(failedId, FAILED, msg);
            collectionLog.append(universeId, failedId, new CodeCollectionLog.Entry(LocalDateTime.now(), by, FAILED, null, msg));
            return CollectionResultDto.builder()
                    .success(false)
                    .message(msg)
                    .build();
        }

        Long collectionId = codeMappingStatusService.ensureCollection(universeId, fingerprint);

        try {
            List<String[]> rows = executeCollectionQuery(plan, mapping.getVersionId(), collectionQuery,
                    mapping.getCollectionOperatorUserId()).rows();
            rejectOverlong(rows);

            // 수기 값과 이름이 겹쳐도 그대로 담는다 — 가리는 것은 읽을 때다(CodeAutoValueStore). 같은 쿼리를
            // 쓰는 다른 version 은 그 이름에 수기 값이 없을 수 있다.
            List<CodeAutoValue> newValues = new ArrayList<>(rows.size());
            for (String[] row : rows) {
                newValues.add(CodeAutoValue.builder()
                        .collectionId(collectionId)
                        .name(row[0])
                        .codeValue(row[1])
                        .build());
            }
            // 아래 성공 상태·기록보다 먼저 커밋한다 — 교체가 커밋에서 실패하면 성공은 남지 않고 catch 가 실패를 남긴다.
            transaction.executeWithoutResult(status -> {
                // 지우기 전에 수집 행을 잠근다 — 같은 수집 한 벌의 교체 둘이 엇갈리면 각자 보이는 행만 지우고 둘 다 채워
                // 값이 두 벌 남는다. 자동 수집의 회차 잡기는 자동 수집끼리만 막고, 사람이 누른 수집은 아무것도 잡지 않는다.
                codeCollectionRepository.lockById(collectionId);
                codeAutoValueRepository.deleteByCollectionId(collectionId);
                codeAutoValueRepository.saveAll(newValues);
                // 고객 DB 를 읽는 사이 해체가 시작됐으면 되돌린다 — 그 뒤에 쓴 값은 이미 지난 단계에 남는다.
                codeAutoValueRepository.flush();
                universeService.requireNotDissolving(universeId);
            });
            // 수집 값은 이 Universe 의 모든 version 이 함께 읽는다 — sweep. 아래 상태·기록 쓰기가 실패해도 담긴 값은 이미
            // 새 것이므로, 교체가 커밋된 직후에 알린다.
            if (universeId != null) {
                eventPublisher.publishEvent(new SemanticCacheEvents.UniverseChanged(universeId));
            }

            int manualCount = (int) codeValueRepository.countByCodeMappingId(mappingId);
            String message = String.format("수집 완료: %d건 수집", newValues.size());
            codeMappingStatusService.updateCollectionStatus(collectionId, SUCCESS, message);
            collectionLog.append(universeId, collectionId,
                    new CodeCollectionLog.Entry(LocalDateTime.now(), by, SUCCESS, newValues.size(), null));

            log.info("Code mapping 수집 완료 - mappingId={}, versionId={}, collectionId={}, collected={}",
                    mappingId, mapping.getVersionId(), collectionId, newValues.size());

            return CollectionResultDto.builder()
                    .success(true)
                    .collectedCount(newValues.size())
                    .preservedManualCount(manualCount)
                    .message(message)
                    .build();

        } catch (Exception e) {
            // 사람이 고칠 거절(4xx)은 그대로 다시 던진다 — 5xx 로 감싸면 응답이 정해진 "서버 내부 오류" 문구로 바뀌어 누른 사람이 이유를
            // 못 보고, 같은 실패가 여기와 예외 핸들러에서 ERROR 로 두 번 남는다. 상태·기록에는 그 문장이 이미 오른다(shownFailure).
            BusinessException notReadOnly = notReadOnly(e);
            BusinessException refusal = notReadOnly != null ? notReadOnly
                    : e instanceof BusinessException b && b.getHttpStatus().is4xxClientError() ? b : null;
            if (refusal != null) {
                // DB 의 거부 원문은 로그에 싣지 않는다 — 운영자는 아래 수집 상태·기록에서 읽는다.
                String dbRefusal = DbRefusalText.loggableShape(refusal);
                log.warn("Code mapping 수집이 거절됨 - mappingId={}: {}", mappingId,
                        dbRefusal != null ? dbRefusal : refusal.getMessage());
                // 읽기 전용 단일 문장이 아니라는 거절은 사람이 누른 수집이면 상태·기록에 쓰지 않는다 — 그 자리는 같은 수집 한 벌을
                // 쓰는 매핑들이 함께 보는 곳이라 누른 사람이 고칠 문장이 거기 실패로 남으면 안 된다. 자동 수집은 알릴 사람이 없어 남긴다.
                if (notReadOnly == null || by == null) {
                    String shown = shownFailure(refusal, null);
                    codeMappingStatusService.updateCollectionStatus(collectionId, FAILED, shown);
                    collectionLog.append(universeId, collectionId,
                            new CodeCollectionLog.Entry(LocalDateTime.now(), by, FAILED, null, shown));
                }
                throw refusal;
            }
            String errorId = Optional.ofNullable(AgentExceptions.currentReferenceId())
                    .orElseGet(() -> UUID.randomUUID().toString());
            log.error("Code mapping 수집 실패 [오류 ID: {}] - mappingId={}: {}", errorId, mappingId, e.getMessage(), e);
            String shown = shownFailure(e, errorId);
            codeMappingStatusService.updateCollectionStatus(collectionId, FAILED, shown);
            collectionLog.append(universeId, collectionId,
                    new CodeCollectionLog.Entry(LocalDateTime.now(), by, FAILED, null, shown));
            throw new BusinessException(HttpStatus.INTERNAL_SERVER_ERROR, "수집 실패: " + e.getMessage());
        }
    }

    // 수집 쿼리가 읽기 전용 단일 문장이 아니라는 관문의 거절을 사람이 고칠 거절(4xx)로 바꾼다. 판정을 못 한 것(분석기·셰이퍼
    // 고장)은 문장 탓이 아니라 null — 예기치 않은 실패로 남는다.
    private static BusinessException notReadOnly(Exception e) {
        if (e instanceof PhysicalSqlGateway.Rejected rejected && rejected.blamesTheStatement()) {
            return new BusinessException(ExceptionMessage.INVALID_INPUT, rejected.getMessage());
        }
        return null;
    }

    // 사람이 고칠 거절(4xx — 운영자가 쓴 수집 문장을 DB 가 거부했거나 결과 열·길이가 틀렸다)은 그 문장 그대로 화면에 둔다.
    // 그 밖(연결 실패·저장 실패)은 원문에 내부 주소·드라이버 문구가 실리므로 정해진 문구와 오류 ID 만 남긴다 — 원문은
    // 그 ID 가 찍힌 오류 로그 줄에 있다.
    static String shownFailure(Exception e, String errorId) {
        if (e instanceof BusinessException refusal && refusal.getHttpStatus().is4xxClientError()) {
            return refusal.getMessage();
        }
        return "수집하지 못했습니다 (오류 ID: " + errorId + ")";
    }

    /**
     * 저장하기 전에 수집 쿼리를 돌려 본다 — 아무것도 쓰지 않는다. 수집과 같은 관문(읽기 전용 단일 문장·담당자 판정)과
     * 같은 소스 유도를 지난다. 돌려주는 것은 수집이 담을 두 열뿐이다: 수집 값은 어차피 값 표에서 사람에게
     * 보이므로, 그보다 넓게 내보이지 않는다.
     *
     * @param versionId 매핑이 편집되는 version — 수집이 그 매핑의 version 으로 소스를 유도하므로 같은 좌표를 받는다.
     *                  {@code null} 이면 Universe 의 active main
     * @param callerUserId 미리보기를 누른 사람 — 저장하면 그 사람이 Operator 가 되므로 그 권한으로만 돌린다
     */
    @Transactional(readOnly = true)
    public CollectionPreviewDto preview(Long universeId, Long versionId, String collectionQuery, String callerUserId) {
        String query = CodeAutoValueStore.normalizedQuery(collectionQuery);
        if (query == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "수집 쿼리가 비었습니다.");
        }
        StatementSourcePlanner.Plan plan;
        try {
            plan = sourcePlanner.plan(query, callerUserId, universeId, versionId);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "수집 쿼리를 돌릴 소스를 정할 수 없습니다 — " + e.getMessage());
        }
        long started = System.nanoTime();
        Collected collected = collected(
                maskedForViewer(runCollectionQuery(plan, versionId, query, callerUserId, true),
                        callerUserId));
        return CollectionPreviewDto.builder()
                .rowCount(collected.rows().size())
                .rows(collected.rows().stream().limit(PREVIEW_ROWS).toList())
                .missingColumns(collected.missingColumns())
                .elapsedMs((System.nanoTime() - started) / 1_000_000)
                .build();
    }

    /**
     * 값 화면에 내는 값 — 수집 값은 원본으로 담겨 있어 Console 묶음에서 보는 사람의 판정으로 가린다. 판정은 미리보기와 같이
     * 수집 쿼리의 라인리지로 내린다. 직접 입력 값은 사람이 적은 것이지 SQL 결과가 아니라 그대로 둔다.
     *
     * <p>계약: {@code values} 의 수집 값 DTO 를 제자리에서 고친다 — 이 응답을 위해 막 만든 것만 넘긴다.
     */
    @Transactional(readOnly = true)
    public List<CodeValueDto> valuesForViewer(Long mappingId, List<CodeValueDto> values, String viewerId) {
        List<CodeValueDto> collected = values == null ? List.of()
                : values.stream().filter(v -> CodeAutoValueStore.AUTO.equals(v.getSource())).toList();
        if (collected.isEmpty()) {
            return values;
        }
        MaskingView view = MaskingViewer.viewFor(AdminScreenGroup.CONSOLE, viewerId, AuthContext.getCurrentRoles());
        if (view == MaskingView.ORIGINAL) {
            return values;
        }
        List<Object[]> rows = collected.stream().map(v -> new Object[]{v.getName(), v.getCodeValue()}).toList();
        SqlResult shown = shownCollected(mappingId,
                () -> codeMappingRepository.findById(mappingId)
                        .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND)),
                rows, view, viewerId);
        for (int i = 0; i < collected.size(); i++) {
            Object[] row = shown.rows().get(i);
            collected.get(i).setName(row[0] == null ? null : row[0].toString());
            collected.get(i).setCodeValue(row[1] == null ? null : row[1].toString());
        }
        return values;
    }

    /**
     * 밖으로 나가는 RetrieveCodeMapping(MCP 데이터 표면·agent)의 값 — 값 화면과 같이 수집 값만 수집 쿼리의 라인리지로 가린다.
     * 판정은 같은 표면의 ExecuteSql 과 같은 이 스레드의 것({@link MaskingViewer#currentView()})이다.
     *
     * <p>계약: {@code pairs} 는 그 mapping 의 지금 값에서 뽑은 (이름, 코드값) 쌍이다. 같은 순서·같은 길이의 새 목록을 돌려주고
     * {@code pairs} 는 고치지 않는다.
     */
    @Transactional(readOnly = true)
    public List<String[]> pairsForCurrentViewer(CodeMapping mapping, List<String[]> pairs, String viewerId) {
        return pairsForView(mapping, pairs, MaskingViewer.currentView(), viewerId);
    }

    /**
     * 값 화면과 같은 자리 — Code Mapping 검색 시험의 이름·코드값. 값 화면과 같이 Console 묶음에서 보는 사람의 판정으로 가리고,
     * 직접 입력 값은 가리지 않는다.
     *
     * <p>계약: {@code results} 는 이 응답을 위해 막 만든 것이다. 같은 순서·같은 길이의 새 목록을 돌려준다.
     */
    @Transactional(readOnly = true)
    public List<CodeMappingSearchResultDto> searchResultsForViewer(Long mappingId,
            List<CodeMappingSearchResultDto> results, String viewerId) {
        MaskingView view = MaskingViewer.viewFor(AdminScreenGroup.CONSOLE, viewerId, AuthContext.getCurrentRoles());
        if (view == MaskingView.ORIGINAL || results.isEmpty()) {
            return results;
        }
        List<String[]> pairs = new ArrayList<>();
        for (CodeMappingSearchResultDto r : results) {
            for (String code : codesOf(r)) {
                pairs.add(new String[]{r.getName(), code});
            }
        }
        CodeMapping mapping = codeMappingRepository.findById(mappingId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        List<String[]> shown = pairsForView(mapping, pairs, view, viewerId);
        List<CodeMappingSearchResultDto> out = new ArrayList<>();
        int at = 0;
        for (CodeMappingSearchResultDto r : results) {
            int n = codesOf(r).size();
            List<String> codes = new ArrayList<>();
            for (int k = 0; k < n; k++) {
                codes.add(shown.get(at + k)[1]);
            }
            // 한 hit 의 쌍은 이름이 모두 같다 — 첫 쌍의 것을 쓴다.
            out.add(CodeMappingSearchResultDto.builder().rank(r.getRank())
                    .name(n == 0 ? r.getName() : shown.get(at)[0])
                    .codeValue(r.getCodeValue() instanceof List<?> ? codes : n == 1 ? codes.get(0) : r.getCodeValue())
                    .score(r.getScore()).build());
            at += n;
        }
        return out;
    }

    private static List<String> codesOf(CodeMappingSearchResultDto r) {
        if (r.getCodeValue() instanceof List<?> list) {
            return list.stream().map(c -> c == null ? null : c.toString()).toList();
        }
        return r.getCodeValue() == null ? List.of() : List.of(r.getCodeValue().toString());
    }

    private List<String[]> pairsForView(CodeMapping mapping, List<String[]> pairs, MaskingView view, String viewerId) {
        // 수집 쿼리가 없는 mapping 에는 수집 값이 없다.
        if (view == MaskingView.ORIGINAL || pairs.isEmpty() || CodeAutoValueStore.fingerprintOf(mapping) == null) {
            return pairs;
        }
        // 같은 이름의 직접 입력 값이 수집 값을 가린다 — 직접 입력에 있는 이름은 그 코드값까지 직접 입력 값이다.
        Set<String> names = new LinkedHashSet<>();
        pairs.forEach(p -> names.add(p[0]));
        names.remove(null);
        Set<String> manual = new HashSet<>();
        InListChunks.query(names, chunk -> codeValueRepository.findByCodeMappingIdAndNameIn(mapping.getId(), chunk))
                .forEach(v -> manual.add(v.getName()));
        List<Integer> at = new ArrayList<>();
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < pairs.size(); i++) {
            if (!manual.contains(pairs.get(i)[0])) {
                at.add(i);
                rows.add(new Object[]{pairs.get(i)[0], pairs.get(i)[1]});
            }
        }
        if (rows.isEmpty()) {
            return pairs;
        }
        SqlResult shown = shownCollected(mapping.getId(), () -> mapping, rows, view, viewerId);
        List<String[]> out = new ArrayList<>(pairs);
        for (int k = 0; k < at.size(); k++) {
            Object[] row = shown.rows().get(k);
            out.set(at.get(k), new String[]{row[0] == null ? null : row[0].toString(),
                    row[1] == null ? null : row[1].toString()});
        }
        return out;
    }

    // mapping 을 읽는 것부터 판정 안이다 — 그 실패도 수집 값을 통째로 가린다.
    private SqlResult shownCollected(Long mappingId, Supplier<CodeMapping> mapping, List<Object[]> rows,
                                     MaskingView view, String viewerId) {
        SqlResult stored = new SqlResult(COLLECTED_COLUMNS, rows);
        try {
            Ran ran = storedRan(mapping.get(), stored);
            return masked(ran, catalogFor(ran.connection(), view, viewerId));
        } catch (RuntimeException e) {
            // 가려야 할 컬럼을 모르는 채로 원본을 내보내지 않는다 — 수집 값만 통째로 가려, 직접 입력 값까지 막지는 않는다.
            log.warn("수집 값 Masking 판정 실패 — 수집 값을 통째로 가린다 - mappingId={}: {}", mappingId, e.getMessage());
            return SensitiveMasker.applyPlan(stored, Map.of(0, MaskFormat.FULL, 1, MaskFormat.FULL));
        }
    }

    // 수집 쿼리가 담긴 값을 낸 그 문장으로 되짚는다 — 수집과 같은 담당자·version 으로 소스를 유도한다. 소스가 갈린 문장은
    // 조각 하나의 연결이다: 조각은 모두 한 Universe 의 소스라 Masking 설정은 어느 연결에서 읽어도 같다.
    private Ran storedRan(CodeMapping mapping, SqlResult stored) {
        String query = CodeAutoValueStore.normalizedQuery(mapping.getCollectionQuery());
        if (query == null) {
            throw new IllegalStateException("수집 쿼리가 없다");
        }
        StatementSourcePlanner.Plan plan = sourcePlanner.plan(query, mapping.getCollectionOperatorUserId(),
                mapping.getUniverseId(), mapping.getVersionId());
        DbSource connection = plan instanceof StatementSourcePlanner.FederationSql federationSql
                ? federationSql.prepared().sourceOf().values().stream().findFirst()
                        .flatMap(universeService::dbConnectionForBinding).orElse(null)
                : ((StatementSourcePlanner.Single) plan).connection();
        if (connection == null) {
            throw new IllegalStateException("수집 쿼리의 DB Source 연결이 없다");
        }
        return new Ran(stored, connection, query);
    }

    /** 그 매핑의 수집 한 벌의 최근 기록. 수집 쿼리가 없거나 아직 수집 한 벌이 없으면 빈 목록. */
    @Transactional(readOnly = true)
    public List<CodeCollectionLog.Entry> log(Long mappingId) {
        CodeMapping mapping = codeMappingRepository.findById(mappingId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        String fingerprint = CodeAutoValueStore.fingerprintOf(mapping);
        if (fingerprint == null || mapping.getUniverseId() == null) return List.of();
        return codeCollectionRepository.findByUniverseIdAndQueryFingerprint(mapping.getUniverseId(), fingerprint)
                .map(c -> collectionLog.read(c.getId()))
                .orElse(List.of());
    }

    /** 수집이 읽은 행과, 없어서 못 읽은 열. 열이 빠지면 행은 비어 있다. */
    private record Collected(List<String[]> rows, List<String> missingColumns) {}

    /**
     * 수집 쿼리가 낸 결과와 그것을 가릴 재료 — Masking 설정을 읽을 연결과 판정에 넘길 문장.
     *
     * @param sql 실제로 나간 문장. 소스가 갈린 문장은 원문 전체다 — 조각이 짚은 컬럼이 다 들어 있다
     */
    private record Ran(SqlResult result, DbSource connection, String sql) {}

    /**
     * 수집 경로 — 열이 빠지면 던진다. 빈 결과로 접으면 "수집했는데 0건" 이 되어, 열 이름을 틀린 쿼리가 성공으로
     * 남고 다음 수집마다 값을 비운다.
     */
    private Collected executeCollectionQuery(StatementSourcePlanner.Plan plan, Long versionId, String query,
            String operatorUserId) {
        Collected collected = collected(
                runCollectionQuery(plan, versionId, query, operatorUserId, false).result());
        if (!collected.missingColumns().isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "수집 쿼리 결과에 " + String.join("·", collected.missingColumns())
                            + " 열이 없습니다 — 이름은 name, 코드 값은 code_value 로 별칭을 붙이세요.");
        }
        return collected;
    }

    /**
     * 컬럼 폭을 넘는 행이 하나라도 있으면 던진다 — 넘는 행만 빼고 담으면 그 이름이 사전에서 조용히 빠진다.
     * 던지면 옛 수집 값이 그대로 남고 사유가 수집 상태에 남는다.
     */
    private static void rejectOverlong(List<String[]> rows) {
        int overlong = 0;
        String first = null;
        for (String[] row : rows) {
            if (CodeValueValidator.exceedsColumnWidth(row[0]) || CodeValueValidator.exceedsColumnWidth(row[1])) {
                if (first == null) first = CodeValueValidator.exceedsColumnWidth(row[0]) ? row[0] : row[1];
                overlong++;
            }
        }
        if (overlong > 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이름이나 코드 값이 " + CodeValueValidator.widthLabel() + "를 넘는 행이 " + overlong
                            + "건 있습니다 — 첫 값: \"" + first.substring(0, 50) + "…\"");
        }
    }

    /**
     * 계약 — 담당자가 무효면 던진다. 호출자의 catch 가 그 사유를 수집 상태에 남기므로, 여기서 빈
     * 결과로 접으면 "수집했는데 0건" 과 "돌지 않았다" 가 같은 모양이 된다.
     */
    private Ran runCollectionQuery(StatementSourcePlanner.Plan plan, Long versionId, String query,
            String operatorUserId, boolean preview) {
        String rejection = designatedOperator.rejectionFor(operatorUserId);
        if (rejection != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, rejection);
        }
        if (plan instanceof StatementSourcePlanner.FederationSql federationSql) {
            AtomicReference<DbSource> source = new AtomicReference<>();
            SqlResult result = runFederationSql(federationSql.prepared(), versionId, query, operatorUserId,
                    preview, source);
            return new Ran(result, source.get(), query);
        }
        DbSource connection = ((StatementSourcePlanner.Single) plan).connection();
        physicalSqlGateway.requireStatementRule(query, connection);
        ExecutableSql sql = unshaped(query, connection, operatorUserId, preview);
        // 사람이 쓴 문장이 고객 DB 로 나가므로 그 DB Source 의 Query Guard 판정을 받는다(YJ-Q029). 막힌 문장은 수집 실패로 남는다.
        String workflowId = "code-mapping-collect-" + UUID.randomUUID();
        QueryGuardGateService.Admission admission = QueryGuardGateService.admit(queryGuardGate, sql, connection,
                operatorUserId, workflowId, QueryGuardGateService.Stage.BLOCK);
        if (admission.blocked()) {
            log.info("Query Guard gate BLOCK (Code Mapping 수집): workflowId={}, reason={}", workflowId,
                    admission.decision().getErrorMessageText());
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "수집 쿼리를 실행할 수 없습니다: " + admission.decision().getErrorMessageText());
        }
        SqlResult result = admission.run(clearance -> sqlExecutor.execute(sql, connection, null, operatorUserId,
                clearance));
        // 소스가 앞 행만 돌려준 결과를 담으면 뒤 행의 이름이 사전에서 조용히 빠진다.
        return new Ran(SqlExecutor.requireWhole(result), connection, sql.sql());
    }

    /**
     * 미리보기는 사람에게 가는 출구다 — 수집(값이 Code Mapping 으로 간다)과 달리 보는 사람의 판정으로 가린다. 판정은
     * SQL 편집기와 같이 라인리지로 내린다: {@code name}·{@code code_value} 로 별칭만 바꿔 Masking 이 걸린 컬럼을 읽는 길을 막는다.
     */
    private SqlResult maskedForViewer(Ran ran, String viewerId) {
        MaskingView view = MaskingViewer.viewForCurrentScope(AdminScreenGroup.CODE_MAPPING_COLLECTION, viewerId,
                AuthContext.getCurrentRoles());
        // 방금 돌린 결과라 원본을 들고 있다 — 화면에는 원본 예외가 그대로 원본을 낸다. operator tool 로 돌면 결과가 대화에
        // 남으므로 위에서 이미 역할의 기본 판정으로 내려와 있다.
        if (view == MaskingView.ORIGINAL) {
            return ran.result();
        }
        SensitiveMasker.Catalog catalog;
        try {
            catalog = catalogFor(ran.connection(), view, viewerId);
        } catch (RuntimeException e) {
            // 가려야 할 컬럼을 모르는 채로 행을 내보내지 않는다.
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "Masking 설정을 읽지 못해 미리보기를 보여 줄 수 없습니다.", e);
        }
        return masked(ran, catalog);
    }

    private SensitiveMasker.Catalog catalogFor(DbSource connection, MaskingView view, String viewerId) {
        return connection == null ? null
                : accessShapingService.shaperForConnection(connection, viewerId)
                        .map(shaper -> view.operatorVerdict() ? shaper.operatorCatalog() : shaper.userCatalog())
                        .orElse(null);
    }

    private static SqlResult masked(Ran ran, SensitiveMasker.Catalog catalog) {
        if (catalog == null || catalog.isEmpty()) {
            return ran.result();
        }
        return SensitiveMasker.mask(catalog, ran.sql(), maskingTrace(ran), ran.result()).result();
    }

    // 읽지 못하면 null — 그러면 Masking 이 걸린 컬럼을 짚은 문장의 별칭 컬럼은 통째로 가려진다(fail-closed).
    private static Map<String, String> maskingTrace(Ran ran) {
        if (ran.connection() == null) return null;
        try {
            SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(ran.sql(), ran.connection().resolveDialect(), null,
                    false);
            return analysis == null || !analysis.valid() ? null : analysis.maskingAliasTrace();
        } catch (RuntimeException e) {
            log.debug("미리보기 Masking 되짚기 실패 — 별칭 컬럼은 통째로 가린다: {}", e.getMessage());
            return null;
        }
    }

    private static Collected collected(SqlResult resultData) {
        // 컬럼명을 헤더 인덱스로 1회 해석한다. indexOf 가 case-insensitive 라 DB별 컬럼명 대소문자
        // 차이(Oracle 대문자 / PostgreSQL 소문자)가 여기서 흡수되고, 이후 셀은 인덱스로만 읽는다.
        int nameIdx = resultData.indexOf("name");
        int codeValueIdx = resultData.indexOf("code_value");
        List<String> missing = new ArrayList<>();
        if (nameIdx < 0) missing.add("name");
        if (codeValueIdx < 0) missing.add("code_value");

        List<String[]> rows = new ArrayList<>();
        for (Object[] row : resultData.rows()) {
            // 이름은 사람이 화면에서 보고 묻는 말이라 수기 등록과 같이 다듬는다. 코드는 다듬지 않는다 — DB 셀과 글자가 같아야
            // 조건에도 라벨에도 닿는다. 이름이 비면 그 코드의 셀이 빈칸으로 바뀌므로 NULL 처럼 건너뛴다(빈 코드는 뜻이 있을 수 있다).
            String name = CodeValueValidator.normalize(cellString(row, nameIdx));
            Object codeCell = cell(row, codeValueIdx);
            if (!name.isEmpty() && codeCell != null) {
                rows.add(new String[]{name, CodeMappingService.codeKey(codeCell)});
            }
        }

        log.debug("수집 쿼리 실행 완료: {}건", rows.size());
        return new Collected(rows, missing);
    }


    // 운영자가 물리 표 이름으로 적은 수집 문장이다 — 전개를 태우면 다른 표를 가리킬 수 있다.
    // 수집과 미리보기는 같은 문장을 같은 관문으로 돌리지만 행의 행선지가 달라 권한 축 밖에 서는 근거가 다르다 — 한 근거를
    // 나눠 쓰면 미리보기 쪽에서는 거짓이 된다. 근거는 이 호출 자리에 리터럴로 적는다.
    private ExecutableSql unshaped(String query, DbSource connection, String operatorUserId, boolean preview) {
        return physicalSqlGateway.unshaped(query, connection, preview
                ? "Code Mapping 수집 미리보기 — 행이 누른 사람에게 가지만 수집이 담을 두 열의 앞 행뿐이고 그 사람의 판정으로 가린다."
                        + " 수집 값은 어차피 값 화면에서 사람에게 보이므로 미리보기는 그보다 넓게 내보이지 않는다."
                : "Code Mapping 수집 — 긁은 코드값은 SL 큐레이션 입력이지 사용자 질의 결과가 아니다.",
                operatorUserId);
    }

    /** source 가 갈린 수집 쿼리 — 조각은 각자 source 로 나가고, 합친 결과에 코드값 라벨링은 걸지 않는다. */
    private SqlResult runFederationSql(FederationSqlRunner.Prepared prepared, Long versionId, String query,
            String operatorUserId, boolean preview, AtomicReference<DbSource> source) {
        return federationSqlRunner.run(prepared, versionId, operatorUserId, "code-mapping-collect-" + UUID.randomUUID(),
                "수집 쿼리", (fragment, connection) -> {
                    // 조각은 모두 한 Universe 의 소스라 Masking 설정은 어느 연결에서 읽어도 같다.
                    source.compareAndSet(null, connection);
                    try {
                        physicalSqlGateway.requireStatementRule(fragment, connection);
                        return FederationSqlRunner.Gated.physical(
                                unshaped(fragment, connection, operatorUserId, preview), connection);
                    } catch (IllegalArgumentException e) {
                        throw new FederationSqlRunner.Refused(e.getMessage());
                    }
                }, false).result();
    }

    /** 컬럼 부재({@code idx < 0})·범위 밖·null 셀을 모두 null 로 접는다 — 호출자가 구분하지 않는다. */
    private static Object cell(Object[] row, int idx) {
        if (idx < 0 || row == null || idx >= row.length) {
            return null;
        }
        return row[idx];
    }

    private static String cellString(Object[] row, int idx) {
        Object value = cell(row, idx);
        return value != null ? value.toString() : null;
    }
}
