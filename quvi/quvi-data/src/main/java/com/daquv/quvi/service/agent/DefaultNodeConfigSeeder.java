package com.daquv.quvi.service.agent;

import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.dto.context.Prompt;
import com.daquv.quvi.dto.context.Tool;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.tool.NativeToolDefaults;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * NodeConfig 가 0건인 범위에 NodeType enum 기준 default 집합을 1회 시드한다.
 *
 * <p>NodeConfig 행을 만드는 경로는 v1.9.2 마이그레이션(기존 pipeline_type 데이터 변환)과 admin/TUI
 * 의 명시 편집뿐이라, 마이그레이션 이후 새로 생긴 범위는 NodeConfig 가 0건이 된다. enum 이
 * 매트릭스 single source of truth 이므로 비-optional NodeType 마다 default contextName + seed 가 그 node 에
 * 기본으로 둔 tool 로 채운다. optional node(SCHEMA_LINKING / LABEL 등)는
 * 옛 /pipeline toggle opt-in 의미를 보존하기 위해 시드하지 않는다.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DefaultNodeConfigSeeder {

    private static final Map<String, String> RENAMED = SeedManifest.readSeededFormerNames();

    private final NodeConfigRepository nodeConfigRepository;
    private final PromptService promptService;
    private final NativeToolDefaults nativeToolDefaults;

    /**
     * 그 version 에 배선이 한 행도 없을 때만 심는다. 빈 version 은 아직 아무도 고르지 않은 것이라 제품 기본이 선다.
     *
     * @param tools   그 version 의 active tool 전량
     * @param prompts 그 version 의 active prompt 전량
     */
    @Transactional
    public List<NodeConfig> seedIfAbsent(Long universeId, Long versionId, List<Tool> tools, List<Prompt> prompts) {
        List<NodeConfig> existing = nodeConfigRepository.findByVersionId(versionId);
        if (!existing.isEmpty()) {
            return existing;
        }

        List<NodeConfig> defaults = buildDefaults(universeId, versionId, tools, prompts);
        nodeConfigRepository.saveAll(defaults);
        log.info("Default NodeConfig {}건 시드 (universeId={}, versionId={})", defaults.size(), universeId, versionId);

        return nodeConfigRepository.findByVersionId(versionId);
    }

    /** {@link #seedIfAbsent} 가 심는 행들(미저장) — 쓰기가 막힌 version 은 이것을 메모리에서만 쓴다. */
    public List<NodeConfig> buildDefaults(Long universeId, Long versionId, List<Tool> tools, List<Prompt> prompts) {
        List<NodeConfig> defaults = new ArrayList<>();
        for (NodeType nt : NodeType.values()) {
            if (nt.isOptional()) continue;
            defaults.add(buildDefault(universeId, nt, versionId, tools, prompts));
        }
        return defaults;
    }

    /**
     * nodeType 의 enum default 로 NodeConfig 1건을 호출자가 이미 읽은 카탈로그로 빌드한다(미저장). contextName 은
     * default, tool-calling node 면 그 node 의 default tool 까지 채운다. 시드(0건 범위)와 NodeConfigResolver 의
     * lazy back-fill(기존 범위 누락분 보정)이 공유한다.
     *
     * @param tools   그 version 의 active tool 전량
     * @param prompts 그 version 의 active prompt 전량
     */
    public NodeConfig buildDefault(Long universeId, NodeType nt, Long versionId,
                                   List<Tool> tools, List<Prompt> prompts) {
        NodeConfig nc = newRow(universeId, nt, versionId);
        if (nt.isToolCalling()) {
            nc.setToolNameList(defaultToolNames(nt, tools));
        }
        wireDefaultPrompts(nc, prompts);
        return nc;
    }

    /** tool 목록은 비운 채, 프롬프트 배선은 그 version 의 카탈로그를 읽어 고른다. 새 default 칸은 {@code newRow} 한 곳에만 더한다. */
    public NodeConfig buildDefault(Long universeId, NodeType nt, Long versionId) {
        NodeConfig nc = newRow(universeId, nt, versionId);
        wireDefaultPrompts(nc, versionId);
        return nc;
    }

    private static NodeConfig newRow(Long universeId, NodeType nt, Long versionId) {
        return NodeConfig.builder()
                .universeId(universeId)
                .versionId(versionId)
                .nodeType(nt)
                .contextName(nt.getDefaultContextName())
                .nodeOverride(defaultOverrideJson(nt))
                .build();
    }

    /**
     * 프롬프트 description 을 관례로 고른다({@link DefaultPromptWiring}). 이 행의 빈 칸은 실행이
     * 프롬프트 없이 도는 것이 아니라 예외로 서는 것이라, 시드가 채우지 않으면 새 범위는 node 마다
     * 사람이 고르기 전까지 돌지 않는다.
     *
     * @return 무엇이든 적었으면 true
     */
    public boolean wireDefaultPrompts(NodeConfig nc, Long versionId) {
        String contextName = nc.getContextName();
        if (contextName == null || contextName.isBlank()) return false;
        List<String> catalog = promptService.listDescriptions(contextName, versionId);
        return DefaultPromptWiring.apply(nc, DefaultPromptWiring.choose(nc.getNodeType(), catalog));
    }

    /**
     * {@link #wireDefaultPrompts(NodeConfig, Long)} 를 호출자가 이미 읽은 카탈로그로 한다.
     *
     * @param prompts 그 version 의 active prompt 전량
     */
    public boolean wireDefaultPrompts(NodeConfig nc, List<Prompt> prompts) {
        String contextName = nc.getContextName();
        if (contextName == null || contextName.isBlank()) return false;
        List<String> catalog = prompts.stream()
                .filter(p -> contextName.equals(p.getPromptName()))
                .map(Prompt::getDescription)
                .toList();
        return DefaultPromptWiring.apply(nc, DefaultPromptWiring.choose(nc.getNodeType(), catalog));
    }

    /**
     * 루프를 도는 node 는 루프 상한을 <b>값으로</b> 심는다 — 코드 속 fallback 으로만 두면 운영자가
     * 설정 어디서도 그 수를 못 본다. 상한이 없는 node(single-shot)는 {@code null}.
     * 이미 있는 행은 안 건드린다(insert-if-absent) — 그 행의 빈 값은 여전히 enum 기본값으로 선다.
     */
    public static String defaultOverrideJson(NodeType nt) {
        if (nt.getDefaultMaxIterations() <= 0) return null;
        NodeOverride ov = new NodeOverride();
        ov.setMaxIterations(nt.getDefaultMaxIterations());
        return NodeOverrideJson.serialize(ov);
    }

    /**
     * 그 node 에 기본으로 붙는 active tool 이름들 — seed manifest 의 {@code defaultIn}. back-fill 에서도 사용.
     *
     * @param tools 그 version 의 active tool 전량
     */
    public List<String> defaultToolNames(NodeType nodeType, List<Tool> tools) {
        // 옛 이름의 행(기동이 아직 옮기기 전, 개명 전 커밋에서 갈라진 Branch)은 핸들러가 받는 지금 이름으로 붙인다 —
        // 옛 이름째 붙이면 agent 가 부를 수 없는 도구를 보고, 건너뛰면 기동이 행을 옮긴 뒤에도 그 node 에 붙지 않는다.
        return tools.stream()
                .map(Tool::getToolName)
                .map(name -> RENAMED.getOrDefault(name, name))
                .filter(name -> nativeToolDefaults.isDefaultIn(name, nodeType))
                .distinct()
                .toList();
    }
}
