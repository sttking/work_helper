package com.daquv.quvi.controller;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.service.canvas.CanvasVirtualFs;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import com.daquv.quvi.service.report.ReportActor;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore;
import com.daquv.quvi.service.workspace.WorkspaceHtmlData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 보고서를 지우면 그 보고서에 끼워 있던 주인의 Data Endpoint 가 함께 지워진다. 주인의 다른 보고서에 아직
 * 끼워 있는 것과 남의 것은 남는다. 지우는 쪽이 그것을 아직 부른다고 밝히면(옮긴 앱) 남는다. 그 지우기는
 * 주인의 줄을 놓기 전에 commit 된다 — 줄을 이어받은 같은 사람의 등록은
 * 지운 뒤의 개수를 센다.
 *
 * <p>보고서 삭제가 commit 되어야 endpoint 를 지우므로 테스트 트랜잭션으로 감싸지 않고, 만든 것은 끝에 지운다.
 *
 * <p>컨텍스트는 {@link McpServerDataEndpointBoundaryTest} 와 같은 설정으로 띄워 캐시를 공유한다 —
 * Data Endpoint 는 MCP 서버가 켜진 배포에만 있다.
 *
 * Rule: CR-I28, MSF-IR6, MSF-SC20
 */
@SpringBootTest(
        classes = {QuviApplication.class, McpServerBoundaryTest.DisableWebSocketConfig.class},
        properties = {
                "quvi.mcp-server.enabled=true",
                "quvi.mcp-server.stream-enabled=true",
                "quvi.mcp-event.enabled=true",
                "quvi.auth.login-pause.max-failures=0",
                "spring.main.allow-bean-definition-overriding=true"
        }
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ResourceLock("h2-mcp-server-boundary")
@TestPropertySource(properties = TestDatabases.OWN + "mcp-server-boundary" + TestDatabases.OPTIONS)
class ReportDeleteRemovesItsDataEndpointsTest {

    private static final Long UNIVERSE = 880_811L;
    private static final String OWNER = "u-report-endpoint-a";
    private static final String OTHER = "u-report-endpoint-b";

    @MockBean private SignedKeyVerifier signedKeyVerifier;
    @Autowired private ReportCrudService crudService;
    @Autowired private ReportRepository reportRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private UserRepository userRepository;
    @Autowired private McpDataEndpointStore endpointStore;
    @Autowired private SavedSqlRepository savedSqlRepository;
    @Autowired private McpDataEndpointService endpointService;
    @Autowired private TransactionTemplate tx;

    @AfterEach
    void cleanUp() {
        tx.executeWithoutResult(status -> {
            for (String userId : List.of(OWNER, OTHER)) {
                for (Report report : reportRepository.findByUserId(userId)) {
                    textStoreService.deleteByEntity(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(report.getReportId()));
                    reportRepository.delete(report);
                }
                endpointStore.list(userId).forEach(endpoint -> endpointStore.delete(endpoint.endpointId(), userId));
                userRepository.findById(userId).ifPresent(userRepository::delete);
            }
        });
    }

    @Test
    void deletingAReportDeletesTheOwnersEndpointsOnlyItEmbeds() throws Exception {
        standInUniverse(OWNER);
        standInUniverse(OTHER);
        String onlyHere = endpoint(OWNER);
        String alsoInAnother = endpoint(OWNER);
        String notEmbedded = endpoint(OWNER);
        String othersEndpoint = endpoint(OTHER);
        Report deleted = report(OWNER, onlyHere, alsoInAnother, othersEndpoint);
        Report another = report(OWNER, alsoInAnother);

        crudService.delete(deleted.getReportId(), ReportActor.owner(OWNER));

        assertThat(endpointStore.load(onlyHere, OWNER)).as("이 보고서에만 끼운 것은 함께 지워진다").isEmpty();
        assertThat(endpointStore.load(alsoInAnother, OWNER)).as("주인의 다른 보고서에 끼운 것은 남는다").isPresent();
        assertThat(endpointStore.load(notEmbedded, OWNER)).as("끼우지 않은 것은 남는다").isPresent();
        assertThat(endpointStore.load(othersEndpoint, OTHER)).as("남의 것은 남는다").isPresent();
        assertThat(endpointStore.list(OWNER)).extracting(McpDataEndpointStore.Endpoint::endpointId)
                .containsExactly(alsoInAnother, notEmbedded);

        crudService.delete(another.getReportId(), ReportActor.owner(OWNER));

        assertThat(endpointStore.load(alsoInAnother, OWNER)).as("마지막으로 끼운 보고서가 지워지면 함께 지워진다").isEmpty();
    }

    @Test
    void aDeleteAskedToKeepThemLeavesTheEndpointsOnlyItEmbeds() throws Exception {
        standInUniverse(OWNER);
        String onlyHere = endpoint(OWNER);
        Report deleted = report(OWNER, onlyHere);

        crudService.delete(deleted.getReportId(), ReportActor.owner(OWNER), true);

        assertThat(reportRepository.findById(deleted.getReportId())).isEmpty();
        assertThat(endpointStore.load(onlyHere, OWNER)).as("옮긴 앱이 아직 부르는 것은 남는다").isPresent();
    }

    @Test
    void theDeletionIsCommittedBeforeTheOwnersQueueLetsGoEvenInsideATransaction() {
        String endpointId = endpoint(OWNER);
        TransactionTemplate next = new TransactionTemplate(tx.getTransactionManager());
        next.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        tx.executeWithoutResult(status -> {
            assertThat(endpointService.deleteLeftByReport(OWNER, List.of(endpointId), Set::of))
                    .containsExactly(endpointId);
            // 줄이 풀린 지금 같은 사람의 등록이 여는 트랜잭션 — 지우기 전을 세면 지운 endpoint 가 상한을 차지한다.
            Integer seen = next.execute(s -> endpointStore.count(OWNER));
            assertThat(seen).as("다음 트랜잭션이 세는 endpoint").isZero();
        });
    }

    private void standInUniverse(String userId) {
        User user = User.builder().userId(userId).userPwd("pw").userNm(userId).build();
        user.assignUniverse(UNIVERSE);
        tx.executeWithoutResult(status -> userRepository.save(user));
    }

    private String endpoint(String owner) {
        return tx.execute(status -> {
            SavedSql row = savedSqlRepository.save(SavedSql.builder()
                    .userId(owner).universeId(UNIVERSE).source(SavedSqlSource.ENDPOINT).build());
            return endpointStore.create(owner, "질문", row.getBookmarkId()).endpointId();
        });
    }

    private Report report(String owner, String... endpointIds) throws Exception {
        Report report = tx.execute(status -> reportRepository.save(Report.builder()
                .userId(owner).universeId(UNIVERSE).title("r").build()));
        Map<String, Object> embedded = new LinkedHashMap<>();
        Map<String, Integer> datasets = new LinkedHashMap<>();
        for (String id : endpointIds) {
            embedded.put(id, Map.of("columns", List.of(), "rows", List.of()));
            datasets.put(id, datasets.size());
        }
        String html = WorkspaceHtmlData.bindToDatasets(
                WorkspaceHtmlData.embed("<html><head></head><body></body></html>", embedded), datasets);
        CanvasVirtualFs vfs = CanvasVirtualFs.empty();
        vfs.write("index.html", html);
        tx.executeWithoutResult(status -> textStoreService.write(TextStoreEntityType.CUSTOM_REPORT,
                String.valueOf(report.getReportId()), "templateSource", vfs.serialize()));
        return report;
    }
}
