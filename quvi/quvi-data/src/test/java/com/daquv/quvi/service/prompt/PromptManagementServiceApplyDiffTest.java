package com.daquv.quvi.service.prompt;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.PromptMainRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-06-22 발견: version diff 적용(`applyDiff`)의 ADDED 분기가
 *          soft-deleted(DEACTIVE) 동일 (promptName, description) 행과
 *          `uk_quvi_prompt_main_name_desc` unique 제약 충돌 (PR #740 의 create 경로 reactivate fix 누락) 차단.
 *
 * prompt 의 create 경로는 PromptType 화이트리스트 검증이 있어, 여기서는 applyDiff 동작에 집중하기 위해
 * DEACTIVE 행을 repository 로 직접 seed 한다.
 *
 * 외부 의존성 (LLM/BQ) 없음 — 순수 H2 + JPA.
 */
public class PromptManagementServiceApplyDiffTest extends BaseIntegrationTest {

    /** 이 테스트가 쓰는 대상 version — applyDiff 는 이 version 의 행만 본다. */
    private static final Long VERSION = 4242L;

    @Autowired
    private PromptManagementService promptService;

    @Autowired
    private PromptMainRepository promptMainRepository;

    @Autowired
    private PromptContentHelper promptContentHelper;

    @Test
    public void applyDiff_ADDED_reactivatesDeactivatedPrompt_noUniqueViolation() {
        // given — DEACTIVE (promptName, description) 행을 직접 seed
        PromptMain seed = promptMainRepository.save(PromptMain.builder()
                .versionId(VERSION)
                .promptName("diff_reactivate_prompt")
                .description("d1")
                .status(PromptStatus.DEACTIVE)
                .build());
        Long originalId = seed.getId();

        // when — 같은 (name, description) 을 ADD 하는 diff 적용
        DiffEntry entry = DiffEntry.builder()
                .category(DiffCategory.PROMPT)
                .name("diff_reactivate_prompt")
                .description("d1")
                .status(DiffStatus.ADDED)
                .changes(List.of(FieldChange.builder().field("content").newValue("hello world").build()))
                .build();
        promptService.applyDiff(entry, VERSION);

        // then — 새 행이 아니라 기존 DEACTIVE 행 reactivate + content 복원 (중복 행 없음)
        PromptMain reactivated = promptMainRepository
                .findByVersionIdAndPromptNameAndDescription(VERSION, "diff_reactivate_prompt", "d1")
                .orElseThrow();
        assertThat(reactivated.getId()).isEqualTo(originalId);
        assertThat(reactivated.getStatus()).isEqualTo(PromptStatus.ACTIVE);
        assertThat(promptContentHelper.read(originalId)).isEqualTo("hello world");
    }

    @Test
    public void applyDiff_ADDED_insertsWhenAbsent() {
        // given — 동명 행 없음
        // when
        DiffEntry entry = DiffEntry.builder()
                .category(DiffCategory.PROMPT)
                .name("diff_fresh_prompt")
                .description("d2")
                .status(DiffStatus.ADDED)
                .changes(List.of(FieldChange.builder().field("content").newValue("fresh content").build()))
                .build();
        promptService.applyDiff(entry, VERSION);

        // then — 신규 INSERT (기존 동작 유지)
        PromptMain inserted = promptMainRepository
                .findByVersionIdAndPromptNameAndDescription(VERSION, "diff_fresh_prompt", "d2")
                .orElseThrow();
        assertThat(inserted.getStatus()).isEqualTo(PromptStatus.ACTIVE);
        assertThat(promptContentHelper.read(inserted.getId())).isEqualTo("fresh content");
    }
}
