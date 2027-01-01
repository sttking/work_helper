package com.daquv.quvi.service.audit;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.QueryGuardRule;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.QueryGuardRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — Semantic Layer 쓰기·열람의 경로와 versionId 가 Audit Log 대상 이름으로 바뀌고,
 * 이름을 못 찾으면(인자 없음·조회 실패) 빈 값이라 경로가 그대로 남는다. 범위 표면({@code /scope}) 경로는 versionId 가
 * 없으면 그 표면처럼 호출자 범위의 main 으로 푼다. 사람에 대한 조작의 경로는 그 사람의 id 가, Guard Rule 경로는 그 규칙의 이름이 된다.
 *
 * Rule: AU-C6, AU-I6
 */
class AuditTargetNamerTest {

    private final SemanticTableRepository models = mock(SemanticTableRepository.class);
    private final LayerVersionRepository versions = mock(LayerVersionRepository.class);
    private final SettingService settings = mock(SettingService.class);
    private final QueryGuardRuleRepository guardRules = mock(QueryGuardRuleRepository.class);
    private final AuditTargetNamer namer = new AuditTargetNamer(models,
            mock(SemanticExpressionRepository.class), mock(SemanticJoinRepository.class),
            mock(SemanticColumnRepository.class), versions, settings, guardRules);

    @Test
    void model_경로는_model_이름이_된다() {
        when(models.findByVersionIdAndTableIdIn(eq(41L), anyList())).thenReturn(List.of(model("고객기본", "CUST_BASE")));

        assertThat(namer.nameOf("/semantic-layer/tables/17/delete", "41")).contains("table 고객기본");
    }

    @Test
    void 이름이_빈_model_은_테이블_이름이_된다() {
        when(models.findByVersionIdAndTableIdIn(eq(41L), anyList())).thenReturn(List.of(model(" ", "CUST_BASE")));

        assertThat(namer.nameOf("/semantic-layer/tables/17", "41")).contains("table CUST_BASE");
    }

    @Test
    void versionId_가_없으면_항목을_집지_않는다() {
        assertThat(namer.nameOf("/semantic-layer/tables/17", null)).isEmpty();
    }

    @Test
    void 범위_경로는_versionId_가_없으면_호출자_범위의_main_에서_이름을_찾는다() {
        LayerVersion main = mock(LayerVersion.class);
        when(main.getVersionId()).thenReturn(41L);
        when(settings.universeIdOf(any())).thenReturn(7L);
        when(versions.findByUniverseIdAndBranchNameAndStatus(7L, LayerVersion.MAIN_BRANCH_NAME,
                LayerVersionStatus.ACTIVE)).thenReturn(Optional.of(main));
        when(models.findByVersionIdAndTableIdIn(eq(41L), anyList())).thenReturn(List.of(model("고객기본", "CUST_BASE")));

        assertThat(namer.nameOf("/scope/semantic-layer/tables/17/columns", null)).contains("table 고객기본");
    }

    @Test
    void 범위_경로도_versionId_를_주면_그_version_에서_찾는다() {
        when(models.findByVersionIdAndTableIdIn(eq(52L), anyList())).thenReturn(List.of(model("주문", "ORDERS")));

        assertThat(namer.nameOf("/scope/semantic-layer/tables/17/access-rules", "52")).contains("table 주문");
    }

    @Test
    void 범위가_없는_호출자의_범위_경로는_경로로_남는다() {
        when(settings.universeIdOf(any())).thenReturn(null);

        assertThat(namer.nameOf("/scope/semantic-layer/tables/17/columns", null)).isEmpty();
    }

    @Test
    void version_경로는_Branch_이름이_된다() {
        when(versions.findById(41L)).thenReturn(Optional.of(LayerVersion.builder().branchName("활동고객").build()));

        assertThat(namer.nameOf("/semantic-layer/versions/41/pr", null)).contains("Branch 활동고객");
    }

    @Test
    void 범위_경로의_version_도_공통_경로와_같은_Branch_이름이_된다() {
        when(versions.findById(41L)).thenReturn(Optional.of(LayerVersion.builder().branchName("활동고객").build()));

        assertThat(namer.nameOf("/scope/semantic-layer/versions/41/diff-main", null)).contains("Branch 활동고객");
    }

    @Test
    void 사람에_대한_조작은_그_사람의_id_가_된다() {
        assertThat(namer.nameOf("/users/user1/roles", null)).contains("user1");
        assertThat(namer.nameOf("/users/user1", null)).contains("user1");
        assertThat(namer.nameOf("/users/user1/second-factor/reset", null)).contains("user1");
    }

    @Test
    void 사람을_가리키지_않는_users_경로는_경로로_남는다() {
        assertThat(namer.nameOf("/users/me/llm-override", null)).isEmpty();
        assertThat(namer.nameOf("/users/bulk", null)).isEmpty();
        assertThat(namer.nameOf("/users-versions/3/restore", null)).isEmpty();
    }

    @Test
    void Guard_Rule_경로는_그_규칙의_이름이_된다() {
        when(guardRules.findById(7L)).thenReturn(Optional.of(QueryGuardRule.builder().name("parallel-cap").build()));

        assertThat(namer.nameOf("/query-guard/rules/7", null)).contains("guard rule parallel-cap");
        assertThat(namer.nameOf("/query-guard/rules/7/delete", null)).contains("guard rule parallel-cap");
        assertThat(namer.nameOf("/query-guard/rules/try", null)).isEmpty();
        assertThat(namer.nameOf("/query-guard/rules/8", null)).isEmpty();
    }

    @Test
    void 만들기_줄의_이름은_고치기_줄과_같은_모양이다() {
        when(guardRules.findById(7L)).thenReturn(Optional.of(QueryGuardRule.builder().name("parallel  cap").build()));

        assertThat(AuditTargetNamer.guardRuleTarget("parallel  cap"))
                .isEqualTo(namer.nameOf("/query-guard/rules/7", null).orElseThrow());
    }

    @Test
    void 조회가_실패해도_던지지_않고_빈_값이다() {
        when(models.findByVersionIdAndTableIdIn(any(), anyList())).thenThrow(new IllegalStateException("db down"));

        assertThat(namer.nameOf("/semantic-layer/tables/17", "41")).isEmpty();
    }

    private static SemanticTable model(String name, String tableName) {
        return SemanticTable.builder().versionId(41L).name(name).tableName(tableName).build();
    }
}
