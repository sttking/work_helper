package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlReviewService;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SlTableOwner;
import com.daquv.quvi.entity.SlOwnerKind;
import com.daquv.quvi.entity.SlReviewVerdict;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRole;
import com.daquv.quvi.entity.UserRoleSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SlTableOwnerRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.checkpoint.CheckpointRestoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.VersionChain;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — 한 소스의 다른 schema 에 있는 같은 이름 테이블은 Model Owner 를 따로 갖는다. 한쪽의 오너를
 * 갈아 끼워도 다른 쪽 오너는 그대로고, 한쪽만 바꾸는 PR 은 그 테이블의 오너 승인만 기다린다 — 다른 쪽 오너는
 * 그 PR 을 판정할 수 없다. 테이블 이름의 대소문자만 다르게 오너를 갈아 끼워도 Resources Version 의 Semantic Table
 * Owner 항목은 그 테이블에 하나다. DB Source 의 기본 schema 가 바뀌어도 그 항목은 그대로고, 되돌리기는 되돌린 항목에
 * 출처를 달고 남는다.
 *
 * Rule: UNI-I16, RV-C2
 */
class SlTableOwnerSchemaTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String PROPOSER = "tester";
    private static final String TABLE = "t_orders";

    @Autowired private SlVersionService versionService;
    @Autowired private SlReviewService reviewService;
    @Autowired private SlTableOwnerService ownerService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SlTableOwnerRepository ownerRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private CheckpointVersionService versions;
    @Autowired private CheckpointRestoreService restoreService;
    @Autowired private DbSourceRepository dbSourceRepository;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void sameNamedTablesInTwoSchemasKeepSeparateOwners() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long sourceId = universeSourceIdFor(DB_CONN_ID);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "initial main");
        model(main.getVersionId(), "sales");
        model(main.getVersionId(), "hr");
        person("owner_sales", universeId, QuviRole.SL_EDITOR);
        person("owner_hr", universeId, QuviRole.SL_EDITOR);
        actAsUniverseAdmin(universeId);

        ownerService.replaceOwners(universeId, sourceId, null, "sales", TABLE,
                List.of(new SlTableOwnerService.OwnerInput("owner_sales", "BUSINESS")));
        ownerService.replaceOwners(universeId, sourceId, null, "hr", TABLE,
                List.of(new SlTableOwnerService.OwnerInput("owner_hr", "IT")));

        assertThat(ownersBySchema(ownerService.governanceOf(universeId)))
                .containsEntry("sales", List.of("owner_sales"))
                .containsEntry("hr", List.of("owner_hr"));

        SlTableOwnerService.Governance after = ownerService.replaceOwners(universeId, sourceId, null, "hr", TABLE, List.of());
        assertThat(ownersBySchema(after))
                .containsEntry("sales", List.of("owner_sales"))
                .containsEntry("hr", List.of());
    }

    @Test
    void replacingOwnersUnderAnotherSpellingKeepsOneResourcesVersionItem() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long sourceId = universeSourceIdFor(DB_CONN_ID);
        String upper = "T_CASE_ORDERS";
        String lower = upper.toLowerCase(Locale.ROOT);
        person("owner_before", universeId, QuviRole.SL_EDITOR);
        person("owner_after", universeId, QuviRole.SL_EDITOR);
        actAsUniverseAdmin(universeId);

        ownerService.replaceOwners(universeId, sourceId, null, null, upper,
                List.of(new SlTableOwnerService.OwnerInput("owner_before", "BUSINESS")));
        ownerService.replaceOwners(universeId, sourceId, null, null, lower,
                List.of(new SlTableOwnerService.OwnerInput("owner_after", "IT")));

        assertThat(versions.stateAt(VersionChain.RESOURCES, Instant.now(), null))
                .filteredOn(item -> item.kind() == VersionItemKind.TABLE_OWNER
                        && item.key().toLowerCase(Locale.ROOT).contains(":" + lower))
                .singleElement()
                .satisfies(item -> assertThat(item.state().get("owners").toString())
                        .contains("owner_after").doesNotContain("owner_before"));
    }

    @Test
    void ownersSavedUnderAnotherSpellingStayOneResourcesVersionItemThroughLaterSavesAndPersonRemoval() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long sourceId = universeSourceIdFor(DB_CONN_ID);
        String upper = "T_CASE_ORDERS";
        String lower = upper.toLowerCase(Locale.ROOT);
        person("owner_first", universeId, QuviRole.SL_EDITOR);
        person("owner_second", universeId, QuviRole.SL_EDITOR);
        person("owner_third", universeId, QuviRole.SL_EDITOR);
        actAsUniverseAdmin(universeId);

        ownerService.replaceOwners(universeId, sourceId, null, null, upper,
                List.of(new SlTableOwnerService.OwnerInput("owner_first", "BUSINESS")));
        ownerService.replaceOwners(universeId, sourceId, null, null, lower,
                List.of(new SlTableOwnerService.OwnerInput("owner_second", "IT")));
        ownerService.replaceOwners(universeId, sourceId, null, null, upper,
                List.of(new SlTableOwnerService.OwnerInput("owner_second", "IT"),
                        new SlTableOwnerService.OwnerInput("owner_third", "IT")));
        ownerService.purgeForUserDeletion("owner_second");

        assertThat(versions.stateAt(VersionChain.RESOURCES, Instant.now(), null))
                .filteredOn(item -> item.kind() == VersionItemKind.TABLE_OWNER
                        && item.key().toLowerCase(Locale.ROOT).contains(":" + lower))
                .singleElement()
                .satisfies(item -> assertThat(item.state().get("owners").toString())
                        .contains("owner_third").doesNotContain("owner_first", "owner_second"));
    }

    @Test
    void anItemOutlivesAChangedDefaultSchemaAndARevertIsRecordedOnIt() {
        DbSource source = dbSourceRepository.saveAndFlush(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("owners.local").port(5432).databaseName("owners").schemaName("s1")
                .status(DbSource.STATUS_ACTIVE).build());
        Long universeId = universeIdFor(source.getId());
        Long sourceId = universeSourceIdFor(source.getId().intValue());
        String table = "t_default_moves";
        person("owner_first", universeId, QuviRole.SL_EDITOR);
        person("owner_second", universeId, QuviRole.SL_EDITOR);
        person("owner_other", universeId, QuviRole.SL_EDITOR);
        actAsUniverseAdmin(universeId);

        replace(universeId, sourceId, null, table, "owner_first");
        // 같은 테이블을 schema 를 적어 저장한다 — 오너가 같아도 항목의 마지막 모습은 적은 schema 를 따라간다.
        replace(universeId, sourceId, "s1", table, "owner_first");
        String key = onlyItem(table).key();
        String blankSchemaEntry = entries(key).get(0).id();

        source.setSchemaName("s2");
        dbSourceRepository.saveAndFlush(source);
        replace(universeId, sourceId, "s1", table, "owner_second");
        assertThat(onlyItem(table).key()).isEqualTo(key);

        // 지금의 기본 schema 에 있는 같은 이름 테이블은 제 항목을 갖는다.
        replace(universeId, sourceId, null, table, "owner_other");
        assertThat(items(table)).hasSize(2);

        CheckpointVersionService.EntryView restored = restoreService.restore(VersionChain.RESOURCES, blankSchemaEntry);

        assertThat(restored.entry().key()).isEqualTo(key);
        assertThat(restored.entry().op()).isEqualTo(CheckpointVersionService.Op.RESTORE);
        assertThat(restored.entry().restoredFrom()).isEqualTo(blankSchemaEntry);
        assertThat(ownerRepository.findByUniverseIdAndUniverseSourceIdAndTableNameIgnoreCase(universeId, sourceId, table))
                .extracting(SlTableOwner::getSchemaName, SlTableOwner::getUserId)
                .containsExactlyInAnyOrder(tuple("s1", "owner_first"), tuple(null, "owner_other"));
    }

    @Test
    void ownersEmptiedAndSetAgainUnderAnotherSpellingKeepOneItem() {
        Long universeId = universeIdFor(DB_CONN_ID);
        Long sourceId = universeSourceIdFor(DB_CONN_ID);
        String table = "t_emptied";
        person("owner_first", universeId, QuviRole.SL_EDITOR);
        actAsUniverseAdmin(universeId);

        replace(universeId, sourceId, null, "T_EMPTIED", "owner_first");
        ownerService.replaceOwners(universeId, sourceId, null, null, "T_EMPTIED", List.of());
        replace(universeId, sourceId, null, table, "owner_first");

        assertThat(onlyItem(table).state().get("owners").toString()).contains("owner_first");
    }

    @Test
    void aPrChangingOneSchemasTableWaitsOnlyForThatTablesOwners() {
        Long universeId = universeIdFor(DB_CONN_ID);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "initial main");
        model(main.getVersionId(), "sales");
        model(main.getVersionId(), "hr");
        owner("sales", "owner_sales");
        owner("hr", "owner_hr");

        LayerVersion branch = versionService.createBranchForUniverse(universeId, "feat-sales", "msg", PROPOSER);
        SemanticTable sales = tableRepository.findByVersionIdAndName(branch.getVersionId(), TABLE + "_sales")
                .orElseThrow();
        sales.update(null, "sales schema 의 주문", null, null, null);
        tableRepository.saveAndFlush(sales);

        SlDiffResult diff = versionService.diffVersions(main.getVersionId(), branch.getVersionId());
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc",
                diff.getEntries().stream().map(SlDiffResult.DiffEntry::getEntryKey).toList());

        actAs("approver1", QuviRole.SL_APPROVER);
        reviewService.review(branch.getVersionId(), SlReviewVerdict.APPROVED, null);
        assertThat(reviewService.status(branch.getVersionId()).ownerRequirements())
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.schemaName()).isEqualTo("sales");
                    assertThat(r.owners()).containsExactly("owner_sales");
                });

        actAs("owner_hr", QuviRole.SL_EDITOR);
        assertThatThrownBy(() -> reviewService.review(branch.getVersionId(), SlReviewVerdict.APPROVED, null))
                .isInstanceOf(BusinessException.class);

        actAs("owner_sales", QuviRole.SL_EDITOR);
        assertThat(reviewService.review(branch.getVersionId(), SlReviewVerdict.APPROVED, null).blockers()).isEmpty();
    }

    private void replace(Long universeId, Long sourceId, String schema, String table, String userId) {
        ownerService.replaceOwners(universeId, sourceId, null, schema, table,
                List.of(new SlTableOwnerService.OwnerInput(userId, "BUSINESS")));
    }

    private List<CheckpointVersionService.PointItem> items(String table) {
        return versions.stateAt(VersionChain.RESOURCES, Instant.now(), null).stream()
                .filter(item -> item.kind() == VersionItemKind.TABLE_OWNER
                        && item.key().toLowerCase(Locale.ROOT).contains(":" + table))
                .toList();
    }

    private CheckpointVersionService.PointItem onlyItem(String table) {
        List<CheckpointVersionService.PointItem> found = items(table);
        assertThat(found).hasSize(1);
        return found.get(0);
    }

    /** 오래된 것부터. */
    private List<CheckpointVersionService.Entry> entries(String key) {
        return versions.list(VersionChain.RESOURCES, new CheckpointVersionService.Filter(null, key, null, null, null),
                "time,asc", 0, 200).items().stream().map(CheckpointVersionService.EntryView::entry)
                .filter(e -> e.key().equals(key)).toList();
    }

    private static Map<String, List<String>> ownersBySchema(SlTableOwnerService.Governance governance) {
        return governance.tables().stream()
                .filter(m -> TABLE.equals(m.tableName()))
                .collect(Collectors.toMap(SlTableOwnerService.TableOwners::schemaName,
                        m -> m.owners().stream().map(SlTableOwnerService.OwnerView::userId).toList()));
    }

    private void model(Long versionId, String schema) {
        tableRepository.save(SemanticTable.builder()
                .versionId(versionId)
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(TABLE + "_" + schema)
                .schemaName(schema)
                .tableName(TABLE)
                .build());
    }

    private void owner(String schema, String userId) {
        ownerRepository.save(SlTableOwner.builder()
                .universeId(universeIdFor(DB_CONN_ID))
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .schemaName(schema)
                .tableName(TABLE)
                .userId(userId)
                .kind(SlOwnerKind.BUSINESS)
                .createdBy("test")
                .build());
    }

    /** 그 Universe 에 선 사람 — Model Owner 가 될 수 있으려면 범위와 판정 역할이 함께 있어야 한다. */
    private void person(String userId, Long universeId, QuviRole... roles) {
        User user = userRepository.findLive(userId).orElseGet(() -> userRepository.save(
                User.builder().userId(userId).userPwd("").userNm(userId).build()));
        user.assignUniverse(universeId);
        userRepository.saveAndFlush(user);
        userRoleRepository.deleteAllInBatch(userRoleRepository.findByUserId(userId));
        for (QuviRole role : roles) {
            userRoleRepository.save(UserRole.builder().userId(userId).role(role)
                    .source(UserRoleSource.DIRECT).grantedBy("test").build());
        }
        userRoleRepository.flush();
    }

    private void actAsUniverseAdmin(Long universeId) {
        User admin = userRepository.findLive("gov_admin").orElseGet(() -> userRepository.save(
                User.builder().userId("gov_admin").userPwd("").userNm("gov_admin").build()));
        admin.assignUniverse(universeId);
        userRepository.saveAndFlush(admin);
        QuviUserDetails details = new QuviUserDetails(admin, UserFixtures.OPERATOR_ROLES);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private void actAs(String userId, QuviRole... roles) {
        User user = userRepository.findLive(userId).orElseGet(() -> userRepository.save(
                User.builder().userId(userId).userPwd("").userNm(userId).build()));
        // 다른 Universe 에 선 사람의 판정은 세지 않는다 — 판정하는 사람을 그 PR 의 Universe 에 세운다.
        user.assignUniverse(universeIdFor(DB_CONN_ID));
        userRoleRepository.deleteAllInBatch(userRoleRepository.findByUserId(userId));
        for (QuviRole role : roles) {
            userRoleRepository.save(UserRole.builder().userId(userId).role(role)
                    .source(UserRoleSource.DIRECT).grantedBy("test").build());
        }
        userRoleRepository.flush();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.copyOf(List.of(roles)));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
