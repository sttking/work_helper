package com.daquv.quvi.service.queryguard;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.QueryGuardRule;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardRuleRepository;
import com.daquv.quvi.service.sql.guardrule.GuardRule;
import com.daquv.quvi.service.sql.guardrule.GuardRuleCondition;
import com.daquv.quvi.service.sql.guardrule.GuardRules;
import com.daquv.quvi.service.sql.guardrule.GuardRules.Violation;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.util.Utf8Text;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * DB Source 의 Guard Rule 을 읽고 쓰고 판정하는 한 길 — Query Guard 화면과 확인 카드가 같이 탄다. 범위(호출자 Universe 의 DB Source
 * 인가)는 부르는 쪽이 잰다.
 */
@Service
@RequiredArgsConstructor
public class QueryGuardRuleService {

    // 컬럼 폭과 같은 값이고 단위는 바이트다 — Oracle VARCHAR2 는 바이트로 재서, 문자로 세면 한글이 통과한 뒤 저장에서 터진다.
    static final int NAME_MAX_BYTES = 100;
    static final int CONDITION_MAX_BYTES = 500;
    static final int GUIDANCE_MAX_BYTES = 1000;

    private final QueryGuardRuleRepository rules;
    private final DbSourceRepository dbSources;

    /** 판정 한 번의 결과 — 읽지 못한 SQL 이면 {@code readable} 이 거짓이고 위반은 비어 있다. */
    public record Check(boolean readable, List<Violation> violations) {

        public boolean blocks() {
            return !readable || !violations.isEmpty();
        }

        public String message() {
            if (!readable) {
                return "This DB Source refuses this SQL: it has Guard Rules and the SQL cannot be read to check them. "
                        + "Rewrite it in plain SQL of this DB Source's dialect.";
            }
            return String.join("\n", violations.stream().map(Violation::message).toList());
        }
    }

    /** 켜진 규칙의 저장된 조건이 지금 문법으로 읽히지 않는다 — 그 규칙을 지키는지 모르니 판정하지 못한 것이다. */
    public static final class UnreadableRule extends BusinessException {
        UnreadableRule(QueryGuardRule row, String reason) {
            super(HttpStatus.CONFLICT, "Guard Rule `" + row.getName() + "` (id " + row.getId() + ") is enabled but its "
                    + "stored condition no longer reads: " + reason + " Rewrite its condition or turn it off.");
        }
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(Long dbConnectionId) {
        return rules.findByDbConnectionIdOrderByIdAsc(dbConnectionId).stream().map(QueryGuardRuleService::view).toList();
    }

