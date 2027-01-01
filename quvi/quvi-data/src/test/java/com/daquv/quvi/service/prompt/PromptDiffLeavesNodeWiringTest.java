package com.daquv.quvi.service.prompt;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.PromptMainRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — merge·rebase·revert 가 prompt diff 를 version 에 옮겨도, 이미 배선된 node config 행의 prompt
 * 배선은 운영자의 값이라 그대로 남는다. 자동 배선은 행이 태어날 때와 system·user 가 둘 다 빈 행에만 일어난다.
 *
 * Rule: PL-I6c
 */
public class PromptDiffLeavesNodeWiringTest extends BaseIntegrationTest {

    private static final Long VERSION = 4343L;
    private static final String CONTEXT = NodeType.QUVI_BOT.getDefaultContextName();

    @Autowired private PromptManagementService promptService;
    @Autowired private PromptMainRepository promptMainRepository;
    @Autowired private NodeConfigRepository nodeConfigRepository;

    @Test
    public void modifyingTheOnlyLivePromptLeavesADeliberatelyBlankUserCellBlank() {
        promptMainRepository.save(PromptMain.builder().versionId(VERSION).promptName(CONTEXT)
                .description("seed - system").status(PromptStatus.ACTIVE).build());
        Long rowId = nodeConfigRepository.save(NodeConfig.builder().universeId(1L).versionId(VERSION)
                .nodeType(NodeType.QUVI_BOT).contextName(CONTEXT)
                .systemPromptDescription("seed - system").build()).getId();

        promptService.applyDiff(diff(DiffStatus.MODIFIED, "seed - system"), VERSION);

        NodeConfig row = nodeConfigRepository.findById(rowId).orElseThrow();
        assertThat(row.getSystemPromptDescription()).isEqualTo("seed - system");
        assertThat(row.getUserPromptDescription()).as("system 만 배선한 행의 user 칸은 운영자가 비워 둔 값").isNull();
    }

    @Test
    public void addingAPromptLeavesTheUserCellTheOperatorPicked() {
        Long rowId = nodeConfigRepository.save(NodeConfig.builder().universeId(1L).versionId(VERSION)
                .nodeType(NodeType.QUVI_BOT).contextName(CONTEXT)
                .systemPromptDescription("ops system").userPromptDescription("ops user").build()).getId();

        promptService.applyDiff(diff(DiffStatus.ADDED, "merged in"), VERSION);

        NodeConfig row = nodeConfigRepository.findById(rowId).orElseThrow();
        assertThat(row.getSystemPromptDescription()).isEqualTo("ops system");
        assertThat(row.getUserPromptDescription()).isEqualTo("ops user");
    }

    private static DiffEntry diff(DiffStatus status, String description) {
        return DiffEntry.builder()
                .category(DiffCategory.PROMPT)
                .name(CONTEXT)
                .description(description)
                .status(status)
                .changes(List.of(FieldChange.builder().field("content").newValue("body").build()))
                .build();
    }
}
