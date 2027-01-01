package com.daquv.quvi.service;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 사람 하나의 MCP 권한을 접두로 지우자 id 의 {@code _} 가 LIKE 와일드카드로 읽혀 다른 사람의 권한까지
 *          지워졌다. text_store 의 접두 읽기·지우기는 접두를 글자 그대로 읽는다 — {@code _}·{@code %}·이스케이프 글자
 *          {@code !} 는 자기 자신에만 맞는다.
 */
public class TextStorePrefixIsLiteralTest extends BaseIntegrationTest {

    // 시드가 안 건드리는 종류 — id 충돌만 피한다.
    private static final TextStoreEntityType TYPE = TextStoreEntityType.SQL_BOOKMARK;
    private static final String FIELD = "content";

    @Autowired
    private TextStoreService textStoreService;

    @Test
    void entityIdPrefixListsAndDeletesOnlyIdsThatLiterallyStartWithIt() {
        for (String id : new String[] {"plt_a:1", "pltXa:1", "plt%:1", "plt9:1", "plt!_:1", "plt!x:1"}) {
            textStoreService.write(TYPE, id, FIELD, "v");
        }

        assertThat(textStoreService.listEntityIdsByPrefix(TYPE, "plt_a:")).containsExactly("plt_a:1");
        assertThat(textStoreService.listEntityIdsByPrefix(TYPE, "plt%:")).containsExactly("plt%:1");
        assertThat(textStoreService.listEntityIdsByPrefix(TYPE, "plt!_:")).containsExactly("plt!_:1");

        textStoreService.deleteByEntityIdPrefix(TYPE, "plt_a:");
        textStoreService.deleteByEntityIdPrefix(TYPE, "plt%:");

        assertThat(textStoreService.listEntityIdsByPrefix(TYPE, "plt"))
                .containsExactlyInAnyOrder("pltXa:1", "plt9:1", "plt!_:1", "plt!x:1");
    }

    @Test
    void fieldPrefixReadsAndDeletesOnlyFieldsThatLiterallyStartWithIt() {
        String entityId = "pf-1";
        for (String field : new String[] {"r_1", "rX1", "r%1", "r91"}) {
            textStoreService.write(TYPE, entityId, field, field);
        }

        assertThat(textStoreService.readByFieldPrefix(TYPE, entityId, "r_")).containsOnlyKeys("r_1");
        assertThat(textStoreService.readByFieldPrefix(TYPE, entityId, "r%")).containsOnlyKeys("r%1");

        textStoreService.deleteByFieldPrefix(TYPE, entityId, "r_");
        textStoreService.deleteByFieldPrefix(TYPE, entityId, "r%");

        assertThat(textStoreService.readByFieldPrefix(TYPE, entityId, "")).containsOnlyKeys("rX1", "r91");
    }
}
