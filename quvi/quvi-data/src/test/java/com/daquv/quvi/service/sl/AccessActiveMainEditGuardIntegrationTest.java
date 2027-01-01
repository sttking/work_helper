package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlAccessRuleDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — RLS 는 version 관리 대상 SL 데이터이며 version 컨텍스트를 명시해야
 *          한다. RLS 도 다른 SL 편집과 동일하게 active main 직접 편집은 금지되고
 *          branch → merge 경로로만 변경돼야 한다 — RLS 가 version 관리에서 누락돼 가드가 없던 것 보완(audit C1).
 *
 * Rule: SV-I14
 */
class AccessActiveMainEditGuardIntegrationTest extends BaseSlIntegrationTest {

    @Autowired private SemanticAccessRuleService accessService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;

    @Test
    void saveConfig_rejectsEditOnActiveMain() {
        LayerVersion main = versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1))
                .version(1)
                .branchName(MAIN_BRANCH_NAME).status(LayerVersionStatus.ACTIVE).build());
        SemanticTable model = tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId()).universeSourceId(universeSourceIdFor(1)).name("Orders").tableName("orders").build());

        assertThatThrownBy(() ->
                accessService.saveConfig(model.getVersionId(), model.getTableId(), new SlAccessRuleDto()))
                .as("active main 의 model 에 대한 RLS 편집은 거부돼야 한다 (version 관리 대상)")
                .isInstanceOf(BusinessException.class);
    }
}
