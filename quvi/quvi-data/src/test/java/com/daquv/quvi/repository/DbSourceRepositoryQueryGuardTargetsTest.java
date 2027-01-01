package com.daquv.quvi.repository;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 야간 사이클 대상은 실사용 중인 활성 DbSource 이고, 빈 status 는 활성으로 읽으며,
 * tableName 이 빈 SemanticTable 만 가진 DbSource 는 대상이 아니다.
 *
 * <p>Purpose: incident — 2026-11-01 Oracle 은 빈 문자열을 NULL 로 저장해 {@code = ''} 나 {@code <> ''} 로 재면
 * 야간 사이클 대상이 조용히 0건이 된다. H2 는 이를 재현하지 못해, JPQL 에 빈 문자열 비교가 없다는 것으로 잠근다.
 */
@DisplayName("야자 사이클 대상 DbSource 조회")
class DbSourceRepositoryQueryGuardTargetsTest extends BaseUniverseIntegrationTest {

    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private LayerVersionRepository layerVersionRepository;
    @Autowired private SemanticTableRepository semanticTableRepository;

    private int nextUserSeq = 0;
    private int nextVersion = 1;

    /** 실사용 + ACTIVE main version + 주어진 tableName 의 model 하나를 갖춘 DbSource 를 만든다. */
    private DbSource connection(String status, String tableName) {
        DbSource dc = dbConnectionRepository.save(DbSource.builder().status(status).build());
        int connectionId = dc.getId().intValue();
        Long universeId = universeIdFor(connectionId);

        User user = User.builder().userId("yaja-target-" + connectionId + "-" + nextUserSeq++)
                .userNm("tester").build();
        user.assignUniverse(universeId);
        userRepository.save(user);

        LayerVersion version = layerVersionRepository.save(LayerVersion.builder()
                .universeId(universeId).version(nextVersion++).branchName(MAIN_BRANCH_NAME)
                .status(LayerVersionStatus.ACTIVE).createdBy("tester").build());
        semanticTableRepository.save(SemanticTable.builder()
                .versionId(version.getVersionId()).universeSourceId(universeSourceIdFor(connectionId))
                .name("m" + connectionId).tableName(tableName).build());
        return dc;
    }

    private List<Long> targetIds() {
        return dbConnectionRepository.findQueryGuardCycleTargets().stream().map(DbSource::getId).toList();
    }

    @Test
    @DisplayName("활성이거나 status 가 비어 있고 tableName 이 있는 DbSource 는 대상이다")
    void activeAndBlankStatusAreTargets() {
        DbSource active = connection("ACTIVE", "orders");
        DbSource lower = connection(" active ", "orders");
        DbSource nullStatus = connection(null, "orders");
        DbSource emptyStatus = connection("", "orders");
        DbSource spaceStatus = connection("   ", "orders");

        assertThat(targetIds()).contains(active.getId(), lower.getId(), nullStatus.getId(),
                emptyStatus.getId(), spaceStatus.getId());
    }

    @Test
    @DisplayName("비활성 DbSource 는 대상이 아니다")
    void inactiveIsNotTarget() {
        DbSource inactive = connection("INACTIVE", "orders");

        assertThat(targetIds()).doesNotContain(inactive.getId());
    }

    @Test
    @DisplayName("tableName 이 비었거나 공백뿐인 model 만 가진 DbSource 는 대상이 아니다")
    void blankTableNameIsNotTarget() {
        DbSource empty = connection("ACTIVE", "");
        DbSource spaces = connection("ACTIVE", "  ");

        assertThat(targetIds()).doesNotContain(empty.getId(), spaces.getId());
    }

    @Test
    @DisplayName("쿼리는 빈 문자열과 비교하지 않는다 — Oracle 에서 UNKNOWN 이 되어 대상이 조용히 0건이 된다")
    void queryDoesNotCompareAgainstEmptyString() throws NoSuchMethodException {
        String jpql = DbSourceRepository.class.getMethod("findQueryGuardCycleTargets")
                .getAnnotation(Query.class).value();

        assertThat(jpql).doesNotContain("''");
    }
}
