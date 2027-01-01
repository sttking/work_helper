package com.daquv.quvi.service.audit;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.QueryGuardRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.SettingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 공통 입구로 들어온 Semantic Layer 쓰기의 대상을 사람이 읽는 이름으로 바꾼다 — 경로의 숫자 id 로는
 * 어느 semantic table·expression 인지 Audit Log 에서 거를 수 없다. 사람에 대한 조작의 대상은 그 사람의 id 다.
 * Guard Rule 만들기·고치기·지우기도 그 규칙의 이름이다.
 *
 * <p>계약: 요청이 handler 에 닿기 <b>전에</b> 부른다. 지우는 요청은 handler 가 지나간 뒤에는 이름을 읽을
 * 행이 없다. 이름을 못 찾으면 빈 값을 돌려주고 호출자가 경로를 그대로 남긴다. 예외를 던지지 않는다 —
 * 기록 장치의 실패가 본 동작을 막으면 안 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditTargetNamer {

    private static final Pattern TABLE = Pattern.compile("^/semantic-layer/tables/(\\d+)(/.*)?$");
    private static final Pattern EXPRESSION = Pattern.compile("^/semantic-layer/expressions/(\\d+)(/delete)?$");
    private static final Pattern JOIN = Pattern.compile("^/semantic-layer/joins/(\\d+)(/delete)?$");
    private static final Pattern COLUMN = Pattern.compile("^/semantic-layer/columns/(\\d+)(/delete)?$");
    private static final Pattern VERSION = Pattern.compile("^/semantic-layer/versions/(\\d+)(/.*)?$");
    private static final String SCOPE_PREFIX = "/scope";

    // 사람에 대한 조작(역할·회수·복구·삭제·비밀번호 재설정)의 대상은 맨 id 다 — IdP·Assignment Condition 이 남기는 줄과 같은
    // 모양이라야 Universe Admin 의 읽기 범위(대상이 자기 Universe 의 사람인 줄)에 걸린다. 경로로 남기면 그 범위 밖이다.
    private static final Pattern PERSON = Pattern.compile("^/users/([^/]+)(/.*)?$");
    private static final Set<String> NOT_PERSONS = Set.of("me", "list", "bulk");

    // Guard Rule 은 DB Source 의 행이라 version 없이 id 하나로 집힌다. 저장하지 않는 판정(/rules/try)은 숫자가 아니라 걸리지 않는다.
    private static final Pattern GUARD_RULE = Pattern.compile("^/query-guard/rules/(\\d+)(/delete)?$");

    private final SemanticTableRepository tableRepository;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final SemanticColumnRepository columnRepository;
    private final LayerVersionRepository versionRepository;
    private final SettingService settingService;
    private final QueryGuardRuleRepository guardRuleRepository;

    /** 받는 곳 저장은 이름이 본문에 있어 경로로 풀 수 없다 — 핸들러가 읽은 이름을 경로로 푼 이름과 같은 모양으로 접는다. */
    public static String recipient(String name) {
        return "recipient " + ToolAuditTarget.oneLine(name);
    }

    /**
     * @param path      앱-상대 경로 (context-path 를 뗀 것, 퍼센트 인코딩을 푼 것)
     * @param versionId 요청의 {@code versionId} 질의 인자 — 항목의 id 는 version 마다 같은 값으로 복제되므로
     *                  이것이 없으면 항목을 하나로 집을 수 없다. null 이면 version 경로와 {@code /scope} 경로만
     *                  이름을 얻는다 — 후자는 그 표면처럼 호출자 범위의 main 으로 푼다. 사람·Guard Rule 경로는 이것을 읽지 않는다.
     */
    public Optional<String> nameOf(String path, String versionId) {
        try {
            Matcher m;
            if ((m = PERSON.matcher(path)).matches()) {
                return NOT_PERSONS.contains(m.group(1)) ? Optional.empty() : Optional.of(m.group(1));
            }
            if ((m = GUARD_RULE.matcher(path)).matches()) {
                return guardRuleRepository.findById(Long.valueOf(m.group(1)))
                        .map(rule -> guardRuleTarget(rule.getName()));
            }
            // 범위 표면은 같은 항목을 읽는 다른 문이라 같은 이름을 준다.
            boolean scope = path.startsWith(SCOPE_PREFIX + "/semantic-layer/");
            String item = scope ? path.substring(SCOPE_PREFIX.length()) : path;
            if ((m = VERSION.matcher(item)).matches()) {
                return versionRepository.findById(Long.valueOf(m.group(1))).map(AuditTargetNamer::versionName);
            }
            Long given = parseId(versionId);
            Long version = given == null && scope && namesItem(item) ? callerMainVersion() : given;
            if (version == null) {
                return Optional.empty();
            }
            if ((m = TABLE.matcher(item)).matches()) {
                return model(version, Long.valueOf(m.group(1))).map(name -> "table " + name);
            }
            if ((m = EXPRESSION.matcher(item)).matches()) {
                return first(expressionRepository.findByVersionIdAndExpressionIdIn(version,
                        List.of(Long.valueOf(m.group(1)))))
                        .map(e -> "expression " + ToolAuditTarget.oneLine(e.getName()));
            }
            if ((m = JOIN.matcher(item)).matches()) {
                return joinRepository.findById(new SemanticJoin.PK(Long.valueOf(m.group(1)), version))
                        .map(j -> "join " + ToolAuditTarget.oneLine(j.getName()));
            }
            if ((m = COLUMN.matcher(item)).matches()) {
                Optional<SemanticColumn> element = first(columnRepository.findByVersionIdAndColumnIdIn(
                        version, List.of(Long.valueOf(m.group(1)))));
                return element.map(e -> "column " + model(version, e.getTableId()).orElse("?") + "." + e.getName());
            }
        } catch (RuntimeException e) {
            log.warn("Audit Log 대상 이름을 찾지 못해 경로로 남긴다: path={}", path, e);
        }
        return Optional.empty();
    }

    /** 만들기는 경로에 id 가 없어 고치기·지우기와 같은 이름을 핸들러가 만든 뒤 스스로 세운다 — 한 규칙의 줄이 한 모양이도록 이것으로 만든다. */
    public static String guardRuleTarget(String name) {
        return "guard rule " + ToolAuditTarget.oneLine(name);
    }

    // 목록 경로까지 풀면 범위 표면의 GET 마다 조회가 둘 붙는다 — 항목을 가리키는 경로만 푼다.
    private static boolean namesItem(String path) {
        return TABLE.matcher(path).matches() || EXPRESSION.matcher(path).matches()
                || JOIN.matcher(path).matches() || COLUMN.matcher(path).matches();
    }

    // ScopeSemanticLayerController 가 versionId 없는 요청을 푸는 것과 같은 main 이어야 한다.
    private Long callerMainVersion() {
        Long universeId = settingService.universeIdOf(AuthContext.getCurrentUserIdOrNull());
        if (universeId == null) {
            return null;
        }
        return versionRepository.findByUniverseIdAndBranchNameAndStatus(
                        universeId, LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE)
                .map(LayerVersion::getVersionId)
                .orElse(null);
    }

    private Optional<String> model(Long versionId, Long tableId) {
        return first(tableRepository.findByVersionIdAndTableIdIn(versionId, List.of(tableId)))
                .map(m -> m.getName() != null && !m.getName().isBlank() ? m.getName() : m.getTableName());
    }

    private static String versionName(LayerVersion version) {
        if (version.getBranchName() == null) {
            return "Version " + version.getVersion();
        }
        String branch = "Branch " + version.getBranchName();
        return version.getPrTitle() == null ? branch : branch + " · Pull Request " + version.getPrTitle();
    }

    private static <T> Optional<T> first(List<T> rows) {
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private static Long parseId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
