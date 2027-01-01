package com.daquv.quviagent.runtime.tool;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.regex.Pattern;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.ToolSupervisor;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.sandbox.ExecRequest;
import com.daquv.quviagent.sandbox.ExecResult;
import com.daquv.quviagent.sandbox.Executor;
import com.daquv.quviagent.sandbox.SandboxFile;
import com.daquv.quviagent.sandbox.InterpreterExecutor;
import com.daquv.quviagent.sandbox.SandboxUnavailableException;
import com.daquv.quviagent.workspace.FileBody;
import com.daquv.quviagent.workspace.ReducedImage;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.Workspace;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.WorkspaceFileKinds;
import com.daquv.quviagent.workspace.WorkspaceImages;
import com.daquv.quviagent.workspace.shell.Shell;
import com.daquv.quviagent.workspace.shell.ShellCommand;
import com.daquv.quviagent.workspace.shell.ShellIo;
import com.daquv.quviagent.workspace.shell.ShellLimits;
import com.daquv.quviagent.workspace.shell.ShellResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bash — 이 세션의 작업 공간 위에서 셸 스크립트 하나를 돌린다. 어디서 도는지는 샌드박스 단계의 {@link Executor} 가 정한다: 단계 0 은
 * 프로세스를 띄우지 않는 JVM 안의 셸이고 단계 1 은 대화의 컨테이너 안이다 — 어느 쪽이든 작업 공간 밖에 닿지 않고 쓰기는
 * {@code outputs/} 아래뿐이다. 올린 문서·표는 부르기 전에 글로 뽑아 원본 옆에 둔다({@link WorkspaceExtracts}). 셸이 쓴 csv·tsv 는
 * {@link TextFiles#textBytes} 로 지킨다. 그림은 {@code view} 명령이 다음 메시지로 보인다.
 */
public final class BashTool implements ToolHandler {

    public static final String NAME = "Bash";

    private static final Logger log = LoggerFactory.getLogger(BashTool.class);
    // 한 명령이 다루는 글의 상한 — 공유 JVM 이라 이 상한과 시간이 격리의 전부다.
    private static final long MAX_STREAM_CHARS = 20_000_000;
    private static final long REGEX_STEPS = 200_000_000;
    // 단계 0(해석기)의 시간 — 컨테이너 단계는 쓰지 않는다. 컨테이너는 자기 벽이 격리를 맡아 도구 호출 제한까지 돈다.
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    // 컨테이너 안 명령의 시간이 도구 호출 제한에서 비워 두는 몫 — 시간 초과 한 줄과 outputs/ 를 꺼내는 일이 그 안에 들어야 한다.
    private static final Duration CARRY_RESERVE = Duration.ofSeconds(30);
    // 한 호출이 쓰는 양 — 반복문이 공유 디스크를 채우지 못하게. 호출 뒤 다시 읽는 일(csv 지키기)도 이 안에 든다.
    private static final long MAX_WRITE_BYTES = 100_000_000;
    private static final int MAX_WRITE_FILES = 500;
    // 스캔한 문서 수천 개가 든 zip 하나의 까닭을 다 실으면 그 결과만으로 모델의 창이 넘친다.
    static final int MAX_UNREADABLE = 20;
    // 컨테이너 안의 셸은 JVM 의 view 를 부를 수 없다 — 프로세스 단계에서는 view 한 줄짜리 스크립트만 해석기가 받는다.
    private static final Pattern LONE_VIEW = Pattern.compile("\\s*view(\\s+[^;&|<>`$\\n]*)?\\s*");
    private static final String VIEW_SENTENCE = " view <image> shows a png, jpg, gif or webp (a large one as a reduced copy) in the next "
            + "message, for this turn only; where this model takes no images it says so — ask the user to describe it.";

    private final SessionWorkspaceService files;
    private final Executor executor;
    private final WorkspaceExtracts extracts;
    private final String userId;
    private final String sessionId;
    private final IntSupplier readBudgetChars;
    private final BooleanSupplier imageInput;
    private final Duration callLimit;

    /** 단계 0(해석기)의 Bash. */
    public BashTool(SessionWorkspaceService files, WorkspaceExtracts extracts, String userId, String sessionId,
                    IntSupplier readBudgetChars) {
        this(files, new InterpreterExecutor(files), extracts, userId, sessionId, readBudgetChars);
    }

    /** @param readBudgetChars 호출 한 번이 돌려주는 출력의 상한(글자) — 모델 창에서 정한다 */
    public BashTool(SessionWorkspaceService files, Executor executor, WorkspaceExtracts extracts, String userId,
                    String sessionId, IntSupplier readBudgetChars) {
        this(files, executor, extracts, userId, sessionId, readBudgetChars, () -> false);
    }

    public BashTool(SessionWorkspaceService files, Executor executor, WorkspaceExtracts extracts, String userId,
                    String sessionId, IntSupplier readBudgetChars, BooleanSupplier imageInput) {
        this(files, executor, extracts, userId, sessionId, readBudgetChars, imageInput,
                ToolSupervisor.Limits.DEFAULT.timeout());
    }

    /**
     * @param imageInput {@code view} 가 그림을 모델에 보여도 되는가 — 모델이 그림을 받고 배포가 그림 첨부를 열었을 때. 처음 묻는 모델은
     *                   provider 에 한 번 물어 기다린다(그림을 실제로 보이는 자리라서)
     * @param callLimit  이 턴의 도구 호출 제한({@link ToolSupervisor.Limits#timeout}) — 컨테이너 단계 명령의 시간 상한이 여기서 선다
     */
    public BashTool(SessionWorkspaceService files, Executor executor, WorkspaceExtracts extracts, String userId,
                    String sessionId, IntSupplier readBudgetChars, BooleanSupplier imageInput, Duration callLimit) {
        this.callLimit = callLimit;
        this.imageInput = imageInput;
        this.files = files;
        this.executor = executor;
        this.extracts = extracts;
        this.userId = userId;
        this.sessionId = sessionId;
        this.readBudgetChars = readBudgetChars;
    }

    /** 이 단계의 실행기가 말하는 셸({@link Executor#shell()})에 맞는 정의 — 부를 수 없는 것을 보이면 모델이 부른다. */
    public static ToolDefinition definition(String shell) {
        return definition(shell, ToolSupervisor.Limits.DEFAULT.timeout());
    }

    public static ToolDefinition definition(String shell, Duration callLimit) {
        return Executor.SHELL_PROCESS.equals(shell) ? processDefinition(maxCommandSeconds(callLimit)) : definition();
    }

    /** 컨테이너 단계 명령 하나의 시간 상한(초) — 도구 호출 제한에서 {@link #CARRY_RESERVE} 를 뺀 것. 0 이하면 제한 없음(0). null 이면 기본 제한을 쓴다. */
    static long maxCommandSeconds(Duration callLimit) {
        Duration limit = callLimit == null ? ToolSupervisor.Limits.DEFAULT.timeout() : callLimit;
        if (limit.isZero() || limit.isNegative()) {
            return 0;
        }
        return Math.max(1, limit.minus(CARRY_RESERVE).toSeconds());
    }

    // 같은 약속을 자기 도구를 가진 오케스트레이터에게는 orchestrator.instructions.prompt 가 말한다.
    private static final String EARLIER_VERSIONS = "The first time a turn changes a file that stood in outputs/ before it, "
            + "the version that stood there is kept as \"earlier versions/<name> (N).<ext>\" in the same top folder of "
            + "outputs/, a higher N being later; ls -l there shows when each was written. When the user asks for an "
            + "earlier one, tell them which there are, open it with OpenInCanvas to look at, and go back with cp over "
            + "the file — what stood there is kept in turn. Do not make copies of your own for this.";

    // 이것도 orchestrator.instructions.prompt 가 같은 약속을 말한다.
    private static final String WORKING_NOTES = "A file you keep to manage this conversation (a to-do list, progress notes), "
            + "also when the user asked you to keep one, goes under outputs/" + Workspace.NOTES_DIR + "/: it stays with the "
            + "conversation but is not attached. Whenever you change one, say in the answer what changed and in a few lines how "
            + "it stands now, without pasting it whole or calling it attached; move one that stands elsewhere under outputs/ "
            + "there first. What the user wants as a file, whatever its format, goes under outputs/ itself; when they ask for "
            + "one of these notes, copy it there with cp and it is attached.";

    private static ToolDefinition processDefinition(long maxSeconds) {
        boolean unlimited = maxSeconds <= 0;
        String limitSentence = unlimited
                ? "There is no default time limit; pass timeoutSeconds to cap a command that might hang."
                : "The limit is timeoutSeconds, at most " + maxSeconds
                        + ", and " + maxSeconds + " when you leave it out; ask for more only for a command that needs it "
                        + "(a build, a dependency download, a large clone), and run what may last longer than that in "
                        + "steps that each fit.";
        Map<String, Object> timeoutParam = unlimited
                ? Map.of("type", "integer", "minimum", 1,
                        "description", "Optional seconds this script may run before it is killed (exit 124). Omit for no limit")
                : Map.of("type", "integer", "minimum", 1, "maximum", maxSeconds,
                        "description", "Seconds this script may run before it is killed (exit 124). "
                                + "Default and maximum " + maxSeconds);
        return ToolDefinition.builder().name(NAME)
                .description("Runs a bash script in this conversation's sandbox — a Linux container with no network, started "
                        + "for this conversation and kept while it is used. The working directory is the workspace: the "
                        + "user's uploads and what you write under outputs/. Only what is under outputs/ reaches the user, "
                        + "and what you remove there cannot be undone; files created or changed there are attached "
                        + "under the answer when the turn ends. " + EARLIER_VERSIONS + " " + WORKING_NOTES + " Uploads and their extracted text are read-only; everywhere "
                        + "else in the workspace, and in $HOME, you may write tools and caches that stay while the "
                        + "conversation lasts and that the user never sees. Programs available: the "
                        + "usual shell tools, python3 (standard library), unzip and zip, pdftotext and pdftoppm, "
                        + "soffice --headless (LibreOffice: convert docx, pptx and xlsx to pdf; a doc, rtf, ppt or xls to docx, "
                        + "pptx or xlsx, which doc2md reads and WriteFile takes as template; to plain text only with "
                        + "--convert-to 'txt:Text (encoded):UTF8', or Korean is lost), doc2md (docx, pptx, "
                        + "xlsx and hwpx to markdown), and hwp2hwpx <file.hwp> <new.hwpx> (a Hangul document made into the .hwpx that WriteFile can change; "
                        + "say in the answer what its content-loss report lists), and heic2png <photo.heic> <new.png> [longest side] (an iPhone photo made into one view shows; "
                        + "2000 is enough to look at). No network, no environment variables of the service. "
                        + "A pdf, docx, pptx, hwp or hwpx is also read as the .md beside it (pptx as [Slide n] sections with "
                        + "speaker notes); an xlsx or xls as one .csv per sheet beside it, named <file>.<sheet>.csv; an eml or msg as its .md, which "
                        + "names the files that came with it, put beside it. A file that "
                        + "cannot be extracted is listed once in unreadable with the reason; "
                        + "past " + MAX_UNREADABLE + " of them only the first are listed and unreadableTotal counts all; the others have no text beside them. One call returns at most what "
                        + "this model's window allows; past that the output is cut and outputChars gives its full length — "
                        + "narrow it (grep, head, tail -c +N, sed -n) to read the rest. A call that runs past its time limit "
                        + "is killed, exits 124 and ends its output with \"bash: timed out after N seconds\" — that is a "
                        + "timeout, not a failure of the command. " + limitSentence
                        + VIEW_SENTENCE.replace("view <image>", "A script that is only view <image> (any path this shell reads, no variables)")
                        + " Returns output (stdout and stderr in order), exitCode, changed (files under outputs/ "
                        + "created or changed, with sizeBytes) and removed. A .csv or .tsv written here gets a BOM, and a "
                        + "cell that starts with = + - @ and is not a number gets a leading ' so a spreadsheet does not run "
                        + "it as a formula. The workspace is cleared after an idle retention period: when the user says "
                        + "they attached something and ls shows nothing, ask them to attach it again")
                .parameters(Map.of("type", "object", "required", List.of("command"),
                        "properties", Map.of("command", Map.of("type", "string", "minLength", 1,
                                "description", "One bash script, run from the workspace root; quote patterns and file names with spaces"),
                                "timeoutSeconds", timeoutParam)))
                .build();
    }

    public static ToolDefinition definition() {
        return ToolDefinition.builder().name(NAME)
                .description("Runs a shell script over this session's files — the user's uploads and what you write under "
                        + "outputs/ — to list, find, read, create, change, move or delete them. What it removes "
                        + "under outputs/ cannot be undone, and files created or changed are attached under the answer when "
                        + "the turn ends. " + EARLIER_VERSIONS + " " + WORKING_NOTES + " It is a shell inside this service, not a computer: no programs, network, "
                        + "environment variables or installs; paths are relative to the workspace, and only outputs/ can be "
                        + "written (uploads and their extracted text are read-only). Commands: ls find cat head tail wc grep "
                        + "sed sort uniq cut tr echo printf diff mkdir cp mv rm touch pwd cd basename dirname nl, with pipes, "
                        + "&& || ;, > >> <, here-documents and for loops; others are refused with the list. Write a text file "
                        + "(csv, json, md, html …) with a here-document: cat > outputs/page.html <<'EOF' … EOF. A pdf, docx, "
                        + "pptx, hwp or hwpx is read as the .md beside it (pptx as [Slide n] sections with speaker notes); an xlsx or "
                        + "xls as one .csv per sheet beside it, named <file>.<sheet>.csv, where line N is row N and field K "
                        + "is column K — so a cell's address for WriteFile's cells reads off it. A file that cannot be "
                        + "extracted (a locked document, a pdf without a text layer) is listed once in unreadable with the reason; "
                        + "past " + MAX_UNREADABLE + " of them only the first are listed and unreadableTotal counts all; the others have no text beside them — "
                        + "ask for pdf, docx or the data as a table. To change one place in a long file, find it with grep -n "
                        + "and read only that range with sed -n 'A,Bp' rather than the whole file. One call returns at most "
                        + "what this model's window allows; past that the output is cut and outputChars gives its full "
                        + "length — narrow it (grep, head, tail -c +N, sed -n) to read the rest." + VIEW_SENTENCE
                        + " Returns output (stdout and stderr in order), exitCode (grep finding nothing is 1, not a failure), changed (files under "
                        + "outputs/ created or changed, with sizeBytes) and removed. A .csv or .tsv written here gets a BOM, "
                        + "and a cell that starts with = + - @ and is not a number gets a leading ' so a spreadsheet does not "
                        + "run it as a formula. The workspace is cleared after an idle retention period: when the user says "
                        + "they attached something and ls shows nothing, ask them to attach it again")
                .parameters(Map.of("type", "object", "required", List.of("command"),
                        "properties", Map.of("command", Map.of("type", "string", "minLength", 1,
                                "description", "One script, run from the workspace root; quote patterns and file names with spaces"))))
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        Object command = arguments.get("command");
        if (!(command instanceof String script) || script.isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "command is required");
        }
        try {
            files.directory(userId, sessionId);
            List<WorkspaceExtracts.Unreadable> unreadable = extracts.sync(files, userId, sessionId);
            var before = files.list(userId, sessionId);
            Duration timeout = TIMEOUT;
            if (Executor.SHELL_PROCESS.equals(executor.shell())) {
                long max = maxCommandSeconds(callLimit);
                Object asked = arguments.get("timeoutSeconds");
                if (asked != null && !(asked instanceof Number n && n.doubleValue() >= 1
                        && n.doubleValue() == Math.rint(n.doubleValue()))) {
                    return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                            max <= 0 ? "timeoutSeconds must be a whole number of seconds, at least 1"
                                    : "timeoutSeconds must be a whole number of seconds, 1 to " + max);
                }
                if (max <= 0) {
                    timeout = asked == null ? Duration.ZERO : Duration.ofSeconds(((Number) asked).longValue());
                } else {
                    timeout = Duration.ofSeconds(asked == null ? max : Math.min(max, ((Number) asked).longValue()));
                }
            }
            ShellLimits limits = new ShellLimits(readBudgetChars.getAsInt(), MAX_STREAM_CHARS, REGEX_STEPS, timeout,
                    MAX_WRITE_BYTES, MAX_WRITE_FILES);
            Map<String, ShellCommand> commands = Map.of("view", new ViewCommand(imageInput, control,
                    path -> files.resolve(userId, sessionId, path), sandboxFiles()));
            ExecResult result = Executor.SHELL_PROCESS.equals(executor.shell()) && LONE_VIEW.matcher(script).matches()
                    ? viewInJvm(script, limits, commands)
                    : executor.run(new ExecRequest(userId, sessionId, script, limits, commands));
            var after = files.list(userId, sessionId);

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("output", result.output());
            data.put("exitCode", result.exitCode());
            if (result.truncated()) {
                data.put("outputChars", result.outputChars());
            }
            afterWrites(before, after, data);
            if (!unreadable.isEmpty()) {
                data.put("unreadable", unreadable.stream().limit(MAX_UNREADABLE)
                        .map(u -> Map.of("name", u.name(), "reason", u.reason())).toList());
                if (unreadable.size() > MAX_UNREADABLE) {
                    data.put("unreadableTotal", unreadable.size());
                }
            }
            return ToolResponse.success(data);
        } catch (SandboxUnavailableException e) {
            log.warn("Bash: the sandbox is unavailable: {}", e.toString());
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED,
                    "The sandbox is not available right now, so no command can run. Tell the person in one line that "
                            + "the sandbox cannot be used at the moment; do not retry it in this turn.");
        } catch (IOException | UncheckedIOException e) {
            log.warn("Bash failed: {}", e.toString());
            return ToolResponse.error(ToolResponse.FILE_READ_ERROR,
                    "The workspace could not be opened: " + files.failureReason(e));
        }
    }

    // 컨테이너 단계의 작업 공간에는 outputs/ 만 돌아온다 — 셸이 다른 자리에 만든 그림은 샌드박스에서 읽는다.
    private SandboxFiles sandboxFiles() {
        return Executor.SHELL_PROCESS.equals(executor.shell())
                ? path -> executor.readFile(userId, sessionId, path, WorkspaceImages.MAX_READ_BYTES) : null;
    }

    private interface SandboxFiles {
        Optional<SandboxFile> read(String path) throws IOException;
    }

    private ExecResult viewInJvm(String script, ShellLimits limits, Map<String, ShellCommand> commands)
            throws IOException {
        Shell shell = new Shell(files.open(userId, sessionId), limits);
        commands.forEach(shell::register);
        ShellResult r = shell.run(script);
        return new ExecResult(r.output(), r.exitCode(), r.outputChars(), r.truncated());
    }

    /**
     * {@code view <그림>} — 그림을 도구 결과가 아니라 이 iteration 뒤의 user 메시지로 보인다(글만 받는 provider 가 있다).
     * 모델이 그림을 받지 않으면 그렇게 답한다.
     *
     * @param local   작업 공간의 파일 — 셸이 읽는 상한보다 큰 그림도 줄여 보이므로 셸을 거치지 않는다
     * @param sandbox 작업 공간에 없는 파일을 읽는 곳. 셸이 작업 공간 위에서만 도는 단계는 null
     */
    private record ViewCommand(BooleanSupplier imageInput, WorkflowControl control,
                               Function<String, Optional<Path>> local, SandboxFiles sandbox)
            implements ShellCommand {
        @Override
        public int run(ShellIo io) throws IOException {
            if (io.args().size() != 1) {
                io.error("usage: view <image> — one png, jpg, gif or webp");
                return 2;
            }
            String operand = io.args().get(0);
            // 절대 경로와 작업 디렉토리를 벗어나는 경로는 작업 공간의 것이 아니다 — 샌드박스가 있으면 그쪽에 그대로 묻는다.
            boolean elsewhere = sandbox != null && (operand.startsWith("/") || operand.startsWith("..") || operand.contains("/.."));
            String path = elsewhere ? operand : io.resolve(operand);
            boolean here = !elsewhere && io.fs().exists(path) && !io.fs().isDirectory(path);
            SandboxFile there = here || sandbox == null ? null : sandbox.read(path).orElse(null);
            if (!here && there == null) {
                io.error(operand + ": No such file");
                return 1;
            }
            if (!imageInput.getAsBoolean()) {
                io.error(operand + ": the model in use does not take images — ask the user to describe it or to send the data as text");
                return 1;
            }
            String mediaType = WorkspaceImages.mediaType(operand);
            if (mediaType == null) {
                io.error(operand + ": not an image the model takes — png, jpg, gif and webp are shown; heic2png (a .heic photo) or soffice --convert-to png makes one where programs run");
                return 1;
            }
            if (!here && there.bytes() == null) {
                io.error(operand + ": " + there.size() / (1024 * 1024) + " MB — an image outside the workspace is shown up to "
                        + WorkspaceImages.MAX_READ_BYTES / (1024 * 1024) + " MB; make a smaller copy of it and view that");
                return 1;
            }
            ReducedImage image;
            try {
                Path file = here ? local.apply(path).orElse(null) : null;
                image = file != null ? ReducedImage.of(file, mediaType)
                        : ReducedImage.of(here ? io.fs().read(path) : there.bytes(), mediaType);
            } catch (IOException e) {
                log.warn("view of an image failed: {}", e.toString());
                io.error(operand + ": too large for the model as it is, and a smaller copy could not be made ("
                        + (e.getMessage() == null || e.getMessage().contains("/") ? "it could not be read" : e.getMessage())
                        + ") — make a smaller png or jpg copy and view that");
                return 1;
            }
            control.addFollowUp(WorkspaceImages.followUp(path, image));
            io.stdout().println(operand + " follows in the next message" + (image.note() == null ? "" : " as " + image.note())
                    + " — for this turn only; run view again in a later turn to look again");
            return 0;
        }
    }

    // 이 호출이 만들거나 바꾼 outputs/ 의 파일 — 칩은 턴의 전후 비교가 정하므로 여기서는 알리기와 지키기만 한다.
    private void afterWrites(List<Workspace.Entry> before,
                             List<Workspace.Entry> after, Map<String, Object> data)
            throws IOException {
        List<Workspace.Entry> made = Workspace.madeSince(before, after);
        Set<String> now = new HashSet<>();
        after.forEach(e -> now.add(e.name()));
        List<String> removed = before.stream().map(Workspace.Entry::name)
                .filter(n -> n.startsWith(Workspace.OUTPUT_DIR + "/")
                        && !now.contains(n)).toList();
        if (made.isEmpty() && removed.isEmpty()) {
            return;
        }
        List<Map<String, Object>> changed = new ArrayList<>();
        for (Workspace.Entry e : made) {
            String ext = WorkspaceFileKinds.extensionOf(e.name());
            long size = e.sizeBytes();
            if ("csv".equals(ext) || "tsv".equals(ext)) {
                Optional<Path> file = files.resolve(userId, sessionId, e.name());
                if (file.isPresent()) {
                    Path guarded = files.receive(InputStream.nullInputStream(), 0);
                    try {
                        if (TextFiles.guard(file.get(), ext, guarded)) {
                            size = files.write(userId, sessionId, e.name(), FileBody.of(guarded)).sizeBytes();
                        }
                    } finally {
                        Files.deleteIfExists(guarded);
                    }
                }
            }
            changed.add(Map.of("name", e.name(), "sizeBytes", size));
        }
        if (!changed.isEmpty()) {
            data.put("changed", changed);
        }
        if (!removed.isEmpty()) {
            data.put("removed", removed);
        }
    }
}
