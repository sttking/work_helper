package com.daquv.quvi.controller;

import com.daquv.quvi.BaseIntegrationTest;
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
import com.daquv.quvi.service.canvas.CanvasVirtualFs;
import com.daquv.quvi.service.mcp.server.McpDataEndpointService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore;
import com.daquv.quvi.service.report.ReportActor;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.workspace.WorkspaceHtmlData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — MCP 서버가 꺼져 있어도 보고서를 지우면 그 보고서에만 끼워 있던 주인의 Data Endpoint 가 함께 지워진다.
 * 켜져 있던 동안 만든 endpoint 가 남아 다시 켠 뒤 주인의 한도를 차지하지 않는다.
 *
 * <p>보고서 삭제가 commit 되어야 endpoint 를 지우므로 테스트 트랜잭션을 끄고({@code NOT_SUPPORTED}) 만든 것은 끝에 지운다.
 *
 * Rule: CR-I28
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class ReportDeleteWithMcpServerOffRemovesItsDataEndpointsTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 880_821L;
    private static final String OWNER = "u-report-endpoint-off-a";

    @Autowired private ApplicationContext context;
    @Autowired private ReportCrudService crudService;
    @Autowired private ReportRepository reportRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private UserRepository userRepository;
    @Autowired private McpDataEndpointStore endpointStore;
    @Autowired private SavedSqlRepository savedSqlRepository;
    @Autowired private TransactionTemplate tx;

    @AfterEach
    void cleanUp() {
        tx.executeWithoutResult(status -> {
            for (Report report : reportRepository.findByUserId(OWNER)) {
                textStoreService.deleteByEntity(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(report.getReportId()));
                reportRepository.delete(report);
            }
            endpointStore.list(OWNER).forEach(endpoint -> endpointStore.delete(endpoint.endpointId(), OWNER));
            userRepository.findById(OWNER).ifPresent(userRepository::delete);
        });
    }

    @Test
    void deletingAReportDeletesTheOwnersEndpointsOnlyItEmbedsWhileTheServerIsOff() throws Exception {
        assertThat(context.getBeanNamesForType(McpDataEndpointService.class)).as("서버가 꺼진 배포").isEmpty();
        User user = User.builder().userId(OWNER).userPwd("pw").userNm(OWNER).build();
        user.assignUniverse(UNIVERSE);
        tx.executeWithoutResult(status -> userRepository.save(user));
        String onlyHere = endpoint();
        String alsoInAnother = endpoint();
        Report deleted = report(onlyHere, alsoInAnother);
        Report another = report(alsoInAnother);

        crudService.delete(deleted.getReportId(), ReportActor.owner(OWNER));

        assertThat(endpointStore.load(onlyHere, OWNER)).as("이 보고서에만 끼운 것은 함께 지워진다").isEmpty();
        assertThat(endpointStore.load(alsoInAnother, OWNER)).as("주인의 다른 보고서에 끼운 것은 남는다").isPresent();

        crudService.delete(another.getReportId(), ReportActor.owner(OWNER));

        assertThat(endpointStore.load(alsoInAnother, OWNER)).as("마지막으로 끼운 보고서가 지워지면 함께 지워진다").isEmpty();
    }

    private String endpoint() {
        return tx.execute(status -> {
            SavedSql row = savedSqlRepository.save(SavedSql.builder()
                    .userId(OWNER).universeId(UNIVERSE).source(SavedSqlSource.ENDPOINT).build());
            return endpointStore.create(OWNER, "질문", row.getBookmarkId()).endpointId();
        });
    }

    private Report report(String... endpointIds) throws Exception {
        Report report = tx.execute(status -> reportRepository.save(Report.builder()
                .userId(OWNER).universeId(UNIVERSE).title("r").build()));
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
