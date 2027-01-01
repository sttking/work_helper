package com.daquv.quvi.service;

import com.daquv.quvi.service.user.UserDeletionParticipant;
import com.daquv.quvi.fixture.AccountRows;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.entity.ChatUserSetting;
import com.daquv.quvi.chat.repository.ChatUserSettingRepository;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.McpAuthState;
import com.daquv.quvi.entity.McpUserGrant;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.ReportVisibility;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.McpAuthStateRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.report.ReportActor;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.report.ReportDataStorageService;
import com.daquv.quvi.service.report.ReportShareTargets;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 사람을 지워도 그 사람이 서 있던 범위의 배선은 남는다. 배선은 범위가
 * 소유하고 같은 범위를 보는 사람 전원이 나눠 쓰므로, 한 사람의 삭제가 그것을 걷어가면 남은
 * 사람들의 Agent이 함께 무너진다.
 *
 * <p>2026-05-28 에는 반대가 옳았다 — 그때 배선은 사람마다 하나였고 유저 삭제 경로가 그것을 먼저
 * 지우지 않으면 삭제 자체가 막혔다. 소유 축이 바뀌면서 그 정리가 <b>해서는 안 되는 일</b>이 됐다.
 *
 * <p>반대로 <b>그 사람 하나의 것</b>은 사람과 함께 사라져야 한다 — 자식과 그에 딸린 text 조각을
 * 삭제 경로가 직접 지운다(저장소 연쇄 삭제에 기대지 않는다). incident 2026-10-19(#2069): 로그인 id 는
 * 삭제 즉시 다시 쓸 수 있어, 남은 MCP OAuth grant(refresh token)·보고서 폴더 칸·브라우저 채널
 * 설정·공유 보고서를 그 사람 권한으로 돌린 칸을 같은 id 의 새 계정이 그대로 승계했다. 지정 공유의
 * 받는 사람 목록도 같다 — 남기면 새 계정이 전 사람이 받던 보고서를 그대로 본다.
 *
 * Rule: DL-C2, MDV-I7
 */
public class QuviUserDeletionPurgeIntegrationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 880_501L;

    @Autowired private List<UserDeletionParticipant> participants;

    @Autowired
    private NodeConfigRepository quviNodeConfigRepository;

    @Autowired
    private UserRepository quviUserRepository;

    @Autowired
    private McpUserGrantRepository mcpUserGrantRepository;

    @Autowired
    private McpAuthStateRepository mcpAuthStateRepository;

    // test profile 은 quvi.chat.enabled 를 두지 않아 기본값(켜짐)이라 bean 이 있다.
    @Autowired
    private ChatUserSettingRepository chatUserSettingRepository;

    @Autowired
    private TextStoreService textStoreService;

    @Autowired
    private ReportCrudService reportCrudService;

    @Autowired
    private ReportRepository reportRepository;

    @Autowired
    private ReportShareTargets reportShareTargets;

    @Autowired
    private ReportDataStorageService dataStorageService;

    @PersistenceContext
    private EntityManager em;

    // 계정 행은 quring 이 묘비로 만들고, quvi-data 에 남은 그 사람의 것은 참여자들이 지운다.
    private void delete(String userId) {
        participants.forEach(p -> p.purgeForUserDeletion(userId));
        quviUserRepository.saveAndFlush(AccountRows.tombstone(quviUserRepository.findById(userId).orElseThrow(), LocalDateTime.now()));
    }

    private void persistUser(String userId) {
        User user = User.builder()
                .userId(userId).userPwd("pw").userNm("To Delete").build();
        user.assignUniverse(UNIVERSE);
        // saveAndFlush: setup INSERT 가 DB 에 확실히 반영된 뒤 deleteUser 가 돌아야 순서 모호성이 없다.
        quviUserRepository.saveAndFlush(user);
    }

    @Test
    public void deleteUser_leavesTheRangeWiringForEveryoneElse() {
        persistUser("qv_purge_peruser");
        quviNodeConfigRepository.saveAndFlush(NodeConfig.builder()
                .universeId(UNIVERSE)
                .nodeType(NodeType.SCHEMA_LINKING)
                .build());

        delete("qv_purge_peruser");

        assertThat(quviUserRepository.findLive("qv_purge_peruser")).isEmpty();
        assertThat(quviNodeConfigRepository.findAllRowsByUniverseId(UNIVERSE))
                .as("배선은 범위 것이다 — 한 사람이 사라진다고 걷어가면 안 된다")
                .isNotEmpty();
    }

    @Test
    public void deleteUser_takesThatPersonsOwnRowsAndTextChunksAlong() {
        String userId = "qv_purge_owned";
        persistUser(userId);
        mcpUserGrantRepository.saveAndFlush(McpUserGrant.builder()
                .userId(userId).mcpServerId(7L)
                .refreshTokenEnc("enc-refresh").accessTokenEnc("access")
                .accessExpiresAt(LocalDateTime.now().plusHours(1))
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now())
                .build());
        mcpAuthStateRepository.saveAndFlush(McpAuthState.builder()
                .state("qv-purge-state").userId(userId).mcpServerId(7L)
                .codeVerifier("verifier").redirectUri("https://quvi.example/v3/mcp/oauth/callback")
                .createdAt(LocalDateTime.now()).expiresAt(LocalDateTime.now().plusMinutes(5))
                .build());
        chatUserSettingRepository.saveAndFlush(ChatUserSetting.builder()
                .userId(userId).settingKey("font_size").settingValue("large").build());
        textStoreService.write(TextStoreEntityType.REPORT_FOLDER, userId, "body",
                "{\"folders\":[{\"id\":\"f1\",\"name\":\"월간\"}],\"assign\":{},\"order\":[]}");
        dataStorageService.saveDatasetsForViewer(41L, userId, "stamp", List.of(), viewerRows());
        dataStorageService.saveDatasetsForViewer(41L, "x" + userId, "stamp", List.of(), viewerRows());
        textStoreService.write(TextStoreEntityType.LIST_FOLDER, "person:" + userId, "savedSql",
                "{\"folders\":[{\"id\":\"f1\",\"name\":\"월마감\"}],\"assign\":{}}");

        delete(userId);

        assertThat(quviUserRepository.findLive(userId)).isEmpty();
        assertThat(mcpUserGrantRepository.findByUserIdAndMcpServerId(userId, 7L))
                .as("외부 도구 token 은 동의한 사람의 것이다 — 같은 id 의 새 계정이 승계하면 안 된다")
                .isEmpty();
        assertThat(mcpAuthStateRepository.findById("qv-purge-state")).isEmpty();
        assertThat(chatUserSettingRepository.findByUserId(userId)).isEmpty();
        assertThat(textStoreService.read(TextStoreEntityType.REPORT_FOLDER, userId, "body"))
                .as("대상이 지워지면 딸린 text 조각도 사라진다 — 고아 조각을 남기지 않는다")
                .isNull();
        assertThat(textStoreService.read(TextStoreEntityType.LIST_FOLDER, "person:" + userId, "savedSql"))
                .as("사람의 목록 폴더는 그 사람과 함께 간다 — 같은 id 의 새 계정이 물려받지 않는다")
                .isNull();
        assertThat(dataStorageService.hasFreshViewerSnapshot(41L, userId, "stamp"))
                .as("그 사람 권한으로 돈 행은 같은 id 의 새 계정에게 가지 않는다")
                .isFalse();
        assertThat(dataStorageService.hasFreshViewerSnapshot(41L, "x" + userId, "stamp"))
                .as("이름이 그 id 로 끝나는 다른 사람의 칸은 그대로다")
                .isTrue();
    }

    @Test
    public void deleteUser_aRecreatedAccountWithTheSameIdDoesNotInheritNamedShares() {
        persistUser("qv_purge_owner");
        persistUser("qv_purge_target");
        persistUser("qv_purge_colleague");
        Long sharedWithBoth = saveReport("둘에게 연 보고서", "qv_purge_owner");
        Long sharedWithTargetOnly = saveReport("한 사람에게 연 보고서", "qv_purge_owner");
        reportCrudService.shareToUsers(sharedWithBoth,
                List.of("qv_purge_target", "qv_purge_colleague"), ReportActor.owner("qv_purge_owner"));
        reportCrudService.shareToUsers(sharedWithTargetOnly,
                List.of("qv_purge_target"), ReportActor.owner("qv_purge_owner"));
        em.flush();
        em.clear();

        delete("qv_purge_target");
        persistUser("qv_purge_target");
        em.flush();
        em.clear();

        assertThat(reportCrudService.list(ReportActor.owner("qv_purge_target")))
                .as("같은 id 로 다시 만든 계정은 전 사람이 지정 공유받던 보고서를 못 본다")
                .isEmpty();
        assertThatThrownBy(() -> reportCrudService.getDetail(sharedWithBoth, ReportActor.owner("qv_purge_target")))
                .isInstanceOf(BusinessException.class);
        assertThat(reportShareTargets.read(sharedWithBoth))
                .as("남은 받는 사람은 그대로다")
                .containsExactly("qv_purge_colleague");
        Report emptied = reportRepository.findById(sharedWithTargetOnly).orElseThrow();
        assertThat(emptied.resolveVisibility())
                .as("받는 사람이 비면 개인으로 돌아간다 — 빈 목록으로 지정 공유한 것과 같다")
                .isEqualTo(ReportVisibility.PERSONAL);
        assertThat(reportShareTargets.read(sharedWithTargetOnly)).isEmpty();
    }

    private static List<DatasetInfo> viewerRows() {
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel("dataset");
        ds.setRows(new SqlResult(List.of(new ColumnHeader("dept", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"a"})), null);
        return List.of(ds);
    }

    private Long saveReport(String title, String userId) {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle(title);
        request.setUserQuestion("이 범위의 매출을 보여줘");
        request.setSqlQuery("SELECT 1");
        request.setTemplateSource("<div>view-spec</div>");
        return reportCrudService.save(request, userId).getReportId();
    }
}
