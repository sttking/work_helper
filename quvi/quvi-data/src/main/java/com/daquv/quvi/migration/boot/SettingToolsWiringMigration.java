package com.daquv.quvi.migration.boot;

import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.agent.NodeConfigResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 옛 설정 도구(GetSettings·EditSettings)에서 갈라진 쌍을, 그 옛 도구를 이름만 바꿔 이어받은 ReadResources·EditResources 가 붙은
 * node 에 한 번 붙인다 — 그 Universe 의 version 전부(active main·Branch·지난 main)에. 다 붙이면 끝났다는 표시를 남긴다.
 *
 * <p>왜: 갈라진 도구를 붙이는 seed {@code splitFrom} 은 옛 이름이 배선에 남은 node 만 본다. 그것이 생기기 전에 옛 이름을
 * ReadResources·EditResources 로 옮긴 배포의 node 에는 QuFeed·Pipelines·Prospector·Starter Questions 쌍이 영영 붙지 않아,
 * agent 가 그 화면을 읽지도 바꾸지도 못한다. 지난 main 에도 쓰는 것은 되돌리기가 그 version 의 배선을 그대로 옮겨 오기 때문이다.
 *
 * <p>함정: 한 번만 돈다 — 매 기동 붙이면 운영자가 뗀 쌍이 기동마다 돌아온다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SettingToolsWiringMigration implements ApplicationRunner {

    static final String MARKER_ID = "setting-tools-split-wiring";

    private final UniverseRepository universeRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final NodeConfigRepository nodeConfigRepository;
    private final NodeConfigResolver nodeConfigResolver;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        boolean failed = false;
        int nodes = 0;
        for (Long universeId : Universe.writableIds(universeRepository.findAll())) {
            try {
                Integer attached = tx.execute(s -> attach(universeId));
                if (attached != null && attached > 0) {
                    nodes += attached;
                    // 커밋 뒤에 비운다 — active main 은 그대로라 캐시 key 가 같다.
                    nodeConfigResolver.evictCache(universeId);
                }
            } catch (RuntimeException e) {
                // 표시를 남기지 않는다 — 다음 기동이 다시 붙인다. 붙인 Universe 는 이미 붙어 있어 더 붙지 않는다.
                failed = true;
                log.error("[SettingToolsWiring] universeId={} 갈라진 설정 도구를 붙이지 못함 — 다음 기동이 다시 붙인다",
                        universeId, e);
            }
        }
        if (failed) {
            return;
        }
        tx.executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        if (nodes > 0) {
            log.info("[SettingToolsWiring] node {}개에 옛 설정 도구에서 갈라진 쌍을 붙임", nodes);
        }
    }

    /** @return 고친 node 수. 트랜잭션은 호출자가 연다 */
    int attach(Long universeId) {
        Map<String, List<String>> parts = partsBySuccessor();
        int changed = 0;
        for (LayerVersion version : layerVersionRepository.findByUniverseIdOrderByVersionDesc(universeId)) {
            for (NodeConfig nc : nodeConfigRepository.findByVersionId(version.getVersionId())) {
                List<String> linked = nc.getToolNameList();
                Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                seen.addAll(linked);
                List<String> next = new ArrayList<>();
                for (String name : linked) {
                    next.add(name);
                    for (String part : parts.getOrDefault(name, List.of())) {
                        if (seen.add(part)) next.add(part);
                    }
                }
                if (next.size() != linked.size()) {
                    nc.setToolNameList(next);
                    nodeConfigRepository.save(nc);
                    changed++;
                }
            }
        }
        return changed;
    }

    // 옛 이름이 아직 배선에 있는 node 는 보지 않는다 — 그 node 는 SeedLoader 가 옛 이름을 옮길 때 splitFrom 으로 붙인다.
    private static Map<String, List<String>> partsBySuccessor() {
        Map<String, List<String>> split = SeedManifest.readSeededSplitTools();
        Map<String, List<String>> bySuccessor = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        bySuccessor.put(SettingBundle.RESOURCES.read().wire(),
                split.getOrDefault(SettingBundle.FORMER_READ, List.of()));
        bySuccessor.put(SettingBundle.RESOURCES.edit().wire(),
                split.getOrDefault(SettingBundle.FORMER_EDIT, List.of()));
        return bySuccessor;
    }
}
