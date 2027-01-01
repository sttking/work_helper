package com.daquv.quvi.service.decoding;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.ColumnProfileValue;
import com.daquv.quvi.entity.DecodingCharset;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleKind;
import com.daquv.quvi.entity.DecodingRuleParam;
import com.daquv.quvi.entity.DecodingRuleParamKey;
import com.daquv.quvi.entity.DecodingSite;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.ColumnProfileRepository;
import com.daquv.quvi.repository.ColumnProfileValueRepository;
import com.daquv.quvi.repository.DecodingRuleParamRepository;
import com.daquv.quvi.repository.DecodingRuleRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.columnprofile.MappedSemanticColumns;
import com.daquv.quvi.service.columnprofile.MappedSemanticColumns.Mapped;
import com.daquv.quvi.service.introspection.TypeMapper;
import com.daquv.quvi.util.InListChunks;

import lombok.extern.slf4j.Slf4j;

/**
 * 한 version 의 SQL_AGENT VALUE_PENALTY 규칙 가운데 실을 것과 그 값 — 빠지는 규칙은 사유별로 한 줄씩 남긴다(값은 남기지 않는다).
 */
@Slf4j
@Service
public class DecodingRulePayloadSource {

    // 요청 하나에 싣는 값의 상한 — 매 SQL_AGENT 호출에 실리므로 요청이 끝없이 커지지 않게 막는다. 이름마다 실리는 대로 센다.
    static final int MAX_VALUES = 20_000;

    private final DecodingRuleRepository ruleRepository;
    private final DecodingRuleParamRepository paramRepository;
    private final MappedSemanticColumns mappedColumns;
    private final ColumnProfileRepository profileRepository;
    private final ColumnProfileValueRepository valueRepository;
    private final int maxValues;

    @Autowired
    public DecodingRulePayloadSource(DecodingRuleRepository ruleRepository,
                                     DecodingRuleParamRepository paramRepository,
                                     MappedSemanticColumns mappedColumns,
                                     ColumnProfileRepository profileRepository,
                                     ColumnProfileValueRepository valueRepository) {
        this(ruleRepository, paramRepository, mappedColumns, profileRepository, valueRepository, MAX_VALUES);
    }

    DecodingRulePayloadSource(DecodingRuleRepository ruleRepository, DecodingRuleParamRepository paramRepository,
                              MappedSemanticColumns mappedColumns, ColumnProfileRepository profileRepository,
                              ColumnProfileValueRepository valueRepository, int maxValues) {
        this.ruleRepository = ruleRepository;
        this.paramRepository = paramRepository;
        this.mappedColumns = mappedColumns;
        this.profileRepository = profileRepository;
        this.valueRepository = valueRepository;
        this.maxValues = maxValues;
    }

    /**
     * 실을 이름 하나(table 없이) — processor 가 값 자리의 column 이름으로 찾는 열쇠다. 이 이름을 보내는 규칙들의 값을 합치고 그 가운데
     * 가장 약한 strength 를 단다. 규칙의 strength 는 자기 것이 없으면 {@code *} 규칙의 것이다.
     *
     * @param number 이 이름을 보내는 규칙 가운데 수치 column 을 겨눈 것이 있다 — processor 는 그때만 따옴표 없는 숫자 리터럴을
     *               값 자리로 읽는다(문자열 이름이면 {@code col = 5} 는 값 자리가 아니다)
     * @param sourceIds 이 이름을 보내는 column 들이 있는 DB Source(universeSourceId) — SQL 이 문자열을 적는 방언이 여기서 갈린다
     */
    public record Column(String name, int strength, List<String> values, boolean number, Set<Long> sourceIds) {}

