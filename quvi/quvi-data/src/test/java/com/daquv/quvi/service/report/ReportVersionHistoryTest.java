package com.daquv.quvi.service.report;

import com.daquv.quvi.service.report.ReportCrudService.SaveOrigin;
import com.daquv.quvi.fixture.UserFixtures;
import java.util.Set;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.report.ReportVersionService.Trigger;
import com.daquv.quvi.service.report.ReportVersionService.VersionHead;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 보고서는 저장할 때마다 그 정의를 Report Version 으로 남기고, 고칠 수 있는 사람은 그것을
 * 읽어 그 전으로 돌아갈 수 있다. 정의가 그대로인 저장(제목만 바꾼 것 포함)은 남기지 않고, 하나도 없던 보고서는
 * 처음 덮어쓰기 전 모습을 먼저 남긴다. 운영자의 대리 저장은 소유자의 저장과 구별되어 남는다. 목록을 읽지 못해도
 * 보고서 저장은 막히지 않는다.
 *
 * Rule: CR-C2
 */
class ReportVersionHistoryTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 920_701L;

    @Autowired private ReportCrudService crudService;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private UserRepository quviUserRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void eachSaveLeavesTheDefinitionAndAnUnchangedSaveLeavesNothing() {
        stand("version-owner", Set.of());
        Long reportId = crudService.save(request("매출", "<div>v1</div>"), "version-owner").getReportId();

        crudService.update(reportId, request("매출", "<div>v2</div>"), ReportActor.owner("version-owner"), SaveOrigin.OWNER);
        crudService.update(reportId, request("매출 (월별)", "<div>v2</div>"), ReportActor.owner("version-owner"), SaveOrigin.OWNER);
        em.flush();

        List<VersionHead> versions = crudService.versions(reportId, ReportActor.owner("version-owner"));
        assertThat(versions)
                .as("제목만 바꾼 저장은 남지 않는다 — 불러와도 되살릴 것이 없다")
                .extracting(VersionHead::id).containsExactly(2L, 1L);
        assertThat(versions).allSatisfy(v -> {
            assertThat(v.trigger()).isEqualTo(Trigger.SAVE);
            assertThat(v.byOwner()).isTrue();
        });
        assertThat(crudService.version(reportId, 1L, ReportActor.owner("version-owner")).templateSource())
                .as("덮어쓴 뒤에도 그 전 정의를 읽는다")
                .isEqualTo("<div>v1</div>");
        assertThat(crudService.version(reportId, 2L, ReportActor.owner("version-owner")).datasetsJson())
                .as("dataset 정의도 함께 남는다")
                .contains("SELECT 1");
    }

    @Test
    void aReportWithoutHistoryKeepsWhatItWasBeforeTheFirstOverwrite() {
        stand("version-old", Set.of());
        Long reportId = crudService.save(request("옛 보고서", "<div>before</div>"), "version-old").getReportId();
        // 이 기능 전에 저장된 보고서 — Report Version 칸이 없다.
        textStoreService.deleteByEntity(TextStoreEntityType.CUSTOM_REPORT_VERSION, String.valueOf(reportId));

        crudService.update(reportId, request("옛 보고서", "<div>after</div>"), ReportActor.owner("version-old"), SaveOrigin.OWNER);
        em.flush();

        List<VersionHead> versions = crudService.versions(reportId, ReportActor.owner("version-old"));
        assertThat(versions).extracting(VersionHead::trigger).containsExactly(Trigger.SAVE, Trigger.UNTRACKED);
        assertThat(versions.get(1).byOwner()).as("누가 만든 모습인지 모른다").isNull();
        assertThat(crudService.version(reportId, versions.get(1).id(), ReportActor.owner("version-old")).templateSource())
                .isEqualTo("<div>before</div>");
    }

    @Test
    void anOperatorsSaveIsToldApartFromTheOwners() {
        stand("version-owner2", Set.of());
        stand("version-boss", UserFixtures.OPERATOR_ROLES);
        Long reportId = crudService.save(request("고객 보고서", "<div>mine</div>"), "version-owner2").getReportId();

        crudService.update(reportId, request("고객 보고서", "<div>fixed</div>"), ReportActor.operator("version-boss"),
                SaveOrigin.DELEGATED);
        // 대리 저장은 소유자로 풀린 뒤에 내려온다 — 시킨 사람은 호출자가 넘긴다.
        crudService.update(reportId, request("고객 보고서", "<div>fixed again</div>"), ReportActor.owner("version-owner2"),
                SaveOrigin.DELEGATED);
        em.flush();

        assertThat(crudService.versions(reportId, ReportActor.owner("version-owner2")))
                .extracting(VersionHead::byOwner).containsExactly(false, false, true);
    }

    @Test
    void someoneWhoCanOnlyReadASharedReportHasNoVersions() {
        stand("version-sharer", UserFixtures.OPERATOR_ROLES);
        stand("version-peer", Set.of());
        Long reportId = crudService.save(request("공용", "<div>shared</div>"), "version-sharer").getReportId();
        crudService.share(reportId, "version-sharer");
        em.flush();

        assertThatThrownBy(() -> crudService.versions(reportId, ReportActor.owner("version-peer")))
                .as("불러오는 것은 고치는 일이다")
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> crudService.version(reportId, 1L, ReportActor.owner("version-peer")))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void onlyTheRecentVersionsAreKept() {
        stand("version-busy", Set.of());
        Long reportId = crudService.save(request("자주 고침", "<div>0</div>"), "version-busy").getReportId();
        int extra = 5;
        for (int i = 1; i < ReportVersionService.DEFAULT_KEEP + extra; i++) {
            crudService.update(reportId, request("자주 고침", "<div>" + i + "</div>"), ReportActor.owner("version-busy"), SaveOrigin.OWNER);
        }
        em.flush();

        List<VersionHead> versions = crudService.versions(reportId, ReportActor.owner("version-busy"));
        assertThat(versions).hasSize(ReportVersionService.DEFAULT_KEEP);
        assertThat(versions.get(versions.size() - 1).id()).isEqualTo(extra + 1L);
        assertThatThrownBy(() -> crudService.version(reportId, 1L, ReportActor.owner("version-busy")))
                .isInstanceOf(BusinessException.class);
        assertThat(body(reportId, "<div>0</div>"))
                .as("밀려난 것만 가리키던 본문은 남지 않는다")
                .isNull();
        assertThat(body(reportId, "SELECT 1"))
                .as("남은 것도 가리키는 본문은 지우지 않는다")
                .isEqualTo("SELECT 1");
    }

    @Test
    void aBodyThatDidNotChangeIsStoredOnce() {
        stand("version-dedup", Set.of());
        Long reportId = crudService.save(request("본문만 바뀜", "<div>a</div>"), "version-dedup").getReportId();
        crudService.update(reportId, request("본문만 바뀜", "<div>b</div>"), ReportActor.owner("version-dedup"), SaveOrigin.OWNER);
        crudService.update(reportId, request("본문만 바뀜", "<div>a</div>"), ReportActor.owner("version-dedup"), SaveOrigin.OWNER);
        em.flush();

        assertThat(crudService.versions(reportId, ReportActor.owner("version-dedup")))
                .as("같은 본문으로 돌아온 저장도 Report Version 이다 — 직전과 다르다")
                .hasSize(3);
        assertThat(bodyRows(reportId))
                .as("본문 둘(a·b)과 바뀌지 않은 칸들이 한 벌씩 — 저장 수만큼 쌓이지 않는다")
                .isEqualTo(2 + unchangedFields(reportId));
        assertThat(crudService.version(reportId, 1L, ReportActor.owner("version-dedup")).templateSource())
                .isEqualTo("<div>a</div>");
    }

    @Test
    void aFileThatDidNotChangeIsStoredOnce() {
        stand("version-files", Set.of());
        String before = vfs("<main>v1</main>", "render(1)");
        String after = vfs("<main>v1</main>", "render(2)");
        Long reportId = crudService.save(request("파일 하나만 바뀜", before), "version-files").getReportId();
        crudService.update(reportId, request("파일 하나만 바뀜", after), ReportActor.owner("version-files"), SaveOrigin.OWNER);
        em.flush();

        assertThat(bodyRows(reportId))
                .as("본문은 파일마다 한 벌 — index.html 하나, ui/render.js 둘")
                .isEqualTo(3 + unchangedFields(reportId));
        assertThat(crudService.version(reportId, 1L, ReportActor.owner("version-files")).templateSource())
                .as("합친 본문은 저장된 글 그대로다")
                .isEqualTo(before);
        assertThat(crudService.version(reportId, 2L, ReportActor.owner("version-files")).templateSource())
                .isEqualTo(after);
    }

    @Test
    void anUnreadableVersionListDoesNotBlockTheSave() {
        stand("version-broken", Set.of());
        Long reportId = crudService.save(request("깨진 목록", "<div>v1</div>"), "version-broken").getReportId();
        // 깨진 JSON, 그리고 롤링 배포 중 새 판이 쓴 모르는 Trigger.
        for (String unreadable : List.of("[{not json", "[{\"id\":1,\"trigger\":\"FROM_A_NEWER_RELEASE\"}]")) {
            textStoreService.write(TextStoreEntityType.CUSTOM_REPORT_VERSION, String.valueOf(reportId),
                    ReportVersionService.LOG_FIELD, unreadable);

            crudService.update(reportId, request("깨진 목록", "<div>" + unreadable.length() + "</div>"),
                    ReportActor.owner("version-broken"), SaveOrigin.OWNER);
            em.flush();

            assertThat(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(reportId),
                    "templateSource"))
                    .as("Report Version 은 부가 기록이다 — 못 남겨도 보고서는 저장된다")
                    .isEqualTo("<div>" + unreadable.length() + "</div>");
            assertThat(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT_VERSION, String.valueOf(reportId),
                    ReportVersionService.LOG_FIELD))
                    .as("목록은 덮지 않는다 — 새 판이 쓴 이력이면 덮는 순간 사라진다")
                    .isEqualTo(unreadable);
        }
    }

    @Test
    void deletingTheReportDeletesItsVersions() {
        stand("version-gone", Set.of());
        Long reportId = crudService.save(request("지울 것", "<div>x</div>"), "version-gone").getReportId();
        crudService.update(reportId, request("지울 것", "<div>y</div>"), ReportActor.owner("version-gone"), SaveOrigin.OWNER);

        crudService.delete(reportId, ReportActor.owner("version-gone"));
        em.flush();

        assertThat(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT_VERSION, String.valueOf(reportId),
                ReportVersionService.LOG_FIELD)).isNull();
        assertThat(bodyRows(reportId)).isZero();
    }

    /** 보고서 본문을 쓰는 쪽(CanvasVirtualFs)과 같은 직렬화로 만든 파일 묶음. */
    private static String vfs(String indexHtml, String renderJs) {
        Map<String, String> files = new TreeMap<>();
        files.put("index.html", indexHtml);
        files.put("ui/render.js", renderJs);
        try {
            return JsonMappers.DEFAULT.writeValueAsString(files);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String body(Long reportId, String text) {
        return textStoreService.read(TextStoreEntityType.CUSTOM_REPORT_VERSION,
                ReportVersionService.bodyKey(reportId, Hashes.sha256Hex(text)),
                ReportVersionService.BODY_FIELD);
    }

    private long bodyRows(Long reportId) {
        return em.createQuery("SELECT COUNT(DISTINCT t.entityId) FROM TextStore t "
                        + "WHERE t.entityType = :type AND t.entityId LIKE :prefix", Long.class)
                .setParameter("type", TextStoreEntityType.CUSTOM_REPORT_VERSION.code())
                .setParameter("prefix", reportId + ":%")
                .getSingleResult();
    }

    /** 이 보고서의 저장에서 안 바뀌는 칸(질문·SQL·datasetsJson) 중 값이 있는 것의 수. */
    private long unchangedFields(Long reportId) {
        return ReportVersionService.FIELDS.stream()
                .filter(f -> !"templateSource".equals(f))
                .map(f -> textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(reportId), f))
                .filter(v -> v != null && !v.isEmpty())
                .count();
    }

    private static ReportSaveRequest request(String title, String templateSource) {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle(title);
        request.setUserQuestion("이 범위의 매출을 보여줘");
        request.setSqlQuery("SELECT 1");
        request.setTemplateSource(templateSource);
        return request;
    }

    private void stand(String userId, Set<QuviRole> roles) {
        User user = quviUserRepository.findLive(userId)
                .orElseGet(() -> {
                    User created = quviUserRepository.saveAndFlush(User.builder()
                            .userId(userId).userPwd("pw").userNm(userId).build());
                    UserFixtures.grant(userRoleRepository, userId, roles);
                    return created;
                });
        user.assignUniverse(UNIVERSE);
        quviUserRepository.saveAndFlush(user);
        em.flush();
    }
}
