package com.daquv.quvi.service.agentcustomcontext;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import org.springframework.core.io.ClassPathResource;

import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs.Skill;
import com.daquv.quvi.util.JsonMappers;

import lombok.extern.slf4j.Slf4j;

/**
 * 제품이 주는 skill — seed manifest({@value #MANIFEST})와 그 본문 파일을 classpath 에서 그대로 읽는다.
 *
 * <p>DB 에 두지 않는다: 제품 소유라 운영자가 고치지 않고, 릴리스와 같은 수명이라 업그레이드가 곧 갱신이다.
 * 소유자 공간(custom memory·skill)에 심지 않는 이유는 그 공간이 비어서 시작하는 것이 정의라서다.
 *
 * <p>표준 prompt 처럼 언어 판이 있다({@link SeedPromptLanguage}). 한국어 판은 manifest 의 {@code name}·{@code when}·
 * {@code file} 그대로이고, 다른 언어 판은 항목의 {@code <언어>.name}·{@code <언어>.when} 과 {@code skills/<언어>/} 아래
 * 같은 이름의 본문이다. 판이 빠진 언어를 한국어로 메우지 않는다 — {@link #requireEdition} 이 기동을 막는다.
 */
@Slf4j
public final class ProductSkills {

    static final String MANIFEST = "seed/skills.yaml";
    private static final String BODY_DIR = "skills/";

    /**
     * @param mcpOnly null 이 아니면 안의 agent 에게는 싣지 않고 MCP 서버가 밖의 agent 에게만 내는 skill — 값은 그 skill 이 따르는
     *                도구 묶음의 이름({@link #MCP_ONLY_EVAL_TOOLS})이다
     */
    record Entry(Skill skill, Set<AgentType> agentTypes, String mcpOnly, Skill dataSurfaceSkill) {

        Entry(Skill skill, Set<AgentType> agentTypes, String mcpOnly) {
            this(skill, agentTypes, mcpOnly, null);
        }
    }

    /** Eval 도구의 절차 — MCP 서버를 연 배포가 운영 도구를 받는 밖의 agent 에게만 내는 skill. */
    public static final String MCP_ONLY_EVAL_TOOLS = "evalTools";
    private static final Set<String> MCP_ONLY = Set.of(MCP_ONLY_EVAL_TOOLS);

    private static final Map<String, List<Entry>> EDITIONS = new ConcurrentHashMap<>();

    private ProductSkills() {
    }

    /**
     * 그 agent 를 {@code agentTypes} 로 지목한 제품 skill. manifest 순서대로.
     *
     * @param language {@link SeedPromptLanguage#code()} — 이 배포가 고른 판
     */
    public static List<Skill> forAgent(AgentType agentType, String language) {
        return forAgent(edition(language), agentType);
    }

    static List<Skill> forAgent(List<Entry> edition, AgentType agentType) {
        return edition.stream()
                .filter(e -> e.agentTypes().contains(agentType))
                .map(Entry::skill)
                .toList();
    }

    /**
     * 데이터 표면이 밖의 agent 에게 내는 제품 skill — Orchestrator 의 것이다. 밖의 agent 는 quvi-data 의 Orchestrator 가 가진
     * agent 쪽 도구(Canvas·파일)를 갖지 않으니, 항목이 {@code dataSurfaceFile} 을 두었으면 그 본문(데이터 쪽 절차만)으로 낸다.
     */
    public static List<Skill> forDataSurface(String language) {
        return edition(language).stream()
                .filter(e -> e.agentTypes().contains(AgentType.ORCHESTRATOR))
                .map(e -> e.dataSurfaceSkill() != null ? e.dataSurfaceSkill() : e.skill())
                .toList();
    }

    /**
     * 운영자 MCP 표면이 밖의 agent 에게만 내는 제품 skill — 그 배포 설정({@code gate})을 켠 배포에서만 부른다. 안의 agent(콘솔 agent·
     * Prospector)에게는 실리지 않는다: 그 절차는 케이스마다 새 맥락을 띄울 수 있는 client 를 전제한다.
     */
    public static List<Skill> mcpOnly(String gate, String language) {
        return edition(language).stream()
                .filter(e -> gate.equals(e.mcpOnly()))
                .map(Entry::skill)
                .toList();
    }

    /** 어느 agent·어느 언어 판의 것이든 이 이름의 제품 skill 이 있는가 — 비교는 {@link SkillCatalogs#find} 와 같다. */
    public static boolean owns(String name) {
        // 모든 판을 본다 — 이 배포의 판만 보면 언어를 바꾼 다음 기동에 그 이름의 custom skill 이 조용히 사라진다.
        return SeedPromptLanguage.SUPPORTED.stream().anyMatch(l -> SkillCatalogs.find(all(l), name) != null);
    }

    /**
     * {@code node} 를 도는 agent 의 제품 skill 이 이 이름을 가졌는가 — 가졌으면 그 node 에서 같은 이름의 custom skill 은 실리지
     * 않는다({@link AgentCustomContextResolver} 가 그 agent 의 제품 skill 전부와 대조해 뺀다). {@link #owns} 와 달리 이 배포의
     * 판만 본다: 등록 거부는 언어를 바꿔도 남을 이름을 막고, 이것은 지금 실리는지를 말한다.
     */
    public static boolean shadows(String name, NodeType node, String language) {
        return Arrays.stream(AgentType.values())
                .filter(node::allowedIn)
                .anyMatch(pt -> SkillCatalogs.find(forAgent(pt, language), name) != null);
    }

