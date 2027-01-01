package com.daquv.quvi.migration.boot;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.QuviBotSessionState;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.QuviBotSessionStateRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.QuviBotSessionStore;
import com.daquv.quvi.util.Utf8Text;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * agent session 의 짧은 값 넷(Branch·agent 가 안 Branch·연 사람·Eval Run 횟수)을 text_store(QUVIBOT_SESSION) 칸에서 session 마다의
 * 행으로 한 번 옮기고 옛 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>행의 칸에 이미 값이 있으면 덮지 않는다 — 새 코드가 먼저 쓴 값이다. 읽지 못하는 값은 옛 코드도 없는 것으로 읽었으므로 옮기지 않고
 * 지운다. 컬럼보다 긴 값은 옮기지 않고 옛 칸에 남긴다(손으로 되살릴 수 있게) — 길이는 byte 로 잰다(Oracle·MSSQL 의 VARCHAR 는
 * byte 단위라 글자 수로 재면 INSERT 가 걸려 그 쪽이 기동마다 되돌려진다). 채널 포인터 키({@code mcp:…}·{@code quvibot:…})의 칸은 session 이 아니다 — 그 채널의 기동 보정이 옮긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QuviBotSessionStateTableMigration implements ApplicationRunner {

    static final String MARKER_ID = "quvibot-session-state-table";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String BRANCH_FIELD = "activeBranch";
    static final String AGENT_BRANCH_FIELD = "agentBranch";
    static final String STARTED_BY_FIELD = "startedBy";
    static final String FORMER_RUN_COUNT_FIELD = "testRunCount";

    private static final int AGENT_BRANCH_MAX_BYTES = 255;
    private static final int USER_ID_MAX_BYTES = 100;
    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 sessionId 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";
    private static final TextStoreEntityType TYPE = TextStoreEntityType.QUVIBOT_SESSION;

    private final TextStoreService textStoreService;
    private final QuviBotSessionStateRepository repository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            int moved = migrate();
            log.info("[QuviBotSessionStateTable] agent session 의 값 {}개를 표로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 한 쪽씩 커밋하고, 옮긴 값의 옛 칸은 지워져 다시 읽히지 않는다.
            log.error("[QuviBotSessionStateTable] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    /** 옮긴 값의 수. */
    int migrate() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int moved = 0;
        moved += field(tx, BRANCH_FIELD, raw -> false, QuviBotSessionStateTableMigration::longOf,
                QuviBotSessionState::getVersionId, QuviBotSessionState::setVersionId);
        moved += field(tx, AGENT_BRANCH_FIELD, raw -> Utf8Text.exceedsBytes(raw, AGENT_BRANCH_MAX_BYTES),
                QuviBotSessionStateTableMigration::textOf,
                QuviBotSessionState::getAgentBranch, QuviBotSessionState::setAgentBranch);
        moved += field(tx, STARTED_BY_FIELD, raw -> Utf8Text.exceedsBytes(raw, USER_ID_MAX_BYTES),
                QuviBotSessionStateTableMigration::textOf,
                QuviBotSessionState::getStartedBy, QuviBotSessionState::setStartedBy);
        moved += field(tx, FORMER_RUN_COUNT_FIELD, raw -> false, QuviBotSessionStateTableMigration::countOf,
                QuviBotSessionState::getEvalRunCount, QuviBotSessionState::setEvalRunCount);
        tx.executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        return moved;
    }

    private <T> int field(TransactionTemplate tx, String field, Predicate<String> tooLong, Function<String, T> parse,
                          Function<QuviBotSessionState, T> get, BiConsumer<QuviBotSessionState, T> set) {
        int moved = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> ids = textStoreService.listEntityIdsWithField(TYPE, field, after, PAGE);
            if (ids.isEmpty()) {
                return moved;
            }
            Integer n = tx.execute(s -> movePage(ids, field, tooLong, parse, get, set));
            moved += n == null ? 0 : n;
            after = ids.get(ids.size() - 1);
        }
    }

    private <T> int movePage(List<String> ids, String field, Predicate<String> tooLong, Function<String, T> parse,
                             Function<QuviBotSessionState, T> get, BiConsumer<QuviBotSessionState, T> set) {
        List<String> sessionIds = ids.stream().filter(id -> !QuviBotSessionStore.isChannelPointerKey(id)).toList();
        Map<String, String> values = textStoreService.readBatch(TYPE, sessionIds, field);
        int moved = 0;
        for (String sessionId : sessionIds) {
            String raw = values.get(sessionId);
            if (raw != null && tooLong.test(raw)) {
                log.warn("[QuviBotSessionStateTable] {}/{} 가 컬럼보다 길어 옮기지 못함 — 옛 칸을 남긴다", sessionId, field);
                continue;
            }
            T value = parse.apply(raw);
            if (value != null) {
                QuviBotSessionState row = repository.findById(sessionId)
                        .orElseGet(() -> QuviBotSessionState.builder().sessionId(sessionId).build());
                if (get.apply(row) == null) {
                    set.accept(row, value);
                    repository.save(row);
                    moved++;
                }
            }
            textStoreService.deleteByField(TYPE, sessionId, field);
        }
        return moved;
    }

    private static String textOf(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }

    private static Long longOf(String raw) {
        try {
            return raw == null || raw.isBlank() ? null : Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer countOf(String raw) {
        try {
            return raw == null || raw.isBlank() ? null : Integer.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
