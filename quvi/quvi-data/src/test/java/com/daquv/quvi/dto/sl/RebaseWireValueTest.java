package com.daquv.quvi.dto.sl;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — rebase 의 status·choice 는 Semantic Layer 화면이 문자열로 비교하고 보내는 wire 값이다.
 * 화면은 {@code status} 를 {@code applied}·{@code needs_resolution} 로 가르고 충돌 선택을 {@code ours}·{@code theirs} 로
 * 보낸다. 모르는 choice 는 서비스의 갈래에 닿기 전에 요청 본문을 읽는 단계에서 거절된다.
 */
class RebaseWireValueTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void statusSerializesAsLowercaseWireValue() throws Exception {
        assertThat(mapper.writeValueAsString(RebaseResult.builder().status(RebaseResult.Status.APPLIED).build()))
                .isEqualTo("{\"status\":\"applied\"}");
        assertThat(mapper.writeValueAsString(
                RebaseResult.builder().status(RebaseResult.Status.NEEDS_RESOLUTION).build()))
                .isEqualTo("{\"status\":\"needs_resolution\"}");
    }

    @Test
    void choiceReadsFromLowercaseWireValue() throws Exception {
        RebaseRequest request = mapper.readValue(
                "{\"resolutions\":[{\"entryKey\":\"column:T.a\",\"field\":\"label\",\"choice\":\"ours\"},"
                        + "{\"entryKey\":\"column:T.b\",\"field\":\"label\",\"choice\":\"theirs\"}]}",
                RebaseRequest.class);

        assertThat(request.getResolutions())
                .extracting(RebaseRequest.Resolution::getChoice)
                .containsExactly(RebaseRequest.Choice.OURS, RebaseRequest.Choice.THEIRS);
    }

    @Test
    void unknownChoiceIsRejectedWhenTheBodyIsRead() {
        assertThatThrownBy(() -> mapper.readValue(
                "{\"resolutions\":[{\"entryKey\":\"column:T.a\",\"field\":\"label\",\"choice\":\"our\"}]}",
                RebaseRequest.class))
                .isInstanceOf(JsonMappingException.class);
    }
}
