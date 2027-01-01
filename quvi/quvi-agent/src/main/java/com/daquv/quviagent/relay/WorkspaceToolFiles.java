package com.daquv.quviagent.relay;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.Workspace;
import com.daquv.quviagent.workspace.WorkspaceFileKinds;

/** 한 대화의 작업 공간({@code userId} 는 대화를 연 사람)을 {@link ToolFiles} 로 보인다. */
public final class WorkspaceToolFiles implements ToolFiles {

    // 같은 이름이 이만큼 쌓이면 더 비켜 두지 않고 거절한다 — 서버가 같은 이름을 끝없이 내도 디렉토리가 차지 않게.
    private static final int MAX_SAME_NAME = 100;

    private final Workspace files;
    private final String userId;
    private final String sessionId;

    public WorkspaceToolFiles(Workspace files, String userId, String sessionId) {
        this.files = files;
        this.userId = userId;
        this.sessionId = sessionId;
    }

    @Override
    public Placed place(String name, byte[] bytes) throws IOException {
        String base = SessionWorkspaceService.sanitizeName(name);
        String free = base;
        for (int n = 2; files.resolveOutput(userId, sessionId, free).isPresent(); n++) {
            if (n > MAX_SAME_NAME) {
                throw new IllegalArgumentException("too many files named '" + base + "' in outputs/");
            }
            free = numbered(base, n);
        }
        Workspace.Entry entry = files.write(userId, sessionId, free, bytes);
        return new Placed(entry.name(), entry.sizeBytes());
    }

    @Override
    public byte[] read(String name) throws IOException {
        Path file = files.resolve(userId, sessionId, name).orElseThrow(() -> new NoSuchFileException(name));
        long limit = files.maxFileBytes();
        if (limit > 0 && Files.size(file) > limit) {
            throw new IllegalArgumentException("file too large: " + name + " (" + Files.size(file) + " bytes, max "
                    + limit + ")");
        }
        return Files.readAllBytes(file);
    }

    private static String numbered(String name, int n) {
        String ext = WorkspaceFileKinds.extensionOf(name);
        return ext.isEmpty() ? name + " (" + n + ")"
                : name.substring(0, name.length() - ext.length() - 1) + " (" + n + ")." + ext;
    }
}
