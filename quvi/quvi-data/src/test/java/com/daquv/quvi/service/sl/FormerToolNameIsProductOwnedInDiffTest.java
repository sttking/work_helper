package com.daquv.quvi.service.sl;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Branch diff 에서 옛 이름의 도구 행이 지워진 것은 기동이 이름을 바꾼 결과라 제품 소유로 걸러진다. 옛 이름 판정은
 * {@link SeedOwnership} 한 곳에서만 나므로, seed 의 실제 formerNames 와 무관하게 이 규칙을 세울 수 있다.
 */
@ExtendWith(MockitoExtension.class)
class FormerToolNameIsProductOwnedInDiffTest {

    @Mock private SeedOwnership seedOwnership;
    @InjectMocks private SlVersionDiffService diffService;

    @Test
    void aDeletedFormerNameToolIsProductOwned() {
        when(seedOwnership.ownsFormerTool("OldTool")).thenReturn(true);

        assertThat(diffService.isProductOwned(tool("OldTool", DiffStatus.DELETED))).isTrue();
    }

    @Test
    void aFormerNameToolThatIsNotDeletedStaysOperatorOwned() {
        assertThat(diffService.isProductOwned(tool("OldTool", DiffStatus.ADDED))).isFalse();
        assertThat(diffService.isProductOwned(tool("OldTool", DiffStatus.MODIFIED))).isFalse();
    }

    @Test
    void aDeletedToolWithoutAFormerNameIsOperatorOwned() {
        assertThat(diffService.isProductOwned(tool("custom_tool", DiffStatus.DELETED))).isFalse();
    }

    private static DiffEntry tool(String name, DiffStatus status) {
        return DiffEntry.builder().category(DiffCategory.TOOL).name(name).status(status).build();
    }
}
