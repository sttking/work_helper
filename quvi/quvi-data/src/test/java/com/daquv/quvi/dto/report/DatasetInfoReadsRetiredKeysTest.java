package com.daquv.quvi.dto.report;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.util.JsonMappers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 보고서에 이미 저장된 datasetsJson 이 지금 없는 키(걷어낸 편집 좌표)를 들고 있어도 읽힌다. 그 칸을 걷은 뒤 옛 보고서가
 * 열리지 않으면 고객 배포의 저장본이 한꺼번에 못 읽힌다.
 */
class DatasetInfoReadsRetiredKeysTest {

    @Test
    void aStoredDatasetCarryingAKeyThatNoLongerExistsStillReads() throws Exception {
        DatasetInfo info = JsonMappers.DEFAULT.readValue(
                "{\"idx\":0,\"structuredTableId\":42,\"bookmarkId\":7}", DatasetInfo.class);

        assertThat(info.getBookmarkId()).isEqualTo(7L);
    }
}
