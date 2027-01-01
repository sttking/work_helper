package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.AttachedNote;
import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.words.Words;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * Purpose: invariant — 말과 함께 보낸 첨부는 그 말의 기록에 이름·크기로 남고 모델이 받는 말은 사람이 친 글 그대로다. 첨부가 이번 답에
 * 쓰이지 못하면(작업 공간이 없는 배포, 작업 공간에 없는 이름) 그 사실을 사람에게 알린다 — 말하지 않으면 사람은 그 파일을 보고 답했다고
 * 믿는다. quvi {@code OrchestratorAttachmentStagingNoticeTest} 의 주장을 옮겼다.
 *
 * Rule: DOC-I8
 */
class NativeLoopAttachmentsTest {

    private static final String USER = "user-1";
    private static final String SESSION = "conv-att";

    @TempDir
    Path root;

    private FakeMcpServer mcp;
    private SessionWorkspaceService files;
    private OrchestratorSession session;
    private EventLog log;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        files = SessionWorkspaceService.at(root, 5 * 1024 * 1024, 7);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private ScriptedLlm open(Workspace workspace) {
        return open(workspace, new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("ok"));
    }

    private ScriptedLlm open(Workspace workspace, ScriptedLlm llm) {
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT).open(new OpenRequest(SESSION, Optional.empty(),
                TurnSetup.NONE, workspace, new McpEntry(mcp.address(), () -> "tok"), CredentialSource.none(),
                SandboxTier.TIER_0));
        log = new EventLog();
        session.events().subscribe(log);
        return llm;
    }

    private Workspace workspace() {
        return new Workspace(files, new WorkspaceExtracts(new FileTextExtractor()), USER);
    }

    private void run(UserInput input) throws Exception {
        session.say(input);
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
    }

    private Entry.UserMessage said() {
        return log.of(OrchestratorEvent.EntryCompleted.class).stream().map(OrchestratorEvent.EntryCompleted::entry)
                .filter(Entry.UserMessage.class::isInstance).map(Entry.UserMessage.class::cast).findFirst().orElseThrow();
    }

    private List<String> notices() {
        return log.of(OrchestratorEvent.Notice.class).stream().map(OrchestratorEvent.Notice::message).toList();
    }

    @Test
    void theMessageCarriesItsAttachmentsAndTheModelGetsTheWordsAsTyped() throws Exception {
        files.put(USER, SESSION, "지난주 보고서.csv", "a,b\n".getBytes(StandardCharsets.UTF_8));
        ScriptedLlm llm = open(workspace());

        run(new UserInput("이 양식으로", null, "ko", List.of("지난주 보고서.csv")));

        assertThat(ScriptedLlm.lastUserText(llm.requests.get(0))).endsWith("이 양식으로").doesNotContain("📎");
        assertThat(said().text()).isEqualTo("이 양식으로");
        assertThat(said().attachments()).containsExactly(new Entry.Attached("지난주 보고서.csv", 4L));
        assertThat(notices()).isEmpty();
    }

    @Test
    void aMessageWithoutAttachmentsCarriesNone() throws Exception {
        open(workspace());

        run(new UserInput("hello"));

        assertThat(said().attachments()).isEmpty();
        assertThat(notices()).isEmpty();
    }

    @Test
    void anAttachmentNotInTheWorkspaceIsToldToThePersonInTheirLanguage() throws Exception {
        files.put(USER, SESSION, "kept.csv", "a".getBytes(StandardCharsets.UTF_8));
        open(workspace());

        run(new UserInput("summarize", null, "en", List.of("kept.csv", "gone.csv")));

        assertThat(notices()).containsExactly(Words.in("en", "files.notStaged", "name", "gone.csv"));
        assertThat(log.of(OrchestratorEvent.Notice.class)).allSatisfy(n -> assertThat(n.level()).isEqualTo("warn"));
    }

    private List<Entry.UserMessage> allSaid() {
        return log.of(OrchestratorEvent.EntryCompleted.class).stream().map(OrchestratorEvent.EntryCompleted::entry)
                .filter(Entry.UserMessage.class::isInstance).map(Entry.UserMessage.class::cast).toList();
    }

    private static ScriptedLlm slow() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenLoad("slow").thenTool("call-1", "slow", Map.of());
    }

    // The turn waits in a tool, and the file comes after it began.
    private void runningThenUploaded() throws Exception {
        session.say(new UserInput("first question"));
        assertThat(mcp.slowStarted.await(20, TimeUnit.SECONDS)).isTrue();
        files.put(USER, SESSION, "shot.png", "png!".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void anAttachmentSentWhileTheTurnRunsReachesTheModelWithItsWordsAndStandsUnderThem() throws Exception {
        ScriptedLlm llm = open(workspace(), slow().thenText("done"));
        runningThenUploaded();

        assertThat(session.say(new UserInput("what is wrong here", null, "en", List.of("shot.png")))).isEqualTo(SayMode.JOINED);
        assertThat(session.untaken()).containsExactly(new AttachedNote.Words("what is wrong here", List.of("shot.png")));
        mcp.slowRelease.countDown();
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);

        assertThat(ScriptedLlm.lastUserText(llm.requests.get(2))).startsWith("what is wrong here").contains("\"shot.png\"");
        assertThat(allSaid()).extracting(Entry.UserMessage::text).containsExactly("first question", "what is wrong here");
        assertThat(allSaid().get(1).attachments()).containsExactly(new Entry.Attached("shot.png", 4L));
        assertThat(notices()).isEmpty();
    }

    @Test
    void attachmentsNotTakenGoIntoTheNextTurnWithTheirOwnWords() throws Exception {
        ScriptedLlm llm = open(workspace(), slow().thenText("the next answer"));
        runningThenUploaded();
        session.say(new UserInput("by month"));
        session.say(new UserInput("like this", null, "en", List.of("shot.png")));

        session.interrupt();
        mcp.slowRelease.countDown();
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted c && c.status() == WorkflowStatus.COMPLETED);

        theFileStandsUnderItsOwnWords();
        assertThat(ScriptedLlm.lastUserText(llm.requests.get(llm.requests.size() - 1))).contains("like this")
                .contains("\"shot.png\"");
    }

    @Test
    void attachmentsNoTurnTakesStayInTheConversationWithTheirWords() throws Exception {
        open(workspace(), slow());
        runningThenUploaded();
        session.say(new UserInput("by month"));
        session.say(new UserInput("like this", null, "en", List.of("shot.png")));

        session.interruptOnly();
        mcp.slowRelease.countDown();
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);

        theFileStandsUnderItsOwnWords();
    }

    private void theFileStandsUnderItsOwnWords() {
        assertThat(allSaid()).extracting(Entry.UserMessage::text).containsExactly("first question", "by month", "like this");
        assertThat(allSaid()).extracting(Entry.UserMessage::attachments)
                .containsExactly(List.of(), List.of(), List.of(new Entry.Attached("shot.png", 4L)));
    }

    @Test
    void withoutAWorkspaceTheAttachmentsAreToldUnusedOnce() throws Exception {
        open(Workspace.none());

        run(new UserInput("요약해 줘", null, "ko", List.of("a.csv", "b.csv")));

        assertThat(notices()).containsExactly(Words.in("ko", "files.noWorkspace"));
    }
}
