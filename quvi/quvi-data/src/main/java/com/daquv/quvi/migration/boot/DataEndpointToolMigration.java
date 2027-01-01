package com.daquv.quvi.migration.boot;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.DataEndpointToolName;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DataEndpointToolNameRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointService;
import com.daquv.quvi.util.Utf8Text;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Data Endpoint 도구의 값을 한 번 옮긴다 — 도구 설명을 text_store(REPORT_MCP_QUERY, "toolDescription") 칸에서 그 Saved SQL 행의
 * 컬럼으로 옮기고 칸을 지우며, 도구 이름마다 선점 행({@code quvi_data_endpoint_tool_name})을 세운다. 다 하면 끝 표시를 남긴다.
 * 컬럼에 이미 설명이 있으면 덮지 않고, 컬럼보다 긴 설명은 옮기지 않고 칸에 남긴다.
 *
 * <p>같은 사람 안에서 이미 겹친 이름은 먼저 만든 endpoint 가 갖는다 — 그 이름으로 부르면 늘 그쪽이 돌았다. 뒤의 것은 등록이 했을
 * 것처럼 {@code -2}, {@code -3}, … 을 붙인 이름으로 바뀌어 선다. 겹침 때문에 이전이 멈추지 않는다.
 *
 * <p>함정: {@link DataEndpointColumnsMigration} 뒤에 돌아야 한다 — 그것이 옛 칸에서 세우는 도구 이름의 선점은 이 보정만 세운다. 그
 * 보정이 끝나지 않은 기동은 건너뛴다.
 */
@Slf4j
@Component
@Order(71)
@RequiredArgsConstructor
public class DataEndpointToolMigration implements ApplicationRunner {

    static final String MARKER_ID = "data-endpoint-tool";
    private static final TextStoreEntityType TYPE = TextStoreEntityType.REPORT_MCP_QUERY;
    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String DESCRIPTION_FIELD = "toolDescription";
    // tool_description 의 폭 — Oracle 은 byte 로 잰다. 등록은 이보다 짧게 받지만 옛 칸은 그 검사를 지났다고 믿지 않는다.
    private static final int DESCRIPTION_BYTES = 4000;
    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 endpointId 보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";

    private final TextStoreService textStoreService;
    private final SavedSqlRepository savedSqlRepository;
    private final DataEndpointToolNameRepository toolNameRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        if (!startupCorrections.done(DataEndpointColumnsMigration.MARKER_ID)) {
            log.warn("[DataEndpointTool] Data Endpoint 의 옛 칸이 아직 행으로 옮겨지지 않아 다음 기동으로 미룬다");
            return;
        }
        try {
            int renamed = migrate();
            log.info("[DataEndpointTool] 도구 설명을 Saved SQL 행으로 옮기고 도구 이름을 선점함 — 겹쳐서 바꾼 이름 {}개", renamed);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 옮긴 설명과 세운 선점은 다시 하지 않는다.
            log.error("[DataEndpointTool] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    /** 겹쳐서 바꾼 이름 수. */
    int migrate() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> ids = textStoreService.listEntityIdsWithField(TYPE, DESCRIPTION_FIELD, after, PAGE);
            if (ids.isEmpty()) {
                break;
            }
            tx.executeWithoutResult(s -> moveDescriptions(ids));
            after = ids.get(ids.size() - 1);
        }
        int renamed = 0;
        for (String owner : savedSqlRepository.findToolOwners()) {
            Integer n = tx.execute(s -> claimNames(owner));
            renamed += n == null ? 0 : n;
        }
        tx.executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        return renamed;
    }

    // 도구에서 내린 endpoint 나 지워진 endpoint 의 칸도 지운다 — 읽는 쪽이 더는 없다.
    private void moveDescriptions(List<String> endpointIds) {
        Map<String, String> descriptions = textStoreService.readBatch(TYPE, endpointIds, DESCRIPTION_FIELD);
        for (String endpointId : endpointIds) {
            String description = descriptions.get(endpointId);
            if (description != null && Utf8Text.exceedsBytes(description, DESCRIPTION_BYTES)) {
                log.warn("[DataEndpointTool] 도구 설명이 {} byte 칸보다 길어 옮기지 않고 옛 칸에 남긴다 (endpointId={})",
                        DESCRIPTION_BYTES, endpointId);
                continue;
            }
            if (description != null && !description.isBlank()) {
                savedSqlRepository.setEndpointToolDescriptionIfAbsent(endpointId, description);
            }
            textStoreService.deleteByField(TYPE, endpointId, DESCRIPTION_FIELD);
        }
    }

    private int claimNames(String owner) {
        List<SavedSql> rows = savedSqlRepository.findByUserIdAndEndpointIdIsNotNullOrderByCreatedAtAscBookmarkIdAsc(owner);
        Map<String, Long> holderByName = new HashMap<>();
        for (DataEndpointToolName claim : toolNameRepository.findByUserId(owner)) {
            holderByName.put(claim.getToolName(), claim.getBookmarkId());
        }
        // 뒤의 것에 붙일 이름은 아직 선점하지 않은 다른 endpoint 의 이름과도 겹치지 않아야 한다.
        Set<String> taken = new HashSet<>(holderByName.keySet());
        rows.stream().map(SavedSql::getToolName).filter(name -> name != null).forEach(taken::add);
        int renamed = 0;
        for (SavedSql row : rows) {
            String name = row.getToolName();
            if (name == null || row.getBookmarkId().equals(holderByName.get(name))) {
                continue;
            }
            if (holderByName.containsKey(name)) {
                String free = McpDataEndpointService.freeToolName(name, taken);
                log.warn("[DataEndpointTool] 같은 사람의 도구 이름이 겹쳐 뒤에 만든 쪽의 이름을 바꾼다 — {} → {} (endpointId={})",
                        name, free, row.getEndpointId());
                savedSqlRepository.setEndpointTool(row.getEndpointId(), free, row.getToolTitle(),
                        row.getToolDescription());
                name = free;
                taken.add(free);
                renamed++;
            }
            toolNameRepository.insert(owner, name, row.getBookmarkId());
            holderByName.put(name, row.getBookmarkId());
        }
        return renamed;
    }
}
