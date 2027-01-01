package com.daquv.quvi.migration.boot;

import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.repository.TextStoreRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 더 읽지도 쓰지도 않는 text_store 종류의 남은 행을 한 번 지운다. 묶음마다 끝났다는 표시를 따로 남기고, 표시가 선 묶음은 다시
 * 읽지 않는다.
 *
 * <p>왜 기동 보정인가: 이 행들은 계정 삭제·Universe 해체가 찾을 수 없는 키이거나(초안은 draftId) 찾을 코드가 이미 없다.
 * 이름은 문자열로만 둔다 — enum 에서는 걷어냈다.
 *
 * <p>함정: 종류를 더 걷을 때는 기존 묶음에 더하지 말고 새 표시의 묶음을 단다 — 표시가 이미 선 배포에서는 기존 묶음이 다시 돌지
 * 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RetiredTextStoreKindPurge implements ApplicationRunner {

    record Batch(String markerId, List<String> kinds) {}

    static final List<Batch> BATCHES = List.of(
            // 옛 콘솔 agent 대화 기록, 걷어낸 MCP 보고서 저작 도구의 초안, 옛 사람별 SendNotification 장부.
            new Batch("retired-text-store-kinds", List.of("QUVIBOT_HISTORY", "REPORT_MCP_DRAFT", "NOTIFICATION_LEDGER")),
            // 걷어낸 질문 변형의 뜻 판정 기록.
            new Batch("retired-text-store-kinds-2", List.of("VARIANT_MEANING_DECISION")),
            // 걷어낸 Universe 설정 「병합 후 가중치 자동 적용」의 옛 칸 — 옮겨 받던 컬럼도 뺐다.
            new Batch("retired-text-store-kinds-3", List.of("RETRIEVAL_AUTO_APPLY")),
            // 옛 prompt 본문 — v1.10.2 가 main·Branch 의 것을 PROMPT_MAIN·PROMPT_BRANCH 로 옮기고 남은 것은 짝 prompt 가 없다.
            new Batch("retired-text-store-kinds-4", List.of("PROMPT")),
            // 걷어낸 QuviBot 진행 사건(quvi_bot_event)의 본문.
            new Batch("retired-text-store-kinds-5", List.of("BOT_EVENT")));

    private final TextStoreRepository textStoreRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        for (Batch batch : BATCHES) {
            purge(batch);
        }
    }

    private void purge(Batch batch) {
        if (startupCorrections.done(batch.markerId())) {
            return;
        }
        try {
            Integer removed = new TransactionTemplate(transactionManager).execute(s -> {
                int rows = 0;
                for (String kind : batch.kinds()) {
                    rows += textStoreRepository.deleteByEntityType(kind);
                }
                startupCorrections.markDone(batch.markerId());
                return rows;
            });
            log.info("[RetiredTextStoreKind] 걷어낸 종류 {} 의 남은 행 {}개를 지움", batch.kinds(), removed);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 남은 행은 읽는 이가 없을 뿐 해는 없다.
            log.warn("[RetiredTextStoreKind] {} 를 지우지 못함 — 다음 기동이 다시 시도한다: {}", batch.kinds(), e.toString());
        }
    }
}
