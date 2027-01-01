package com.daquv.quvi.migration.boot;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.Generation;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.GenerationRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.Utf8Text;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * LLM 호출에 실은 tool choice 를 text_store(GENERATION) 칸에서 그 호출 행의 컬럼으로 한 번 옮기고 옛 칸을 지운다. 한 쪽씩
 * 커밋한다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>컬럼에 이미 값이 있는 행은 덮지 않는다. 주인 행이 없는 값은 옮기지 않고 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GenerationInputColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "generation-input-columns";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 값이라 바꾸지 않는다.
    static final String TOOL_CHOICE_FIELD = "toolChoice";

    private static final TextStoreEntityType TYPE = TextStoreEntityType.GENERATION;
    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 generation id 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";

    private final TextStoreService textStoreService;
    private final TextStoreRepository textStoreRepository;
    private final StartupCorrections startupCorrections;
    private final GenerationRepository generationRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            int moved = migrate();
            log.info("[GenerationInputColumns] LLM 호출의 tool choice {}개를 호출 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 옮긴 쪽은 옛 칸이 지워졌고, 비어 있는 컬럼만 채우므로 다시 돌아도 같다.
            log.error("[GenerationInputColumns] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    int migrate() {
        int moved = move(TOOL_CHOICE_FIELD, this::fillToolChoice);
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        return moved;
    }

    private int move(String field, BiFunction<String, String, Integer> fill) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int moved = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> ids = textStoreService.listEntityIdsWithField(TYPE, field, after, PAGE);
            if (ids.isEmpty()) {
                return moved;
            }
            Integer page = tx.execute(s -> {
                int n = 0;
                for (Map.Entry<String, String> e : textStoreService.readBatch(TYPE, ids, field).entrySet()) {
                    if (e.getValue() != null && !e.getValue().isEmpty()) {
                        n += fill.apply(e.getKey(), e.getValue());
                    }
                }
                textStoreRepository.deleteByEntityTypeAndEntityIdInAndFieldName(TYPE.code(), ids, field);
                return n;
            });
            moved += page == null ? 0 : page;
            after = ids.get(ids.size() - 1);
        }
    }

    private int fillToolChoice(String generationId, String raw) {
        return generationRepository.fillToolChoice(generationId,
                Utf8Text.truncateToBytes(raw, Generation.TOOL_CHOICE_MAX_BYTES));
    }
}
