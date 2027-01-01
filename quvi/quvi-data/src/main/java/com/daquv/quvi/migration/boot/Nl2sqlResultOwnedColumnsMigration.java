package com.daquv.quvi.migration.boot;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * NL2SQL 결과의 봉인 표시 셋(at-rest 암호화, 일반 사용자용, 운영자 화면용)을 text_store(NL2SQL_RESULT) 칸에서 그 결과 행의 컬럼으로
 * 한 번 옮기고 옛 칸을 지운다. 칸마다 한 쪽씩 커밋한다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>옛 칸은 값이 {@code "1"} 일 때만 표시였다. 표시는 올리기만 하므로 컬럼에 이미 선 표시와 겹쳐도 같다. 주인 행이 없는 칸은 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Nl2sqlResultOwnedColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "nl2sql-result-owned-columns";

    // 옛 text_store 칸의 fieldName 과 표시 값 — 배포에 저장된 값이라 바꾸지 않는다.
    public static final String SEALED_FIELD = "sealed";
    public static final String SEALED_USERS_FIELD = "sealedUsers";
    public static final String SEALED_OPERATORS_FIELD = "sealedOperators";
    static final String MARK = "1";

    private static final TextStoreEntityType TYPE = TextStoreEntityType.NL2SQL_RESULT;
    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 workflowId 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";

    private final TextStoreService textStoreService;
    private final TextStoreRepository textStoreRepository;
    private final StartupCorrections startupCorrections;
    private final Nl2sqlResultRepository nl2sqlResultRepository;
    private final PlatformTransactionManager transactionManager;

    // 끝 표시는 서면 지워지지 않는다 — 한 번 본 뒤에는 다시 묻지 않는다.
    private volatile boolean markerSeen;

    /**
     * 이 turn 의 봉인 표시가 아직 옛 칸에만 있을 수 있는가 — 끝 표시가 서기 전이고 옛 칸이 있을 때다. 읽는 쪽은 이때 컬럼의 빈 값을
     * "봉인 안 됨" 으로 읽지 말아야 한다 — 그렇게 읽으면 가릴 값이 원본으로 나간다. 변환이 실패한 기동, 웹 서버가 뜬 뒤 변환이
     * 끝나기까지의 구간이 여기 든다.
     */
    public boolean markedInOldPlace(String workflowId, String oldField) {
        if (markerSeen) {
            return false;
        }
        if (startupCorrections.done(MARKER_ID)) {
            markerSeen = true;
            return false;
        }
        return MARK.equals(textStoreService.read(TYPE, workflowId, oldField));
    }

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            int moved = migrate();
            log.info("[Nl2sqlResultOwnedColumns] NL2SQL 결과의 봉인 표시 {}개를 결과 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 옮긴 쪽은 옛 칸이 지워졌고, 표시는 올리기만 하므로 다시 돌아도 같다.
            // 그동안 읽는 쪽은 옛 칸도 본다(markedInOldPlace).
            log.error("[Nl2sqlResultOwnedColumns] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    int migrate() {
        int moved = move(SEALED_FIELD, nl2sqlResultRepository::markSealed);
        moved += move(SEALED_USERS_FIELD, nl2sqlResultRepository::markSealedForUsers);
        moved += move(SEALED_OPERATORS_FIELD, nl2sqlResultRepository::markSealedForOperators);
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        return moved;
    }

    private int move(String field, Function<String, Integer> mark) {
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
                    if (MARK.equals(e.getValue())) {
                        n += mark.apply(e.getKey());
                    }
                }
                textStoreRepository.deleteByEntityTypeAndEntityIdInAndFieldName(TYPE.code(), ids, field);
                return n;
            });
            moved += page == null ? 0 : page;
            after = ids.get(ids.size() - 1);
        }
    }
}
