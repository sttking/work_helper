package com.daquv.quvi.service.tool;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.dto.context.ToolResponseDto;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.ToolMainRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-06-22 발견: version diff 적용(`applyDiff`)의 ADDED 분기가
 *          soft-deleted(DEACTIVE) 동명 도구와 `uk_quvi_tool_main_name` unique 제약 충돌.
 *          interactive deleteTool() 은 soft-delete(DEACTIVE 행 잔존)인데 applyDiff ADDED 가
 *          ACTIVE 만 조회 후 blind INSERT 하던 회귀(PR #740 의 create 경로 reactivate fix 누락) 차단.
 *
 * 외부 의존성 (LLM/BQ) 없음 — 순수 H2 + JPA.
 */
public class ToolManagementServiceApplyDiffTest extends BaseIntegrationTest {

    /** 이 테스트가 쓰는 대상 version — applyDiff 는 이 version 의 행만 본다. */
    private static final Long VERSION = 4244L;

    @Autowired
    private ToolManagementService toolService;

    @Autowired
    private ToolMainRepository toolMainRepository;

    @Test
    public void applyDiff_ADDED_reactivatesDeactivatedTool_noUniqueViolation() {
        // given — DEACTIVE 행을 직접 seed. 편집 표면을 거치면 쓰기 게이트(active main 금지)에
        //          걸리는데, 이 테스트의 관심사는 그 게이트가 아니라 applyDiff 의 ADDED 분기다.
        ToolMain seed = toolMainRepository.save(ToolMain.builder()
                .versionId(VERSION)
                .toolName("diff_reactivate_tool")
                .description("old desc")
                .parameters("{}")
                .status(PromptStatus.DEACTIVE)
                .build());
        Long originalId = seed.getId();

        // when — 같은 이름을 ADD 하는 diff 적용
        DiffEntry entry = DiffEntry.builder()
                .category(DiffCategory.TOOL)
                .name("diff_reactivate_tool")
                .status(DiffStatus.ADDED)
                .changes(List.of(
                        FieldChange.builder().field("description").newValue("new desc").build(),
                        FieldChange.builder().field("parameters").newValue("{\"type\":\"object\"}").build()))
                .build();
        toolService.applyDiff(entry, VERSION);

        // then — 새 행 INSERT 가 아니라 기존 DEACTIVE 행이 reactivate + 덮어써짐 (중복 행 없음)
        ToolMain reactivated = toolMainRepository.findByVersionIdAndToolName(VERSION, "diff_reactivate_tool").orElseThrow();
        assertThat(reactivated.getId()).isEqualTo(originalId);
        assertThat(reactivated.getStatus()).isEqualTo(PromptStatus.ACTIVE);
        assertThat(reactivated.getDescription()).isEqualTo("new desc");
        assertThat(reactivated.getParameters()).isEqualTo("{\"type\":\"object\"}");
    }

    @Test
    public void applyDiff_ADDED_insertsWhenAbsent() {
        // given — 동명 행이 전혀 없음
        // when
        DiffEntry entry = DiffEntry.builder()
                .category(DiffCategory.TOOL)
                .name("diff_fresh_tool")
                .status(DiffStatus.ADDED)
                .changes(List.of(
                        FieldChange.builder().field("description").newValue("fresh").build(),
                        FieldChange.builder().field("parameters").newValue("{}").build()))
                .build();
        toolService.applyDiff(entry, VERSION);

        // then — 신규 INSERT (기존 동작 유지)
        ToolMain inserted = toolMainRepository.findByVersionIdAndToolName(VERSION, "diff_fresh_tool").orElseThrow();
        assertThat(inserted.getStatus()).isEqualTo(PromptStatus.ACTIVE);
        assertThat(inserted.getDescription()).isEqualTo("fresh");
    }
}
