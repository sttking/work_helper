package com.daquv.quvi.service.columnprofile;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleKind;
import com.daquv.quvi.entity.DecodingRuleParam;
import com.daquv.quvi.entity.DecodingRuleParamKey;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DecodingRuleParamRepository;
import com.daquv.quvi.repository.DecodingRuleRepository;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.InListChunks;

import lombok.RequiredArgsConstructor;

/**
 * Column Profile 을 요구하는 소비자(지금은 VALUE_PENALTY Decoding Rule)와 그 profile 의 물리 위치. 규칙이 Physical Column 을
 * 직접 지목하므로 Semantic Layer 를 거치지 않는다 — semantic 이름을 바꿔도 같은 profile 이다.
 */
@Component
@RequiredArgsConstructor
public class ColumnProfileTargets {

    /** 규칙의 Operator — quvi 사용자 id. */
    public static final String OPERATOR_PARAM = "operator";

    private final DecodingRuleRepository ruleRepository;
    private final DecodingRuleParamRepository paramRepository;

    /** Physical Column 하나의 자리. 빈 database·schema 는 그 소스의 기본값이다. */
    public record Location(Long universeSourceId, String dbName, String schemaName, String tableName,
            String columnName) {

        /** 빈 조각은 null 로 — 철자는 그대로라 같은 column 은 어디서 적어도 같은 위치·같은 digest 다. */
        public static Location of(Long universeSourceId, String dbName, String schemaName, String tableName,
                String columnName) {
            return new Location(universeSourceId, blankToNull(dbName), blankToNull(schemaName),
                    blankToNull(tableName), blankToNull(columnName));
        }

        /** 규칙에 적힌 위치. {@code *} 규칙은 null. */
        public static Location of(DecodingRule rule) {
            return rule.isAnyTarget() ? null : new Location(rule.getTargetSourceId(), rule.getTargetDbName(),
                    rule.getTargetSchemaName(), rule.getTargetTableName(), rule.getTargetColumnName());
        }

        /** 화면에 내는 {@code db.schema.table.column} — 빈 조각은 건너뛴다. */
        public String display() {
            StringJoiner joined = new StringJoiner(".");
            for (String part : new String[]{dbName, schemaName, tableName, columnName}) {
                if (part != null && !part.isBlank()) joined.add(part);
            }
            return joined.toString();
        }

        /**
         * 위치 다섯의 SHA-256 hex(64자) — Decoding Rule 의 target 키다. profile 키는 여기에 Operator 를 더한 같은 꼴이라
         * ({@link ColumnProfileTargets#profileKey}) 두 키가 같은 위치를 다르게 읽을 수 없다.
         */
        public String digest() {
            return ColumnProfileTargets.digest(parts());
        }

        private List<String> parts() {
            return Arrays.asList(universeSourceId == null ? null : universeSourceId.toString(),
                    dbName, schemaName, tableName, columnName);
        }
    }

    /**
     * 규칙 하나와 그 규칙이 요구하는 profile 의 좌표.
     *
     * @param location       규칙이 profile 을 요구하지 않으면 null
     * @param operatorUserId 규칙의 {@code operator} param. 비었을 수 있다
     */
    public record Target(DecodingRule rule, Location location, String operatorUserId) {

        /** 위치가 없거나 Operator 가 비면 null — 그 profile 은 있을 수 없다. */
        public String profileKey() {
            return location == null || operatorUserId == null || operatorUserId.isBlank() ? null
                    : ColumnProfileTargets.profileKey(location, operatorUserId);
        }
    }

    /** 이 규칙이 profile 을 요구하는가 — {@code *} 규칙은 자기 column 이 없어 요구하지 않는다. */
    public static boolean requiresProfile(DecodingRule rule) {
        return rule.getKind() == DecodingRuleKind.VALUE_PENALTY && !rule.isAnyTarget()
                && !isBlank(rule.getTargetTableName()) && !isBlank(rule.getTargetColumnName());
    }

    @Transactional(readOnly = true)
    public Target forRule(Long ruleId) {
        DecodingRule rule = ruleRepository.findById(ruleId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Decoding Rule 을 찾을 수 없습니다: " + ruleId));
        String operator = paramRepository.findByRuleId(ruleId).stream()
                .filter(p -> OPERATOR_PARAM.equals(p.getParamKey()))
                .map(DecodingRuleParam::getParamValue)
                .findFirst().orElse(null);
        return new Target(rule, requiresProfile(rule) ? Location.of(rule) : null, operator);
    }

    /** 그 version 에서 profile 을 요구하는 규칙 전부 — 꺼진 규칙도 싣는다(켜기 전에 수집해 둘 수 있게). */
    @Transactional(readOnly = true)
    public List<Target> forVersion(Long versionId) {
        List<DecodingRule> rules = ruleRepository.findByVersionIdOrderByIdAsc(versionId).stream()
                .filter(ColumnProfileTargets::requiresProfile)
                .toList();
        if (rules.isEmpty()) return List.of();
        Map<Long, String> operators = operatorsOf(rules.stream().map(DecodingRule::getId).toList());
        List<Target> out = new ArrayList<>(rules.size());
        for (DecodingRule rule : rules) {
            out.add(new Target(rule, Location.of(rule), operators.get(rule.getId())));
        }
        return out;
    }

    /** 규칙 id → 그 규칙의 {@code schedule} param. 없는 규칙은 빠진다(= manual). */
    @Transactional(readOnly = true)
    public Map<Long, String> schedulesOf(Collection<Long> ruleIds) {
        return paramOf(ruleIds, DecodingRuleParamKey.SCHEDULE.key());
    }

    private Map<Long, String> operatorsOf(Collection<Long> ruleIds) {
        return paramOf(ruleIds, OPERATOR_PARAM);
    }

    private Map<Long, String> paramOf(Collection<Long> ruleIds, String paramKey) {
        return InListChunks.query(ruleIds, paramRepository::findByRuleIdIn).stream()
                .filter(p -> paramKey.equals(p.getParamKey()))
                .collect(Collectors.toMap(DecodingRuleParam::getRuleId, DecodingRuleParam::getParamValue,
                        (a, b) -> a));
    }

    /** profile 의 자연키 — 위치 다섯과 Operator 의 digest. */
    public static String profileKey(Location location, String operatorUserId) {
        List<String> parts = new ArrayList<>(location.parts());
        parts.add(operatorUserId);
        return digest(parts);
    }

    /**
     * 조각마다 길이를 앞에 붙여 이은 SHA-256 hex — 어떤 철자도 다른 조각과 경계가 섞이지 않는다. null 은 빈 문자열과 같다.
     * 철자는 그대로 둔다 — 수집 문장이 이 철자를 quote 해 읽는다.
     */
    private static String digest(List<String> parts) {
        StringBuilder joined = new StringBuilder();
        for (String part : parts) {
            String p = part == null ? "" : part;
            joined.append(p.length()).append(':').append(p).append(';');
        }
        return Hashes.sha256Hex(joined.toString());
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String blankToNull(String s) {
        return isBlank(s) ? null : s;
    }
}
