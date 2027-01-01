package com.daquv.quvi.service.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sql.access.AccessNotices;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: property — 보고서 칸에 적는 권한 셰이핑 고지는 어떤 실행의 것이든 그 컬럼(UTF-8 byte) 안에 든다. 넘으면 저장이 고지를 잘라
 * 깨진 경고를 보이는 대신 던지므로, 고지 문장을 늘리는 변경은 여기서 먼저 걸린다.
 *
 * Rule: DL-I20
 */
class AccessNoticesFitTheirColumnTest {

    @Test
    void theLongestNoticeListFitsTheColumnWithRoom() throws Exception {
        // 두 문장이 한 목록에 함께 서는 일은 없지만(merge 가 흡수한다) 둘을 함께 둬도 들어가야 넉넉하다.
        List<String> both = new ArrayList<>(AccessNotices.build(true, Set.of()));
        both.addAll(AccessNotices.build(true, Set.of("aggregate", "negation", "window")));

        String json = new ObjectMapper().writeValueAsString(both);

        assertThat(Utf8Text.exceedsBytes(json, ReportDataStorageService.ACCESS_NOTICES_MAX_BYTES)).isFalse();
    }
}
