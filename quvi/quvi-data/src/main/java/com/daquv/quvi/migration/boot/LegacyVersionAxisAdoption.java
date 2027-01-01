package com.daquv.quvi.migration.boot;

import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.service.sl.branch.MainVersionCreated;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * 기동 이관이 자리가 없어 건너뛴 Universe 의 옛 값(Eval Case·version 이 빈 run·Code Mapping·Document Query·범위 설정의 node 스위치·LLM·채점
 * 설정)을, 그 Universe 에 main 이 생기는 자리에서 편다. 이것이 없으면 그 값은 다음 재기동까지 어느 version 으로도 읽히지 않는다.
 *
 * <p>이관마다 트랜잭션 하나다(기동과 같은 단위) — 하나가 실패해도 나머지는 펴지고, 실패한 것은 다음 기동이 다시 시도한다.
 * 펼 것이 없으면 이관마다 존재 질의 하나로 끝난다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LegacyVersionAxisAdoption {

    private final EvalCaseRepository evalCaseRepository;
    private final EvalRunRepository evalRunRepository;
    private final CodeMappingRepository codeMappingRepository;
    private final DocumentQueryRepository documentQueryRepository;
    private final EvalCaseVersionAxisMigration evalCaseMigration;
    private final EvalRunVersionAxisMigration evalRunMigration;
    private final CodeMappingVersionAxisMigration codeMappingMigration;
    private final DocumentQueryVersionAxisMigration documentQueryMigration;
    private final NodeSwitchSettingMigration nodeSwitchSettingMigration;
    private final VersionSettingService versionSettingService;
    private final PlatformTransactionManager transactionManager;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMainVersionCreated(MainVersionCreated event) {
        Long universeId = event.universeId();
        // AFTER_COMMIT 에는 끝난 트랜잭션의 자원이 아직 묶여 있다 — REQUIRES_NEW 가 아니면 그 트랜잭션에 얹혀 커밋되지 않는다.
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        adopt(tx, "Code Mapping", universeId,
                codeMappingRepository::existsByUniverseIdAndVersionIdIsNull, codeMappingMigration::migrateUniverse);
        adopt(tx, "Eval Case", universeId,
                evalCaseRepository::existsByUniverseIdAndVersionIdIsNull, evalCaseMigration::migrate);
        // Eval Case 다음이다 — 결과를 붙인 commit 의 Eval Case 로 다시 잇는다.
        adopt(tx, "Eval Run", universeId,
                evalRunRepository::existsByUniverseIdAndVersionIdIsNull, evalRunMigration::migrate);
        adopt(tx, "Document Query", universeId,
                documentQueryRepository::existsByUniverseIdAndVersionIdIsNull, documentQueryMigration::migrateUniverse);
        adopt(tx, "node 스위치", universeId,
                nodeSwitchSettingMigration::isPending, nodeSwitchSettingMigration::migrate);
        adopt(tx, "범위 설정", universeId,
                versionSettingService::hasLegacy, versionSettingService::migrateLegacy);
    }

    private void adopt(TransactionTemplate tx, String what, Long universeId, Predicate<Long> pending, Consumer<Long> migrate) {
        try {
            tx.executeWithoutResult(status -> {
                if (pending.test(universeId)) {
                    log.info("[VersionAxisAdoption] main 이 생긴 Universe 의 옛 {} 를 편다: universeId={}", what, universeId);
                    migrate.accept(universeId);
                }
            });
        } catch (RuntimeException e) {
            // main 생성은 이미 커밋됐다 — 던지면 성공한 생성이 화면에 실패로 뜬다.
            log.error("[VersionAxisAdoption] 옛 {} 를 펴지 못함 — 다음 기동이 다시 시도한다: universeId={}", what, universeId, e);
        }
    }
}