    @Transactional(readOnly = true)
    public QueryGuardRule find(Long ruleId) {
        return rules.findById(ruleId).orElseThrow(() ->
                new BusinessException(HttpStatus.NOT_FOUND, "No Guard Rule has id " + ruleId + "."));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> view(Long ruleId) {
        return view(find(ruleId));
    }

    @Transactional
    public Map<String, Object> create(Long dbConnectionId, String name, String condition, String guidance, Boolean enabled) {
        requireSource(dbConnectionId);
        String n = name(name);
        requireUnusedName(dbConnectionId, n, null);
        QueryGuardRule row = QueryGuardRule.builder()
                .dbConnectionId(dbConnectionId)
                .name(n)
                .conditionText(condition(n, condition))
                .guidance(guidance(guidance))
                .enabled(enabled == null || enabled)
                .updatedBy(AuthContext.getCurrentUserId())
                .updatedAt(LocalDateTime.now())
                .build();
        return view(rules.save(row));
    }

    /** null 인 칸은 그대로 둔다. 빈 글의 guidance 는 안내를 지운다(기본 안내로 돌아간다). */
    @Transactional
    public Map<String, Object> update(Long ruleId, String name, String condition, String guidance, Boolean enabled) {
        QueryGuardRule row = find(ruleId);
        if (name != null) {
            String n = name(name);
            requireUnusedName(row.getDbConnectionId(), n, row.getId());
            row.setName(n);
        }
        if (condition != null) {
            row.setConditionText(condition(row.getName(), condition));
        }
        if (guidance != null) {
            row.setGuidance(guidance(guidance));
        }
        if (enabled != null) {
            row.setEnabled(enabled);
        }
        if (condition == null && Boolean.TRUE.equals(row.getEnabled())) {
            // 켜진 채로 남는 규칙의 조건은 지금 문법으로 읽혀야 한다 — 저장 뒤 어휘가 줄어 읽히지 않는 글을 켜 두면 게이트가 모든 SQL 을 막는다.
            String error = readError(row);
            if (error != null) {
                throw new BusinessException(HttpStatus.BAD_REQUEST, "The stored condition of this Guard Rule no longer "
                        + "reads: " + error + " Send a new condition, or keep the rule off.");
            }
        }
        row.setUpdatedBy(AuthContext.getCurrentUserId());
        row.setUpdatedAt(LocalDateTime.now());
        return view(rules.save(row));
    }

    @Transactional
    public void delete(Long ruleId) {
        rules.delete(find(ruleId));
    }

    /**
     * 규칙 글을 읽은 그대로 — 저장할 글({@code text})과 낱말마다의 갈래. 화면이 저장 전에 풀이 문장을 그린다. 읽지 못해도 거절이 아니라
     * 답이다: {@code readable} 이 거짓이고 까닭의 갈래({@code problem})와 그 낱말({@code args}), 영어 문장({@code readError}).
     */
    public static Map<String, Object> parse(String condition) {
        // 이름 없이 조건만 읽는다 — 규칙 이름 자리에 자리표시를 넣으면 화면의 풀이 오류에 그 자리표시가 선다.
        // 문장이 아니라 갈래와 낱말을 싣는 것은 화면이 그 사람의 언어로 그리게 하려는 것이다 — 영어 문장 하나로는 한국어 화면이 읽히지 않는다.
        Map<String, Object> out = new LinkedHashMap<>();
        GuardRuleCondition c;
        try {
            c = GuardRuleCondition.parse(condition);
        } catch (GuardRuleCondition.Unreadable e) {
            out.put("readable", false);
            out.put("problem", e.problem().name());
            out.put("args", e.args());
            out.put("readError", e.getMessage());
            return out;
        }
        out.put("readable", true);
        out.put("text", c.text());
        out.put("assertion", c.assertion().word());
        out.put("target", c.target().word());
        out.put("names", c.names());
        out.put("without", c.without() == null ? null : c.without().word());
        out.put("comparison", c.comparison() == null ? null : c.comparison().symbol());
        out.put("limit", c.limit());
        return out;
    }

    /**
     * 저장하지 않고 판정해 본다 — 고객 DB 에는 아무것도 보내지 않는다. {@code condition} 을 주면 그 규칙 하나로, 없으면 켜진 규칙 전부로.
     * {@code name} 은 그 규칙 하나가 사유에 실릴 이름이고, 비면 {@code (this rule)} 이다.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> tryOn(Long dbConnectionId, String sql, String name, String condition, String guidance) {
        DbSource source = requireSource(dbConnectionId);
        if (sql == null || sql.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "sql is required.");
        }
        List<GuardRule> judged = condition == null || condition.isBlank()
                ? enabledRules(dbConnectionId)
                : List.of(rule(name == null || name.isBlank() ? "(this rule)" : name.strip(), condition, guidance));
        Check check = check(source, sql, judged);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rulesJudged", judged.stream().map(r -> r.name() + ": " + r.condition().text()).toList());
        out.put("readable", check.readable());
        out.put("blocked", !judged.isEmpty() && check.blocks());
        out.put("violations", check.violations().stream().map(v -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("rule", v.rule().name());
            m.put("found", v.found());
            m.put("message", v.message());
            return m;
        }).toList());
        if (!check.readable()) {
            out.put("message", check.message());
        }
        return out;
    }

    /**
     * gate 가 부른다 — 켜진 규칙이 없으면 null(규칙이 판정할 것이 없다). 켜진 규칙 하나라도 읽히지 않으면 {@link UnreadableRule} —
     * 그 규칙을 빼고 판정하면 규칙이 없는 것처럼 통과시킨다.
     */
    // ⛔ noRollbackFor 를 빼지 말 것 — 게이트는 이 예외를 잡아 막는 판정을 돌려준다. 바깥 트랜잭션에 합류한 채 롤백 표시를 남기면 그
    // 트랜잭션의 커밋이 UnexpectedRollbackException 으로 터진다.
    @Transactional(readOnly = true, noRollbackFor = UnreadableRule.class)
    public Check check(DbSource source, String sql) {
        List<GuardRule> enabled = enabledRules(source.getId());
        return enabled.isEmpty() ? null : check(source, sql, enabled);
    }

    private Check check(DbSource source, String sql, List<GuardRule> judged) {
        if (judged.isEmpty()) {
            return new Check(true, List.of());
        }
        Expression parsed;
        try {
            parsed = SqlAst.parseOne(sql, Dialect.of(source.resolveDialect()));
        } catch (RuntimeException e) {
            return new Check(false, List.of());
        }
        if (parsed == null) {
            return new Check(false, List.of());
        }
        return new Check(true, GuardRules.check(parsed, judged));
    }

    private List<GuardRule> enabledRules(Long dbConnectionId) {
        List<GuardRule> out = new ArrayList<>();
        for (QueryGuardRule row : rules.findByDbConnectionIdOrderByIdAsc(dbConnectionId)) {
            if (!Boolean.TRUE.equals(row.getEnabled())) {
                continue;
            }
            // 저장 때 읽혔던 글이 지금 어휘로 읽히지 않는다 — 어휘를 줄이는 변경이 남긴 행이다. 빼고 판정하면 fail-open 이다.
            String error = readError(row);
            if (error != null) {
                throw new UnreadableRule(row, error);
            }
            out.add(GuardRule.of(row.getName(), row.getConditionText(), row.getGuidance()));
        }
        return out;
    }

    /** 저장된 조건이 지금 문법으로 읽히면 null, 아니면 읽히지 않는 까닭. */
    private static String readError(QueryGuardRule row) {
        try {
            GuardRuleCondition.parse(row.getConditionText());
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    private DbSource requireSource(Long dbConnectionId) {
        if (dbConnectionId == null) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "dbConnectionId is required.");
        }
        return dbSources.findById(dbConnectionId).orElseThrow(() ->
                new BusinessException(HttpStatus.NOT_FOUND, "No DB Source has id " + dbConnectionId + "."));
    }

    private void requireUnusedName(Long dbConnectionId, String name, Long self) {
        rules.findByDbConnectionIdAndName(dbConnectionId, name)
                .filter(other -> !other.getId().equals(self))
                .ifPresent(other -> {
                    throw new BusinessException(HttpStatus.CONFLICT,
                            "This DB Source already has a Guard Rule named `" + name + "` (id " + other.getId() + ").");
                });
    }

    private static String name(String name) {
        String n = name == null ? "" : name.strip();
        if (n.isEmpty()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "A Guard Rule needs a name.");
        }
        if (Utf8Text.exceedsBytes(n, NAME_MAX_BYTES)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "A Guard Rule name is at most " + bytes(NAME_MAX_BYTES) + ".");
        }
        return n;
    }

