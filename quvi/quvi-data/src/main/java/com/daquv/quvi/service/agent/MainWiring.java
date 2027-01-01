package com.daquv.quvi.service.agent;

import com.daquv.quvi.agent.common.tool.NodeToolHandlers;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.tool.StandingTools;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * 어느 Universe 의 main 에서든 agent 의 node 가 싣는 도구 — 링크된 것과 함께 서는 것. 사람의 역할로 좁히기 전이다.
 */
@Service
@RequiredArgsConstructor
public class MainWiring {

    private final LayerVersionRepository layerVersionRepository;
    private final NodeConfigRepository nodeConfigRepository;
    private final NativeToolDefaults nativeToolDefaults;

    /** 대소문자를 가리지 않는다. */
    @Transactional(readOnly = true)
    public Predicate<String> carriedOnAnyMain() {
        Set<String> carried = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        // Universe 마다 묻지 않는다 — Universe 가 많은 배포에서 질의 수가 그 두 배가 되어 목록이 그만큼 늦게 온다.
        List<Long> mains = layerVersionRepository
                .findByBranchNameAndStatus(LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE).stream()
                .map(LayerVersion::getVersionId).toList();
        Set<Long> withBot = new HashSet<>();
        List<String> active = NodeToolHandlers.of(NodeType.QUVI_BOT).stream().map(ToolName::wire).toList();
        for (int i = 0; i < mains.size(); i += TextStoreService.IN_CHUNK) {
            for (NodeConfig bot : nodeConfigRepository.findByVersionIdInAndNodeType(
                    mains.subList(i, Math.min(i + TextStoreService.IN_CHUNK, mains.size())), NodeType.QUVI_BOT)) {
                withBot.add(bot.getVersionId());
                // 필수 도구는 배선에 없어도 실행이 싣는다 — 저장된 배선만 세면 내는 도구를 "아무에게도 나가지 않음" 으로 그린다.
                carried.addAll(nativeToolDefaults.withRequired(NodeType.QUVI_BOT, bot.getToolNameList(), active));
            }
        }
        // 행이 없는 main 은 처음 읽힐 때 제품 기본 배선으로 채워진다 — 그때 받을 것을 지금 받는 것으로 본다.
        boolean seedsDefaults = mains.stream().anyMatch(id -> !withBot.contains(id));
        carried.addAll(StandingTools.standingWith(Set.copyOf(carried), name -> true));
        return name -> carried.contains(name)
                || (seedsDefaults && nativeToolDefaults.isDefaultIn(name, NodeType.QUVI_BOT));
    }
}
