package com.daquv.quvi.agent.tool;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import lombok.extern.slf4j.Slf4j;

/**
 * 화면의 가져오기·내보내기를 대화의 작업 공간 파일로 하는 도구들이 함께 쓰는 길 — 카드가 들이는 파일은 바이트와 지문으로 읽고, 내보내기는
 * outputs/ 에 쓴다. 거절 문장을 도구마다 따로 쓰지 않게 한 자리에 둔다.
 */
@Slf4j
final class WorkspaceFiles {

    private WorkspaceFiles() {
    }

    /** 카드가 들일 파일 — 바이트와 그 지문, 또는 읽지 못한 까닭의 도구 응답(error). 둘 중 하나만 있다. */
    record CardFile(String name, byte[] bytes, String sha256, String error) {

        static CardFile refused(String error) {
            return new CardFile(null, null, null, error);
        }
    }

    /**
     * @param carriedSessionId 카드가 실어 온 작업 공간 — [적용] 은 대화 밖에서 돌아 이것으로 파일을 찾는다. 첫 호출(apply 가 아님)에서는
     *                         agent 가 준 값이라 읽지 않고 대화의 것을 쓴다
     */
    static CardFile readForCard(SessionWorkspaceService workspace, ToolState state, String file, boolean apply,
                                String carriedSessionId) {
        if (!workspace.isActive()) {
            return CardFile.refused(ToolResponse.error(ToolResponse.NOT_CONFIGURED,
                    "The file workspace is off in this deployment."));
        }
        String name = CodeMappingReadHandler.strip(file);
        if (name == null) {
            return CardFile.refused(ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "file is required — a file name in this conversation's workspace, as ls or the attachment "
                            + "list gives it"));
        }
        String sessionId = apply ? carriedSessionId : state.getSessionId();
        if (sessionId == null) {
            return CardFile.refused(ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "This conversation has no session yet — it has no files to import."));
        }
        Optional<Path> path = workspace.resolve(state.getUserId(), sessionId, name);
        if (path.isEmpty()) {
            return CardFile.refused(ToolResponse.error(ToolResponse.FILE_NOT_FOUND, "No file '" + name + "' in this "
                    + "conversation's workspace — pass a name from ls or the attachment list as-is."));
        }
        try {
            byte[] bytes = Files.readAllBytes(path.get());
            return new CardFile(name, bytes, sha256(bytes), null);
        } catch (IOException e) {
            return CardFile.refused(ToolResponse.error(ToolResponse.FILE_NOT_FOUND,
                    "Could not read '" + name + "': " + workspace.failureReason(e)));
        }
    }

    /** 누를 때의 파일이 카드를 세울 때 읽은 것과 다르면 그 응답, 같으면 null. */
    static String changedSinceCard(CardFile now, String sha256AtCard) {
        if (sha256AtCard != null && sha256AtCard.equals(now.sha256())) {
            return null;
        }
        return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "'" + now.name() + "' changed after the card was "
                + "raised, so nothing was imported — ask for the import again to see what the file holds now.");
    }

    /** 내보낼 자리 — outputs/ 아래 이름, 또는 쓸 수 없는 까닭의 도구 응답(error). 둘 중 하나만 있다. */
    record Output(String name, String error) {
    }

    /** @param extension 점을 포함한 소문자 확장자({@code .csv}) */
    static Output output(SessionWorkspaceService workspace, ToolState state, String requested,
                         String defaultName, String extension) {
        if (!workspace.isActive()) {
            return new Output(null, ToolResponse.error(ToolResponse.NOT_CONFIGURED,
                    "The file workspace is off in this deployment."));
        }
        if (state.getSessionId() == null) {
            return new Output(null, ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "This conversation has no session yet — files cannot be kept."));
        }
        String name = CodeMappingReadHandler.strip(requested) == null ? defaultName
                : CodeMappingReadHandler.strip(requested);
        if (!name.toLowerCase(Locale.ROOT).endsWith(extension)) {
            return new Output(null, ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "name must end with " + extension));
        }
        return new Output(name, null);
    }

    /** 쓴 파일, 또는 쓰지 못한 까닭의 도구 응답(error). 둘 중 하나만 있다. */
    record Written(SessionWorkspaceService.Entry entry, String error) {
    }

    static Written write(SessionWorkspaceService workspace, ToolState state, String toolName, String name,
                         byte[] bytes) {
        try {
            return new Written(workspace.write(state.getUserId(), state.getSessionId(), name, bytes), null);
        } catch (IllegalArgumentException e) {
            return new Written(null, ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage()));
        } catch (IOException | UncheckedIOException e) {
            log.warn("{} '{}' failed: {}", toolName, name, e.toString());
            return new Written(null, ToolResponse.error(ToolResponse.FILE_WRITE_ERROR,
                    "Could not write '" + name + "': " + workspace.failureReason(e)));
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
