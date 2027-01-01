package com.daquv.quviagent.session;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.nativeloop.PromptParts;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpContext;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpPcUnreached;
import com.daquv.quviagent.mcp.McpSkill;
import com.daquv.quviagent.relay.GateWorkflow;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ProductSkills;
import com.daquv.quviagent.runtime.tool.SkillTool;
import com.daquv.quviagent.sandbox.NotBrought;
import com.daquv.quviagent.words.Words;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

import lombok.extern.slf4j.Slf4j;

/**
 * 오케스트레이터에게 주는 일하는 규칙과 custom context — 그 오케스트레이터의 지시 자리(시스템 프롬프트·developer 지시)로 간다. 자체 루프의 프롬프트
 * (AGH-I27)에서 오케스트레이터가 스스로 하는 것(도구를 쓰는 순서·질문·계획)은 빼고, 날짜·화면 언어·올린 파일·서버의 지시·memory 와 skill 목록은
 * 같은 조립으로 낸다. 본문이 들어 있는 skill 은 {@code Skill} 도구가 준다.
 *
 * <p>계약: 한 턴에 한 번 짓는다 — 도는 턴의 지시는 고정이다. 읽지 못한 부분은 빼고 간다(지시 하나가 빠지는 것이 턴을 막는 것보다 낫다).
 */
@Slf4j
final class OrchestratorInstructions {

    private static final String BASE = resource("/prompts/orchestrator.instructions.prompt");
    private static final DateTimeFormatter TODAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final int FILES_SHOWN = 10;

    /**
     * 한 턴의 지시와, 그 안의 skill 의 본문.
     *
     * @param market {@code held} 가운데 그 사람이 마켓에서 고른 것 — 이름에서 마켓 항목의 id 로
     */
    record Built(String text, List<ProductSkills.Skill> products, List<SkillTool.Held> held, Map<String, Long> market,
                 List<McpSkill> served) {

        static final Built EMPTY = new Built("", List.of(), List.of(), Map.of(), List.of());

        /** 이 턴이 부를 수 있는 skill 의 이름 — Conversation Trigger 가 가리킬 수 있는 것이다. */
        Set<String> loadable() {
            Set<String> names = new LinkedHashSet<>();
            products.forEach(p -> names.add(p.name()));
            held.forEach(h -> names.add(h.name()));
            served.forEach(s -> names.add(s.name()));
            return names;
        }
    }

    private final TurnCustomContext.Source customContexts;
    private final Clock clock;

    OrchestratorInstructions(TurnCustomContext.Source customContexts, Clock clock) {
        this.customContexts = customContexts;
        this.clock = clock;
    }

    /** @param products 이 턴에 붙은 도구로 쓸 수 있는 제품 skill — 본문이 부르는 도구가 모두 있는 것만이다(AGH-I27) */
    Built build(String person, Long universe, ZoneId zone, String language, ToolGate gate, GateWorkflow turn,
                Workspace workspace, String sessionId, List<ProductSkills.Skill> products) {
        StringBuilder sb = new StringBuilder(BASE.replace("{today}", LocalDate.ofInstant(clock.instant(), zone).format(TODAY)));
        String screen = Words.nameOf(language);
        if (screen != null) {
            sb.append("\n- The person's screen language is ").append(screen)
                    .append(". When you cannot tell which language they write in, answer in ").append(screen).append('.');
        }
        Workspace files = workspace == null ? Workspace.none() : workspace.inTurnOf(person);
        String limit = resultFileLimit(files);
        if (!limit.isEmpty()) {
            sb.append("\n- ").append(limit);
        }
        String uploaded = uploads(files, person, sessionId);
        if (!uploaded.isEmpty()) {
            sb.append("\n- ").append(uploaded);
        }
        String edited = editedByPerson(files, person, sessionId);
        if (!edited.isEmpty()) {
            sb.append("\n- ").append(edited);
        }
        sb.append("\n\n").append(PromptParts.PARITY);
        sb.append("\n\n").append(PromptParts.VOICE);
        TurnCustomContext held = customContextFor(person, universe);
        McpContext served = serversContext(gate, turn);
        List<TurnCustomContext.Item> organization = PromptParts.customSkills(held.organizationSkills());
        List<TurnCustomContext.Item> groups = PromptParts.customSkills(held.groupSkills());
        List<TurnCustomContext.Item> personal = PromptParts.customSkills(held.personSkills());
        List<TurnCustomContext.Item> market = PromptParts.marketSkills(held.marketSkills(), products, organization, groups,
                personal);
        sb.append(PromptParts.customContext(served.instructions(), held, products, organization, groups, personal, market,
                served.skills()));
        sb.append(McpConsentRequired.forModel(gate.consentPending()));
        sb.append(McpPcUnreached.forModel(gate.pcUnreached()));
        String remote = remoteServers(files, person, sessionId);
        if (remote != null) {
            sb.append("\n\n").append(remote);
        }
        List<SkillTool.Held> bodies = new ArrayList<>();
        for (List<TurnCustomContext.Item> layer : List.of(organization, groups, personal, market)) {
            layer.forEach(k -> bodies.add(new SkillTool.Held(k.name(), k.body())));
        }
        return new Built(sb.toString().stripTrailing(), List.copyOf(products), List.copyOf(bodies),
                market.stream().collect(Collectors.toUnmodifiableMap(TurnCustomContext.Item::name,
                        TurnCustomContext.Item::marketItemId)), served.skills());
    }

