package com.daquv.quvi.service.decoding;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.decoding.DecodingRuleCandidateColumnDto;
import com.daquv.quvi.dto.decoding.DecodingRuleDto;
import com.daquv.quvi.dto.decoding.DecodingRuleTargetDto;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.DecodingCharset;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleKind;
import com.daquv.quvi.entity.DecodingRuleParam;
import com.daquv.quvi.entity.DecodingRuleParamKey;
import com.daquv.quvi.entity.DecodingSite;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DecodingRuleParamRepository;
import com.daquv.quvi.repository.DecodingRuleRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.columnprofile.MappedSemanticColumns;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.codemapping.CollectionSchedule;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.util.InListChunks;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Decoding Rule CRUD. 좌표는 versionId 다 — 규칙은 version 마다 자기 행을 갖는다.
 *
 * <p>쓰기는 전부 {@link VersionWriteGuard#rejectIfNotWritable} 를 지난다 — Code Mapping 과 같은 게이트·같은 거절이다.
 * 규칙 id 로 들어오는 쓰기의 version 은 요청이 아니라 그 행이 말한다. 이 service 는 좌표를 대신 해석하지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DecodingRuleService {

    // column 폭(quvi_decoding_rule) — 넓히려면 changeset 이 든다.
    static final int TARGET_PART_MAX_LENGTH = 255;
    static final int DESCRIPTION_MAX_LENGTH = 1000;

    public static final int STRENGTH_MIN = 0;
    public static final int STRENGTH_MAX = 10;

    private final DecodingRuleRepository ruleRepository;
    private final DecodingRuleParamRepository paramRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final MappedSemanticColumns mappedColumns;
    private final VersionWriteGuard versionWriteGuard;
    private final DesignatedOperator designatedOperator;
    private final SettingService settingService;
    private final SlVersionService slVersionService;

    // ==================== 좌표 ====================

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
    public Long universeIdOfVersion(Long versionId) {
        return universeOfVersion(versionId);
    }

    @Transactional(readOnly = true)
    public Long versionIdOfRule(Long ruleId) {
        return requireRule(ruleId).getVersionId();
    }

    // ==================== 읽기 ====================

    /** {@code *} 규칙이 먼저, 그 뒤는 semanticName 순, 이 version 에서 아무것도 싣지 않는 규칙은 맨 뒤에 physicalName 순. */
    @Transactional(readOnly = true)
    public List<DecodingRuleDto> list(Long versionId) {
        requireVersionId(versionId);
        // 코드가 모르는 node 이름의 행은 건너뛴다 — node 없는 규칙으로 내보내지 않는다.
        List<DecodingRule> rules = ruleRepository.findByVersionIdOrderByIdAsc(versionId).stream()
                .filter(r -> r.getNodeType() != null)
                .toList();
        Map<Location, String> semanticNames = mappedColumns.semanticNames(versionId);
        Map<Long, Map<String, String>> params = paramsOf(rules);
        List<DecodingRuleDto> out = new ArrayList<>(rules.stream()
                .map(r -> toDto(r, params.getOrDefault(r.getId(), Map.of()), semanticNames))
                .toList());
        out.sort(Comparator.comparing((DecodingRuleDto d) -> !DecodingRule.ANY_TARGET.equals(d.getTargetKey()))
                .thenComparing(DecodingRuleDto::getSemanticName,
                        Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                .thenComparing(DecodingRuleDto::getPhysicalName,
                        Comparator.nullsFirst(String.CASE_INSENSITIVE_ORDER)));
        return out;
    }

    /** 그 version 의 활성 semantic column 하나마다 한 줄 — target 입력의 후보. */
    @Transactional(readOnly = true)
    public List<DecodingRuleCandidateColumnDto> candidateColumns(Long versionId) {
        requireVersionId(versionId);
        return mappedColumns.list(versionId, true).stream()
                .map(m -> new DecodingRuleCandidateColumnDto(targetDtoOf(m.location()), m.location().display(),
                        m.semanticName(), m.description(), m.label(), m.type(), m.tableDescription()))
                .toList();
    }

    // ==================== 쓰기 ====================

    /**
     * 계약: {@code versionId} NotNull — 쓸 수 있는 branch 여야 한다. {@code userId} 는 쓰는 사람이고, column 규칙의
     * Operator 를 비워 보내면 그 사람이 맡는다.
     */
    @Transactional
    public DecodingRuleDto create(String userId, DecodingRuleDto dto, Long versionId) {
        requireVersionId(versionId);
        versionWriteGuard.rejectIfNotWritable(versionId);
        Long universeId = universeOfVersion(versionId);
        rejectUniverseMove(dto.getUniverseId(), universeId);
        Identity identity = identityOf(dto);
        Location target = locationOf(dto.getTarget());
        requireTargetFits(identity.kind(), target);
        Map<String, String> params = normalizedParams(identity.kind(), target == null, dto.getParams(),
                writerOf(userId), null);
        requireDescriptionFits(dto.getDescription());
        Map<Location, String> semanticNames = mappedColumns.semanticNames(versionId);
        requireMapped(target, semanticNames);
        String targetKey = targetKeyOf(target);
        requireUnused(versionId, identity, targetKey, null);

        DecodingRule rule = DecodingRule.builder()
                .universeId(universeId)
                .versionId(versionId)
                .nodeType(identity.nodeType())
                .kind(identity.kind())
                .site(identity.site())
                .enabled(dto.getEnabled() == null || dto.getEnabled())
                .description(blankToNull(dto.getDescription()))
                .build();
        retarget(rule, target);
        rule = ruleRepository.save(rule);
        saveParams(rule.getId(), params);
        log.info("Decoding Rule 생성: id={}, versionId={}, targetKey={}", rule.getId(), versionId, targetKey);
        return toDto(rule, params, semanticNames);
    }

    /**
     * target·enabled 는 null 이면 그대로, description·params 는 보낸 대로 바꾼다(params 는 통째로). target 을 그대로 둔 수정도
     * 그 column 을 싣는 활성 semantic column 이 이 version 에 있어야 한다 — 없으면 지우는 것만 된다.
     */
    @Transactional
    public DecodingRuleDto update(String userId, Long ruleId, DecodingRuleDto dto) {
        DecodingRule rule = requireWritableRule(ruleId);
        rejectUniverseMove(dto.getUniverseId(), rule.getUniverseId());
        Identity identity = identityOf(dto);
        if (!identity.equals(new Identity(rule.getNodeType(), rule.getKind(), rule.getSite()))) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Decoding Rule 의 node·kind·site 는 바꿀 수 없습니다 — 새 규칙으로 만듭니다.");
        }
        Location target = dto.getTarget() == null ? Location.of(rule) : locationOf(dto.getTarget());
        requireTargetFits(identity.kind(), target);
        String currentOperator = paramMap(paramRepository.findByRuleId(ruleId))
                .get(DecodingRuleParamKey.OPERATOR.key());
        Map<String, String> params = normalizedParams(identity.kind(), target == null, dto.getParams(),
                writerOf(userId), currentOperator);
        requireDescriptionFits(dto.getDescription());
        Map<Location, String> semanticNames = mappedColumns.semanticNames(rule.getVersionId());
        requireMapped(target, semanticNames);
        requireUnused(rule.getVersionId(), identity, targetKeyOf(target), ruleId);

        retarget(rule, target);
        rule.replace(dto.getEnabled() == null ? rule.isEnabled() : dto.getEnabled(),
                blankToNull(dto.getDescription()));
        rule = ruleRepository.save(rule);
        replaceParams(ruleId, params);
        log.info("Decoding Rule 수정: id={}, versionId={}", ruleId, rule.getVersionId());
        return toDto(rule, params, semanticNames);
    }

    @Transactional
    public void delete(Long ruleId) {
        DecodingRule rule = requireWritableRule(ruleId);
        paramRepository.deleteAll(paramRepository.findByRuleId(ruleId));
        ruleRepository.delete(rule);
        log.info("Decoding Rule 삭제: id={}, versionId={}", ruleId, rule.getVersionId());
    }

    // ==================== 판정 ====================

    private record Identity(NodeType nodeType, DecodingRuleKind kind, DecodingSite site) {}

    /**
     * node·kind·site — 비면 kind 의 것이다(kind 도 비면 VALUE_PENALTY). 어휘 밖의 조합은 거절한다: kind 마다 걸리는 node 와 site 가
     * 하나씩이고(DR-I10), 다른 값은 규칙이 켜진 것처럼 보이며 아무 일도 하지 않는다.
     */
    private static Identity identityOf(DecodingRuleDto dto) {
        DecodingRuleKind kind = isBlank(dto.getKind()) ? DecodingRuleKind.VALUE_PENALTY
                : enumOrNull(DecodingRuleKind.class, dto.getKind());
        if (kind == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Decoding Rule 의 kind 는 " + kindNames() + " 만 받습니다: " + dto.getKind());
        }
        NodeType nodeType = isBlank(dto.getNodeType()) ? kind.node()
                : NodeType.byStoredName(dto.getNodeType().strip().toUpperCase(Locale.ROOT));
        if (nodeType != kind.node()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    kind + " 규칙은 " + kind.node() + " node 에만 둘 수 있습니다: " + dto.getNodeType());
        }
        DecodingSite site = isBlank(dto.getSite()) ? kind.site() : enumOrNull(DecodingSite.class, dto.getSite());
        if (site != kind.site()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    kind + " 의 site 는 " + kind.site() + " 뿐입니다: " + dto.getSite());
        }
        return new Identity(nodeType, kind, site);
    }

    private static String kindNames() {
        return Arrays.stream(DecodingRuleKind.values()).map(Enum::name).collect(Collectors.joining("·"));
    }

    /** 요청의 target — null 은 {@code *} 규칙이다. 위치 칸 하나라도 저장 폭을 넘으면 거절한다. */
    private static Location locationOf(DecodingRuleTargetDto target) {
        if (target == null) return null;
        if (isBlank(target.tableName()) || isBlank(target.columnName())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "target 의 tableName·columnName 은 필수입니다 — '*' 규칙이면 target 을 비워 보냅니다.");
        }
        Location location = Location.of(target.universeSourceId(), target.dbName(), target.schemaName(),
                target.tableName(), target.columnName());
        for (String part : new String[]{location.dbName(), location.schemaName(), location.tableName(),
                location.columnName()}) {
            if (part != null && part.length() > TARGET_PART_MAX_LENGTH) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "target 의 이름은 조각마다 " + TARGET_PART_MAX_LENGTH + "자 이내여야 합니다: " + location.display());
            }
        }
        return location;
    }

    /**
     * {@code *} 가 아니면 이 version 의 활성 semantic column 하나가 꼭 그 Physical Column 을 싣고 있어야 한다 — 아무도 싣지 않는
     * column 의 규칙은 보내지지 않아 켜 둔 것처럼 보이며 아무 일도 하지 않는다.
     */
    private static void requireMapped(Location target, Map<Location, String> semanticNames) {
        if (target != null && !semanticNames.containsKey(target)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "target '" + target.display() + "' 을 싣는 활성 semantic column 이 이 version 의 Semantic Layer 에"
                            + " 없습니다 — '*' 이거나 Semantic Layer 에 있는 column 을 고릅니다.");
        }
    }

    /** column 을 겨누지 않는 kind 의 규칙은 {@code *} 하나다 — column 을 적으면 그 column 에 아무 일도 하지 않는 규칙이 된다. */
    private static void requireTargetFits(DecodingRuleKind kind, Location target) {
        if (!kind.columnTarget() && target != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    kind + " 규칙은 column 을 겨누지 않습니다 — target 을 비워 보냅니다.");
        }
    }

    private static String targetKeyOf(Location target) {
        return target == null ? DecodingRule.ANY_TARGET : target.digest();
    }

    private static void retarget(DecodingRule rule, Location target) {
        if (target == null) {
            rule.retarget(null, null, null, null, null, DecodingRule.ANY_TARGET);
        } else {
            rule.retarget(target.universeSourceId(), target.dbName(), target.schemaName(), target.tableName(),
                    target.columnName(), target.digest());
        }
    }

    /**
     * 그 kind 가 정의한 key 와 범위만 받는다 — kind 가 읽지 않는 key 는 아무 일도 안 하는 설정처럼 보인다. 돌려주는 map 은
     * key 순이고 저장 형식이다.
     */
    private Map<String, String> normalizedParams(DecodingRuleKind kind, boolean any, Map<String, String> raw,
                                                 String writer, String currentOperator) {
        Map<DecodingRuleParamKey, String> given = new EnumMap<>(DecodingRuleParamKey.class);
        if (raw != null) {
            raw.forEach((key, value) -> {
                DecodingRuleParamKey paramKey = DecodingRuleParamKey.of(kind, key).orElseThrow(() ->
                        new BusinessException(ExceptionMessage.INVALID_INPUT,
                                "'" + key + "' 는 " + kind + " 가 읽는 설정이 아닙니다 — "
                                        + keysOf(kind) + " 만 받습니다."));
                if (!isBlank(value)) given.put(paramKey, value.strip());
            });
        }
        Map<String, String> out = new TreeMap<>();
        if (kind == DecodingRuleKind.CHARSET_PENALTY) {
            return charsetParams(given);
        }
        if (kind == DecodingRuleKind.TEMPLATE_GRAMMAR) {
            // 막을 것은 문법이 정한다 — 규칙이 정하는 것은 강도뿐이다.
            String strength = given.get(DecodingRuleParamKey.STRENGTH);
            if (strength == null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "TEMPLATE_GRAMMAR 규칙에는 strength(" + STRENGTH_MIN + "–" + STRENGTH_MAX + ")가 필요합니다.");
            }
            out.put(DecodingRuleParamKey.STRENGTH.key(), String.valueOf(strengthOf(strength)));
            return out;
        }

        String strength = given.get(DecodingRuleParamKey.STRENGTH);
        if (strength != null) {
            out.put(DecodingRuleParamKey.STRENGTH.key(), String.valueOf(strengthOf(strength)));
        } else if (any) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'*' 규칙에는 strength(" + STRENGTH_MIN + "–" + STRENGTH_MAX + ")가 필요합니다"
                            + " — column 규칙이 비워 둔 strength 가 이것을 따른다.");
        }

        String operator = given.get(DecodingRuleParamKey.OPERATOR);
        String schedule = given.get(DecodingRuleParamKey.SCHEDULE);
        if (any) {
            if (operator != null || schedule != null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "operator·schedule 은 column 규칙에만 둡니다 — '*' 규칙은 값을 모을 column 이 없습니다.");
            }
            return out;
        }
        out.put(DecodingRuleParamKey.OPERATOR.key(), operatorFor(writer, operator, currentOperator));
        CollectionSchedule.requireValid(schedule);
        out.put(DecodingRuleParamKey.SCHEDULE.key(), CollectionSchedule.normalize(schedule));
        return out;
    }

    /** CHARSET_PENALTY: 강도와 막을 문자 집합이 꼭 있어야 한다 — 빈 규칙은 켜진 채 아무것도 막지 않는다. */
    private static Map<String, String> charsetParams(Map<DecodingRuleParamKey, String> given) {
        Map<String, String> out = new TreeMap<>();
        String strength = given.get(DecodingRuleParamKey.STRENGTH);
        if (strength == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "CHARSET_PENALTY 규칙에는 strength(" + STRENGTH_MIN + "–" + STRENGTH_MAX + ")가 필요합니다.");
        }
        out.put(DecodingRuleParamKey.STRENGTH.key(), String.valueOf(strengthOf(strength)));
        out.put(DecodingRuleParamKey.SETS.key(), charsetsOf(given.get(DecodingRuleParamKey.SETS)));
        return out;
    }

    /** 이름을 어휘 순으로 한 번씩 쉼표로 잇는다. 어휘에 없는 이름은 거절한다 — 저장하면 processor 가 모르는 집합을 조용히 버린다. */
    static String charsetsOf(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "CHARSET_PENALTY 규칙에는 막을 문자 집합(sets)이 필요합니다 — "
                            + Arrays.stream(DecodingCharset.values()).map(Enum::name).collect(Collectors.joining("·"))
                            + " 가운데 하나 이상을 쉼표로 잇습니다.");
        }
        Set<DecodingCharset> sets = EnumSet.noneOf(DecodingCharset.class);
        for (String name : raw.split(",")) {
            String stripped = name.strip();
            if (stripped.isEmpty()) continue;
            sets.add(DecodingCharset.of(stripped.toUpperCase(Locale.ROOT)).orElseThrow(() -> new BusinessException(
                    ExceptionMessage.INVALID_INPUT, "'" + stripped + "' 는 문자 집합이 아닙니다 — "
                            + Arrays.stream(DecodingCharset.values()).map(Enum::name).collect(Collectors.joining("·"))
                            + " 만 받습니다.")));
        }
        if (sets.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "sets 에 문자 집합 이름이 하나도 없습니다.");
        }
        return sets.stream().map(Enum::name).collect(Collectors.joining(","));
    }

    private static int strengthOf(String value) {
        int strength;
        try {
            strength = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            strength = Integer.MIN_VALUE;
        }
        if (strength < STRENGTH_MIN || strength > STRENGTH_MAX) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "strength 는 " + STRENGTH_MIN + "부터 " + STRENGTH_MAX + "까지의 정수입니다: " + value);
        }
        return strength;
    }

    /**
     * Column Profile 은 Access Rule 없이 Operator 의 권한으로 모인다 — 남의 계정을 적을 수 있으면 규칙 하나가 그 사람의 DB
     * 권한을 빌리는 길이 된다. 그래서 Code Mapping 의 수집 Operator 처럼, 적은 Operator 는 지금 Operator 를 되돌려 보낸
     * 것이거나 쓰는 사람 자신일 때만 받는다. 비운 칸은 "내가 맡는다" 다.
     */
    private String operatorFor(String writer, String named, String current) {
        if (named != null && !named.equals(writer) && !named.equals(current)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Operator 는 규칙을 쓰는 사람 자신만 맡을 수 있습니다 — 다른 계정('" + named
                            + "')의 권한으로 Column Profile 을 모으게 할 수 없습니다.");
        }
        String operator = named != null ? named : writer;
        if (operator == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "column 규칙에는 operator 가 필요합니다 — Column Profile 을 누구의 권한으로 모을지 정합니다.");
        }
        if (!designatedOperator.isValid(operator)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Operator '" + operator + "' 는 유효한 quvi 사용자가 아닙니다 — 비워 두면 쓰는 사람이 맡습니다.");
        }
        return operator;
    }

    /**
     * (version, node, kind, site, target) 중복 거부. DB unique 에 맡기면 constraint 이름이 그대로 나가고, FK·제약을 끄고
     * 배포한 형상에서는 아무도 막지 않는다.
     */
    private void requireUnused(Long versionId, Identity identity, String targetKey, Long selfId) {
        ruleRepository.findByVersionIdAndNodeTypeAndKindAndSiteAndTargetKey(versionId, identity.nodeType(),
                        identity.kind(), identity.site(), targetKey)
                .filter(existing -> !existing.getId().equals(selfId))
                .ifPresent(existing -> {
                    String shown = existing.isAnyTarget() ? DecodingRule.ANY_TARGET
                            : Location.of(existing).display();
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                            "이 version 에 target '" + shown + "' 의 " + identity.kind()
                                    + " 규칙이 이미 있습니다 — 그 규칙을 고칩니다.");
                });
    }

    private static void requireDescriptionFits(String description) {
        if (description != null && description.length() > DESCRIPTION_MAX_LENGTH) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Decoding Rule 설명은 " + DESCRIPTION_MAX_LENGTH + "자 이내여야 합니다.");
        }
    }

    private static void rejectUniverseMove(Long requested, Long actual) {
        if (requested != null && !Objects.equals(requested, actual)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Decoding Rule 의 Universe 는 그 version 의 Universe 입니다 — 다른 Universe 로 옮길 수 없습니다.");
        }
    }

    private static void requireVersionId(Long versionId) {
        if (versionId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "versionId는 필수입니다. 호출자가 명시 전달해야 합니다.");
        }
    }

    // ==================== 저장 ====================

    private void saveParams(Long ruleId, Map<String, String> params) {
        List<DecodingRuleParam> rows = new ArrayList<>(params.size());
        params.forEach((key, value) -> rows.add(DecodingRuleParam.builder()
                .ruleId(ruleId).paramKey(key).paramValue(value).build()));
        paramRepository.saveAll(rows);
    }

    private void replaceParams(Long ruleId, Map<String, String> params) {
        paramRepository.deleteAll(paramRepository.findByRuleId(ruleId));
        // Hibernate 는 INSERT 를 DELETE 보다 먼저 내보낸다 — 같은 (rule, key) 가 잠시 둘이 되어 unique 에 걸린다.
        paramRepository.flush();
        saveParams(ruleId, params);
    }

    // ==================== helpers ====================

    private DecodingRule requireRule(Long ruleId) {
        return ruleRepository.findById(ruleId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Decoding Rule not found: " + ruleId));
    }

    private DecodingRule requireWritableRule(Long ruleId) {
        DecodingRule rule = requireRule(ruleId);
        versionWriteGuard.rejectIfNotWritable(rule.getVersionId());
        return rule;
    }

    private Long universeOfVersion(Long versionId) {
        return layerVersionRepository.findById(versionId)
                .map(LayerVersion::getUniverseId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Version not found: " + versionId));
    }

    private Map<Long, Map<String, String>> paramsOf(List<DecodingRule> rules) {
        if (rules.isEmpty()) return Map.of();
        return InListChunks.query(rules.stream().map(DecodingRule::getId).toList(), paramRepository::findByRuleIdIn)
                .stream()
                .collect(Collectors.groupingBy(DecodingRuleParam::getRuleId,
                        Collectors.collectingAndThen(Collectors.toList(), DecodingRuleService::paramMap)));
    }

    static Map<String, String> paramMap(List<DecodingRuleParam> rows) {
        Map<String, String> out = new TreeMap<>();
        rows.forEach(p -> out.put(p.getParamKey(), p.getParamValue()));
        return out;
    }

    private DecodingRuleDto toDto(DecodingRule rule, Map<String, String> params,
                                  Map<Location, String> semanticNames) {
        boolean any = rule.isAnyTarget();
        Location target = Location.of(rule);
        return DecodingRuleDto.builder()
                .id(rule.getId())
                .universeId(rule.getUniverseId())
                .versionId(rule.getVersionId())
                .nodeType(rule.getNodeType().name())
                .kind(rule.getKind().name())
                .site(rule.getSite().name())
                .targetKey(rule.getTargetKey())
                .target(target == null ? null : targetDtoOf(target))
                .physicalName(target == null ? null : target.display())
                .semanticName(target == null ? null : semanticNames.get(target))
                .enabled(rule.isEnabled())
                .description(rule.getDescription())
                .params(new TreeMap<>(params))
                .operatorValid(any ? null
                        : designatedOperator.isValid(params.get(DecodingRuleParamKey.OPERATOR.key())))
                .createdAt(rule.getCreatedAt())
                .updatedAt(rule.getUpdatedAt())
                .build();
    }

    private static DecodingRuleTargetDto targetDtoOf(Location location) {
        return new DecodingRuleTargetDto(location.universeSourceId(), location.dbName(), location.schemaName(),
                location.tableName(), location.columnName());
    }

    private static String writerOf(String userId) {
        if (!isBlank(userId)) return userId;
        String current = AuthContext.getCurrentUserIdOrNull();
        return isBlank(current) ? null : current;
    }

    private static String keysOf(DecodingRuleKind kind) {
        return Arrays.stream(DecodingRuleParamKey.values())
                .filter(k -> k.readBy(kind))
                .map(DecodingRuleParamKey::key)
                .collect(Collectors.joining("·"));
    }

    private static <E extends Enum<E>> E enumOrNull(Class<E> type, String name) {
        try {
            return Enum.valueOf(type, name.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String blankToNull(String value) {
        return isBlank(value) ? null : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
