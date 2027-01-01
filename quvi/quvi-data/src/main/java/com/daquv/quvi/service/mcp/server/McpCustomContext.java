package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.common.tool.ToolAccess;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextResolver;
import com.daquv.quvi.service.agentcustomcontext.ProductSkills;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs.Skill;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.auth.DeploymentLicense;
import com.daquv.quvi.service.auth.License;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.user.UserRoleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * MCP 표면이 밖의 agent 에게 주는 custom context — Semantic Context 만이다(universe 소유이고 SQL_AGENT 를 고른 memory 와 skill).
 *
 * <p>밖의 agent 의 prompt 는 우리가 쓰지 않으므로 MCP 의 표준 자리로 낸다: memory 는 {@code initialize} 의
 * {@code instructions} 끝에, skill 은 Skills 확장(SEP-2640)의 {@code skill://} 자원으로. 별도 도구를 두지 않는다 —
 * 그 확장을 아직 못 읽는 client 에서는 skill 이 보이지 않는다.
 *
 * <p>user 소유 memory·skill 은 싣지 않는다 — 개인의 지시는 그 사람의 agent 가 가진다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpCustomContext {

    public static final String SKILL_SCHEME = "skill://";

    private static final int NAME_MAX = 64;

    /** skill 하나를 MCP 자원 한 벌로 — {@code skill://<name>/SKILL.md} 파일 하나다. */
    public record SkillFile(String name, String description, String uri, String content, String digest, long size) {
    }

    public record Resolved(String memory, List<SkillFile> skills) {
        static final Resolved EMPTY = new Resolved("", List.of());
    }

    private final AgentCustomContextResolver resolver;
    private final SettingService settingService;
    private final ContextVersionResolver versionResolver;
    private final UserRoleService userRoleService;
    private final UniverseService universeService;
    private final DeploymentLicense deploymentLicense;
    private final SlVersionService slVersionService;

    // Eval 도구가 서는 배포(MCP 서버를 연 배포)의 운영자 표면은 그 절차 skill 을 밖의 agent 에게 더 낸다 — 안의 agent 에게는
    // 싣지 않는 skill 이다.
    @Value("${" + McpServer.PROPERTY_ENABLED + ":false}")
    private boolean evalTools;

    // 손으로 조립한 test 처럼 없으면 한국어 판이다.
    private SeedPromptLanguage promptLanguage;

    @Autowired(required = false)
    void setPromptLanguage(SeedPromptLanguage promptLanguage) {
        this.promptLanguage = promptLanguage;
    }

    public Resolved resolve(String userId, McpSurface surface) {
        return resolve(userId, surface, null);
    }

    /** @param session 이 연결 — URL 로 읽는 Branch 나 문 하나에서 pin 한 살아 있는 Branch 가 있으면 그 Version 의 것을 편다. null 이면 main */
    public Resolved resolve(String userId, McpSurface surface, McpSession session) {
        if (userId == null) {
            return Resolved.EMPTY;
        }
        McpBranchRead.Pin read = session == null ? null : session.getReadBranch();
        if (read != null) {
            // Branch 를 읽는 연결은 데이터 도구만 낸다 — 운영 skill 은 싣지 않는다.
            SemanticContext context = semanticContextOf(read.versionId());
            return new Resolved(context.memory(), skillFiles(context.skills()));
        }
        // 데이터 도구가 읽는 Version 과 같아야 한다 — 다르면 Branch 의 정의를 main 의 지침으로 읽는다.
        Long pinned = session == null ? null : McpGonePin.liveBranchOf(session, slVersionService);
        SemanticContext context = semanticContextOf(pinned != null ? pinned : versionOf(userId));
        List<Skill> skills = new ArrayList<>();
        if (surface == McpSurface.ONE && ToolAccess.mayConverse(userRoleService.rolesOfUserId(userId))) {
            // 문 하나에서 operator tools 의 안내는 그것을 받는 사람에게 skill 하나로 간다 — instructions 는 이 skill 을 가리킬 뿐이라,
            // 데이터만 묻는 작업은 펼치지 않는다.
            skills.add(Skill.product(McpServer.QUVIBOT_SKILL, "Before you use this connection's tools that edit "
                    + "the Semantic Layer or the context, or that read logs, workflow traces and settings",
                    McpServer.quviBotGuide()));
            skills.addAll(dataSurfaceSkills());
            skills.addAll(context.skills());
            skills.addAll(evalSkills());
        } else {
            skills.addAll(dataSurfaceSkills());
            skills.addAll(context.skills());
        }
        return new Resolved(context.memory(), skillFiles(skills));
    }

    // 데이터 도구를 쓰는 절차는 quvi-data 의 Orchestrator 가 받는 제품 skill 이다 — 밖의 agent 에게는 그 데이터 쪽 절차를, 도구 설명과 같은
    // 언어(영어)로 낸다. 배포가 고른 언어 판은 안의 agent 의 것이다.
    private static List<Skill> dataSurfaceSkills() {
        return ProductSkills.forDataSurface(DATA_SURFACE_LANGUAGE);
    }

    static final String DATA_SURFACE_LANGUAGE = "en";

    // Eval 의 절차는 운영 도구를 받는 밖의 agent 의 것이다 — 데이터 도구만 받는 자리와 안의 agent 에게는 싣지 않는다.
    private List<Skill> evalSkills() {
        return evalTools ? ProductSkills.mcpOnly(ProductSkills.MCP_ONLY_EVAL_TOOLS,
                promptLanguage == null ? SeedPromptLanguage.KOREAN : promptLanguage.code()) : List.of();
    }

    private record SemanticContext(String memory, List<Skill> skills) {
    }

    private SemanticContext semanticContextOf(Long versionId) {
        AgentState probe = new AgentState();
        resolver.resolveInto(probe, versionId, AgentType.NL2SQL);
        // node 가 SQL_AGENT 인 항목이 곧 Semantic Context 다.
        // memory 는 자르지 않는다 — 크기는 등록 상한이 막고, 안의 agent 도 같은 블록을 통째로 받는다. 여기서 따로 자르면
        // 상한까지 쓴 Organization memory 의 꼬리가 밖의 agent 에게만 말없이 빠진다.
        String memory = AgentCustomContextResolver.memoryBlock(probe.getCustomMemories(), NodeType.SQL_AGENT);
        List<Skill> skills = probe.getSkills().stream()
                .filter(s -> s.appliesTo(NodeType.SQL_AGENT)).toList();
        return new SemanticContext(memory, skills);
    }

    // version 은 연결한 사람의 Universe 에서 편다 — 요청의 신원에 기대면 신원이 아직 서지 않은 자리에서 memory 가 비어,
    // 같은 사람이라도 부른 자리에 따라 밖의 agent 가 받는 context 가 달라진다.
    private Long versionOf(String userId) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) {
            return null;
        }
        try {
            return versionResolver.mainOf(universeId);
        } catch (RuntimeException e) {
            log.warn("MCP instructions: Universe {} 의 main version 을 찾지 못했다 — 요청의 신원으로 편다: {}",
                    universeId, e.getMessage());
            return null;
        }
    }

    /** 표면 instructions 에 앉은 사람의 신원과 memory 를 붙인다. */
    public String instructionsOf(McpSurface surface, String userId) {
        return instructionsOf(surface, userId, null);
    }

    /** @param session 이 연결 — URL 로 읽는 Branch 가 있으면 그 연결의 안내를 낸다. memory 의 Version 은 {@link #resolve} 와 같다 */
    public String instructionsOf(McpSurface surface, String userId, McpSession session) {
        McpBranchRead.Pin read = session == null ? null : session.getReadBranch();
        StringBuilder sb = new StringBuilder(read != null ? McpServer.INSTRUCTIONS_DATA_ON_A_BRANCH
                : McpServer.instructionsOf(surface));
        if (userId != null) {
            Set<QuviRole> roles = userRoleService.rolesOfUserId(userId);
            sb.append("\n\n").append(identityOf(userId, roles));
            if (roles.contains(QuviRole.SYSTEM_ADMIN)) {
                sb.append("\n\n").append(licenseLine());
            }
        }
        if (read != null) {
            // 연결이 주소로 고정한 값이라 연결 중에 낡지 않는다 — 그래서 이 줄에 둔다.
            sb.append(" This connection reads Branch '").append(read.name()).append("' (versionId ")
                    .append(read.versionId()).append(") of the Semantic Layer, not the deployed main: every table, "
                    + "column, Expression, Join, Code Mapping and Access Rule you read or run SQL against is that "
                    + "Branch's, so an answer here is not an answer from main. It writes nothing: tools that would "
                    + "keep something are not offered, and a statement that changes data is not run.");
        }
        String memory = resolve(userId, surface, session).memory();
        if (!memory.isBlank()) {
            sb.append("\n\nWhat this deployment's Semantic Layer asks agents that answer from it to follow:\n\n")
                    .append(memory);
        }
        return sb.toString();
    }

    // Branch 는 싣지 않는다 — 연결 중에 branch prompt 로 바뀌어 낡는다. 그 값은 branch prompt 와 write 결과가 싣는다.
    // 역할은 initialize 때의 것이다 — 매 호출의 판정은 저장소에서 다시 읽으므로, 그 사이 바뀐 역할은 이 줄이 아니라 거절로 드러난다.
    String identityOf(String userId, Set<QuviRole> roles) {
        // 판정용으로 펼친 사다리는 사람이 받은 단계 하나로 되돌린다 — Maintainer 를 "Editor, Approver, Maintainer" 로 적지 않게.
        QuviRole topSl = QuviRole.highestSlLevel(roles).orElse(null);
        String roleText = roles.stream().filter(r -> !r.isSlLevel() || r == topSl).map(QuviRole::label)
                .collect(Collectors.joining(", "));
        Long universeId = settingService.universeIdOf(userId);
        String universeName = universeService.nameOf(universeId);
        String universeText = universeId == null ? "none assigned"
                : universeName == null ? "id " + universeId : universeName + " (id " + universeId + ")";
        return "This connection acts as account `" + userId + "` — roles: "
                + (roleText.isEmpty() ? "none" : roleText) + "; Universe: " + universeText
                + ". Every call runs as this account and whatever it changes is recorded under it. If this is not the "
                + "account or Universe the user meant, tell them before you change anything.";
    }

    // System Admin 에게만 — License 를 바꿔 넣는 것은 그 사람의 일이고, quring 알림이 없는 배포(quvi-data 만 산 고객)도 여기서 본다.
    // 기한이 지나면 이 연결부터 거절되므로, 갱신을 놓치지 않게 하는 자리는 여기와 매일의 로그뿐이다.
    String licenseLine() {
        License license = deploymentLicense.license().orElse(null);
        if (license == null) {
            return "Server license: none. This is a development build, which serves without one; a build Daquv ships "
                    + "refuses every API and MCP call until QUVI_LICENSE holds one.";
        }
        long daysLeft = deploymentLicense.daysLeft().orElse(0L);
        String line = "Server license (shown to System Admins): deployment `" + license.deployment() + "`, valid through "
                + license.expires() + (license.note() == null ? "" : "; note: " + license.note()) + "; id "
                + license.id() + ".";
        if (daysLeft <= DeploymentLicense.NOTICE_DAYS) {
            line += " It expires in " + daysLeft + (daysLeft == 1 ? " day" : " days") + ": from the next day every API "
                    + "and MCP call is refused (the data stays). Tell the user to ask Daquv for a new license and put "
                    + "it in QUVI_LICENSE before then.";
        }
        return line;
    }

    public static List<SkillFile> skillFiles(List<Skill> skills) {
        List<SkillFile> files = new ArrayList<>();
        Set<String> taken = new HashSet<>();
        for (Skill s : skills) {
            if (s.body() == null || s.body().isBlank()) {
                continue;
            }
            String name = slug(s.name());
            if (!taken.add(name)) {
                // 해시 꼬리가 붙어도 상한을 넘지 않게 그 자리만큼 먼저 자른다.
                String suffix = "-" + shortHash(s.name());
                name = cut(name, NAME_MAX - suffix.length()) + suffix;
                taken.add(name);
            }
            String description = s.when() == null || s.when().isBlank() ? s.name() : s.when().strip();
            String content = "---\nname: " + name + "\ndescription: " + yamlString(description) + "\n---\n\n# "
                    + s.name().strip() + "\n\n" + s.body().strip() + "\n";
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            files.add(new SkillFile(name, description, SKILL_SCHEME + name + "/SKILL.md", content,
                    "sha256:" + HexFormat.of().formatHex(sha256(bytes)), bytes.length));
        }
        return files;
    }

    /**
     * Agent Skills 의 이름 규칙(영문 소문자·숫자·{@code -})으로. custom skill 의 이름은 사람이 쓴 제목이라 한글·공백이 있다 —
     * 그대로 URI 에 넣지 못한다. 남는 글자가 없으면 제목의 해시로 짓는다. 원래 제목은 본문 머리에 남는다.
     */
    static String slug(String title) {
        return slug(title, "skill", NAME_MAX);
    }

    /** 같은 규칙에 남는 글자가 없을 때의 머리와 길이만 다르게 — Data Endpoint 도구의 이름도 이 규칙으로 짓는다. */
    static String slug(String title, String fallback, int max) {
        String s = title == null ? "" : title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (s.isEmpty()) {
            return fallback + "-" + shortHash(title == null ? "" : title);
        }
        return cut(s, max);
    }

    private static String cut(String slug, int max) {
        return slug.length() > max ? slug.substring(0, max).replaceAll("-+$", "") : slug;
    }

    private static String shortHash(String s) {
        return HexFormat.of().formatHex(sha256(s.getBytes(StandardCharsets.UTF_8))).substring(0, 8);
    }

    private static String yamlString(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\"";
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
