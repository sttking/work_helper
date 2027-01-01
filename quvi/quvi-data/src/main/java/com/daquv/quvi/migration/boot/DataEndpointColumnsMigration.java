package com.daquv.quvi.migration.boot;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.universe.UniverseService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Data Endpoint 의 짧은 값을 text_store(REPORT_MCP_QUERY) 칸에서 그 endpoint 의 Saved SQL 행 컬럼으로 한 번 옮기고, 소유자 색인 칸
 * ({@code owner:<userId>})을 지운다. 질문 칸은 그대로 쓴다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>SQL 을 제 칸에 들던 endpoint(endpoint 가 저장 SQL 을 쓰기 전에 만든 것)는 그 SQL 로 저장 SQL 행을 만든다 — 그 행이 곧 그 endpoint 다. Universe 는 SQL 이 돈
 * 소스의 것, 소스가 없으면 소유자가 지금 선 것이다. 옮긴 뒤로는 다른 endpoint 처럼 그 Universe 에 서 있을 때만 돈다.
 *
 * <p>옮길 수 없는 칸은 지운다 — 옛 코드도 그것을 부를 수 없었다: 소유자 없는 칸(아무에게도 내주지 않았다), 가리키던 저장 SQL 을 잃은
 * 칸(SQL 이 없다), SQL 도 Universe 도 없는 옛 칸. 지운 계정의 칸도 지운다 — 계정 삭제는 옛 칸을 읽지 않으므로 보정 전에 지운 계정의
 * 칸이 여기 오고, 옮기면 지운 계정의 endpoint 가 되살아난다. 옮긴 칸의 옛 짧은 값은 지우지 않는다 — endpoint 를 지울 때 함께 지워진다.
 */
