package com.daquv.quvi.service.universe;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

/**
 * Purpose: invariant — 채팅 화면 문구는 저장이 실어 온 칸만 바뀌고, 비우면 그 자리는 제품 문구로 돌아간다.
 *
 * Rule: CW-I22
 */
class ChatScreenTextTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 9_101L;

    @Autowired private UniverseConfigService universeConfigService;

    @Test
    void aSaveLeavesTheFieldsItDoesNotCarry() throws Exception {
        universeConfigService.writeScreenTexts(UNIVERSE,
                json("{\"chatEmptyHeadingKo\":\"영업 데이터에 물어보세요\",\"chatInputPlaceholderKo\":\"예: 이번 달 수주\"}"));
        universeConfigService.writeScreenTexts(UNIVERSE, json("{\"chatEmptyHeadingEn\":\"Ask the sales data\"}"));

        assertThat(universeConfigService.screenTexts(UNIVERSE)).containsOnly(
                entry("emptyHeading.ko", "영업 데이터에 물어보세요"),
                entry("emptyHeading.en", "Ask the sales data"),
                entry("inputPlaceholder.ko", "예: 이번 달 수주"));
    }

    @Test
    void aBlankOrNullFieldReturnsItsSpotToTheProductWording() throws Exception {
        universeConfigService.writeScreenTexts(UNIVERSE,
                json("{\"chatEmptyHeadingKo\":\"영업 데이터에 물어보세요\",\"chatInputPlaceholderEn\":\"e.g. orders this month\"}"));
        universeConfigService.writeScreenTexts(UNIVERSE,
                json("{\"chatEmptyHeadingKo\":\"   \",\"chatInputPlaceholderEn\":null}"));

        assertThat(universeConfigService.screenTexts(UNIVERSE)).isEmpty();
    }

    @Test
    void theLineUnderTheComposerTakesScreenTextLikeTheOtherSpots() throws Exception {
        universeConfigService.writeScreenTexts(UNIVERSE,
                json("{\"chatFootnoteKo\":\"중요한 숫자는 원본과 대조하세요\",\"chatFootnoteEn\":\"Verify key figures\"}"));
        universeConfigService.writeScreenTexts(UNIVERSE, json("{\"chatFootnoteEn\":null}"));

        assertThat(universeConfigService.screenTexts(UNIVERSE))
                .containsOnly(entry("footnote.ko", "중요한 숫자는 원본과 대조하세요"));
    }

    @Test
    void anotherUniverseKeepsTheProductWording() throws Exception {
        universeConfigService.writeScreenTexts(UNIVERSE, json("{\"chatEmptyHeadingKo\":\"영업 데이터에 물어보세요\"}"));

        assertThat(universeConfigService.screenTexts(UNIVERSE + 1)).isEmpty();
    }

    private static JsonNode json(String s) throws Exception {
        return JsonMappers.DEFAULT.readTree(s);
    }
}
