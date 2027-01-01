package com.daquv.quvi.service.universe;

import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.service.SettingService;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.VersionItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.checkpoint.VersionState;
import com.daquv.quvi.service.sql.access.AccessDenial;
import com.daquv.quvi.service.sql.access.RequestAttributes;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 범위마다 "누가 여기 서는가" 조건 — 운영자가 미리 써 두면 배정을 대신 누른다.
 *
 * <p><b>고르는 쪽은 바뀌지 않는다.</b> 조건을 쓴 것은 운영자이고 요청자는 그것을 본 적도 고른 적도
 * 없다 — Signup Code 가 범위를 담아 두는 것과 같은 형태다. 다른 점은 코드가 가입 시점 1회인 데 비해
 * 이쪽은 <b>가입한 뒤의 이동</b>을 따라간다는 것이다.
 *
 * <p><b>정확히 하나가 참일 때만 옮긴다.</b> 0개여도 2개 이상이어도 아무것도 안 한다. 권한은 못
 * 정하면 닫으면 되지만 범위는 닫을 것이 없고, 잘못 고르면 엉뚱한 데이터를 본다 — 그래서 못 고르는
 * 경우에는 고르지 않고, 그 결과("종전 그대로")는 관측 가능한 상태다.
 *
 * <p><b>조건은 SQL 이 아니다.</b> {@code deny} 규칙과 같은 문법·같은 판정기를 쓰되 어디에도
 * splice 되지 않는다. 컬럼을 쓸 수 없다 — 판정 시점에 연결이 없다(어느 연결을 볼지를 정하는 것이
 * 이 판정이다).
 *
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UniverseAssignmentService {

    // 저장 칸의 크기 — DBMS 에 따라 byte 로 센다.
    static final int CONDITION_MAX_BYTES = 4000;
    // Resources Version 항목 키 — 바꾸면 이미 쌓인 이력과 끊긴다.
    private static final String ASSIGNMENT_KEY_PREFIX = "assignment:";

    private final UniverseConfigRepository universeConfigRepository;
    private final UniverseRepository universeRepository;
    private final UniverseCrudService universeCrudService;
    private final UniverseScopeGuard scopeGuard;
    private final SettingService settingService;
    private final AuditLogService auditLogService;
    private final CheckpointVersionService versions;

    // 사용자 id → 마지막으로 감사에 남긴 배정 실패(대상·사유). 이 인스턴스의 기억이라 재기동·인스턴스마다 한 줄씩은 다시 남는다.
    private final Map<String, String> recordedFailures = new ConcurrentHashMap<>();

    /** 범위 id → 조건 원문. 조건이 없는 범위는 담기지 않는다. */
    @Transactional(readOnly = true)
    public Map<Long, String> conditions() {
        // 한 번에 읽는다 — 요청마다 도는 재배정(reassign)이 Universe 수만큼 왕복하지 않게.
        Map<Long, String> stored = new HashMap<>();
        for (UniverseConfig row : universeConfigRepository.findByAssignmentConditionIsNotNull()) {
            stored.put(row.getUniverseId(), row.getAssignmentCondition());
        }
        Map<Long, String> out = new LinkedHashMap<>();
        for (Universe universe : universeRepository.findAll()) {
            String condition = stored.get(universe.getUniverseId());
            if (condition != null && !condition.isBlank()) {
                out.put(universe.getUniverseId(), condition);
            }
        }
        return out;
    }

    @Transactional(readOnly = true)
    public String conditionOf(Long universeId) {
        String condition = universeId == null ? null : universeConfigRepository.findById(universeId)
                .map(UniverseConfig::getAssignmentCondition).orElse(null);
        return condition == null || condition.isBlank() ? null : condition;
    }

    /**
     * 조건을 쓴다. 빈 문자열은 조건을 내린다.
     *
     * <p>게이트는 배정과 같다 — 조건은 배정을 미리 누르는 것이라, 쓸 수 있는 사람이 배정할 수 있는
     * 사람과 달라지면 둘 중 느슨한 쪽이 실효 규칙이 된다.
     */
    @Transactional
    public void save(Long universeId, String condition) {
        scopeGuard.requireAssigner(universeId);
        // 해체 중인 Universe 에 쓰면 해체가 이미 지나간 단계의 자리에 행이 다시 생긴다 — 역할과 무관하게 거절한다.
        Universe universe = universeRepository.findById(universeId)
                .orElseThrow(() -> UniverseService.notFound(universeId));
        if (universe.isDeleting()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "해체 중인 Universe 입니다: " + universeId);
        }
        String trimmed = condition == null ? "" : condition.strip();
        String before = conditionOf(universeId);
        if (trimmed.isEmpty()) {
            universeConfigRepository.editRow(universeId, row -> row.setAssignmentCondition(null));
            recordCondition(universeId, before, null);
            return;
        }
        if (trimmed.getBytes(StandardCharsets.UTF_8).length > CONDITION_MAX_BYTES) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Assignment Condition 은 " + CONDITION_MAX_BYTES + " byte 를 넘을 수 없습니다.");
        }
        String rejection = AccessDenial.rejectionOf(trimmed);
        if (rejection != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, rejection);
        }
        String overlap = overlapWith(universeId, trimmed);
        if (overlap != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, overlap);
        }
        universeConfigRepository.editRow(universeId, row -> row.setAssignmentCondition(trimmed));
        recordCondition(universeId, before, trimmed);
    }

    // 조건이 없는 것도 그 Universe 의 한 모습이다 — 항목은 Universe 가 사는 동안 있고, 조건을 내린 것은 지운 것이 아니다.
    private void recordCondition(Long universeId, String before, String after) {
        versions.record(assignmentItem(universeId), VersionState.of("condition", before),
                VersionState.of("condition", after));
    }

    private VersionItem assignmentItem(Long universeId) {
        String name = universeRepository.findById(universeId).map(Universe::getName).orElse("#" + universeId);
        return VersionItem.of(VersionItemKind.UNIVERSE_ASSIGNMENT, ASSIGNMENT_KEY_PREFIX + universeId,
                name + " · Assignment Condition", universeId);
    }

    public static Long universeIdOfAssignmentKey(String key) {
        return Long.valueOf(key.substring(ASSIGNMENT_KEY_PREFIX.length()));
    }

    /**
     * 범위가 해체될 때 조건도 같이 간다 — 조건의 수명은 그 범위의 수명이다.
     *
     * <p>계약: 그 범위의 설정 행을 지우기 <b>전에</b> 부른다 — 지운 뒤에는 조건이 없던 것으로 읽혀 지운 모습이 이력에 남지 않는다.
     */
    @Transactional
    public void deleteFor(Long universeId) {
        String before = conditionOf(universeId);
        universeConfigRepository.findById(universeId).ifPresent(row -> row.setAssignmentCondition(null));
        versions.record(assignmentItem(universeId), VersionState.of("condition", before), null);
    }

    /**
     * 이번 요청이 실어 온 속성으로 배정을 다시 판정한다.
     *
     * <p>⚠️ <b>부르는 쪽이 계약이다</b> — 신원과 속성을 <b>같은 주체가 세운</b> 진입만 부른다
     * (로그인·앞단 인증). 호출자가 남의 신원을 자칭하는 경로에서 부르면, 범위 게이트가 검사할 값을
     * 피검사자에게서 받는 것이 된다.
     *
     * @return 실제로 옮겼으면 새 범위 id, 아니면 {@code null}
     */
    @Transactional
    public Long reassign(String userId, RequestAttributes attributes) {
        if (userId == null || userId.isBlank() || attributes == null || attributes.isEmpty()) {
            return null;
        }
        List<Long> matched = new ArrayList<>();
        for (Map.Entry<Long, String> entry : conditions().entrySet()) {
            if (AccessDenial.isTrue(entry.getValue(), attributes)) {
                matched.add(entry.getKey());
            }
        }
        // 함정: "선 자리"는 기본 범위까지 메운 universeIdOf 여야 한다 — 배정만 재면 배정 없이 기본 범위에 선
        // 사람이 기본 범위를 가리키는 조건에 걸릴 때마다 옮겨지거나(배정이 생긴다) 감사 줄이 매 요청 쌓인다.
        Long current = settingService.universeIdOf(userId);
        if (matched.size() != 1) {
            if (!matched.isEmpty()) {
                // 겹침은 저장 시점에 다 잡지 못한다(AND·OR 가 섞인 조건) — 남는 것이 여기다.
                // 이미 걸린 것 중 하나에 서 있으면 남기지 않는다 — 앞단 인증은 매 요청 이 판정을
                // 부르므로, 안정된 상태를 남기면 표가 같은 줄로 가득 찬다(경고 로그도 같다). 못 옮긴 것이 실제로
                // 걸려 있는 경우만 남는다.
                if (matched.contains(current)) {
                    log.debug("범위 Assignment Condition 이 여럿 걸렸지만 이미 그중 한 범위에 서 있다 - userId: {}, universes: {}",
                            userId, matched);
                } else {
                    log.warn("범위 Assignment Condition 이 여럿 걸려 옮기지 않는다 - userId: {}, universes: {}",
                            userId, matched);
                    recordMove(userId, false, "Assignment Condition 이 여럿 참이라 옮기지 않았습니다.",
                            "universes=" + matched);
                }
            }
            // 0 개는 남기지 않는다 — 이 사람에게 해당하는 조건이 없다는 것은 막힌 일이 아니다.
            recordedFailures.remove(userId);
            return null;
        }
        Long target = matched.get(0);
        if (target.equals(current)) {
            recordedFailures.remove(userId);
            return null;
        }
        // 게이트 없는 본체를 부른다 — 자리를 정한 것은 조건을 쓴 운영자이고 그 결정은 저장 시점에
        // 이미 게이트를 통과했다. 실재·해체 여부·소스 활성은 그 본체가 잰다.
        try {
            universeCrudService.assignInternal(userId, target);
        } catch (RuntimeException e) {
            // 비활성 소스·해체 중처럼 오래가는 거절은 매 요청 같은 자리에서 난다 — 여럿 걸린 갈래처럼 같은 줄은
            // 한 번만 남긴다. 대상이나 사유가 바뀌면, 또는 그 사이 다른 판정을 거쳤으면 다시 남긴다.
            String failure = target + "\n" + e.getMessage();
            if (!Objects.equals(recordedFailures.put(userId, failure), failure)) {
                recordMove(userId, false, e.getMessage(), "universeId=" + target);
            }
            throw e;
        }
        recordedFailures.remove(userId);
        // 행위자 자리에 사람이 아니라 조건이 앉는다 — 부른 사람은 이 이동을 하지 않았다.
        recordMove(userId, true, null, "universeId=" + target + " from=" + current);
        log.info("범위 Assignment Condition 으로 옮김 - userId: {}, universeId: {}", userId, target);
        return target;
    }

    // 앞단 인증이 그 사람의 요청 중에 부르지만 옮긴 것은 조건이다 — 줄에 그 요청의 출처를 달지 않는다.
    private void recordMove(String userId, boolean allowed, String reason, String requestSummary) {
        try (AuditOrigin.Scope ignored = AuditOrigin.withoutRequest()) {
            auditLogService.recordAs(AuditLogService.ACTOR_ASSIGNMENT_CONDITION,
                    AuditLogService.ACTION_UNIVERSE_ASSIGN, userId, allowed, reason, requestSummary);
        }
    }

    /**
     * 다른 범위의 조건과 값이 겹치면 그 사유 — 겹치지 않으면 {@code null}.
     *
     * <p>런타임에 "복수라 안 옮김" 으로 나타나는 것보다 쓰는 순간 보이는 편이 낫다. 다만 여기서
     * 다 잡지는 못한다: {@code AND}·{@code OR} 가 섞이면 두 조건이 동시에 참이 되는 값이 있는지를
     * 값을 넣어 보지 않고는 모른다. 그래서 런타임 판정이 남는다.
     */
    private String overlapWith(Long universeId, String condition) {
        Map<String, List<String>> incoming = AccessDenial.satisfyingValues(condition);
        if (incoming == null) {
            return null;
        }
        for (Map.Entry<Long, String> entry : conditions().entrySet()) {
            if (entry.getKey().equals(universeId)) {
                continue;
            }
            Map<String, List<String>> other = AccessDenial.satisfyingValues(entry.getValue());
            if (other == null) {
                continue;
            }
            for (Map.Entry<String, List<String>> attribute : incoming.entrySet()) {
                List<String> theirs = other.get(attribute.getKey());
                if (theirs == null) {
                    continue;
                }
                for (String value : attribute.getValue()) {
                    if (theirs.contains(value)) {
                        return "'" + value + "' 는 이미 다른 Universe 의 Assignment Condition 에 있습니다 — "
                                + "두 조건이 동시에 참이면 아무 데로도 옮기지 않습니다.";
                    }
                }
            }
        }
        return null;
    }
}