@Slf4j
@Component
@Order(70)
@RequiredArgsConstructor
public class DataEndpointColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "data-endpoint-columns";
    private static final TextStoreEntityType TYPE = TextStoreEntityType.REPORT_MCP_QUERY;
    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String OWNER_FIELD = "owner";
    static final String QUESTION_FIELD = "question";
    static final String SQL_FIELD = "sql";
    static final String SOURCE_FIELD = "universeSourceId";
    static final String CREATED_FIELD = "createdAt";
    static final String UPDATED_FIELD = "updatedAt";
    static final String BOOKMARK_FIELD = "bookmarkId";
    static final String TOOL_NAME_FIELD = "toolName";
    static final String TOOL_TITLE_FIELD = "toolTitle";
    static final String WRITE_STATE_FIELD = "writeState";
    static final String WRITE_SINCE_FIELD = "writeStateSince";
    static final String APPROVED_BY_FIELD = "approvedBy";
    static final String APPROVED_AT_FIELD = "approvedAt";
    static final String INDEX_PREFIX = "owner:";
    static final String INDEX_FIELD = "queries";
    private static final List<String> FIELDS = List.of(OWNER_FIELD, QUESTION_FIELD, SQL_FIELD, SOURCE_FIELD,
            CREATED_FIELD, UPDATED_FIELD, BOOKMARK_FIELD, TOOL_NAME_FIELD, TOOL_TITLE_FIELD, WRITE_STATE_FIELD,
            WRITE_SINCE_FIELD, APPROVED_BY_FIELD, APPROVED_AT_FIELD);

    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 endpointId 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";

    private final TextStoreService textStoreService;
    private final SavedSqlRepository savedSqlRepository;
    private final SavedSqlBindingService savedSqlBindingService;
    private final UniverseService universeService;
    private final SettingService settingService;
    private final UserRepository userRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            int moved = migrate();
            log.info("[DataEndpointColumns] Data Endpoint {}개를 Saved SQL 행으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 한 쪽씩 커밋하고, 옮긴 endpoint 는 다시 옮기지 않는다.
            log.error("[DataEndpointColumns] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    /** 옮긴 endpoint 수. */
    int migrate() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int moved = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> ids = textStoreService.listEntityIdsWithField(TYPE, OWNER_FIELD, after, PAGE);
            if (ids.isEmpty()) {
                break;
            }
            Integer page = tx.execute(s -> movePage(ids));
            moved += page == null ? 0 : page;
            after = ids.get(ids.size() - 1);
        }
        tx.executeWithoutResult(s -> {
            textStoreService.deleteByEntityIdPrefix(TYPE, INDEX_PREFIX);
            startupCorrections.markDone(MARKER_ID);
        });
        return moved;
    }

    private int movePage(List<String> endpointIds) {
        Map<String, Map<String, String>> fieldsById = textStoreService.readBatchMultiField(TYPE, endpointIds, FIELDS);
        int moved = 0;
        for (String endpointId : endpointIds) {
            if (savedSqlRepository.findByEndpointId(endpointId).isPresent()) {
                continue;
            }
            Map<String, String> fields = fieldsById.getOrDefault(endpointId, Map.of());
            String owner = fields.get(OWNER_FIELD);
            if (owner == null || owner.isBlank()) {
                drop(endpointId, "소유자가 없다");
                continue;
            }
            if (userRepository.findLive(owner).filter(u -> u.getUserId().equals(owner)).isEmpty()) {
                drop(endpointId, "소유자 계정이 지워졌다");
                continue;
            }
            if (!adopt(endpointId, owner, fields)) {
                continue;
            }
            LocalDateTime updated = timeOf(fields.get(UPDATED_FIELD));
            if (updated != null) {
                savedSqlRepository.touchEndpoint(endpointId, updated);
            }
            String toolName = fields.get(TOOL_NAME_FIELD);
            if (toolName != null && !toolName.isBlank()) {
                // 설명은 DataEndpointToolMigration 이 옛 칸에서 채운다.
                savedSqlRepository.setEndpointTool(endpointId, toolName, fields.get(TOOL_TITLE_FIELD), null);
            }
            String writeState = fields.get(WRITE_STATE_FIELD);
            if (writeState != null && !writeState.isBlank()) {
                savedSqlRepository.setEndpointWrite(endpointId, writeState, timeOf(fields.get(WRITE_SINCE_FIELD)),
                        fields.get(APPROVED_BY_FIELD), timeOf(fields.get(APPROVED_AT_FIELD)));
            }
            moved++;
        }
        return moved;
    }

    // endpoint 의 Saved SQL 행에 endpointId 를 세운다 — 옛 endpoint 면 그 행을 만든다. 세우지 못하면 칸을 지우고 false.
    private boolean adopt(String endpointId, String owner, Map<String, String> fields) {
        Long bookmarkId = longOf(fields.get(BOOKMARK_FIELD));
        if (bookmarkId != null) {
            boolean own = savedSqlRepository.findByBookmarkIdAndUserId(bookmarkId, owner)
                    .filter(row -> row.resolveSource() == SavedSqlSource.ENDPOINT && row.getEndpointId() == null)
                    .isPresent();
            if (!own) {
                drop(endpointId, "가리키던 저장 SQL 이 없다");
                return false;
            }
            savedSqlRepository.assignEndpointId(bookmarkId, endpointId);
            return true;
        }
        String sql = fields.get(SQL_FIELD);
        Long sourceId = longOf(fields.get(SOURCE_FIELD));
        Long universeId = sourceId != null ? universeService.universeIdOfBinding(sourceId) : null;
        if (universeId == null) {
            universeId = settingService.universeIdOf(owner);
        }
        if (sql == null || sql.isBlank() || universeId == null) {
            drop(endpointId, "SQL 이나 Universe 가 없다");
            return false;
        }
        savedSqlBindingService.adoptLegacyEndpointSql(owner, universeId, sourceId, fields.get(QUESTION_FIELD), sql,
                endpointId, timeOf(fields.get(CREATED_FIELD)));
        return true;
    }

    private void drop(String endpointId, String why) {
        log.warn("[DataEndpointColumns] 옮길 수 없는 Data Endpoint 칸을 지운다 — {} (endpointId={})", why, endpointId);
        textStoreService.deleteByEntity(TYPE, endpointId);
    }

    private static Long longOf(String raw) {
        try {
            return raw == null || raw.isBlank() ? null : Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // 옛 칸은 epoch millis 로 적었다.
    private static LocalDateTime timeOf(String epochMillis) {
        Long millis = longOf(epochMillis);
        return millis == null ? null : LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault());
    }
}
