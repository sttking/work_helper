package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 계정·DB Source·binding·Universe 와 수명이 같은 짧은 값이 text_store 에서 그 행의 컬럼으로 옮겨질 때, 배포에
 * 저장돼 있던 값이 기동 한 번으로 같은 뜻 그대로 컬럼에 서고, 끝 표시가 선 뒤에는 다시 읽지 않는다. 새 코드가 먼저 쓴 컬럼 값은
 * 덮이지 않고, 읽을 수 없던 Execute as subject 설정은 꺼짐이 아니라 실행 거부로 옮겨진다. 끝 표시가 서기 전에는 옛 자리에 설정이
 * 남은 연결이 그렇게 알려져, 읽는 쪽이 빈 컬럼을 꺼짐으로 읽지 않는다.
 *
 * Rule: DL-A2
 */
class TextStoreOwnedColumnsMigrationTest extends BaseIntegrationTest {

    @Autowired private TextStoreOwnedColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private StartupCorrections corrections;
    @Autowired private UserRepository userRepository;
    @Autowired private DbSourceRepository dbSourceRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;
    @Autowired private UniverseConfigRepository universeConfigRepository;
    @Autowired private ExecuteAsSettingService executeAsSettingService;
    @Autowired private EntityManager entityManager;
    @Autowired private PlatformTransactionManager transactionManager;

    private String userId;
    private Long connectionId;
    private Long universeId;
    private Long bindingId;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(TextStoreOwnedColumnsMigration.MARKER_ID);
        userId = userRepository.save(UserFixtures.createUser("owned-columns-user")).getUserId();
        connectionId = dbSourceRepository.save(DbSource.builder().dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.JDBC).host("h").port(5432).databaseName("db").build()).getId();
        universeId = universeRepository.save(Universe.builder().name("owned-columns").build()).getUniverseId();
        bindingId = universeSourceRepository.save(UniverseSource.builder().universeId(universeId)
                .sourceKind(UniverseSourceKind.DB).sourceId(connectionId).build()).getUniverseSourceId();
    }

    @Test
    void storedValuesLandInTheirColumnsWithTheSameMeaning() {
        String u = String.valueOf(universeId);
        old(TextStoreEntityType.SIGNUP_ORIGIN, userId, "signupCodeId", "42");
        old(TextStoreEntityType.USER_LINK_ENTRY, userId, "allowed", "true");
        old(TextStoreEntityType.DB_CONNECTION, String.valueOf(connectionId), "executeAs",
                "{\"enabled\":true,\"roleTemplate\":\"quvi_{{userId}}\",\"lowercase\":true}");
        old(TextStoreEntityType.MASK_POLICY_FALLBACK, String.valueOf(bindingId), "name", "MIXED");
        old(TextStoreEntityType.BRANCH_AUTO_CLOSE, u, "body", "{\"idleDays\":30}");
        old(TextStoreEntityType.STARTER_QUESTION_DRAW, u, "body", "{\"count\":2}");
        old(TextStoreEntityType.WEB_SEARCH, u, "backend", "mcp");
        old(TextStoreEntityType.WEB_SEARCH, u, "model", "model-a");
        old(TextStoreEntityType.WEB_SEARCH, u, "mcpTool", "search__web");
        old(TextStoreEntityType.UNIVERSE_ASSIGNMENT, u, "condition", "{{deptCd}} IN ('0215')");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        User user = userRepository.findById(userId).orElseThrow();
        assertThat(user.getSignupCodeId()).isEqualTo(42L);
        assertThat(user.isLinkEntryAllowed()).isTrue();
        DbSource connection = dbSourceRepository.findById(connectionId).orElseThrow();
        assertThat(connection.getExecuteAsEnabled()).isTrue();
        assertThat(connection.getExecuteAsRoleTemplate()).isEqualTo("quvi_{{userId}}");
        assertThat(connection.getExecuteAsLowercase()).isTrue();
        assertThat(universeSourceRepository.findById(bindingId).orElseThrow().getMaskPolicyFallbackName())
                .isEqualTo("MIXED");
        UniverseConfig config = universeConfigRepository.findById(universeId).orElseThrow();
        assertThat(config.getBranchAutoCloseDays()).isEqualTo(30);
        assertThat(config.getStarterQuestionDrawCount()).isEqualTo(2);
        assertThat(config.getWebSearchBackend()).isEqualTo("mcp");
        assertThat(config.getWebSearchModel()).isEqualTo("model-a");
        assertThat(config.getWebSearchMcpTool()).isEqualTo("search__web");
        assertThat(config.getAssignmentCondition()).isEqualTo("{{deptCd}} IN ('0215')");
        assertThat(startupCorrections.existsById(TextStoreOwnedColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aColumnTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        String u = String.valueOf(universeId);
        universeConfigRepository.editRow(universeId, row -> row.setBranchAutoCloseDays(7));
        old(TextStoreEntityType.BRANCH_AUTO_CLOSE, u, "body", "{\"idleDays\":30}");

        migration.run(null);
        old(TextStoreEntityType.UNIVERSE_ASSIGNMENT, u, "condition", "{{deptCd}} IN ('0301')");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        UniverseConfig config = universeConfigRepository.findById(universeId).orElseThrow();
        assertThat(config.getBranchAutoCloseDays()).isEqualTo(7);
        assertThat(config.getAssignmentCondition()).isNull();
    }

    @Test
    void anUnreadableExecuteAsSettingIsMovedAsRefusedNotOff() {
        old(TextStoreEntityType.DB_CONNECTION, String.valueOf(connectionId), "executeAs", "{not json");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThatThrownBy(() -> executeAsSettingService.current(connectionId))
                .isInstanceOf(BusinessException.class).hasMessageContaining("읽을 수 없어");
    }

    @Test
    void aSettingStillInTheOldPlaceIsReportedUntilTheEndMarkerStands() {
        TextStoreOwnedColumnsMigration fresh = new TextStoreOwnedColumnsMigration(textStoreService, corrections,
                userRepository, dbSourceRepository, universeSourceRepository, universeConfigRepository, universeRepository,
                transactionManager);
        Long untouched = connectionId + 100_000;
        old(TextStoreEntityType.DB_CONNECTION, String.valueOf(connectionId), "executeAs", "{\"enabled\":false}");

        assertThat(fresh.executeAsStillInOldPlace(connectionId)).isTrue();
        assertThat(fresh.executeAsStillInOldPlace(untouched)).as("a connection with no old row has nothing to wait for")
                .isFalse();

        fresh.run(null);

        assertThat(fresh.executeAsStillInOldPlace(connectionId)).isFalse();
    }

    @Test
    void unreadableOrOwnerlessSettingsStayUnset() {
        String u = String.valueOf(universeId);
        old(TextStoreEntityType.BRANCH_AUTO_CLOSE, u, "body", "{\"idleDays\":\"thirty\"}");
        Long gone = universeId + 100_000;
        old(TextStoreEntityType.UNIVERSE_ASSIGNMENT, String.valueOf(gone), "condition", "{{deptCd}} IN ('0215')");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(universeConfigRepository.findById(universeId)).isEmpty();
        assertThat(universeConfigRepository.findById(gone)).isEmpty();
    }

    private void old(TextStoreEntityType kind, String entityId, String field, String value) {
        textStoreService.write(kind, entityId, field, value);
    }
}
