package com.daquv.quvi.agent.common.tool.workspace;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.service.workspace.WorkspaceExtracts;
import com.daquv.quvi.service.workspace.WorkspaceFileKinds;
import com.daquv.quvi.service.workspace.WorkspaceJsSyntax;
import com.daquv.quvi.service.workspace.WorkspaceShellFs;
import com.daquv.quvi.service.workspace.shell.Shell;
import com.daquv.quvi.service.workspace.shell.ShellCommand;
import com.daquv.quvi.service.workspace.shell.ShellIo;
import com.daquv.quvi.service.workspace.shell.ShellLimits;
import com.daquv.quvi.service.workspace.shell.ShellResult;
import com.daquv.quvi.util.CsvText;

import lombok.extern.slf4j.Slf4j;

/**
 * Bash — 이 session 의 작업 공간 위에서 셸 스크립트 하나를 돌린다. 프로세스를 띄우지 않는 quvi 안의 셸({@link Shell})이라
 * 작업 공간 밖에 닿지 않고, 쓰기는 {@code outputs/} 아래뿐이다. 올린 문서·표는 부르기 전에 글로 뽑아 원본 옆에 둔다
 * ({@link WorkspaceExtracts}).
 *
 * <p>셸이 쓴 파일에도 WriteFile 이 지키던 것을 지킨다 — csv·tsv 는 BOM 과 수식 칸 막기({@link WriteFileHandler#textBytes}),
 * .html·.js 는 브라우저가 멈출 자리(syntaxErrors). 그림은 {@code view} 명령이 다음 메시지로 보인다.
 */
@Slf4j
public class BashHandler<S extends WorkspaceToolState> extends AbstractToolHandler<S, BashArgs> {

    // 한 명령이 다루는 글의 상한 — 공유 JVM 이라 이 상한과 시간이 격리의 전부다. 뽑은 글 하나의 상한과 같은 자리.
    private static final long MAX_STREAM_CHARS = 20_000_000;
    private static final long REGEX_STEPS = 200_000_000;
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    // 한 호출이 쓰는 양 — 반복문이 공유 디스크를 채우지 못하게. 호출 뒤 다시 읽는 일(csv 지키기·syntaxErrors)도 이 안에 든다.
    private static final long MAX_WRITE_BYTES = 100_000_000;
    private static final int MAX_WRITE_FILES = 500;

    private final SessionWorkspaceService workspace;
    private final WorkspaceExtracts extracts;
    private final ReadBudget fallbackBudget;

    /** @param fallbackBudget turn 시작에 모델의 예산이 정해지지 않은 호출이 쓰는 예산(fallback 창) */
    public BashHandler(SessionWorkspaceService workspace, WorkspaceExtracts extracts, ReadBudget fallbackBudget) {
        super(BashArgs.class);
        this.workspace = workspace;
        this.extracts = extracts;
        this.fallbackBudget = fallbackBudget;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.BASH.matches(toolName);
    }

