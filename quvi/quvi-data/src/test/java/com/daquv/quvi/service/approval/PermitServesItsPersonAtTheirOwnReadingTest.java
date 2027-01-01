package com.daquv.quvi.service.approval;

import com.daquv.quvi.controller.DownloadLinkController;
import com.daquv.quvi.controller.WorkflowController;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowsService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.nl2sql.Nl2sqlRowsFileService;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

/**
 * Purpose: invariant — Permit 는 질문한 사람이 채팅 화면에서 여는 표 page 와 그 사람이 자기 화면에서 받는 내려받기에만 선다. 같은 사람이
 * 같은 결과를 읽어도 바깥 agent 의 MCP 읽기·Trace·알림 근거 표·이어 읽기·답 문장, 그 사람의 신원으로 오는 위임 호출의 내려받기·결과 파일
 * 링크는 Permit 를 보지 않고 그 출구의 판정으로 가린다. Permit 를 묻는 자리와 그 길을 여는 자리는 정해진 몇 곳뿐이다.
 *
 * Rule: AP-I8, DM-O14
 */
class PermitServesItsPersonAtTheirOwnReadingTest extends PermitOverStoredResultTest {

    @Test
    void everyReadThatIsNotTheAskersTablePageOrDownloadKeepsItsOwnVerdictWhileThePermitHolds() {
        Long universeId = universe();
        String asker = person(universeId);
        String workflowId = turnAskedBy(universeId, asker);
        grantPermit(universeId, asker, workflowId, 5);
        actAs(asker);
        Nl2sqlResultRowsService rows = rows();
        assertThat(permitService().holdsMaskingRelease(asker, workflowId, ITEM)).isTrue();

        // MCP 의 행 읽기와 같은 길 — 표본 page, 이어 읽기, 내려받기 전량.
        assertThat(rows.page(workflowId, 0, 0, 10).getRows().get(0)).containsExactly(MASKED, MASKED, MASKED, DEPT);
        assertThat(rows.leadingRows(workflowId, 0, 10).getRows().get(0)).containsExactly(MASKED, MASKED, MASKED, DEPT);
        assertThat(drain(rows.allRows(workflowId, 0)).get(0)).containsExactly(MASKED, MASKED, MASKED, DEPT);
        // 화면 표시 없이 질문한 사람의 신원으로 연 결과 파일 링크와 알림 응답 화면의 내려받기.
        assertThat(drain(rows.allRowsAsViewer(workflowId, 0)).get(0)).containsExactly(MASKED, MASKED, MASKED, DEPT);
        // 알림 응답 화면의 근거 표와 이어 읽기.
        assertThat(storage.noticedPage(workflowId, 0, 10).getRows().get(0))
                .containsExactly(MASKED, MASKED, MASKED, DEPT);
        assertThat(rows.continueAsViewer(workflowId, 0, 0, 10).rows().get(0))
                .containsExactly(MASKED, MASKED, MASKED, DEPT);
        // Trace 의 결과 읽기 — 질문한 사람이 customer 이면 customer 판정이다.
        Nl2sqlResultPageDto trace = storage.findTracePage(workflowId, 0, 0, 10).orElseThrow();
        assertThat(trace.getRows().get(0)).containsExactly(MASKED, MASKED, MASKED, DEPT);
        // 답 문장과 agent 가 읽는 원본.
        assertThat(storage.readDisplayAnswer(workflowId, false)).doesNotContain(NAME).doesNotContain(SSN);
        assertThat(storage.readAllRows(workflowId, 0).rows().get(0)).containsExactly(NAME, MEMO, SSN, DEPT);
        assertThat(permitUses(asker)).as("Permit 를 쓴 읽기가 없었다").isEmpty();
    }

    @Test
    void aDownloadUnderTheAskersIdentityThatDoesNotComeFromTheirOwnScreenKeepsItsOwnVerdict() throws Exception {
        Long universeId = universe();
        String asker = person(universeId);
        String workflowId = turnAskedBy(universeId, asker);
        grantPermit(universeId, asker, workflowId, 5);
        actAs(asker);
        Nl2sqlRowsFileService files = new Nl2sqlRowsFileService(rows());
        WorkflowController rest = new WorkflowController(null, rows(), files, null);
        DownloadLinkSigner signer = new DownloadLinkSigner(new byte[32], Clock.systemUTC());
        DownloadLinkController links = new DownloadLinkController(signer, files, null, null);
        String link = signer.rowsToken(workflowId, 0, Nl2sqlRowsFileService.CSV);

        // API Key 와 질문한 사람의 신원으로 오는 위임 호출 — 응답이 건넨 내려받기 경로와 결과 파일 링크.
        assertThat(body(rest.getRowsCsv(workflowId, 0, false))).doesNotContain(NAME).doesNotContain(MEMO);
        assertThat(body(rest.getRowsXlsx(workflowId, 0, false))).isNotEmpty();
        assertThat(body(links.rows(link, false))).doesNotContain(NAME).doesNotContain(MEMO);
        assertThat(permitUses(asker)).as("그 사람의 열람이 아닌 내려받기는 Permit 를 쓰지 않는다").isEmpty();

        // 질문한 사람이 자기 화면에서 받는 내려받기와 그 사람이 로그인해 연 링크.
        assertThat(body(rest.getRowsCsv(workflowId, 0, true)))
                .contains(NAME).contains(MEMO).doesNotContain(SSN);
        assertThat(body(links.rows(link, true)))
                .contains(NAME).contains(MEMO).doesNotContain(SSN);
        assertThat(permitUses(asker)).hasSize(2);
    }

