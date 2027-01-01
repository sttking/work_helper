package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.codemapping.CodeMappingDto;
import com.daquv.quvi.dto.codemapping.CodeValueDto;
import com.daquv.quvi.dto.codemapping.CodeValuePageDto;
import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.DescriptionTextLimits;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.util.InListChunks;
import com.daquv.quvi.util.Strings;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * code mapping / 수기 code value CRUD. 좌표는 <b>versionId</b> 다 — mapping 은 version 마다 자기 행을 갖는다.
 *
 * <p>쓰기는 전부 {@link VersionWriteGuard#rejectIfNotWritable} 를 지난다 — 살아 있는 branch(ACTIVE) 만
 * 고치고, Semantic Layer Editor 여야 한다. mapping id 로 들어오는 쓰기의 version 은 요청이 아니라 그 행이
 * 말한다.
 *
 * <p>⛔ <b>이 service 는 좌표를 대신 해석하지 않는다</b> — null 이면 throw 한다.
 * "(없으면 내 설정)" 정책은 진입점(API)만 적용한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CodeMappingCrudService {

    public static final int VALUE_PAGE_MAX = 500;
    private static final CodeAutoValueStore.ValueCounts NO_VALUES = new CodeAutoValueStore.ValueCounts(0, 0);

    private final CodeMappingRepository codeMappingRepository;
    private final CodeValueRepository codeValueRepository;
    private final CodeAutoValueStore codeAutoValueStore;
    private final LayerVersionRepository layerVersionRepository;
    private final VersionWriteGuard versionWriteGuard;
    private final SettingService settingService;
    private final UniverseService universeService;
    private final DbSourceService dbConnectionService;
    private final SlVersionService slVersionService;
    private final ApplicationEventPublisher eventPublisher;

    // ==================== 좌표 resolution helpers ====================

    /** 요청자의 설정된 Universe — 좌표를 안 실어 보낸 요청이 여기로 떨어진다. */
    @Transactional(readOnly = true)
    public Long resolveUniverseIdByUser(String userId) {
        Setting setting = settingService.loadSetting(userId);
        Long universeId = settingService.effectiveUniverseId(setting);
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND,
                    "Universe 가 설정되지 않았습니다 (userId=" + userId + ")");
        }
        return universeId;
    }

    @Transactional(readOnly = true)
    public Long resolveMainVersionId(Long universeId) {
        return slVersionService.findMainVersionForUniverse(universeId)
                .map(LayerVersion::getVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Main version이 초기화되지 않았습니다 (universeId=" + universeId + ")"));
    }

    @Transactional(readOnly = true)
    public Long resolveMainVersionIdByUser(String userId) {
        return resolveMainVersionId(resolveUniverseIdByUser(userId));
    }

    /** 그 mapping 이 속한 version — mapping id 로 들어오는 요청의 범위·쓰기 판정이 이것을 본다. */
    @Transactional(readOnly = true)
    public Long versionIdOfMapping(Long mappingId) {
        CodeMapping mapping = requireMapping(mappingId);
        if (mapping.getVersionId() == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND,
                    "아직 version 에 옮겨지지 않은 Code Mapping 입니다 (mappingId=" + mappingId + ")");
        }
        return mapping.getVersionId();
    }

    @Transactional(readOnly = true)
    public Long universeIdOfVersion(Long versionId) {
        return universeOfVersion(versionId);
    }

    // ==================== Mapping CRUD ====================

    /** 계약: {@code versionId} NotNull — 호출자(API)가 명시 resolve 한다. */
    @Transactional(readOnly = true)
    public List<CodeMappingDto> getMappings(String userId, Long versionId) {
        requireVersionId(versionId);
        List<CodeMapping> mappings = codeMappingRepository.findByVersionIdOrderByColumnHint(versionId);
        Map<Long, CodeAutoValueStore.ValueCounts> counts = codeAutoValueStore.valueCounts(mappings);
        Map<Long, CodeCollection> collections = codeAutoValueStore.collectionsOf(mappings);
        Map<Long, String> labels = dbConnectionService.labelsByConnectionId();
        boolean scheduled = !mappings.isEmpty() && onActiveMain(mappings.get(0));
        return mappings.stream().map(m -> toMappingDto(m,
                counts.getOrDefault(m.getId(), NO_VALUES), labels, collections.get(m.getId()), scheduled)).toList();
    }

    /**
     * 계약: {@code versionId} NotNull — 쓸 수 있는 branch 여야 한다. mapping 의 Universe 는 그 version 의 것이다
     * (dto 가 다른 Universe 를 실어 오면 거부한다).
     */
    @Transactional
    public CodeMappingDto createMapping(String userId, CodeMappingDto dto, Long versionId) {
        requireVersionId(versionId);
        versionWriteGuard.rejectIfNotWritable(versionId);
        Long universeId = universeOfVersion(versionId);
        rejectUniverseMove(dto.getUniverseId(), universeId);
        requireColumnHintUnused(versionId, dto.getColumnHint(), null);
        CollectionSchedule.requireValid(dto.getSchedule());
        requireTextsFit(dto);
        String operator = operatorFor(firstNonBlank(userId, AuthContext.getCurrentUserIdOrNull()),
                dto.getCollectionOperatorUserId(), null, true);
        requireOperatorForQuery(dto.getCollectionQuery(), operator);

        CodeMapping mapping = CodeMapping.builder()
                .universeId(universeId)
                .versionId(versionId)
                .columnHint(dto.getColumnHint())
                .description(Strings.blankToNull(dto.getDescription()))
                .collectionQuery(dto.getCollectionQuery())
                .combinedColumns(CombinedColumns.normalize(dto.getCombinedColumns()))
                .schedule(CollectionSchedule.normalize(dto.getSchedule()))
                .collectionOperatorUserId(operator)
                .build();
        mapping = codeMappingRepository.save(mapping);
        log.info("Code mapping 생성: id={}, columnHint={}, versionId={}",
                mapping.getId(), mapping.getColumnHint(), versionId);
        // 값이 아직 0건이어도 캐시 무효화 대상 — forward map 은 값 없는 mapping 의 columnHint 도
        // 키로 잡으므로 생성 즉시 빌드 결과가 달라진다.
        invalidate(versionId);
        return toMappingDto(mapping, NO_VALUES, dbConnectionService.labelsByConnectionId(), null,
                onActiveMain(mapping));
    }

    /**
     * (versionId, columnHint) 자연키 중복 거부.
     *
     * <p>why app 검사: DB unique 제약이 있어도 그쪽에 맡기면 사용자에게 constraint 이름이 그대로
     * 나가고, 무엇보다 FK/제약을 끄고 배포하는 형상(`LIQUIBASE_CONTEXTS=no-fk`)에서는 아무도 안 막는다.
     */
    private void requireColumnHintUnused(Long versionId, String columnHint, Long selfId) {
        if (columnHint == null || versionId == null) return;
        codeMappingRepository.findByVersionIdAndColumnHint(versionId, columnHint)
                .filter(existing -> !existing.getId().equals(selfId))
                .ifPresent(existing -> {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                            "columnHint \"" + columnHint + "\" 는 이 version 에 이미 등록되어 있습니다.");
                });
    }

    private static void requireTextsFit(CodeMappingDto dto) {
        DescriptionTextLimits.require(dto.getDescription(), "Code Mapping 설명");
        DescriptionTextLimits.require(dto.getCollectionQuery(), "수집 쿼리");
    }

    /** 계약: {@code userId} 는 이 수정을 하는 사람 — 수집 쿼리를 바꾸면 그 사람이 Operator 가 된다. */
    @Transactional
    public CodeMappingDto updateMapping(String userId, Long mappingId, CodeMappingDto dto) {
        CodeMapping mapping = requireWritableMapping(mappingId);
        rejectUniverseMove(dto.getUniverseId(), mapping.getUniverseId());
        requireColumnHintUnused(mapping.getVersionId(),
                dto.getColumnHint() != null ? dto.getColumnHint() : mapping.getColumnHint(), mappingId);
        CollectionSchedule.requireValid(dto.getSchedule());
        requireTextsFit(dto);
        if (dto.getCombinedColumns() != null) {
            mapping.changeCombinedColumns(CombinedColumns.normalize(dto.getCombinedColumns()));
        }
        boolean rewrites = dto.getCollectionQuery() != null
                && !Objects.equals(CodeAutoValueStore.normalizedQuery(dto.getCollectionQuery()),
                        CodeAutoValueStore.normalizedQuery(mapping.getCollectionQuery()));
        String operator = operatorFor(firstNonBlank(userId, AuthContext.getCurrentUserIdOrNull()),
                dto.getCollectionOperatorUserId(), mapping.getCollectionOperatorUserId(), rewrites);
        if (rewrites) {
            requireOperatorForQuery(dto.getCollectionQuery(), operator);
        }
        mapping.update(dto.getColumnHint(), dto.getDescription(), dto.getCollectionQuery(),
                dto.getSchedule() == null ? null : CollectionSchedule.normalize(dto.getSchedule()));
        mapping.assignOperator(operator);
        mapping = codeMappingRepository.save(mapping);
        log.info("Code mapping 수정: id={}, versionId={}", mappingId, mapping.getVersionId());
        CodeMappingDto result = toMappingDto(mapping,
                codeAutoValueStore.valueCounts(List.of(mapping)).getOrDefault(mapping.getId(), NO_VALUES),
                dbConnectionService.labelsByConnectionId(),
                codeAutoValueStore.collectionsOf(List.of(mapping)).get(mapping.getId()),
                onActiveMain(mapping));
        invalidate(mapping.getVersionId());
        return result;
    }

    @Transactional
    public void deleteMapping(Long mappingId) {
        CodeMapping mapping = requireWritableMapping(mappingId);
        Long versionId = mapping.getVersionId();
        codeValueRepository.deleteByCodeMappingId(mappingId);
        codeMappingRepository.delete(mapping);
        log.info("Code mapping 삭제: id={}, versionId={}", mappingId, versionId);
        invalidate(versionId);
    }

    // ==================== Value CRUD ====================

    /** 그 mapping 이 지금 쓰는 값 — 수기 값과, 수기 값이 가리지 않은 수집 값. */
    @Transactional(readOnly = true)
    public List<CodeValueDto> getValues(Long mappingId) {
        return codeAutoValueStore.effectiveValues(requireMapping(mappingId));
    }

    /**
     * 화면용 — {@link #getValues} 에 수기 값이 가린 수집 값을 {@code shadowed=true} 로 더한다. 둘을 섞어 쓰는 사람이
     * 어느 값이 먹는지 보는 자리다. 조회·변환은 이것을 읽지 않는다.
     */
    @Transactional(readOnly = true)
    public List<CodeValueDto> getValuesWithShadowed(Long mappingId) {
        return codeAutoValueStore.valuesWithShadowed(requireMapping(mappingId));
    }

    /** {@link #getValues} 를 이름·코드 글자와 출처로 거른 것 — 화면의 복사·CSV 가 지금 거르기에 걸린 값 전부를 받는 자리. */
    @Transactional(readOnly = true)
    public List<CodeValueDto> getValues(Long mappingId, String query, String source) {
        String q = query == null || query.isBlank() ? null : query.strip().toLowerCase(Locale.ROOT);
        String wanted = normalizedSource(source);
        return getValues(mappingId).stream()
                .filter(v -> wanted == null || wanted.equals(v.getSource()))
                .filter(v -> CodeAutoValueStore.matches(v.getName(), v.getCodeValue(), q))
                .toList();
    }

    @Transactional(readOnly = true)
    public CodeValuePageDto getValuePage(Long mappingId, String query, String source, String sort, int page, int size) {
        return codeAutoValueStore.valuePage(requireMapping(mappingId), query, normalizedSource(source), sort,
                Math.max(0, page), Math.max(1, Math.min(VALUE_PAGE_MAX, size)));
    }

    // 모르는 출처는 거르지 않는다 — 빈 목록을 돌려주면 화면이 "값이 없다" 로 읽는다.
    private static String normalizedSource(String source) {
        if (source == null) return null;
        String s = source.strip().toLowerCase(Locale.ROOT);
        return CodeAutoValueStore.MANUAL.equals(s) || CodeAutoValueStore.AUTO.equals(s) ? s : null;
    }

    /**
     * 이 수기 값이 매달린 매핑. 스코프 게이트가 값의 소유를 매핑을 거쳐 판정할 때 쓴다 — 값 자체는
     * 범위 좌표를 안 들고 있어서 매핑을 지나야 소유가 나온다.
     */
    @Transactional(readOnly = true)
    public Long mappingIdOfValue(Long valueId) {
        return codeValueRepository.findById(valueId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND))
                .getCodeMappingId();
    }

    /** 단건도 bulk 경로로 합류시킨다 — 검증·충돌 규칙이 진입점마다 갈리지 않게. */
    @Transactional
    public CodeValueDto createValue(Long mappingId, CodeValueDto dto) {
        return bulkCreateValues(mappingId, List.of(dto), false).get(0);
    }

    @Transactional
    public CodeValueDto updateValue(Long valueId, CodeValueDto dto) {
        return updateValue(valueId, dto, false);
    }

    /**
     * 개별 수정 — 등록과 <b>같은 입력 계약</b>을 통과한다.
     *
     * <p>수정만 검증을 건너뛰면 "추가는 막히는데 수정으로는 들어가는" 뒷문이 생긴다.
     * 기존 행과의 충돌 규칙도 등록과 동일하되, 자기 자신은 충돌 대상에서 제외한다
     * (코드값만 바꾸는 정상 수정이 "이미 등록된 코드명"으로 거부되면 안 되므로).
     *
     * <p>null 필드는 기존 값을 유지한다 — 부분 수정 요청을 그대로 받되, 검증은 병합된
     * 최종 형태에 대해 수행한다.
     */
    @Transactional
    public CodeValueDto updateValue(Long valueId, CodeValueDto dto, boolean allowDuplicateName) {
        CodeValue value = codeValueRepository.findById(valueId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        Long mappingId = value.getCodeMappingId();
        CodeMapping mapping = requireWritableMapping(mappingId);

        CodeValueDto merged = CodeValueDto.builder()
                .name(dto.getName() != null ? dto.getName() : value.getName())
                .codeValue(dto.getCodeValue() != null ? dto.getCodeValue() : value.getCodeValue())
                .build();
        CodeValueDto normalized = CodeValueValidator
                .validateAndNormalize(List.of(merged), allowDuplicateName).get(0);

        rejectExistingConflicts(mappingId, List.of(normalized), allowDuplicateName, valueId);

        value.update(normalized.getName(), normalized.getCodeValue(), CodeAutoValueStore.MANUAL);
        value = codeValueRepository.save(value);
        log.info("Code value 수정: id={}", valueId);
        invalidate(mapping.getVersionId());
        return toValueDto(value);
    }

    @Transactional
    public void deleteValue(Long valueId) {
        CodeValue value = codeValueRepository.findById(valueId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        CodeMapping mapping = requireWritableMapping(value.getCodeMappingId());
        codeValueRepository.delete(value);
        log.info("Code value 삭제: id={}", valueId);
        invalidate(mapping.getVersionId());
    }

    // ==================== Bulk Operations ====================

    @Transactional
    public List<CodeValueDto> bulkCreateValues(Long mappingId, List<CodeValueDto> dtos) {
        return bulkCreateValues(mappingId, dtos, false);
    }

    /**
     * 수기 등록의 단일 진입점 (화면·API 가 모두 여기로 합류).
     *
     * <p>저장 전에 (1) 형태·규모·요청 내 중복을 {@link CodeValueValidator} 로, (2) 같은 mapping 의 기존 수기
     * 값과의 충돌을 본다 — 같은 코드값이면 완전 중복으로, 다른 코드값이면 기본 거부한다(통과시키면 그 이름이
     * {@code 이름 → [코드A, 코드B]} 가 되어 그 이름을 찾은 agent 의 WHERE 가 IN 으로 벌어진다). 하나라도 걸리면 아무것도
     * 저장하지 않는다.
     *
     * <p>같은 이름의 수집 값은 충돌이 아니다 — 수기 값이 읽을 때 가린다({@link CodeAutoValueStore}).
     *
     * @param allowDuplicateName 한 코드명이 여러 코드값을 갖는 것을 의도적으로 허용
     */
    @Transactional
    public List<CodeValueDto> bulkCreateValues(Long mappingId, List<CodeValueDto> dtos, boolean allowDuplicateName) {
        CodeMapping mapping = requireWritableMapping(mappingId);

        List<CodeValueDto> normalized = CodeValueValidator.validateAndNormalize(dtos, allowDuplicateName);
        rejectExistingConflicts(mappingId, normalized, allowDuplicateName, null);

        List<CodeValue> values = normalized.stream().map(dto -> CodeValue.builder()
                .codeMappingId(mappingId)
                .name(dto.getName())
                .codeValue(dto.getCodeValue())
                .source(CodeAutoValueStore.MANUAL)
                .build()).toList();
        values = codeValueRepository.saveAll(values);
        log.info("Code value 일괄 생성: mappingId={}, count={}", mappingId, values.size());
        invalidate(mapping.getVersionId());
        return values.stream().map(this::toValueDto).toList();
    }

    /**
     * 요청에 등장한 코드명에 한정해 기존 수기 행을 조회하고, 충돌이면 거부한다.
     *
     * @param excludeValueId 수정 경로에서 자기 자신 (null 이면 제외 없음)
     */
    private void rejectExistingConflicts(Long mappingId, List<CodeValueDto> normalized,
                                         boolean allowDuplicateName, Long excludeValueId) {
        Set<String> names = normalized.stream().map(CodeValueDto::getName).collect(Collectors.toSet());
        List<CodeValue> existing = findByNames(mappingId, names);
        if (existing.isEmpty()) return;

        Map<String, List<String>> incomingCodeValuesByName = normalized.stream().collect(
                Collectors.groupingBy(CodeValueDto::getName,
                        Collectors.mapping(CodeValueDto::getCodeValue, Collectors.toList())));

        List<String> errors = new ArrayList<>();
        for (CodeValue row : existing) {
            if (excludeValueId != null && excludeValueId.equals(row.getId())) continue;
            List<String> incoming = incomingCodeValuesByName.get(row.getName());
            if (incoming == null) continue;
            if (incoming.contains(row.getCodeValue())) {
                errors.add("코드명 \"" + row.getName() + "\" + 코드값 \"" + row.getCodeValue()
                        + "\" 은 이미 등록되어 있습니다.");
            } else if (!allowDuplicateName) {
                errors.add("코드명 \"" + row.getName() + "\" 은 이미 코드값 \"" + row.getCodeValue()
                        + "\" 으로 등록되어 있습니다. 값을 바꾸려면 기존 행을 수정·삭제하고, "
                        + "두 코드값을 함께 쓰려면 \"다중 코드값 허용\"을 켜주세요.");
            }
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Code Value 등록이 거부되었습니다 (아무것도 저장되지 않았습니다).\n"
                            + String.join("\n", errors.stream().distinct().limit(20).toList()));
        }
    }

    private List<CodeValue> findByNames(Long mappingId, Set<String> names) {
        return InListChunks.query(names, chunk -> codeValueRepository.findByCodeMappingIdAndNameIn(mappingId, chunk));
    }

    private List<CodeValue> findByIds(Long mappingId, Set<Long> ids) {
        return InListChunks.query(ids, chunk -> codeValueRepository.findByCodeMappingIdAndIdIn(mappingId, chunk));
    }

    /**
     * 계약: {@code valueIds} 는 <b>전부</b> {@code mappingId} 의 수기 값이어야 한다. 하나라도 없으면
     * 아무것도 지우지 않고 거부한다.
     *
     * <p>why: 무효화는 {@code mappingId} 의 version 기준으로 발행된다. 다른 매핑의 값이 섞여 들어오면 실제로
     * 지워진 값의 version 캐시는 그대로 남아, 지운 코드가 계속 조회에 먹히는 stale 상태가 된다. 여러 행을
     * delete → insert 로 교체하는 경로도 여기를 지나므로, 먼저 거부해야 "지워진 뒤 삽입 실패" 로 값이 사라지는
     * 창을 막을 수 있다. 수집 값은 여기서 지울 수 없다 — 그것은 수집이 다시 채운다.
     */
    @Transactional
    public void bulkDeleteValues(Long mappingId, List<Long> valueIds) {
        CodeMapping mapping = requireWritableMapping(mappingId);
        if (valueIds == null || valueIds.isEmpty()) return;

        Set<Long> distinctIds = new LinkedHashSet<>(valueIds);
        List<CodeValue> targets = findByIds(mappingId, distinctIds);
        if (targets.size() != distinctIds.size()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "삭제 대상 " + distinctIds.size() + "건 중 " + targets.size()
                            + "건만 이 Code Mapping 의 직접 입력 값입니다. 목록을 새로고침한 뒤 다시 시도해주세요. "
                            + "(아무것도 삭제되지 않았습니다)");
        }

        codeValueRepository.deleteAll(targets);
        log.info("Code value 일괄 삭제: mappingId={}, count={}", mappingId, targets.size());
        invalidate(mapping.getVersionId());
    }

    // ==================== Helpers ====================

    private CodeMapping requireMapping(Long mappingId) {
        return codeMappingRepository.findById(mappingId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    private CodeMapping requireWritableMapping(Long mappingId) {
        CodeMapping mapping = requireMapping(mappingId);
        if (mapping.getVersionId() == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND,
                    "아직 version 에 옮겨지지 않은 Code Mapping 입니다 (mappingId=" + mappingId + ")");
        }
        versionWriteGuard.rejectIfNotWritable(mapping.getVersionId());
        return mapping;
    }

    private Long universeOfVersion(Long versionId) {
        return layerVersionRepository.findById(versionId)
                .map(LayerVersion::getUniverseId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Version not found: " + versionId));
    }

    /** mapping 은 자기 version 의 Universe 에 산다 — 옮기려면 그 Universe 의 branch 에서 다시 만든다. */
    private static void rejectUniverseMove(Long requested, Long actual) {
        if (requested != null && !Objects.equals(requested, actual)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Code Mapping 의 Universe 는 그 version 의 Universe 입니다 — 다른 Universe 로 옮길 수 없습니다.");
        }
    }

    private static void requireVersionId(Long versionId) {
        if (versionId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "versionId는 필수입니다. 호출자가 명시 전달해야 합니다.");
        }
    }

    /**
     * 수집 쿼리를 쓰는 사람이 그 Operator 다 — 수집은 access shaping 없이 Operator 의 권한으로 나가므로, 남의 계정을
     * 적을 수 있으면 등록이 그 사람의 DB 권한을 빌리는 길이 된다. 그래서 요청이 적은 Operator 는 지금 Operator 를
     * 되돌려 보낸 것이거나 쓰는 사람 자신일 때만 받는다. 비운 칸은 "내가 맡는다" 다.
     *
     * @param rewrites 새 수집 쿼리인가 — 그러면 지금 Operator 가 아니라 쓰는 사람의 권한으로 돈다
     */
    private static String operatorFor(String writer, String requested, String current, boolean rewrites) {
        String named = requested == null ? null : requested.strip();
        if (named != null && !named.isEmpty() && !named.equals(writer) && !named.equals(current)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Operator 는 수집 쿼리를 쓰는 사람 자신만 맡을 수 있습니다 — 다른 계정('" + named
                            + "')의 권한으로 수집 쿼리를 돌리게 할 수 없습니다.");
        }
        if (rewrites || (named != null && (named.isEmpty() || named.equals(writer)))) {
            return writer;
        }
        return current;
    }

    // 쓰는 사람이 없는 호출(자동화·컨텍스트 없는 호출)은 수집 쿼리를 쓰지 못한다 — Operator 없이 저장해 두고 수집이
    // 실패하기를 기다리면, 다음에 누가 그 문장을 그대로 둔 채 고쳐도 Operator 는 계속 비어 남는다.
    private static void requireOperatorForQuery(String collectionQuery, String operator) {
        if (CodeAutoValueStore.normalizedQuery(collectionQuery) != null && operator == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "수집 쿼리를 맡을 Operator 가 없습니다 — 쓰는 사람이 확인되지 않는 호출로는 수집 쿼리를 저장할 수 없습니다.");
        }
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * 이 매핑이 선 범위의 DB 소스 표시. <b>카탈로그가 정한 줄을 받아 쓴다</b> — 좌표를 여기서 다시
     * 조합하면 같은 소스가 화면마다 다르게 불린다. 소스가 여럿이면 전부 보인다: 어느 소스로 수집할지는
     * 좌표가 유도될 때만 정해지므로, 하나만 보이면 운영자가 그것으로 간다고 읽는다.
     */
    private String sourceLabel(Long universeId, Map<Long, String> labels) {
        String joined = universeService.dbSourceIdsOf(universeId).stream()
                .map(labels::get)
                .filter(label -> label != null && !label.isBlank())
                .collect(Collectors.joining(", "));
        return joined.isBlank() ? null : joined;
    }

    // 자동 수집은 active main 의 시점만 돈다 — Branch 나 지난 main 의 행에 다음 회차를 적으면 돌지 않을 시각을 약속한다.
    private boolean onActiveMain(CodeMapping mapping) {
        return slVersionService.findMainVersionForUniverse(mapping.getUniverseId())
                .map(main -> main.getVersionId().equals(mapping.getVersionId()))
                .orElse(false);
    }

    private CodeMappingDto toMappingDto(CodeMapping mapping, CodeAutoValueStore.ValueCounts counts,
                                        Map<Long, String> labels, CodeCollection collection, boolean onActiveMain) {
        boolean collects = onActiveMain && CodeAutoValueStore.fingerprintOf(mapping) != null;
        LocalDateTime lastCollectedAt = collection == null ? null : collection.getLastCollectedAt();
        LocalDateTime now = LocalDateTime.now();
        return CodeMappingDto.builder()
                .id(mapping.getId())
                .columnHint(mapping.getColumnHint())
                .description(mapping.getDescription())
                .collectionQuery(mapping.getCollectionQuery())
                .combinedColumns(mapping.getCombinedColumns())
                .schedule(mapping.getSchedule())
                .collectionOperatorUserId(mapping.getCollectionOperatorUserId())
                .universeId(mapping.getUniverseId())
                .versionId(mapping.getVersionId())
                .dbConnectionName(sourceLabel(mapping.getUniverseId(), labels))
                .lastCollectedAt(lastCollectedAt)
                .lastCollectionStatus(collection == null ? null : collection.getLastCollectionStatus())
                .lastCollectionMessage(collection == null ? null : collection.getLastCollectionMessage())
                .createdAt(mapping.getCreatedAt())
                .updatedAt(mapping.getUpdatedAt())
                .valueCount((int) counts.total())
                .manualValueCount((int) counts.manual())
                .autoValueCount((int) counts.auto())
                .nextCollectionAt(collects ? CollectionSchedule.nextAfter(mapping.getSchedule(), lastCollectedAt, now) : null)
                .nextScheduledAt(collects && lastCollectedAt == null
                        ? CollectionSchedule.upcoming(mapping.getSchedule(), now, 1).stream().findFirst().orElse(null) : null)
                .build();
    }

    private CodeValueDto toValueDto(CodeValue value) {
        return CodeValueDto.builder()
                .id(value.getId())
                .codeMappingId(value.getCodeMappingId())
                .name(value.getName())
                .codeValue(value.getCodeValue())
                .source(CodeAutoValueStore.MANUAL)
                .createdAt(value.getCreatedAt())
                .updatedAt(value.getUpdatedAt())
                .build();
    }

    /**
     * 정의·수기 값은 그 version 의 것이라 그 versionId 하나만 비운다. 수집 값이 바뀌는 경로는 Universe sweep 이다
     * ({@link CodeMappingCollectionService}).
     */
    private void invalidate(Long versionId) {
        if (versionId != null) {
            eventPublisher.publishEvent(new SemanticCacheEvents.VersionChanged(versionId));
        }
    }
}
