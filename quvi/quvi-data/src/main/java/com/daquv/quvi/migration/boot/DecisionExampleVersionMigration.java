package com.daquv.quvi.migration.boot;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.DecisionExample;
import com.daquv.quvi.entity.DecisionExampleVersion;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.repository.DecisionExampleRepository;
import com.daquv.quvi.repository.DecisionExampleVersionRepository;
import com.daquv.quvi.repository.LayerVersionRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Universe 에 있던 Training Example 을 그 Universe 에 지금 있는 main 과 열려 있는 Branch 가 쓰게 한 번 건다. 예제가 Version 의 값이
 * 되기 전에는 한 Universe 의 모든 Version 이 같은 예제를 보았으므로, 그 모양 그대로 옮긴다. 옮기면 끝 표시를 남기고 그 뒤 기동은
 * 아무것도 읽지 않는다. 이미 지나간 Version(병합·닫힘)은 이력이라 걸지 않는다.
 *
 * <p>계약: 한 Version 이 이미 같은 identity 의 예제를 쓰면 건너뛴다 — 새 코드가 이 변환보다 먼저 쓴 것이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DecisionExampleVersionMigration implements ApplicationRunner {

    static final String MARKER_ID = "decision-example-to-version-axis";
    private static final Set<LayerVersionStatus> LIVE = EnumSet.of(LayerVersionStatus.ACTIVE, LayerVersionStatus.PR_OPEN);

    private final StartupCorrections startupCorrections;
    private final DecisionExampleRepository exampleRepository;
    private final DecisionExampleVersionRepository linkRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer linked = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[DecisionExampleVersion] Training Example {}건을 Version 에 걸었다", linked);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 Version 이 쓰는 예제가 없어 학습이 시작되지 않는다
            log.error("[DecisionExampleVersion] 걸지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 건 것과 끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int linked = 0;
        // 코드가 걷은 node 이름은 null 로 읽힌다 — 그 행 하나가 던지면 이 변환이 끝나지 않으므로 건너뛴다
        List<DecisionExample> all = exampleRepository.findAll().stream().filter(e -> e.getNodeType() != null).toList();
        for (Long universeId : all.stream().map(DecisionExample::getUniverseId).collect(Collectors.toCollection(LinkedHashSet::new))) {
            List<LayerVersion> live = layerVersionRepository.findByUniverseIdOrderByVersionDesc(universeId).stream()
                    .filter(v -> LIVE.contains(v.getStatus())).toList();
            for (LayerVersion version : live) {
                Set<String> have = new HashSet<>();
                linkRepository.findByVersionId(version.getVersionId()).forEach(l -> have.add(l.getIdentity()));
                for (DecisionExample e : all) {
                    if (!universeId.equals(e.getUniverseId())) {
                        continue;
                    }
                    String identity = identityOf(e);
                    if (have.add(identity)) {
                        linkRepository.save(DecisionExampleVersion.builder().universeId(universeId)
                                .versionId(version.getVersionId()).exampleId(e.getId()).identity(identity).build());
                        linked++;
                    }
                }
            }
        }
        startupCorrections.markDone(MARKER_ID);
        return linked;
    }

    // 가져온 예제는 그 곳과 대상 이름으로, 손으로 넣은 예제는 자기 id 로 정한다 — 새 코드가 새로 거는 예제와 같은 규칙이다
    static String identityOf(DecisionExample e) {
        return e.getSourceWorkflowId() != null
                ? e.getNodeType().name() + "|" + e.getSourceWorkflowId() + "|" + e.getItemName()
                : e.getNodeType().name() + "|manual:" + e.getId();
    }
}