    @Test
    void theOwnScreenMarkOnTheRequestIsWhatOpensThePermitAtEveryDoor() throws Exception {
        Long universeId = universe();
        String asker = person(universeId);
        String workflowId = turnAskedBy(universeId, asker);
        grantPermit(universeId, asker, workflowId, 5);
        actAs(asker);
        Nl2sqlRowsFileService files = new Nl2sqlRowsFileService(rows());
        DownloadLinkSigner signer = new DownloadLinkSigner(new byte[32], Clock.systemUTC());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new WorkflowController(null, rows(), files, null),
                        new DownloadLinkController(signer, files, null, null)).build();
        String page = "/workflow/" + workflowId + "/sqls/0/rows";
        String link = "/files/rows/" + signer.rowsToken(workflowId, 0, Nl2sqlRowsFileService.CSV);

        mvc.perform(get(page).param("limit", "10")).andExpect(jsonPath("$.data.rows[0][0]").value(MASKED));
        for (String file : List.of(page + ".csv", page + ".xlsx", link)) {
            mvc.perform(get(file)).andExpect(request().asyncStarted()).andReturn().getAsyncResult();
        }
        assertThat(permitUses(asker)).as("표시가 없는 읽기").isEmpty();

        // 헤더 이름은 web_quvi·quring-web 이 싣는 글자 그대로다 — 한쪽만 바뀌면 승인이 아무것도 풀지 못한다.
        mvc.perform(get(page).param("limit", "10").header("X-Quvi-Chat-Screen", "true"))
                .andExpect(jsonPath("$.data.rows[0][0]").value(NAME))
                .andExpect(jsonPath("$.data.rows[0][2]").value(MASKED));
        assertThat(permitUses(asker)).hasSize(1);
        for (String file : List.of(page + ".csv", page + ".xlsx", link)) {
            mvc.perform(get(file).header("X-Quvi-Chat-Screen", "true"))
                    .andExpect(request().asyncStarted()).andReturn().getAsyncResult();
        }
        assertThat(permitUses(asker)).as("표 page, 내려받기 둘, 결과 파일 링크").hasSize(4);
    }

    private static String body(ResponseEntity<StreamingResponseBody> response) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        response.getBody().writeTo(out);
        return out.toString(StandardCharsets.UTF_8);
    }

    @Test
    void thePermitDoesNotChangeWhatIsPersisted() {
        Long universeId = universe();
        String asker = person(universeId);
        String workflowId = turnAskedBy(universeId, asker);
        grantPermit(universeId, asker, workflowId, 5);
        actAs(asker);
        Nl2sqlResultRowsService rows = rows();
        rows.pageForAsker(workflowId, 0, 0, 10);
        drain(rows.allRowsForAsker(workflowId, 0));

        assertThat(storage.readDisplayPlan(workflowId, 0, false)).containsOnlyKeys(0, 1, 2);
        assertThat(storage.readDisplayAnswer(workflowId, false)).doesNotContain(NAME).doesNotContain(SSN);
        assertThat(storage.readRecordAnswer(workflowId)).doesNotContain(SSN);
        assertThat(storage.readAllRows(workflowId, 0).rows().get(0)).containsExactly(NAME, MEMO, SSN, DEPT);
    }

    @Test
    void onlyTheRowsServiceAsksForAPermitAndOnlyTheTableAndDownloadDoorsOpenItsPath() {
        JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.daquv.quvi");

        Set<String> askers = new TreeSet<>();
        Set<String> doors = new TreeSet<>();
        Set<String> fileDoors = new TreeSet<>();
        for (JavaClass c : classes) {
            for (JavaMethodCall call : c.getMethodCallsFromSelf()) {
                JavaClass owner = call.getTargetOwner();
                if (owner.isEquivalentTo(PermitService.class)
                        && (call.getName().equals("holdsMaskingRelease") || call.getName().equals("maskingReleasePermit"))
                        && !c.isEquivalentTo(PermitService.class)) {
                    askers.add(c.getSimpleName());
                }
                boolean liftedPath = owner.isEquivalentTo(Nl2sqlResultRowsService.class)
                        && (call.getName().equals("pageForAsker") || call.getName().equals("allRowsForAsker")
                                || call.getName().equals("allRowsForAskerAsViewer"));
                boolean liftedFile = owner.isEquivalentTo(Nl2sqlRowsFileService.class)
                        && (call.getName().equals("fileForAsker") || call.getName().equals("fileForAskerAsViewer"));
                if (liftedFile && !c.isEquivalentTo(Nl2sqlRowsFileService.class)) {
                    fileDoors.add(c.getSimpleName());
                }
                boolean liftedStorage = owner.isEquivalentTo(Nl2sqlResultStorageService.class)
                        && (call.getName().equals("getPageLifted") || call.getName().equals("streamLiftedRows"));
                if ((liftedPath || liftedStorage) && !c.isEquivalentTo(Nl2sqlResultRowsService.class)) {
                    doors.add(c.getSimpleName());
                }
            }
        }

        assertThat(askers).as("Permit 를 쥐었는지 묻는 자리").containsExactly("Nl2sqlResultRowsService");
        assertThat(doors).as("Permit 로 연 행 길을 부르는 자리")
                .containsExactly("Nl2sqlRowsFileService", "WorkflowController");
        assertThat(fileDoors).as("Permit 로 연 파일을 내는 컨트롤러")
                .containsExactly("DownloadLinkController", "WorkflowController");
    }
}
