package com.daquv.quvi.service;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Purpose: invariant — TextStoreService 클래스 doc: "Replace all chunks for
 *          (entityType, entityId, fieldName) with new ones" — write 계열의 계약은 <b>무조건 replace</b>
 *          이므로 한 트랜잭션 안에서 재진입 가능해야 한다.
 *
 *          <p>벌크 DELETE 는 persistence context 를 비우지 않으므로, write 가 방금 persist 한 chunk 를
 *          session 에 남겨두면 두 번째 write 가 같은 복합키로 persist() 하다 터졌다
 *          (DuplicateKeyException: "a different object with the same identifier value").
 *          클래스 doc 규칙 2 는 read 쪽 detach 만 다뤄서 이 경로가 비어 있었다.
 */
public class TextStoreWriteReentrancyTest extends BaseIntegrationTest {

    /** 어느 타입이든 계약은 같다 — 시드가 안 건드리는 값을 골라 id 충돌만 피한다. */
    private static final TextStoreEntityType TYPE = TextStoreEntityType.SQL_BOOKMARK;
    private static final String FIELD = "content";

    @Autowired
    private TextStoreService textStoreService;

    @Test
    public void write_twiceSameKeyInOneTransaction_replacesInsteadOfThrowing() {
        assertThatCode(() -> {
            textStoreService.write(TYPE, "4242", FIELD, "first");
            textStoreService.write(TYPE, "4242", FIELD, "second");
        }).doesNotThrowAnyException();

        assertThat(textStoreService.read(TYPE, "4242", FIELD)).isEqualTo("second");
    }

    @Test
    public void write_thenWriteLongerText_growsChunkCount() {
        // 두 번째 write 가 chunk 수를 늘리는 경우 — 옛 chunk(seq 0) 와 새 chunk 가 같은 키로 겹친다
        String longText = "가".repeat(3000);   // UTF-8 3 byte × 3000 = 2 chunk 이상
        textStoreService.write(TYPE, "4243", FIELD, "short");
        textStoreService.write(TYPE, "4243", FIELD, longText);

        assertThat(textStoreService.read(TYPE, "4243", FIELD)).isEqualTo(longText);
    }

    @Test
    public void writeBatchFields_afterWrite_sameFieldReplaces() {
        textStoreService.write(TYPE, "4244", FIELD, "first");
        textStoreService.writeBatchFields(TYPE, "4244", Map.of(FIELD, "batched"));

        assertThat(textStoreService.read(TYPE, "4244", FIELD)).isEqualTo("batched");
    }

    @Test
    public void insertBatchFields_afterWriteAndDeleteByEntity_succeeds() {
        // insertBatchFields 계약: 호출자가 사전에 (entityType, entityId) 영역을 비운다.
        // 그 delete 도 벌크라 session 은 그대로였다 → 여기서도 같은 충돌이 났다.
        textStoreService.write(TYPE, "4245", FIELD, "first");
        textStoreService.deleteByEntity(TYPE, "4245");

        assertThatCode(() -> textStoreService.insertBatchFields(TYPE, "4245", Map.of(FIELD, "inserted")))
                .doesNotThrowAnyException();
        assertThat(textStoreService.read(TYPE, "4245", FIELD)).isEqualTo("inserted");
    }
}
