package com.daquv.quvi.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;

/**
 * Purpose: property — version 을 가로지르는 tool 이름 조회는 이름 하나를 한 번만 돌려준다. Branch·main commit 마다 tool 행
 * 사본이 있어, 행을 그대로 읽으면 부를 때마다 version 수 × tool 수만큼 본문째 실려 온다.
 */
class ToolNamesAcrossVersionsAreReadOnceTest extends BaseIntegrationTest {

    private static final long VERSION_A = 990_311L;
    private static final long VERSION_B = 990_312L;

    @Autowired private ToolMainRepository tools;

    private void save(long versionId, String name, PromptStatus status) {
        tools.saveAndFlush(ToolMain.builder().versionId(versionId).toolName(name)
                .description("d".repeat(100)).parameters("{}").status(status).build());
    }

    @Test
    void eachActiveNameComesBackOnce_andDeactiveOnlyNamesNotAtAll() {
        save(VERSION_A, "AcrossVersionsTool", PromptStatus.ACTIVE);
        save(VERSION_B, "AcrossVersionsTool", PromptStatus.ACTIVE);
        save(VERSION_A, "AcrossVersionsRetired", PromptStatus.DEACTIVE);

        List<String> names = tools.findToolNamesAcrossVersionsByStatus(PromptStatus.ACTIVE);

        assertThat(names).containsOnlyOnce("AcrossVersionsTool").doesNotContain("AcrossVersionsRetired");
        assertThat(names).doesNotHaveDuplicates();
    }
}