    /**
     * @param enabledRules   켜진 규칙 수({@code *} 포함) — 0 이면 아무것도 싣지 않는다
     * @param defaultStrength {@code *} 규칙의 strength. 켜진 {@code *} 규칙이 없으면 null
     * @param columns        이름을 함께 보내는 규칙 묶음의 첫 semanticName 순, 묶음 안은 이름 순. 값 상한까지 이미 잘랐다
     * @param sentStrength   실리는 column 규칙마다 실제로 실리는 strength — 그 규칙이 보내는 이름들에 달린 것 가운데 가장 약한 것.
     *                       그래서 10 이면 그 규칙이 보내는 이름이 모두 Mask 다. 빠지는 규칙은 없다
     */
    public record Selection(int enabledRules, Integer defaultStrength, List<Column> columns,
                            Map<Long, LeaveOut> leftOut, Map<Long, Integer> sentStrength) {

        public Selection(int enabledRules, Integer defaultStrength, List<Column> columns) {
            this(enabledRules, defaultStrength, columns, Map.of(), Map.of());
        }

        /**
         * 규칙이 쓰는 strength(자기 것, 없으면 {@code *} 의 것)와 다르게 실리면 그 실리는 strength — 같은 이름 묶음의 다른 규칙이
         * 더 약할 때다. 같게 실리거나 실리지 않으면 null.
         */
        public Integer sentStrengthIfDifferent(Long ruleId, Map<String, String> params) {
            Integer sent = sentStrength.get(ruleId);
            if (sent == null) return null;
            Integer own = strengthOf(params);
            return sent.equals(own != null ? own : defaultStrength) ? null : sent;
        }
    }

    /** 규칙을 빼는 사유 — 순서가 판정 순서다. 이름은 operator tool 이 그대로 돌려준다. */
    public enum LeaveOut {
        UNMAPPED("DR-I4 #1 이 version 에 그 column 을 싣는 활성 semantic column 없음"),
        NO_STRENGTH("DR-I4 #2 자기 strength 도 켜진 * 규칙도 없음"),
        NO_PROFILE("DR-I4 #3 수집된 Column Profile 없음"),
        INCOMPLETE("DR-I4 #4 Column Profile 이 complete 아님"),
        NAME_UNCOVERED("DR-I4 #5 같은 이름의 다른 활성 semantic column 에 보낼 규칙이 없음"),
        VALUE_CAP("DR-I4 #6 요청 하나의 값 상한을 넘음 — 같은 이름 묶음 통째로, 이름 순으로 그 뒤 묶음도 모두"),
        /** 사람마다 갈리는 사유라 화면과 목록에는 없다 — {@link DecodingRulePayloadSource#select(Long, Predicate)} 만 단다. */
        NOT_READABLE("DR-C3 이 사람이 값을 볼 수 없는 column");

        private final String reason;

        LeaveOut(String reason) {
            this.reason = reason;
        }
    }

    /** 한 version 의 답변 본문 규칙 — 켜진 CHARSET_PENALTY 규칙의 강도와 막을 문자 집합. */
    public record CharsetSelection(Long ruleId, int strength, List<DecodingCharset> sets) {}

    /**
     * 켜진 CHARSET_PENALTY 규칙. 없거나 꺼졌거나 저장된 설정을 읽을 수 없으면 null — 규칙이 호출을 막지 않는다(DR-I7). version 마다
     * 규칙은 하나다(node·kind·site·{@code *}).
     */
    @Transactional(readOnly = true)
    public CharsetSelection selectCharset(Long versionId) {
        DecodingRuleKind kind = DecodingRuleKind.CHARSET_PENALTY;
        return ruleRepository.findByVersionIdAndNodeTypeAndKindAndSiteAndTargetKey(versionId, kind.node(), kind,
                        kind.site(), DecodingRule.ANY_TARGET)
                .filter(DecodingRule::isEnabled)
                .map(rule -> {
                    Map<String, String> params = paramsOf(List.of(rule)).getOrDefault(rule.getId(), Map.of());
                    Integer strength = strengthOf(params);
                    List<DecodingCharset> sets = charsetsOf(params.get(DecodingRuleParamKey.SETS.key()));
                    if (strength == null || sets.isEmpty()) {
                        log.warn("[decoding-rule] 규칙 뺌: CHARSET_PENALTY 의 저장된 설정을 읽을 수 없음 — versionId={}, ruleId={}",
                                versionId, rule.getId());
                        return null;
                    }
                    return new CharsetSelection(rule.getId(), strength, sets);
                })
                .orElse(null);
    }