    private static String condition(String name, String condition) {
        // 재는 것은 받은 글이 아니라 저장되는 한 글이다 — 띄어쓰기와 대소문자가 바뀌어 길이가 달라진다.
        String text = rule(name, condition, null).condition().text();
        if (Utf8Text.exceedsBytes(text, CONDITION_MAX_BYTES)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST,
                    "A Guard Rule condition, as stored, is at most " + bytes(CONDITION_MAX_BYTES) + ".");
        }
        return text;
    }

    private static String guidance(String guidance) {
        if (guidance == null || guidance.isBlank()) {
            return null;
        }
        String g = guidance.strip();
        if (Utf8Text.exceedsBytes(g, GUIDANCE_MAX_BYTES)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "Guidance is at most " + bytes(GUIDANCE_MAX_BYTES) + ".");
        }
        return g;
    }

    private static String bytes(int maxBytes) {
        return maxBytes + " bytes in UTF-8 (about " + maxBytes / 3 + " Korean characters, or " + maxBytes + " Latin letters)";
    }

    private static GuardRule rule(String name, String condition, String guidance) {
        try {
            return GuardRule.of(name, condition, guidance);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    private static Map<String, Object> view(QueryGuardRule row) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", row.getId());
        m.put("dbConnectionId", row.getDbConnectionId());
        m.put("name", row.getName());
        m.put("condition", row.getConditionText());
        m.put("guidance", row.getGuidance());
        m.put("enabled", Boolean.TRUE.equals(row.getEnabled()));
        String readError = readError(row);
        m.put("readable", readError == null);
        m.put("readError", readError);
        m.put("updatedBy", row.getUpdatedBy());
        m.put("updatedAt", row.getUpdatedAt());
        return m;
    }
}
