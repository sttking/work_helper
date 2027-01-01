package com.daquv.quvi.migration.boot;

import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.UniverseConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 범위 설정의 Respondent f-string 칸은 읽는 node 가 없어 옮기지 않고 비우기만 한다 — 범위 하나가 트랜잭션 하나다.
 * 칸이 빈 범위는 건너뛰므로 매 기동 돌아도 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NodeSwitchSettingMigration implements ApplicationRunner {

    private final UniverseConfigRepository universeConfigRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        for (UniverseConfig row : universeConfigRepository.findAll()) {
            if (!isPending(row)) {
                continue;
            }
            try {
                tx.executeWithoutResult(status -> migrate(row.getUniverseId()));
            } catch (RuntimeException e) {
                // 칸이 남으니 다음 기동이 다시 시도한다.
                log.warn("[NodeSwitchSetting] universeId={} 비우지 못함", row.getUniverseId(), e);
            }
        }
    }

    public boolean isPending(Long universeId) {
        return universeConfigRepository.findById(universeId).map(NodeSwitchSettingMigration::isPending).orElse(false);
    }

    private static boolean isPending(UniverseConfig row) {
        return row.getRespondentFstringEnabled() != null;
    }

    /** 트랜잭션은 호출자가 연다. */
    public void migrate(Long universeId) {
        UniverseConfig row = universeConfigRepository.findById(universeId).orElse(null);
        if (row == null) {
            return;
        }
        row.setRespondentFstringEnabled(null);
        universeConfigRepository.save(row);
        log.info("[NodeSwitchSetting] migrated universeId={}", universeId);
    }
}
