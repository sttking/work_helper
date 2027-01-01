package com.daquv.quvi.agent.tool;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.springframework.http.ResponseEntity;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.dto.sl.SlValidationResult;
import com.daquv.quvi.dto.sl.ValidationIssue;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.util.CsvText;
import com.daquv.quvi.util.Hashes;

/**
 * Semantic Layer 구조 도구들이 함께 쓰는 것 — 화면의 컨트롤러 응답 꺼내기, 이 Universe 의 DB Source 고르기, 작업 공간 파일 읽기.
 * 화면과 같은 컨트롤러를 부르므로 범위·역할·거절은 그 아래가 잰다.
 */
final class SemanticLayerOps {

    private SemanticLayerOps() {
    }

    static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response == null || response.getBody() == null ? null : response.getBody().getData();
    }

    /** 고른 DB Source, 또는 고르지 못한 까닭의 도구 응답 — 둘 중 하나만 있다. */
    record SourcePick(Long dbSourceId, String label, String error) {
    }

    /**
     * @param requested 비우면 Universe 가 DB Source 하나만 묶을 때만 그것이다 — 여럿 중 아무거나 고르면 그 오류는 질의가 빈 결과를 낼
     *                  때에야 드러난다
     */
    static SourcePick pickSource(UniverseService universes, DbSourceService dbSources, Long universeId, Long requested) {
        Map<Long, String> bound = boundSources(universes, dbSources, universeId);
        if (requested != null) {
            if (!bound.containsKey(requested)) {
                return new SourcePick(null, null, ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "dbSourceId "
                        + requested + " is not a DB Source of this Universe; its DB Sources: " + listing(bound)));
            }
            return new SourcePick(requested, bound.get(requested), null);
        }
        if (bound.size() == 1) {
            Map.Entry<Long, String> only = bound.entrySet().iterator().next();
            return new SourcePick(only.getKey(), only.getValue(), null);
        }
        if (bound.isEmpty()) {
            return new SourcePick(null, null, ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "This Universe holds no DB Source."));
        }
        return new SourcePick(null, null, ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                "dbSourceId is required — this Universe holds several DB Sources: " + listing(bound)));
    }

    /** 이 Universe 가 묶은 DB Source id → 화면이 부르는 이름(접속 좌표), 묶은 순서대로. */
    static Map<Long, String> boundSources(UniverseService universes, DbSourceService dbSources, Long universeId) {
        Map<Long, String> labels = dbSources.labelsByConnectionId();
        Map<Long, String> out = new LinkedHashMap<>();
        for (Long id : universes.dbSourceIdsOf(universeId)) {
            out.put(id, labels.getOrDefault(id, "DB Source " + id));
        }
        return out;
    }

    private static String listing(Map<Long, String> bound) {
        StringBuilder sb = new StringBuilder();
        bound.forEach((id, label) -> sb.append(sb.isEmpty() ? "" : ", ").append(id).append(" = ").append(label));
        return sb.toString();
    }

    /** 작업 공간에서 읽은 파일 — 본문과, 카드를 누를 때 같은 파일인지 대조할 지문. */
    record WorkspaceText(String text, String sha256, String error) {
    }

    /**
     * 글 파일의 바이트는 확장자와 무관하게 한 길로 읽는다(BOM, 없으면 UTF-8, 아니면 MS949) — 첨부를 읽는 셸과 같은 판정이라야
     * agent 가 읽은 글과 들이는 글이 같다.
     */
    static WorkspaceText readWorkspaceText(SessionWorkspaceService workspace, String userId, String sessionId,
                                           String file) {
        if (file == null || file.isBlank()) {
            return new WorkspaceText(null, null, ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "file is required — a file name in this conversation's workspace, as ls or the attachment list shows it"));
        }
        if (workspace == null || !workspace.isActive()) {
            return new WorkspaceText(null, null, ToolResponse.error(ToolResponse.NOT_CONFIGURED,
                    "The file workspace is off in this deployment."));
        }
        if (sessionId == null) {
            return new WorkspaceText(null, null, ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "This conversation has no files — it has no session workspace."));
        }
        Optional<Path> path = workspace.resolve(userId, sessionId, file);
        if (path.isEmpty()) {
            return new WorkspaceText(null, null, ToolResponse.error(ToolResponse.FILE_NOT_FOUND, "No file named '"
                    + file + "' in this session — it was never attached, or its workspace expired. ls shows "
                    + "what is there; text the person pasted can be written to a file with WriteFile first."));
        }
        try {
            String text = CsvText.decodeOrUtf8(Files.readAllBytes(path.get()));
            return new WorkspaceText(text, Hashes.sha256Hex(text), null);
        } catch (IOException e) {
            return new WorkspaceText(null, null, ToolResponse.error(ToolResponse.FILE_READ_ERROR,
                    "Could not read '" + file + "': " + workspace.failureReason(e)));
        }
    }

    /** 누를 때의 파일이 카드를 세울 때 읽은 것과 다르면 그 응답, 같으면 null. */
    static String changedSinceCard(WorkspaceText now, String sha256AtCard, String file) {
        if (sha256AtCard != null && sha256AtCard.equals(now.sha256())) {
            return null;
        }
        return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "'" + file + "' changed after this card was "
                + "raised, so nothing was imported — what the card showed is no longer what the file holds. Ask for "
                + "a new card.");
    }

    static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    static List<String> names(List<String> values) {
        return values == null ? List.of()
                : values.stream().map(SemanticLayerOps::text).filter(v -> v != null).distinct().toList();
    }

    static final int MAX_ISSUE_LINES = 20;

    /** 카드에 실을 줄 — 다 싣지 못하면 남은 수를 마지막 줄로 말한다. 없으면 빈 목록. */
    static List<String> issueLines(SlValidationResult report) {
        if (report == null || report.getIssues() == null || report.getTotalIssues() == 0) {
            return List.of();
        }
        List<String> lines = new ArrayList<>();
        for (ValidationIssue issue : report.getIssues()) {
            if (lines.size() == MAX_ISSUE_LINES) {
                break;
            }
            Object place = issue.getEntityKind() != null ? issue.getEntityKind() : issue.getType();
            lines.add(issue.getSeverity() + " " + place + " " + Objects.toString(issue.getEntityName(), "") + " — "
                    + issue.getMessage());
        }
        int rest = report.getTotalIssues() - lines.size();
        if (rest > 0) {
            lines.add("and " + rest + " more");
        }
        return lines;
    }

    /** import 결과의 message 에 덧붙일 말 — 남긴 것이 없으면 빈 글. */
    static String introducedNote(SlValidationResult report) {
        if (report == null || report.getTotalIssues() == 0) {
            return "";
        }
        return " It left " + report.getErrorCount() + " error(s) and " + report.getWarnCount() + " warning(s) that "
                + "validation did not report before, listed in newValidationIssues — broken references, citations and "
                + "Gold SQL no save on the Semantic Layer screen would have let through unwarned. The import was not "
                + "blocked; tell the operator what to fix.";
    }
}
