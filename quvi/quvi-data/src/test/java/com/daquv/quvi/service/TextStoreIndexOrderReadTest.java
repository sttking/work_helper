package com.daquv.quvi.service;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 접두 읽기는 field 마다 쪼개진 조각을 이어 붙인 전체 text 를 돌려주고, 끝이 숫자 인덱스인 field 는
 *          숫자 순서({@code row:2} 가 {@code row:10} 앞)로 돌려준다. 호출자가 조각이나 seq 를 보지 않는다.
 */
public class TextStoreIndexOrderReadTest extends BaseIntegrationTest {

    private static final TextStoreEntityType TYPE = TextStoreEntityType.SQL_BOOKMARK;

    @Autowired
    private TextStoreService textStoreService;

    @Test
    void readsWholeJoinedTextsInNumericIndexOrder() {
        String entityId = "io-1";
        String longText = "가".repeat(3000); // 9000 byte — 여러 조각으로 쪼개진다
        textStoreService.write(TYPE, entityId, "row:10", "ten");
        textStoreService.write(TYPE, entityId, "row:2", longText);
        textStoreService.write(TYPE, entityId, "row:1", "one");
        textStoreService.write(TYPE, entityId, "other", "x");

        var read = textStoreService.readByFieldPrefixInIndexOrder(TYPE, entityId, "row:");

        assertThat(List.copyOf(read.keySet())).containsExactly("row:1", "row:2", "row:10");
        assertThat(read.get("row:2")).isEqualTo(longText);
        assertThat(read.get("row:10")).isEqualTo("ten");
    }

    @Test
    void prefixIsLiteral() {
        String entityId = "io-2";
        textStoreService.write(TYPE, entityId, "r_1", "a");
        textStoreService.write(TYPE, entityId, "rX1", "b");

        assertThat(textStoreService.readByFieldPrefixInIndexOrder(TYPE, entityId, "r_")).containsOnlyKeys("r_1");
    }
}