    /** 켜진 TEMPLATE_GRAMMAR 규칙의 강도. 없거나 꺼졌거나 읽을 수 없으면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<Integer> selectTemplateStrength(Long versionId) {
        DecodingRuleKind kind = DecodingRuleKind.TEMPLATE_GRAMMAR;
        return ruleRepository.findByVersionIdAndNodeTypeAndKindAndSiteAndTargetKey(versionId, kind.node(), kind,
                        kind.site(), DecodingRule.ANY_TARGET)
                .filter(DecodingRule::isEnabled)
                .map(rule -> strengthOf(paramsOf(List.of(rule)).getOrDefault(rule.getId(), Map.of())));
    }

    static List<DecodingCharset> charsetsOf(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        return Arrays.stream(raw.split(","))
                .map(String::strip)
                .map(DecodingCharset::of)
                .flatMap(Optional::stream)
                .distinct()
                .toList();
    }

    @Transactional(readOnly = true)
    public Selection select(Long versionId) {
        return select(versionId, true, location -> true);
    }

    /**
     * 한 사람의 요청에 실을 것 — 그 사람이 값을 볼 수 없는 column 의 규칙은 {@link LeaveOut#NOT_READABLE} 로 빠지고, 그 이름을 함께
     * 쓰는 규칙은 값 목록이 모자라게 되어 {@link LeaveOut#NAME_UNCOVERED} 로 빠진다.
     *
     * @param readable 다른 사유로 빠지지 않은 column 에만 묻는다
     */
    @Transactional(readOnly = true)
    public Selection select(Long versionId, Predicate<Location> readable) {
        return select(versionId, true, readable);
    }

    /** 화면과 agent 가 규칙마다 보내는지를 보일 때 읽는다 — 요청과 같은 판정이되 값은 읽지 않아 {@link Column#values()} 는 비어 있다. */
    @Transactional(readOnly = true)
    public Selection withoutValues(Long versionId) {
        return select(versionId, false, location -> true);
    }