    @Override
    protected String handle(S state, String toolName, BashArgs args) {
        if (!workspace.isActive()) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "The file workspace is off in this deployment.");
        }
        if (state.getSessionId() == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "This conversation has no session yet — there are no files.");
        }
        if (args == null || args.command() == null || args.command().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "command is required");
        }
        String userId = state.getUserId();
        String sessionId = state.getSessionId();
        try {
            WorkspaceShellFs fs = workspace.shellFs(userId, sessionId);
            List<WorkspaceExtracts.Unreadable> unreadable = extracts.sync(workspace, userId, sessionId);
            List<SessionWorkspaceService.Entry> before = workspace.list(userId, sessionId);
            ReadBudget budget = state.getReadBudget() != null ? state.getReadBudget() : fallbackBudget;
            Shell shell = new Shell(fs, new ShellLimits(budget.chars(), MAX_STREAM_CHARS, REGEX_STEPS, TIMEOUT,
                    MAX_WRITE_BYTES, MAX_WRITE_FILES))
                    .register("view", new ViewCommand(state));
            ShellResult result = shell.run(args.command());
            List<SessionWorkspaceService.Entry> after = workspace.list(userId, sessionId);

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("output", result.output());
            data.put("exitCode", result.exitCode());
            if (result.truncated()) {
                data.put("outputChars", result.outputChars());
            }
            afterWrites(state, before, after, data);
            if (!unreadable.isEmpty()) {
                data.put("unreadable", unreadable.stream()
                        .map(u -> Map.of("name", u.name(), "reason", u.reason())).toList());
            }
            return ToolResponse.success(data);
        } catch (IOException | UncheckedIOException e) {
            log.warn("Bash failed: {}", e.toString());
            return ToolResponse.error(ToolResponse.FILE_READ_ERROR, "The workspace could not be opened: " + workspace.failureReason(e));
        }
    }

    // 이 호출이 만들거나 바꾼 outputs/ 의 파일 — 칩은 turn 의 전후 비교가 정하므로 여기서는 알리기와 지키기만 한다.
    private void afterWrites(S state, List<SessionWorkspaceService.Entry> before, List<SessionWorkspaceService.Entry> after,
                             Map<String, Object> data) throws IOException {
        List<SessionWorkspaceService.Entry> made = SessionWorkspaceService.madeSince(before, after);
        Set<String> now = new HashSet<>();
        after.forEach(e -> now.add(e.name()));
        List<String> removed = before.stream().map(SessionWorkspaceService.Entry::name)
                .filter(n -> n.startsWith(SessionWorkspaceService.OUTPUT_DIR + "/") && !now.contains(n)).toList();
        if (made.isEmpty() && removed.isEmpty()) {
            return;
        }
        List<Map<String, Object>> changed = new ArrayList<>();
        Map<String, Object> syntaxErrors = new LinkedHashMap<>();
        for (SessionWorkspaceService.Entry e : made) {
            String ext = WorkspaceFileKinds.extensionOf(e.name());
            long size = e.sizeBytes();
            if ("csv".equals(ext) || "tsv".equals(ext) || "html".equals(ext) || "htm".equals(ext) || "js".equals(ext)) {
                Optional<Path> file = workspace.resolve(state.getUserId(), state.getSessionId(), e.name());
                if (file.isPresent()) {
                    byte[] bytes = Files.readAllBytes(file.get());
                    String text = CsvText.decodeOrUtf8(bytes);
                    if ("csv".equals(ext) || "tsv".equals(ext)) {
                        byte[] guarded = WriteFileHandler.textBytes(ext, text);
                        if (!Arrays.equals(bytes, guarded)) {
                            size = workspace.write(state.getUserId(), state.getSessionId(), e.name(), guarded).sizeBytes();
                        }
                    } else {
                        List<WorkspaceJsSyntax.Problem> problems = WorkspaceJsSyntax.check(ext, text);
                        if (!problems.isEmpty()) {
                            syntaxErrors.put(e.name(), WorkspaceJsSyntax.toMaps(problems));
                        }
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
        if (!syntaxErrors.isEmpty()) {
            data.put("syntaxErrors", syntaxErrors);
        }
    }

    /**
     * {@code view <그림>} — 그림을 tool 결과가 아니라 이 iteration 뒤의 user 메시지로 보인다(글만 받는 provider 가 있다).
     * 모델이 그림을 받지 않으면 그렇게 답한다.
     */
    private record ViewCommand(WorkspaceToolState state) implements ShellCommand {
        @Override
        public int run(ShellIo io) throws IOException {
            if (io.args().size() != 1) {
                io.error("usage: view <image> — one png, jpg, gif or webp");
                return 2;
            }
            String operand = io.args().get(0);
            String path = io.resolve(operand);
            if (!io.fs().exists(path) || io.fs().isDirectory(path)) {
                io.error(operand + ": No such file");
                return 1;
            }
            if (!state.isImageInput()) {
                io.error(operand + ": the model in use does not take images — ask the user to describe it or to send the data as text");
                return 1;
            }
            String mediaType = WorkspaceImages.mediaType(operand);
            if (mediaType == null) {
                io.error(operand + ": not an image the model takes — png, jpg, gif and webp are shown");
                return 1;
            }
            long size = io.fs().size(path);
            if (size > WorkspaceImages.MAX_BYTES) {
                io.error(operand + ": " + size / (1024 * 1024) + " MB — images over "
                        + WorkspaceImages.MAX_BYTES / (1024 * 1024) + " MB cannot be shown; ask the user for a smaller one");
                return 1;
            }
            state.addFollowUpMessage(WorkspaceImages.followUp(path, mediaType, io.fs().read(path)));
            io.stdout().println(operand + " follows in the next message — for this turn only; run view again in a later turn to look again");
            return 0;
        }
    }
}
