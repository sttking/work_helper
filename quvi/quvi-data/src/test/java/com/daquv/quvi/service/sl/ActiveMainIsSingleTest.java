package com.daquv.quvi.service.sl;

import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Universe 마다 ACTIVE main 은 하나 이하다. main 을 새로 세우는 길은 main 이 아직 없는 Universe 의
 * 첫 main 하나뿐이라, main 이 이미 있는 Universe 에 main 을 세우라는 요청은 서비스에서도 HTTP 표면에서도 거절된다. 원본을
 * 밝히지 않은 첫 main 은 마지막 main 커밋에서 잇는다 — Universe 에서 가장 큰 번호의 행(branch 일 수 있다)이 아니다.
 *
 * Rule: SV-I3, SV-I7, SV-I8
 */
class ActiveMainIsSingleTest extends BaseUniverseIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlVersionController versionController;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private SettingService settingService;
    @Autowired private SemanticTableRepository tableRepository;

    @AfterEach
    void leave() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aSecondMainIsRefused_andTheUniverseKeepsOneActiveMain() {
        Long universeId = universeIdFor(1);
        LayerVersion first = versionService.createVersionForUniverse(universeId, "init");

        assertThatThrownBy(() -> versionService.createVersionForUniverse(universeId, "again"))
                .isInstanceOf(BusinessException.class);

        assertThat(activeMainCount(universeId)).isEqualTo(1);
        assertThat(versionService.findMainVersionForUniverse(universeId))
                .map(LayerVersion::getVersionId).contains(first.getVersionId());
    }

    @Test
    void theVersionsEndpointRefusesAUniverseThatHasAMain() {
        Long universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        standAsApproverOf(universeId);

        assertThatThrownBy(() -> versionController.createVersion(universeId, Map.of("message", "again")))
                .isInstanceOf(BusinessException.class);

        assertThat(activeMainCount(universeId)).isEqualTo(1);
    }

    @Test
    void aFirstMainWithoutASource_copiesTheLastMainCommit_notTheLargestNumberedBranch() {
        Long universeId = universeIdFor(1);
        LayerVersion oldMain = versionService.createVersionForUniverse(universeId, "init");
        tableRepository.save(SemanticTable.builder().versionId(oldMain.getVersionId())
                .universeSourceId(universeSourceIdFor(1)).name("FromMain").tableName("from_main").build());
        // 번호는 branch 마다 따로 는다 — 이 branch 행은 옛 main 보다 큰 번호다.
        LayerVersion branch = versionRepository.save(LayerVersion.builder().universeId(universeId).version(9)
                .branchName("feature").status(LayerVersionStatus.CLOSED).createdBy("tester").build());
        tableRepository.save(SemanticTable.builder().versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(1)).name("FromBranch").tableName("from_branch").build());
        oldMain.markMerged("tester");
        versionRepository.saveAndFlush(oldMain);

        LayerVersion fresh = versionService.createVersionForUniverse(universeId, "again");

        assertThat(tableRepository.findByVersionIdOrderByNameAsc(fresh.getVersionId()))
                .extracting(SemanticTable::getName).containsExactly("FromMain");
    }

    private long activeMainCount(Long universeId) {
        return versionRepository.findByUniverseIdOrderByVersionDesc(universeId).stream()
                .filter(v -> MAIN_BRANCH_NAME.equals(v.getBranchName()))
                .filter(v -> v.getStatus() == LayerVersionStatus.ACTIVE)
                .count();
    }

    private void standAsApproverOf(Long universeId) {
        String userId = "approver-" + UUID.randomUUID().toString().substring(0, 8);
        User user = userRepository.save(User.builder().userId(userId).userPwd("").userNm(userId).build());
        settingService.assignUniverse(userId, universeId);
        QuviUserDetails details = new QuviUserDetails(user, Set.of(QuviRole.SL_APPROVER));
        SecurityContextImpl context = new SecurityContextImpl();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(context);
    }
}