    private Selection select(Long versionId, boolean withValues, Predicate<Location> readable) {
        List<DecodingRule> rules = ruleRepository.findByVersionIdOrderByIdAsc(versionId).stream()
                .filter(DecodingRule::isEnabled)
                .filter(r -> r.getNodeType() == NodeType.SQL_AGENT
                        && r.getKind() == DecodingRuleKind.VALUE_PENALTY && r.getSite() == DecodingSite.VALUE)
                .toList();
        if (rules.isEmpty()) {
            return new Selection(0, null, List.of());
        }
        Map<Long, Map<String, String>> params = paramsOf(rules);
        Integer defaultStrength = rules.stream().filter(DecodingRule::isAnyTarget).findFirst()
                .map(r -> strengthOf(params.get(r.getId()))).orElse(null);

        List<DecodingRule> columnRules = rules.stream().filter(r -> !r.isAnyTarget()).toList();
        Map<LeaveOut, List<Long>> leftOut = new EnumMap<>(LeaveOut.class);
        List<Mapped> mapped = columnRules.isEmpty() ? List.of() : mappedColumns.list(versionId, false);
        Map<Location, Mapped> mappedByLocation = new HashMap<>();
        for (Mapped m : mapped) {
            mappedByLocation.putIfAbsent(m.location(), m);
        }

        List<Candidate> candidates = new ArrayList<>();
        for (DecodingRule rule : columnRules) {
            Location location = Location.of(rule);
            Mapped target = mappedByLocation.get(location);
            if (target == null) {
                leftOut.computeIfAbsent(LeaveOut.UNMAPPED, k -> new ArrayList<>()).add(rule.getId());
                continue;
            }
            Map<String, String> own = params.getOrDefault(rule.getId(), Map.of());
            Integer strength = strengthOf(own);
            if (strength == null) strength = defaultStrength;
            if (strength == null) {
                leftOut.computeIfAbsent(LeaveOut.NO_STRENGTH, k -> new ArrayList<>()).add(rule.getId());
                continue;
            }
            String operator = own.get(DecodingRuleParamKey.OPERATOR.key());
            String profileKey = operator == null || operator.isBlank() ? null
                    : ColumnProfileTargets.profileKey(location, operator);
            // semantic column 의 type 은 물리 타입이다 — 같은 물리 column 을 싣는 semantic column 은 모두 같은 type 을 단다.
            candidates.add(new Candidate(rule, location, target.semanticName(), strength, profileKey,
                    TypeMapper.isNumeric(target.type())));
        }

        // 한 version 의 규칙은 모두 그 version 의 Universe 에 있다.
        Map<String, ColumnProfile> profiles = profilesOf(rules.get(0).getUniverseId(), candidates.stream()
                .map(Candidate::profileKey).filter(k -> k != null).distinct().toList());
        List<Candidate> complete = new ArrayList<>();
        for (Candidate c : candidates) {
            ColumnProfile profile = c.profileKey() == null ? null : profiles.get(c.profileKey());
            // valuesComplete 는 수집이 한 번 성공해야 채워진다 — 그 전의 profile 행은 수집되지 않은 것이다.
            if (profile == null || profile.getValuesComplete() == null) {
                leftOut.computeIfAbsent(LeaveOut.NO_PROFILE, k -> new ArrayList<>()).add(c.rule().getId());
                continue;
            }
            // 마지막 수집 상태는 보지 않는다 — 실패한 재수집은 앞선 complete 값을 그대로 두므로 그 값은 여전히 쓸 수 있다.
            if (!profile.getValuesComplete()) {
                leftOut.computeIfAbsent(LeaveOut.INCOMPLETE, k -> new ArrayList<>()).add(c.rule().getId());
                continue;
            }
            if (!readable.test(c.location())) {
                leftOut.computeIfAbsent(LeaveOut.NOT_READABLE, k -> new ArrayList<>()).add(c.rule().getId());
                continue;
            }
            complete.add(c);
        }

        // processor 는 값 자리의 column 이름만 보고 table 을 모른다 — 규칙은 그 이름의 모든 값 자리에 걸린다. 그 이름을 쓰는 활성
        // semantic column 마다 보낼 규칙이 있어야 그 column 들의 값을 다 안다. 하나라도 없으면 그 column 의 있는 값을 누르게 되므로
        // 그 이름을 보내는 규칙을 뺀다. 빼면 다른 이름이 비게 될 수 있어 더 빠지는 것이 없을 때까지 되풀이한다.
        Map<String, Set<Location>> locationsByName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Mapped m : mapped) {
            for (String name : namesOf(m.semanticName(), m.location())) {
                locationsByName.computeIfAbsent(name, k -> new HashSet<>()).add(m.location());
            }
        }
        List<Candidate> covered = new ArrayList<>(complete);
        boolean dropped = true;
        while (dropped) {
            Map<String, Set<Location>> ruledByName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            covered.forEach(c -> namesOf(c.semanticName(), c.location())
                    .forEach(n -> ruledByName.computeIfAbsent(n, k -> new HashSet<>()).add(c.location())));
            List<Candidate> uncovered = covered.stream()
                    .filter(c -> namesOf(c.semanticName(), c.location()).stream()
                            .anyMatch(n -> !ruledByName.get(n).containsAll(locationsByName.getOrDefault(n, Set.of()))))
                    .toList();
            uncovered.forEach(c -> leftOut.computeIfAbsent(LeaveOut.NAME_UNCOVERED, k -> new ArrayList<>())
                    .add(c.rule().getId()));
            covered.removeAll(uncovered);
            dropped = !uncovered.isEmpty();
        }

