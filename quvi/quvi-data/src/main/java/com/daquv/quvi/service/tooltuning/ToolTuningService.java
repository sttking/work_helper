package com.daquv.quvi.service.tooltuning;

import com.daquv.quvi.agent.common.tool.ToolResponseTuner;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.McpToolEntry;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * Tool Tuning — Branch 에서 tool 설명과 응답 문구를 덮어 써 보는 임시 층. 제품 소유 행(seed)은 그대로 두고 version 의
 * 값으로만 산다. 좋은 결과는 사람이 seed·핸들러 코드를 고치는 PR 로 옮긴다.
 *
 * <p>main 에는 오르지 않는다: main 커밋의 값은 읽히지 않고({@link #effective}), diff 는 보이되 merge 가 적용하지 않으며
 * ({@link #applyDiff}), 쓰기는 쓸 수 있는 Branch 에만 열린다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ToolTuningService implements ToolResponseTuner {

    static final String FIELD = "body";
    /** diff 항목의 유일한 칸. */
    public static final String VALUE = "value";
    public static final String DESCRIPTION_PREFIX = "description:";
    public static final String RESPONSE_PREFIX = "response:";

    static final int MAX_RULES = 200;
    static final int MAX_TEXT_CHARS = 10_000;
    private static final Pattern RULE_ID = Pattern.compile("[A-Za-z0-9_-]{1,40}");

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final TextStoreService textStoreService;
    private final LayerVersionRepository layerVersionRepository;
    private final VersionWriteGuard versionWriteGuard;
    private final ToolMainRepository toolMainRepository;
    private final McpToolService mcpToolService;

    // tune 은 모든 Agent 의 tool 응답마다 돈다 — main 커밋으로 도는 운영 질의가 매번 DB 를 묻지 않게 기억해 둔다.
    private final Set<Long> mainCommits = ConcurrentHashMap.newKeySet();

    // Branch 도 같은 길로 돈다(agent 턴, MCP 운영자 호출, Branch 의 Eval Run) — 대부분의 Branch 는 Tool Tuning 이 없어 같은 빈
    // 값을 version·text_store 두 번의 읽기로 계속 되묻게 된다. 이 JVM 의 쓰기는 바로 비우지만 다른 instance 의 쓰기는 모르므로
    // 짧은 시한으로도 끊는다.
    static final long BRANCH_CACHE_NANOS = 10_000_000_000L;
    private static final int BRANCH_CACHE_MAX = 1_000;
    private final Map<Long, CachedTuning> branchTunings = new ConcurrentHashMap<>();
    LongSupplier nanoTime = System::nanoTime;

    private record CachedTuning(ToolTuning value, long expiresAt) {
    }

    // ===== 읽기 =====

    /** 그 version 에 저장된 그대로. 칸이 없거나 깨졌으면 비어 있다. */
    @Transactional(readOnly = true)
    public ToolTuning read(Long versionId) {
        if (versionId == null) return ToolTuning.EMPTY;
        String json = storedJson(versionId);
        try {
            return parsed(json);
        } catch (Exception e) {
            // 한 칸이 깨졌다고 그 version 으로 도는 질의 전체가 서면 안 된다 — 제품 소유 값으로 돈다.
            log.warn("[ToolTuning] versionId={} 를 읽지 못해 제품 소유 값으로 돈다: {}", versionId, e.getMessage());
            return ToolTuning.EMPTY;
        }
    }

    private String storedJson(Long versionId) {
        return textStoreService.read(TextStoreEntityType.VERSION_TOOL_TUNING, String.valueOf(versionId), FIELD);
    }

    private static ToolTuning parsed(String json) throws JsonProcessingException {
        if (json == null || json.isBlank()) return ToolTuning.EMPTY;
        ToolTuning value = MAPPER.readValue(json, ToolTuning.class);
        // 생성자는 칸 안의 null 을 지닌다(요청 본문을 validated 가 칸 단위로 거절하게) — 저장값의 null 은 여기서 걸러야
        // tune·snapshot 이 NPE 로 서지 않는다.
        if (value.descriptions().containsValue(null) || value.responses().contains(null)) {
            throw new IllegalStateException("null 칸이 들어 있다");
        }
        return value;
    }

    /**
     * 질의가 실제로 읽는 값. main 커밋이면 칸이 있어도 비어 있다 — 어떤 경로로 main 에 칸이 생겨도 운영 질의에는 닿지
     * 않게 하는 마지막 문이다.
     */
    @Transactional(readOnly = true)
    public ToolTuning effective(Long versionId) {
        if (versionId == null) return ToolTuning.EMPTY;
        long now = nanoTime.getAsLong();
        CachedTuning hit = branchTunings.get(versionId);
        if (hit != null && now - hit.expiresAt() < 0) return hit.value();
        if (isMainCommit(versionId)) return ToolTuning.EMPTY;
        ToolTuning value = read(versionId);
        // 없는 version 과 main 이름의 Branch 는 위에서 걸러져 여기 오지 않는다 — 곧 달라질 수 있는 답(아직 커밋되지 않은 fork,
        // rename)은 기억하지 않는다.
        if (branchTunings.size() >= BRANCH_CACHE_MAX) branchTunings.clear();
        branchTunings.put(versionId, new CachedTuning(value, now + BRANCH_CACHE_NANOS));
        return value;
    }

    /**
     * {@link #effective} 와 같은 값을 기억해 둔 것이 아니라 지금 저장된 것에서 읽는다. 저장값을 읽지 못하면 비어 있지 않고
     * {@link BusinessException} 이다.
     */
    @Transactional(readOnly = true)
    public ToolTuning current(Long versionId) {
        // 편집기는 이 값으로 연다 — 저장이 통째로 바꾸므로, 다른 instance 의 저장을 모르는 기억값으로 열면 그 저장을 덮어 지운다.
        if (versionId == null || isMainCommit(versionId)) return ToolTuning.EMPTY;
        return readStrict(versionId);
    }

    private ToolTuning readStrict(Long versionId) {
        if (versionId == null) return ToolTuning.EMPTY;
        String json = storedJson(versionId);
        try {
            return parsed(json);
        } catch (JsonProcessingException | IllegalStateException e) {
            // read 처럼 비운 값으로 답하면 편집기가 그 빈 값으로 열리고, 저장이 Branch 의 Tool Tuning 을 통째로 지운다 —
            // 다른 release 가 쓴 값(모르는 mode 등)도 이렇게 온다.
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "Branch 에 저장된 Tool Tuning 을 읽지 못했습니다: versionId=" + versionId, e);
        }
    }

    /** 키를 대소문자 없이 찾는 map — 응답 규칙이 tool 을 대소문자 없이 고르듯, 설명도 그렇게 고른다. */
    public Map<String, String> descriptionsOf(Long versionId) {
        // 같은 tool 이 deployment 마다 대소문자가 다르게 서 있다 — 정확히 찾으면 저장되고 diff 에도 보이는 설명이 agent 에는
        // 닿지 않아, Eval Run 을 비교하는 사람이 돌지도 않은 실험을 효과 없음으로 읽는다.
        Map<String, String> out = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        out.putAll(effective(versionId).descriptions());
        return out;
    }

    public Optional<String> descriptionOf(Long versionId, String toolName) {
        if (toolName == null) return Optional.empty();
        return Optional.ofNullable(descriptionsOf(versionId).get(toolName));
    }

    @Override
    public String tune(Long versionId, String tool, String response) {
        if (versionId == null || tool == null) return response;
        List<ResponseRule> rules = effective(versionId).responses();
        if (rules.isEmpty()) return response;
        ResponseRewriter.Result result = ResponseRewriter.apply(rules, tool, response);
        if (!result.appliedRuleIds().isEmpty()) {
            log.info("[ToolTuning] 응답 규칙 적용: versionId={}, tool={}, rules={}", versionId, tool, result.appliedRuleIds());
        }
        return result.response();
    }

    private boolean isMainCommit(Long versionId) {
        if (mainCommits.contains(versionId)) return true;
        Optional<LayerVersion> version = layerVersionRepository.findById(versionId);
        if (version.isEmpty()) return true;
        String branchName = version.get().getBranchName();
        // 기억하는 것은 이름이 정확히 "main" 인 커밋뿐이다 — main 은 이름을 고칠 수 없고 어떤 Branch 도 그 이름이 될 수 없어
        // 답이 바뀌지 않는다. 대소문자만 다른 옛 Branch 는 rename 으로 Branch 가 될 수 있고, 없는 version 은 아직 커밋되지
        // 않은 fork 일 수 있어 기억하면 그 Branch 의 Tool Tuning 이 영영 꺼진다.
        if (LayerVersion.MAIN_BRANCH_NAME.equals(branchName)) {
            mainCommits.add(versionId);
            return true;
        }
        return LayerVersion.MAIN_BRANCH_NAME.equalsIgnoreCase(branchName);
    }

    // ===== 쓰기 =====

    /**
     * 그 Branch 의 Tool Tuning 을 통째로 바꾼다. 같은 값이면 쓰지 않고 게이트도 타지 않는다.
     *
     * @return 바뀐 것이 있었나
     */
    @Transactional
    public boolean replace(Long versionId, ToolTuning next) {
        ToolTuning normalized = validated(next == null ? ToolTuning.EMPTY : next);
        ToolTuning stored = storedOrNull(versionId);
        if (normalized.equals(stored)) return false;
        versionWriteGuard.rejectIfNotWritable(versionId);
        rejectUnreachedTools(versionId, stored == null ? ToolTuning.EMPTY : stored, normalized);
        write(versionId, normalized);
        return true;
    }

    /**
     * {@code before} 에서 {@code next} 로 가며 새로 넣거나 바꾼 설명·규칙 중 그 version 에서 아무것에도 닿지 않을 tool 이름이
     * 있으면 저장과 같은 {@link BusinessException} 이다 — 카드는 세우기 전에 이것으로 거절한다.
     */
    @Transactional(readOnly = true)
    public void rejectUnreachedTools(Long versionId, ToolTuning before, ToolTuning next) {
        // 닿지 않는 값도 저장되면 diff 에 보이고 Agent 화면에 tuned 로 서서, Eval Run 을 비교하는 사람이 돌지도 않은 실험을
        // 효과 없음으로 읽는다. 설명은 그 version 의 native tool 정의에만 덮이고(MCP tool 정의는 원격 서버의 것 그대로다),
        // 응답 규칙은 응답 봉투를 돌려주는 native tool 과 MCP tool 에 닿는다.
        // 이번 저장이 손대지 않은 항목은 보지 않는다 — 그 뒤 꺼진 tool 이나 잠깐 끊긴 MCP 서버가 관계없는 저장을 막으면 안 된다.
        Map<String, String> kept = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        kept.putAll(before.descriptions());
        List<String> described = new ArrayList<>();
        next.descriptions().forEach((tool, text) -> {
            if (!text.equals(kept.get(tool))) described.add(tool);
        });
        List<ResponseRule> rules = next.responses().stream().filter(r -> !before.responses().contains(r)).toList();
        if (described.isEmpty() && rules.isEmpty()) return;

        Set<String> onVersion = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (versionId != null) {
            toolMainRepository.findByVersionIdAndStatus(versionId, PromptStatus.ACTIVE)
                    .forEach(t -> onVersion.add(t.getToolName()));
        }
        for (String tool : described) {
            if (!onVersion.contains(tool)) {
                invalid("tool '" + tool + "' 은 이 Branch 에 켜진 tool 이 아니라 설명을 덮어도 agent 에 닿지 않습니다"
                        + " — MCP tool 의 설명은 그 MCP 서버가 준 것을 그대로 읽습니다.");
            }
        }
        Set<String> mcp = null;
        for (ResponseRule rule : rules) {
            if (onVersion.contains(rule.tool())) continue;
            if (mcp == null) {
                mcp = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                for (McpToolEntry entry : mcpToolService.listAvailable()) mcp.add(entry.definition().getName());
            }
            if (!mcp.contains(rule.tool())) {
                invalid("규칙 " + rule.id() + ": tool '" + rule.tool() + "' 은 이 Branch 에 켜진 tool 도, 연결된 MCP tool 도"
                        + " 아니라 규칙이 닿지 않습니다.");
            }
        }
    }

    /** 읽지 못하는 저장값이면 null — 어떤 값과도 같지 않고, 그때의 저장은 모든 항목을 새로 넣는 것으로 본다. */
    private ToolTuning storedOrNull(Long versionId) {
        try {
            return readStrict(versionId);
        } catch (BusinessException e) {
            // 비운 값으로 보아 "바뀐 것 없음" 으로 답하면 그 값을 화면에서 걷어낼 길이 없다.
            return null;
        }
    }

    private void write(Long versionId, ToolTuning value) {
        branchTunings.remove(versionId);
        String entityId = String.valueOf(versionId);
        if (value.isEmpty()) {
            textStoreService.deleteByEntity(TextStoreEntityType.VERSION_TOOL_TUNING, entityId);
            return;
        }
        String json;
        try {
            json = MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Tool Tuning 직렬화 실패: versionId=" + versionId, e);
        }
        // 저장은 try 밖이다 — text_store 의 DB 오류를 직렬화 실패로 바꿔 던지면 원인 종류가 가려지고 핸들러가 원래 예외를 못 본다.
        textStoreService.write(TextStoreEntityType.VERSION_TOOL_TUNING, entityId, FIELD, json);
    }

    /** 저장이 받는 모양으로 고른 값. 받지 않는 값은 저장과 같은 {@link BusinessException} 이다 — 카드는 세우기 전에 이것으로 거절한다. */
    public static ToolTuning validated(ToolTuning value) {
        Map<String, String> descriptions = new LinkedHashMap<>();
        Set<String> tools = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        value.descriptions().forEach((tool, text) -> {
            if (tool == null || tool.isBlank()) invalid("설명을 덮을 tool 이름이 비어 있습니다.");
            if (text == null || text.isBlank()) invalid("tool '" + tool + "' 의 설명이 비어 있습니다.");
            if (text.length() > MAX_TEXT_CHARS) invalid("tool '" + tool + "' 의 설명이 " + MAX_TEXT_CHARS + "자를 넘습니다.");
            // 설명은 대소문자 없이 tool 을 고른다 — 같은 tool 을 두 번 덮으면 어느 쪽이 닿을지 저장하는 사람이 알 수 없다.
            if (!tools.add(tool.trim())) invalid("tool '" + tool.trim() + "' 의 설명이 두 번 들어 있습니다(대소문자는 가리지 않습니다).");
            descriptions.put(tool.trim(), text);
        });
        if (value.responses().size() > MAX_RULES) invalid("응답 규칙은 " + MAX_RULES + "개까지입니다.");
        Set<String> ids = new HashSet<>();
        List<ResponseRule> rules = new ArrayList<>();
        for (ResponseRule r : value.responses()) {
            if (r == null || r.id() == null || !RULE_ID.matcher(r.id()).matches()) {
                invalid("규칙 id 는 영문·숫자·_·- 40자 이내여야 합니다: " + (r == null ? null : r.id()));
            }
            if (!ids.add(r.id())) invalid("규칙 id 가 겹칩니다: " + r.id());
            if (r.tool() == null || r.tool().isBlank()) invalid("규칙 " + r.id() + ": tool 이 비어 있습니다.");
            if (r.code() == null || r.code().isBlank()) invalid("규칙 " + r.id() + ": code 가 비어 있습니다.");
            if (r.mode() == null) invalid("규칙 " + r.id() + ": mode 는 REPLACE 또는 APPEND 입니다.");
            if (r.text() == null || r.text().isBlank()) invalid("규칙 " + r.id() + ": text 가 비어 있습니다.");
            if (r.text().length() > MAX_TEXT_CHARS) invalid("규칙 " + r.id() + ": text 가 " + MAX_TEXT_CHARS + "자를 넘습니다.");
            if (r.forSuccess() && r.mode() != ResponseRule.Mode.APPEND) {
                invalid("규칙 " + r.id() + ": 성공 응답은 APPEND 만 됩니다 — 성공 응답의 data 는 고치지 않습니다.");
            }
            rules.add(new ResponseRule(r.id(), r.tool().trim(), r.code().trim(),
                    r.contains() == null || r.contains().isEmpty() ? null : r.contains(), r.mode(), r.text()));
        }
        return new ToolTuning(descriptions, rules);
    }

    private static void invalid(String message) {
        throw new BusinessException(ExceptionMessage.INVALID_INPUT, message);
    }

    // ===== version lifecycle =====

    @Transactional
    public void forkToScope(Long fromVersionId, Long toVersionId) {
        // read 가 아니라 main 을 거른 값 — 저장된 그대로 복사하면 main 커밋에 남은 값이 거기서 딴 Branch 에서 읽히게 된다.
        // 기억해 둔 값이 아니라 저장된 값에서 거른다 — 방금 고친 Branch 에서 fork 하면 고치기 전 값이 복사된다.
        // 읽지 못하는 값은 비워 복사하지 않고 멈춘다 — 새 Branch 가 아무 말 없이 빈 Tool Tuning 으로 시작한다.
        write(toVersionId, current(fromVersionId));
    }

    @Transactional
    public void deleteByScope(Long versionId) {
        branchTunings.remove(versionId);
        textStoreService.deleteByEntity(TextStoreEntityType.VERSION_TOOL_TUNING, String.valueOf(versionId));
    }

    // ===== diff =====

    /** 그 version 의 항목 — diff 이름 → 화면에 보일 값. 설명은 tool 하나, 응답 규칙은 규칙 하나가 항목 하나다. */
    @Transactional(readOnly = true)
    public Map<String, String> snapshot(Long versionId) {
        ToolTuning value = read(versionId);
        Map<String, String> out = new TreeMap<>();
        value.descriptions().forEach((tool, text) -> out.put(DESCRIPTION_PREFIX + tool, text));
        for (ResponseRule rule : value.responses()) {
            out.put(RESPONSE_PREFIX + rule.id(), ruleText(rule));
        }
        return out;
    }

    // 규칙 순서는 동작인데 snapshot 은 순서를 보이지 않는다 — diff 가 비었다고 같은 Tool Tuning 은 아니므로, 같은 값인지는
    // 저장된 값(순서 포함)으로 직접 비교한다.
    @Transactional(readOnly = true)
    public boolean sameValue(Long versionId, Long otherVersionId) {
        return read(versionId).equals(read(otherVersionId));
    }

    private static String ruleText(ResponseRule rule) {
        try {
            return MAPPER.writeValueAsString(rule);
        } catch (Exception e) {
            throw new IllegalStateException("규칙 직렬화 실패: " + rule.id(), e);
        }
    }

    /**
     * rebase·되돌리기(discard)가 Branch 에 쓴다 — 값은 diff 의 문자열이 아니라 {@code sourceVersionId} 의 같은 항목에서
     * 읽는다. main 으로는 쓰지 않는다: merge 는 이 항목을 애초에 받지 않지만, 받았더라도 여기서 멈춘다.
     */
    @Transactional
    public void applyDiff(DiffEntry entry, Long targetVersionId, Long sourceVersionId) {
        if (isMainCommit(targetVersionId)) {
            log.warn("[ToolTuning] main 커밋에는 적용하지 않는다 — 건너뛴다: name={}, targetVersionId={}",
                    entry.getName(), targetVersionId);
            return;
        }
        String name = entry.getName();
        ToolTuning target = current(targetVersionId);
        Map<String, String> descriptions = new LinkedHashMap<>(target.descriptions());
        List<ResponseRule> responses = new ArrayList<>(target.responses());

        if (name.startsWith(DESCRIPTION_PREFIX)) {
            String tool = name.substring(DESCRIPTION_PREFIX.length());
            if (entry.getStatus() == DiffStatus.DELETED) {
                descriptions.remove(tool);
            } else {
                String text = sourceVersionId == null ? null : read(sourceVersionId).descriptions().get(tool);
                if (text == null) return;
                descriptions.put(tool, text);
            }
        } else if (name.startsWith(RESPONSE_PREFIX)) {
            String id = name.substring(RESPONSE_PREFIX.length());
            if (entry.getStatus() == DiffStatus.DELETED) {
                responses.removeIf(r -> r.id().equals(id));
            } else {
                List<ResponseRule> source = sourceVersionId == null ? List.of() : read(sourceVersionId).responses();
                int at = indexOf(source, id);
                if (at < 0) return;
                placeRule(responses, source, at);
            }
        } else {
            log.warn("[ToolTuning] 모르는 diff 항목 — 건너뛴다: name={}", name);
            return;
        }
        write(targetVersionId, new ToolTuning(descriptions, responses));
    }

    // 규칙 순서는 동작이다 — 같은 code 에서 뒤의 REPLACE 가 앞을 덮는다. 그런데 snapshot 은 순서를 보이지 않으므로, 한 규칙을
    // 적용하면서 다른 규칙과의 앞뒤를 바꾸면 diff 에 없는 변화가 생긴다. 있던 규칙은 제자리에서 바꾸고, 없던 규칙은 source 에서
    // 이웃하던 규칙 곁에 둔다.
    private static void placeRule(List<ResponseRule> target, List<ResponseRule> source, int at) {
        ResponseRule rule = source.get(at);
        int existing = indexOf(target, rule.id());
        if (existing >= 0) {
            target.set(existing, rule);
            return;
        }
        for (int i = at - 1; i >= 0; i--) {
            int before = indexOf(target, source.get(i).id());
            if (before >= 0) {
                target.add(before + 1, rule);
                return;
            }
        }
        for (int i = at + 1; i < source.size(); i++) {
            int after = indexOf(target, source.get(i).id());
            if (after >= 0) {
                target.add(after, rule);
                return;
            }
        }
        target.add(rule);
    }

    private static int indexOf(List<ResponseRule> rules, String id) {
        for (int i = 0; i < rules.size(); i++) {
            if (rules.get(i).id().equals(id)) return i;
        }
        return -1;
    }
}