    /** 이 언어 판이 빠진 항목(이름·적용 조건·본문)이 있으면 그것을 말하며 던진다. */
    public static void requireEdition(String language) {
        try {
            parse(language);
        } catch (Exception e) {
            throw new IllegalStateException("quvi.seed.prompt-language=" + language
                    + " 인데 그 판의 제품 skill 을 읽지 못했다: " + e.getMessage(), e);
        }
    }

    static List<Skill> all(String language) {
        return edition(language).stream().map(Entry::skill).toList();
    }

    // 못 읽으면 제품 skill 없이 돈다 — custom skill·memory 까지 같이 죽일 이유가 없다. 깨진 manifest·빠진 판은
    // seed 검사 test 와 기동 검사(requireEdition)가 잡는다.
    private static List<Entry> edition(String language) {
        return EDITIONS.computeIfAbsent(language, l -> orNone(l, () -> parse(l)));
    }

    static List<Entry> orNone(String language, Callable<List<Entry>> load) {
        try {
            return load.call();
        } catch (Exception e) {
            log.error("제품 skill manifest 읽기 실패({}) — 제품 skill 없이 진행: {}", language, e.toString());
            return List.of();
        }
    }

    private static List<Entry> parse(String language) throws IOException {
        ClassPathResource manifest = new ClassPathResource(MANIFEST);
        if (!manifest.exists()) {
            return List.of();
        }
        try (InputStream in = manifest.getInputStream()) {
            return parse(in, language, location -> {
                try {
                    return read(location);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
    }

    /**
     * classpath 를 보지 않는 manifest 해석. 판이 빠졌거나 본문을 못 읽거나 모르는 값이 있으면 던진다 — 일부만 돌려주지 않는다.
     *
     * @param bodies {@code seed/} 로 시작하는 위치를 받아 본문을 돌려준다. 없으면 던져야 한다
     */
    @SuppressWarnings("unchecked")
    static List<Entry> parse(InputStream manifest, String language, Function<String, String> bodies)
            throws IOException {
        boolean korean = SeedPromptLanguage.KOREAN.equals(language);
        List<Entry> out = new ArrayList<>();
        Map<String, Object> root = JsonMappers.YAML.readValue(manifest, Map.class);
        List<Map<String, Object>> skills = root == null ? null
                : (List<Map<String, Object>>) root.get("skills");
        if (skills == null) {
            return List.of();
        }
        for (Map<String, Object> s : skills) {
            String file = (String) s.get("file");
            Map<String, Object> text = korean ? s : (Map<String, Object>) s.get(language);
            if (text == null || text.get("name") == null || text.get("when") == null) {
                throw new IllegalStateException(file + " 의 " + language + " name·when 이 없다");
            }
            String name = (String) text.get("name");
            String body = bodies.apply("seed/" + (korean ? file
                    : BODY_DIR + language + "/" + file.substring(BODY_DIR.length())));
            Set<AgentType> types = EnumSet.noneOf(AgentType.class);
            for (Object t : (List<Object>) s.getOrDefault("agentTypes", List.of())) {
                types.add(AgentType.valueOf(String.valueOf(t)));
            }
            // 생략 = 그 agent 의 node 전부. 한 agent 에 skill 을 당기는 node 가 둘이면(BOT 의 quviBot·prospector) 적는다.
            Set<NodeType> nodes = null;
            if (s.get("nodes") instanceof List<?> listed) {
                nodes = EnumSet.noneOf(NodeType.class);
                for (Object n : listed) {
                    nodes.add(NodeType.valueOf(String.valueOf(n)));
                }
            }
            String mcpOnly = (String) s.get("mcpOnly");
            if (mcpOnly != null && (!MCP_ONLY.contains(mcpOnly) || !types.isEmpty())) {
                throw new IllegalStateException(file + " 의 mcpOnly 는 " + MCP_ONLY + " 중 하나이고 agentTypes 가 비어야 한다");
            }
            String dataSurfaceFile = (String) s.get("dataSurfaceFile");
            Skill dataSurfaceSkill = null;
            if (dataSurfaceFile != null) {
                if (!types.contains(AgentType.ORCHESTRATOR)) {
                    throw new IllegalStateException(file + " 의 dataSurfaceFile 은 ORCHESTRATOR 의 skill 에만 둔다");
                }
                String dataBody = bodies.apply("seed/" + (korean ? dataSurfaceFile
                        : BODY_DIR + language + "/" + dataSurfaceFile.substring(BODY_DIR.length())));
                dataSurfaceSkill = Skill.product(name, (String) text.get("when"), dataBody, nodes);
            }
            out.add(new Entry(Skill.product(name, (String) text.get("when"), body, nodes), types, mcpOnly,
                    dataSurfaceSkill));
        }
        return List.copyOf(out);
    }

    private static String read(String location) throws IOException {
        ClassPathResource resource = new ClassPathResource(location);
        if (!resource.exists()) {
            throw new IllegalStateException(location + " 이 없다");
        }
        try (InputStream in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