        // 이름을 함께 보내는 규칙들은 한 묶음으로 실리거나 빠진다 — 한쪽만 실으면 그 이름의 값 목록이 다른 쪽 column 의 값을 잃는다.
        List<List<Candidate>> groups = groupsByName(covered);

        // 상한도 요청을 조립할 때가 아니라 여기서 건다 — 화면과 agent 가 읽는 "실린다" 가 요청에 실리는 것과 같아야 한다.
        List<Column> columns = new ArrayList<>();
        Map<Long, Integer> sentStrength = new HashMap<>();
        long total = 0;
        boolean capped = false;
        for (List<Candidate> group : groups) {
            if (!capped) {
                // 규칙 하나뿐인 묶음은 세기만 한다. 여럿이면 합친 값의 수를 알려고 값을 읽는다.
                boolean load = withValues || group.size() > 1;
                Map<String, Integer> strengthByName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                // 이름을 보내는 규칙 하나라도 수치 column 이면 그 이름은 수치로 싣는다 — 문자열로 실으면 그 column 의 따옴표 없는
                // 리터럴이 값 자리가 아니게 된다. 수치 이름도 따옴표 쓴 값은 그대로 받으므로 문자열 column 쪽이 잃는 자리는 없다.
                Set<String> numberNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                Map<String, Set<String>> valuesByName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                Map<String, Set<Long>> sourcesByName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                long size = 0;
                for (Candidate c : group) {
                    ColumnProfile profile = profiles.get(c.profileKey());
                    List<String> values = !load ? List.of() : valueRepository.findByProfileId(profile.getId()).stream()
                            .map(ColumnProfileValue::getItemValue)
                            .toList();
                    for (String name : namesOf(c.semanticName(), c.location())) {
                        strengthByName.merge(name, c.strength(), Math::min);
                        if (c.number()) numberNames.add(name);
                        sourcesByName.computeIfAbsent(name, k -> new HashSet<>()).add(c.location().universeSourceId());
                        valuesByName.computeIfAbsent(name, k -> new LinkedHashSet<>()).addAll(values);
                    }
                    if (!load) size = valueRepository.countByProfileId(profile.getId()) * valuesByName.size();
                }
                if (load) size = valuesByName.values().stream().mapToLong(Set::size).sum();
                capped = total + size > maxValues;
                if (!capped) {
                    total += size;
                    valuesByName.forEach((name, values) -> columns.add(new Column(name, strengthByName.get(name),
                            withValues ? List.copyOf(values) : List.of(), numberNames.contains(name),
                            sourcesByName.get(name))));
                    // 화면이 Mask 로 세는 것이 실제로 Mask 로 실리는 것이어야 한다 — 규칙 자기 strength 가 아니라 실리는 이름들의 것.
                    group.forEach(c -> sentStrength.put(c.rule().getId(), namesOf(c.semanticName(), c.location())
                            .stream().mapToInt(strengthByName::get).min().orElseThrow()));
                    continue;
                }
            }
            group.forEach(c -> leftOut.computeIfAbsent(LeaveOut.VALUE_CAP, k -> new ArrayList<>()).add(c.rule().getId()));
        }

