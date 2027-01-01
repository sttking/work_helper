package com.daquv.quvi.migration.boot;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.McpEventSubscriptionRowRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * MCP Event 구독마다 {@code quvi_mcp_event_subscription} 행을 한 번 세운다 — 옛 본문(text_store MCP_EVENT_SUB, "body")의 기한·
 * 마지막으로 받아 간 때·마지막 확인을 그 행으로 옮기고 본문에서 지운다. 다 하면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 * 행이 이미 선 구독은 새 코드가 쓴 것이라 본문도 건드리지 않는다.
 *
 * <p>읽지 못하는 본문과 키가 Universe 로 시작하지 않는 칸은 행을 세우지 않고 지운다 — 옛 코드도 그것을 없는 구독으로 읽었다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpEventSubscriptionTableMigration implements ApplicationRunner {

    static final String MARKER_ID = "mcp-event-subscription-table";
    private static final TextStoreEntityType TYPE = TextStoreEntityType.MCP_EVENT_SUB;
    // 옛 text_store 칸의 이름 — 배포에 저장된 키라 바꾸지 않는다.
    static final String BODY_FIELD = "body";
    private static final List<String> MOVED_FIELDS = List.of("expiresAt", "lastSeenAt", "lastCheckAt");
    // subscription_id 의 폭.
    private static final int ID_BYTES = 64;
    private static final int PAGE = TextStoreService.IN_CHUNK;
    // 어떤 키보다 앞선다 — 빈 문자열은 Oracle 이 NULL 로 읽어 쓸 수 없다.
    private static final String BEFORE_ANY_ID = " ";

    private final TextStoreService textStoreService;
    private final McpEventSubscriptionRowRepository rows;
    private final UniverseRepository universeRepository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            int moved = migrate();
            log.info("[McpEventSubscriptionTable] MCP Event 구독 {}개에 행을 세움", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 이어서 한다 — 한 쪽씩 커밋하고, 행이 선 구독은 다시 세우지 않는다.
            log.error("[McpEventSubscriptionTable] 옮기지 못함 — 다음 기동이 이어서 한다", e);
        }
    }

    /** 행을 세운 구독 수. */
    int migrate() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int moved = 0;
        String after = BEFORE_ANY_ID;
        while (true) {
            List<String> keys = textStoreService.listEntityIdsWithField(TYPE, BODY_FIELD, after, PAGE);
            if (keys.isEmpty()) {
                break;
            }
            Integer page = tx.execute(s -> movePage(keys));
            moved += page == null ? 0 : page;
            after = keys.get(keys.size() - 1);
        }
        tx.executeWithoutResult(s -> startupCorrections.markDone(MARKER_ID));
        return moved;
    }

    private int movePage(List<String> keys) {
        Map<String, String> bodies = textStoreService.readBatch(TYPE, keys, BODY_FIELD);
        int moved = 0;
        for (String key : keys) {
            int colon = key.indexOf(':');
            Long universeId = colon > 0 ? longOf(key.substring(0, colon)) : null;
            String id = colon > 0 ? key.substring(colon + 1) : "";
            ObjectNode body = objectOf(bodies.get(key));
            McpEventSubscription parsed = body == null ? null : subscriptionOf(body);
            if (universeId == null || id.isEmpty() || parsed == null) {
                log.warn("[McpEventSubscriptionTable] 읽지 못하는 구독 칸을 지운다 (key={})", key);
                textStoreService.deleteByEntity(TYPE, key);
                continue;
            }
            if (Utf8Text.exceedsBytes(id, ID_BYTES)) {
                log.warn("[McpEventSubscriptionTable] 구독 id 가 {} byte 칸보다 길어 옮기지 않고 옛 칸에 남긴다 (key={})",
                        ID_BYTES, key);
                continue;
            }
            if (rows.findByUniverseIdAndSubscriptionId(universeId, id).isPresent()) {
                continue;
            }
            // 구독을 고치는 쓰기와 같은 Universe 락 아래서 다시 읽고 쓴다 — 락 밖에서 읽은 본문을 쓰면 그 사이 고친 본문을 덮는다.
            // 행을 본문보다 먼저 세운다: 그 사이 새 코드가 행을 세웠으면 기본키 충돌로 이 쪽이 통째로 물러난다.
            universeRepository.lockForMcpEventWrite(universeId);
            if (rows.findByUniverseIdAndSubscriptionId(universeId, id).isPresent()) {
                continue;
            }
            ObjectNode latest = objectOf(textStoreService.read(TYPE, key, BODY_FIELD));
            McpEventSubscription current = latest == null ? null : subscriptionOf(latest);
            if (current == null) {
                continue;
            }
            rows.insert(universeId, id, localOf(current.getExpiresAt()), localOf(current.getLastSeenAt()),
                    localOf(current.getLastCheckAt()));
            moved++;
            if (MOVED_FIELDS.stream().anyMatch(latest::has)) {
                latest.remove(MOVED_FIELDS);
                textStoreService.write(TYPE, key, BODY_FIELD, latest.toString());
            }
        }
        return moved;
    }

    private static ObjectNode objectOf(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode node = JsonMappers.DATE_AS_STRING.readTree(json);
            return node instanceof ObjectNode object ? object : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static McpEventSubscription subscriptionOf(ObjectNode body) {
        try {
            return JsonMappers.DATE_AS_STRING.treeToValue(body, McpEventSubscription.class);
        } catch (Exception e) {
            return null;
        }
    }

    private static Long longOf(String raw) {
        try {
            return Long.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static LocalDateTime localOf(Instant at) {
        return at == null ? null : LocalDateTime.ofInstant(at, ZoneId.systemDefault());
    }
}