    private TurnCustomContext customContextFor(String person, Long universe) {
        try {
            return customContexts.forTurn(person, universe);
        } catch (RuntimeException e) {
            log.warn("custom context could not be read for {} — continuing without it: {}", person, e.toString());
            return TurnCustomContext.NONE;
        }
    }

    // 붙은 서버의 지시와 skill — 동의가 없거나 읽지 못하면 없는 것으로 간다. 동의가 하나도 없는 턴은 도구 목록을 물을 때 끝난다.
    private McpContext serversContext(ToolGate gate, GateWorkflow turn) {
        try {
            return gate.readContext(turn);
        } catch (McpConsentRequired e) {
            return McpContext.NONE;
        } catch (RuntimeException e) {
            log.warn("the attached servers' instructions could not be read — continuing without them: {}", e.toString());
            return McpContext.NONE;
        }
    }

    // 오케스트레이터의 셸에는 한도를 넘은 파일도 그대로 보인다 — 턴이 끝나야 빠지므로 미리 알린다.
    private static String resultFileLimit(Workspace workspace) {
        if (!workspace.isAvailable()) {
            return "";
        }
        long limit = workspace.files().maxFileBytes("a.pdf");
        long media = workspace.files().maxFileBytes("a.mp4");
        return limit <= 0 ? "" : "A file under `outputs/` larger than " + limit + " bytes (" + NotBrought.megabytes(limit)
                + ") does not reach the person, though your shell still shows it"
                + (media <= 0 || media > limit ? "; only video and audio may be larger" : "")
                + ". Check the size of a big file before you say it is attached, and make it smaller or split it.";
    }

    // 사람이 올린 파일 — outputs/ 밖의 것. 모델이 작업 디렉토리에서 찾을 이름이다.
    private static String uploads(Workspace workspace, String person, String sessionId) {
        if (!workspace.isAvailable() || person == null) {
            return "";
        }
        try {
            List<String> names = workspace.files().list(workspace.userId(), sessionId).stream().map(e -> e.name())
                    .filter(n -> !n.startsWith("outputs/"))
                    // zip 에서 풀린 파일이 이름순으로 앞서 올린 파일을 목록 밖으로 밀지 않게.
                    .sorted(Comparator.comparing(n -> n.contains("/"))).toList();
            if (names.isEmpty()) {
                return "";
            }
            String partly = SessionWorkspaceService.partlyUnpackedNotice(workspace.files().partlyUnpacked(workspace.userId(), sessionId));
            String shown = names.stream().limit(FILES_SHOWN).collect(Collectors.joining(", "));
            String more = names.size() > FILES_SHOWN ? " and " + (names.size() - FILES_SHOWN) + " more" : "";
            return "Files the person uploaded to this conversation: " + shown + more
                    + ". When the person refers to an attached file, these are the files; they are in the working directory. Read a pdf, docx, "
                    + "pptx, hwp, hwpx, eml or msg as the .md beside it, and an xlsx or xls as one .csv per sheet."
                    + (partly.isEmpty() ? "" : " " + partly);
        } catch (IOException | RuntimeException e) {
            log.warn("the conversation's uploaded files could not be listed: {}", e.toString());
            return "";
        }
    }

    private static String editedByPerson(Workspace workspace, String person, String sessionId) {
        if (!workspace.isAvailable() || person == null) {
            return "";
        }
        try {
            return SessionWorkspaceService.editedByPersonNotice(workspace.files().editedByPerson(workspace.userId(), sessionId));
        } catch (IOException | RuntimeException e) {
            log.warn("the files the person edited could not be listed: {}", e.toString());
            return "";
        }
    }

    // 대화에 붙은 원격 서버와 그것을 쓰는 명령(RD-C2) — 대화를 만든 사람의 턴에만이다. 읽지 못하면 그 구획 없이 간다.
    private static String remoteServers(Workspace workspace, String person, String sessionId) {
        if (!workspace.isAvailable() || person == null) {
            return null;
        }
        try {
            return workspace.executor().remoteDirsPrompt(person, sessionId);
        } catch (RuntimeException e) {
            log.warn("the remote servers were not told this turn session={}: {}", sessionId, e.toString());
            return null;
        }
    }

    private static String resource(String path) {
        try (InputStream in = OrchestratorInstructions.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("resource not found: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }
}
