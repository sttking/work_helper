package com.daquv.quvi.service.universe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.JsonMappers;

/**
 * Purpose: invariant — 채팅 화면 문구는 Universe 설정 행의 칸 크기(UTF-8 byte) 안에서만 저장된다. 글자 수로는 들어가도 byte 로 넘치는
 * 문구는 저장 전에 "너무 깁니다" 로 거절되고, 함께 실린 다른 문구도 쓰이지 않는다 — H2 는 글자 수로 재므로 이 검사가 없으면 여기서는
 * 저장되고 byte 로 재는 DBMS 에서만 DB 오류로 깨진다.
 *
 * Rule: DL-I20
 */
class ChatScreenTextFitsItsColumnTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 9_102L;

    @Autowired private UniverseConfigService universeConfigService;

    @Test
    void aTextOverTheColumnInBytesIsRefusedBeforeTheWrite() throws Exception {
        String overInBytes = "가".repeat(UniverseConfigService.SCREEN_TEXT_MAX_BYTES / 3 + 1);
        assertThat(overInBytes.length()).isLessThan(UniverseConfigService.SCREEN_TEXT_MAX_BYTES);

        assertThatThrownBy(() -> universeConfigService.writeScreenTexts(UNIVERSE, JsonMappers.DEFAULT.readTree(
                "{\"chatEmptyHeadingKo\":\"영업 데이터에 물어보세요\",\"chatFootnoteKo\":\"" + overInBytes + "\"}")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT);
                    assertThat(e.getMessage()).contains("너무 깁니다").doesNotContain("chatFootnoteKo").doesNotContain("byte");
                });
        assertThat(universeConfigService.screenTexts(UNIVERSE)).isEmpty();
    }
}
