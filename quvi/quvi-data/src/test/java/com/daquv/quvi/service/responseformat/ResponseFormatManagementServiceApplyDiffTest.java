package com.daquv.quvi.service.responseformat;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.dto.context.ResponseFormatResponseDto;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-06-22 발견: version diff 적용(`applyDiff`)의 ADDED 분기가
 *          soft-deleted(DEACTIVE) 동명 응답 형식과 `uk_quvi_response_format_main_name` unique 제약 충돌.
 *          interactive deleteResponseFormat() 은 soft-delete(DEACTIVE 행 잔존)인데 applyDiff ADDED 가
 *          ACTIVE 만 조회 후 blind INSERT 하던 회귀(PR #740 의 create 경로 reactivate fix 누락) 차단.
 *
 * 외부 의존성 (LLM/BQ) 없음 — 순수 H2 + JPA.
 */
public class ResponseFormatManagementServiceApplyDiffTest extends BaseIntegrationTest {

    /** 이 테스트가 쓰는 대상 version — applyDiff 는 이 version 의 행만 본다. */
    private static final Long VERSION = 4243L;

    @Autowired
    private ResponseFormatManagementService rfService;

    @Autowired
    private ResponseFormatMainRepository rfMainRepository;

    @Test
    public void applyDiff_ADDED_reactivatesDeactivatedFormat_noUniqueViolation() {
        // given — DEACTIVE 행을 직접 seed. 편집 표면을 거치면 쓰기 게이트(active main 금지)에
        //          걸리는데, 이 테스트의 관심사는 그 게이트가 아니라 applyDiff 의 ADDED 분기다.
        ResponseFormatMain seed = rfMainRepository.save(ResponseFormatMain.builder()
                .versionId(VERSION)
                .formatName("diff_reactivate_rf")
                .description("old desc")
                .schema("{}")
                .status(PromptStatus.DEACTIVE)
                .build());
        Long originalId = seed.getId();

        // when — 같은 이름을 ADD 하는 diff 적용
        DiffEntry entry = DiffEntry.builder()
                .category(DiffCategory.RESPONSE_FORMAT)
                .name("diff_reactivate_rf")
                .status(DiffStatus.ADDED)
                .changes(List.of(
                        FieldChange.builder().field("description").newValue("new desc").build(),
                        FieldChange.builder().field("schema").newValue("{\"type\":\"object\"}").build()))
                .build();
        rfService.applyDiff(entry, VERSION);

        // then — 새 행 INSERT 가 아니라 기존 DEACTIVE 행이 reactivate + 덮어써짐 (중복 행 없음)
        ResponseFormatMain reactivated = rfMainRepository.findByVersionIdAndFormatName(VERSION, "diff_reactivate_rf").orElseThrow();
        assertThat(reactivated.getId()).isEqualTo(originalId);
        assertThat(reactivated.getStatus()).isEqualTo(PromptStatus.ACTIVE);
        assertThat(reactivated.getDescription()).isEqualTo("new desc");
        assertThat(reactivated.getSchema()).isEqualTo("{\"type\":\"object\"}");
    }

    @Test
    public void applyDiff_ADDED_insertsWhenAbsent() {
        // given — 동명 행이 전혀 없음
        // when
        DiffEntry entry = DiffEntry.builder()
                .category(DiffCategory.RESPONSE_FORMAT)
                .name("diff_fresh_rf")
                .status(DiffStatus.ADDED)
                .changes(List.of(
                        FieldChange.builder().field("description").newValue("fresh").build(),
                        FieldChange.builder().field("schema").newValue("{}").build()))
                .build();
        rfService.applyDiff(entry, VERSION);

        // then — 신규 INSERT (기존 동작 유지)
        ResponseFormatMain inserted = rfMainRepository.findByVersionIdAndFormatName(VERSION, "diff_fresh_rf").orElseThrow();
        assertThat(inserted.getStatus()).isEqualTo(PromptStatus.ACTIVE);
        assertThat(inserted.getDescription()).isEqualTo("fresh");
    }
}
