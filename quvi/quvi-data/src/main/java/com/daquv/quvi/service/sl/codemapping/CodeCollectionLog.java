package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 수집 한 벌의 최근 수집 기록 — 사람이 누른 것과 자동으로 돈 것을 함께, 최근 {@value #KEEP} 번.
 *
 * <p>text_store 한 칸에 두는 이유: 화면이 "언제 돌았고 왜 실패했나" 를 보이려는 것뿐이라 조회 축이
 * 없다. 쓰임이 굳으면 테이블로 옮기고, 걷을 때는 이 class 와 enum 한 줄만 지운다.
 */
@Slf4j
@Service
public class CodeCollectionLog {

    static final int KEEP = 20;
    private static final String FIELD = "log";
    // 한 줄의 사유가 기록 전체를 밀어내지 않게 자른다 — 전문은 수집 행의 마지막 사유에 있다.
    private static final int MESSAGE_BYTES = 500;
    private static final TypeReference<List<Entry>> LIST = new TypeReference<>() {};

    private final TextStoreService textStoreService;
    private final UniverseService universeService;
    private final TransactionTemplate ownTransaction;

    CodeCollectionLog(TextStoreService textStoreService, UniverseService universeService,
                      PlatformTransactionManager transactionManager) {
        this.textStoreService = textStoreService;
        this.universeService = universeService;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** @param by 누른 사람. 자동 수집이면 null. */
    public record Entry(LocalDateTime at, String by, String status, Integer count, String message) {}

    /**
     * 독립 트랜잭션 — 수집이 실패해 호출 트랜잭션이 롤백돼도 기록은 남는다. 기록을 못 남긴 것이 수집을 실패로
     * 만들지 않는다. 해체 중이거나 없는 Universe 면 남기지 않는다.
     */
    // ⚠️ @Transactional(REQUIRES_NEW) 로 되돌리지 말 것 — 안의 text_store 쓰기가 던지면 catch 보다 먼저 트랜잭션이
    // rollback-only 로 찍혀, 삼킨 뒤의 커밋이 UnexpectedRollbackException 으로 호출자에게 나간다. 경계가 try 안에 있어야 한다.
    public void append(Long universeId, Long collectionId, Entry entry) {
        try {
            ownTransaction.executeWithoutResult(status -> {
                universeService.requireNotDissolving(universeId);
                List<Entry> entries = new ArrayList<>(read(collectionId));
                String message = entry.message() == null ? null
                        : Utf8Text.truncateToBytes(entry.message(), MESSAGE_BYTES);
                entries.add(0, new Entry(entry.at(), entry.by(), entry.status(), entry.count(), message));
                if (entries.size() > KEEP) entries = entries.subList(0, KEEP);
                try {
                    textStoreService.write(TextStoreEntityType.CODE_COLLECTION_LOG, String.valueOf(collectionId),
                            FIELD, JsonMappers.DATE_AS_STRING.writeValueAsString(entries));
                } catch (JsonProcessingException e) {
                    throw new IllegalStateException(e);
                }
            });
        } catch (Exception e) {
            log.warn("[code-collection-log] 기록 실패 collectionId={}: {}", collectionId, e.getMessage());
        }
    }

    /** 최근 것부터. 기록이 없거나 읽을 수 없으면 빈 목록. */
    @Transactional(readOnly = true)
    public List<Entry> read(Long collectionId) {
        String json = textStoreService.read(TextStoreEntityType.CODE_COLLECTION_LOG, String.valueOf(collectionId), FIELD);
        if (json == null || json.isBlank()) return List.of();
        try {
            return JsonMappers.DATE_AS_STRING.readValue(json, LIST);
        } catch (Exception e) {
            log.warn("[code-collection-log] 읽기 실패 collectionId={}: {}", collectionId, e.getMessage());
            return List.of();
        }
    }

    @Transactional
    public void delete(Long collectionId) {
        textStoreService.deleteByEntity(TextStoreEntityType.CODE_COLLECTION_LOG, String.valueOf(collectionId));
    }

}