        // 화면이 읽을 때마다 남기지 않는다. 요청을 조립할 때의 기록이다.
        if (withValues) leftOut.forEach((reason, ruleIds) ->
                log.info("[decoding-rule] 규칙 뺌: {} — versionId={}, ruleIds={}", reason.reason, versionId, ruleIds));
        Map<Long, LeaveOut> byRule = new HashMap<>();
        leftOut.forEach((reason, ruleIds) -> ruleIds.forEach(id -> byRule.put(id, reason)));
        return new Selection(rules.size(), defaultStrength, columns, byRule, sentStrength);
    }

    private record Candidate(DecodingRule rule, Location location, String semanticName, int strength,
                             String profileKey, boolean number) {}

    // 이름을 하나라도 같이 보내는 규칙끼리 이은 묶음. 묶음은 그 안의 첫 semanticName 순이다 — 상한에 걸려 지는 것이 이름 순으로
    // 마지막인 묶음이 되게.
    private static List<List<Candidate>> groupsByName(List<Candidate> candidates) {
        List<Candidate> sorted = new ArrayList<>(candidates);
        sorted.sort(Comparator.comparing(Candidate::semanticName, String.CASE_INSENSITIVE_ORDER));
        List<List<Candidate>> groups = new ArrayList<>();
        Set<Candidate> placed = new HashSet<>();
        for (Candidate seed : sorted) {
            if (!placed.add(seed)) continue;
            List<Candidate> group = new ArrayList<>(List.of(seed));
            Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            names.addAll(namesOf(seed.semanticName(), seed.location()));
            boolean grew = true;
            while (grew) {
                grew = false;
                for (Candidate c : sorted) {
                    if (placed.contains(c)) continue;
                    Set<String> own = namesOf(c.semanticName(), c.location());
                    if (own.stream().anyMatch(names::contains)) {
                        placed.add(c);
                        group.add(c);
                        names.addAll(own);
                        grew = true;
                    }
                }
            }
            groups.add(group);
        }
        return groups;
    }

    private Map<String, ColumnProfile> profilesOf(Long universeId, List<String> profileKeys) {
        if (profileKeys.isEmpty()) return Map.of();
        return InListChunks.query(profileKeys,
                        chunk -> profileRepository.findByUniverseIdAndProfileKeyIn(universeId, chunk)).stream()
                .collect(Collectors.toMap(ColumnProfile::getProfileKey, p -> p, (a, b) -> a));
    }

    private Map<Long, Map<String, String>> paramsOf(List<DecodingRule> rules) {
        return InListChunks.query(rules.stream().map(DecodingRule::getId).toList(), paramRepository::findByRuleIdIn)
                .stream()
                .collect(Collectors.groupingBy(DecodingRuleParam::getRuleId,
                        Collectors.toMap(DecodingRuleParam::getParamKey, DecodingRuleParam::getParamValue,
                                (a, b) -> a)));
    }

    /**
     * 규칙이 보내는 이름 — semantic 이름과 물리 column 이름, table 을 떼고. 둘이 대소문자만 다르면 하나다. 규칙은 이 이름이 나오는
     * 모든 값 자리에 걸린다. {@code semanticName} 이 null 이면(싣는 활성 semantic column 이 없으면) 물리 이름 하나다.
     */
    public static Set<String> namesOf(String semanticName, Location target) {
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (semanticName != null && !bare(semanticName).isEmpty()) names.add(bare(semanticName));
        names.add(bare(target.columnName()));
        return names;
    }

    // SQL 은 column 을 table 없이 쓰기도 하고 processor 는 비교 자리의 이름 하나만 본다 — table 을 뗀 이름으로 싣는다. 겹침을
    // 가리는 것과 싣는 것이 이 하나를 같이 써야 한다: 둘이 갈라지면 가려 놓고도 겹치는 이름을 싣는다.
    public static String bare(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        return (dot < 0 ? name : name.substring(dot + 1)).strip();
    }

    // 쓸 때 0–10 정수로 걸렀다. 그래도 읽히지 않는 값은 없는 것과 같게 둔다 — 규칙이 호출을 막지 않는다.
    static Integer strengthOf(Map<String, String> params) {
        String raw = params == null ? null : params.get(DecodingRuleParamKey.STRENGTH.key());
        if (raw == null || raw.isBlank()) return null;
        try {
            int strength = Integer.parseInt(raw.strip());
            return strength < DecodingRuleService.STRENGTH_MIN || strength > DecodingRuleService.STRENGTH_MAX
                    ? null : strength;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
