package com.daquv.quvi.agent.tool;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.EditDocumentArgs;
import com.daquv.quvi.controller.DocumentController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentQueryService;

/**
 * EditDocument 의 Document Query op 넷 — 등록·수정·거두기와 지금 refresh 의 확인 카드. 넷 다 사람이 책임지는 쓰기다 — 첫 호출은 화면이
 * 거절할 것을 미리 거절하고 카드만 세우며, 카드를 누른 사람의 호출이 Semantic Layer 화면과 같은 컨트롤러로 그 사람의 역할과 Operator 로
 * 쓴다. 등록·수정·거두기는 대화의 Branch 에, refresh 는 active main 의 문장으로 돈다.
 */
public class DocumentQueryCardHandler {

    static final String REGISTER = "registerQuery";
    static final String EDIT = "editQuery";
    static final String WITHDRAW = "withdrawQuery";
    static final String INDEX = "indexQuery";
    static final List<String> OPS = List.of(REGISTER, EDIT, WITHDRAW, INDEX);

    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final String SCREEN = "Semantic Layer screen's Document tab";
    private static final String ID_REQUIRED = "id is required — an id from ListDocuments view documentQueries";

    private final DocumentController documents;
    private final DocumentQueryService queries;
    private final SettingService settingService;

    public DocumentQueryCardHandler(DocumentController documents, DocumentQueryService queries,
                                    SettingService settingService) {
        this.documents = documents;
        this.queries = queries;
        this.settingService = settingService;
    }

    /** 사람이 누를 화면이 없는 turn 의 거절 — 카드를 세우지 않는다. null 이면 세울 수 있다. */
    static String noScreen(ToolState state) {
        if (state.hasScreenForCards()) {
            return null;
        }
        return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "Document Queries are registered, changed, "
                + "withdrawn and refreshed by a person pressing a card in the console conversation screen, so it "
                + "cannot be done here. A person does it on the " + SCREEN + ".");
    }

    /** @param op {@link #OPS} 의 하나 */
    String handle(ToolState state, String toolName, String op, EditDocumentArgs args) {
        boolean apply = state.confirms(args.confirm());
        // 등록·수정은 카드를 세우기 전에 시험 실행을 돌린다.
        return DocumentQueryReadHandler.cutByTurnStop(state, () -> switch (op) {
            case REGISTER -> register(state, toolName, args, apply);
            case EDIT -> edit(state, toolName, args, apply);
            case WITHDRAW -> withdraw(state, toolName, args, apply);
            default -> refresh(state, toolName, args, apply);
        });
    }

    private String register(ToolState state, String toolName, EditDocumentArgs args, boolean apply) {
        String missing = firstMissing(args);
        if (missing != null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, missing);
        }
        Long versionId = state.getVersionId();
        DocumentQueryDtos.SaveRequest request = new DocumentQueryDtos.SaveRequest(args.name().strip(),
                args.description().strip(), args.sql(), args.universeSourceId(), null, null);
        if (apply) {
            DocumentQueryDtos.SaveResult saved = dataOf(documents.create(versionId, request));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("message", "Registered on this Branch as Document Query " + saved.query().id() + ". It reads "
                    + "nothing until merged into main; the merge refreshes it.");
            data.put("id", saved.query().id());
            data.put("operator", saved.query().operatorUserId());
            data.put("trialRun", DocumentQueryReadHandler.previewData(saved.preview()));
            return ToolResponse.success(data);
        }
        String sourceLabel = sourceLabel(args.universeSourceId());
        if (sourceLabel == null) {
            return unknownSource(args.universeSourceId());
        }
        DocumentQueryDtos.View taken = byName(versionId, request.name(), null);
        if (taken != null) {
            return ToolResponse.error(ToolResponse.DUPLICATE_NAME, "Document Query " + taken.id() + " on this "
                    + "Version is already named '" + taken.name() + "' — change it with op editQuery or pick "
                    + "another name");
        }
        DocumentQueryDtos.Preview preview = dataOf(documents.preview(versionId, request));
        String refusal = duplicateKeys(preview);
        if (refusal != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, refusal);
        }
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        changes.add(ConfirmRequiredData.Change.of("name", null, request.name()));
        changes.add(ConfirmRequiredData.Change.of("description", null, request.description()));
        changes.add(ConfirmRequiredData.Change.of("dbSource", null, sourceLabel));
        changes.add(ConfirmRequiredData.Change.of("statement", null, request.sql().strip()));
        changes.add(ConfirmRequiredData.Change.of("documents", null, documentCount(preview)));
        CardSpeech speech = CardSpeech.of(Said.of("lead.documentQuery.register", "target", request.name()),
                Said.of("effect.documentQuery.register")).warning(warned(preview));
        return ToolResponse.success(ConfirmRequiredData.forScreenOperation(List.of(request.name()), changes, speech,
                SCREEN, state, toolName, args));
    }

    private String edit(ToolState state, String toolName, EditDocumentArgs args, boolean apply) {
        if (args.id() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, ID_REQUIRED);
        }
        if (args.name() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op editQuery addresses the Document Query by id "
                    + "and takes no name — give its new name as newName");
        }
        if (args.newName() == null && args.description() == null && args.sql() == null
                && args.universeSourceId() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "Give newName, description, sql or universeSourceId — what changes");
        }
        Long versionId = state.getVersionId();
        DocumentQueryDtos.View current = dataOf(documents.get(args.id(), versionId));
        String name = args.newName() != null ? args.newName().strip() : current.name();
        String description = args.description() != null ? args.description().strip() : current.description();
        String sql = args.sql() != null ? args.sql() : current.sql();
        Long sourceId = args.universeSourceId() != null ? args.universeSourceId() : current.universeSourceId();
        if (apply) {
            // 카드가 은퇴 규모를 보인 확인이다 — 화면이 두 번째 저장에 싣는 confirmRetire 를 여기서 싣는다.
            DocumentQueryDtos.SaveResult saved = dataOf(documents.update(args.id(), versionId,
                    new DocumentQueryDtos.SaveRequest(name, description, sql, sourceId, null, true)));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("message", "Changed on this Branch; it reaches deployed answers only at merge.");
            data.put("id", saved.query().id());
            data.put("operator", saved.query().operatorUserId());
            data.put("trialRun", DocumentQueryReadHandler.previewData(saved.preview()));
            return ToolResponse.success(data);
        }
        boolean rewrites = !sameStatement(sql, current.sql()) || !Objects.equals(sourceId, current.universeSourceId());
        if (!rewrites && name.equals(current.name()) && description.equals(current.description())) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "No change — Document Query " + current.id()
                    + " already holds these values on this Branch; nothing was written.");
        }
        String sourceLabel = sourceLabel(sourceId);
        if (sourceLabel == null) {
            return unknownSource(sourceId);
        }
        DocumentQueryDtos.View taken = byName(versionId, name, current.id());
        if (taken != null) {
            return ToolResponse.error(ToolResponse.DUPLICATE_NAME, "Document Query " + taken.id() + " on this "
                    + "Version is already named '" + name + "'");
        }
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        if (!name.equals(current.name())) {
            changes.add(ConfirmRequiredData.Change.of("name", current.name(), name));
        }
        if (!description.equals(current.description())) {
            changes.add(ConfirmRequiredData.Change.of("description", current.description(), description));
        }
        if (!Objects.equals(sourceId, current.universeSourceId())) {
            changes.add(ConfirmRequiredData.Change.of("dbSource", sourceLabel(current.universeSourceId()),
                    sourceLabel));
        }
        if (!sameStatement(sql, current.sql())) {
            changes.add(ConfirmRequiredData.Change.of("statement", current.sql(), sql.strip()));
        }
        Said effect = Said.of("effect.definitionOnBranch");
        Said warning = null;
        if (rewrites) {
            Long universeId = UniverseScope.universeIdOf(state, settingService);
            if (universeId == null) {
                return UniverseScope.notConfigured(state);
            }
            DocumentQueryDtos.Preview preview = queries.previewEdit(universeId, versionId, current.id(),
                    new DocumentQueryDtos.SaveRequest(name, description, sql, sourceId, null, null),
                    state.getUserId());
            String refusal = duplicateKeys(preview);
            if (refusal != null) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, refusal);
            }
            if (!preview.keyColumns().equals(current.keyColumns()) && current.standingDocuments() > 0) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "The new statement's Document Key "
                        + preview.keyColumns() + " differs from " + current.keyColumns() + ", and Documents stand on "
                        + "this statement — every Document would retire and stand again, losing its written entry. "
                        + "To change the key, withdraw it (op withdrawQuery) and register a new one.");
            }
            changes.add(ConfirmRequiredData.Change.of("documents", null, documentCount(preview)));
            effect = Said.all(effect, Said.of("effect.documentQuery.operatorChanges"));
            if (preview.retiring() == null) {
                effect = Said.all(effect, Said.of("effect.documentQuery.retiringUnknown"));
            } else if (preview.retiring() > 0) {
                changes.add(ConfirmRequiredData.Change.of("documentsRetiring", null,
                        CardValue.word("value.count", "n", preview.retiring())));
                effect = Said.all(effect, Said.of("effect.documentQuery.retires", "n", preview.retiring()));
            }
            warning = warned(preview);
        }
        CardSpeech speech = CardSpeech.of(Said.of("lead.documentQuery.edit", "target", current.name()), effect)
                .warning(warning);
        return ToolResponse.success(ConfirmRequiredData.forScreenOperation(List.of(current.name()), changes, speech,
                SCREEN, state, toolName, args));
    }

    private String withdraw(ToolState state, String toolName, EditDocumentArgs args, boolean apply) {
        if (args.id() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, ID_REQUIRED);
        }
        Long versionId = state.getVersionId();
        if (apply) {
            DocumentQueryDtos.Deleted deleted = dataOf(documents.delete(args.id(), versionId));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("message", "Withdrawn from this Branch. Once merged, " + deleted.retiringDocuments()
                    + " Documents retire.");
            data.put("id", deleted.id());
            return ToolResponse.success(data);
        }
        DocumentQueryDtos.View current = dataOf(documents.get(args.id(), versionId));
        List<ConfirmRequiredData.Change> changes = List.of(
                ConfirmRequiredData.Change.deleted(current.name()),
                ConfirmRequiredData.Change.of("documentsRetiring", null,
                        CardValue.word("value.count", "n", current.standingDocuments())));
        CardSpeech speech = CardSpeech.of(Said.of("lead.documentQuery.withdraw", "target", current.name()),
                Said.of("effect.documentQuery.withdraw", "n", current.standingDocuments()));
        return ToolResponse.success(ConfirmRequiredData.forScreenOperation(List.of(current.name()), changes, speech,
                SCREEN, state, toolName, args));
    }

    private String refresh(ToolState state, String toolName, EditDocumentArgs args, boolean apply) {
        if (args.id() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, ID_REQUIRED);
        }
        if (apply) {
            Map<String, Object> result = dataOf(documents.index(args.id()));
            Map<String, Object> data = new LinkedHashMap<>(result == null ? Map.of() : result);
            data.put("message", "BUSY".equals(data.get("status"))
                    ? "Nothing ran: another refresh holds the lease. Try again once it ends."
                    : "Refreshed active main's statement.");
            return ToolResponse.success(data);
        }
        DocumentQueryDtos.View onMain;
        try {
            onMain = dataOf(documents.get(args.id(), null));
        } catch (BusinessException e) {
            // 없는 문장만 "main 에 없다"다 — 역할 거절을 그렇게 읽으면 모델이 merge 를 찾아 나선다. 그 밖은
            // AbstractToolHandler 가 status 로 가른다(5xx·status 없음은 INTERNAL_ERROR).
            HttpStatus http = e.getHttpStatus();
            if (http == HttpStatus.FORBIDDEN || http == HttpStatus.UNAUTHORIZED) {
                return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, e.getMessage());
            }
            if (http != HttpStatus.NOT_FOUND) {
                throw e;
            }
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "Document Query " + args.id() + " is not on "
                    + "active main — only a merged statement refreshes. ListDocuments view trialRun shows what a "
                    + "Branch's statement yields.");
        }
        List<ConfirmRequiredData.Change> changes = List.of(ConfirmRequiredData.Change.of("lastRefresh",
                onMain.lastRunStatus() == null ? null : CardValue.word("value.ranAt", "status",
                        CardValue.code("runStatus", onMain.lastRunStatus()).said(), "at", minute(onMain.lastRunAt())),
                CardValue.word("value.now")));
        CardSpeech speech = CardSpeech.of(Said.of("lead.documentQuery.refresh", "target", onMain.name()),
                Said.of("effect.documentQuery.refresh", "operator", onMain.operatorUserId()));
        return ToolResponse.success(ConfirmRequiredData.forScreenOperation(List.of(onMain.name()), changes, speech,
                SCREEN, state, toolName, args));
    }

    private static String firstMissing(EditDocumentArgs args) {
        if (blank(args.name())) return "name is required — what the statement is called in the list";
        if (blank(args.description())) return "description is required — what kind of prose the statement yields";
        if (blank(args.sql())) return "sql is required — the SELECT that yields one Document per row";
        if (args.universeSourceId() == null) {
            return "universeSourceId is required — from ListDocuments view documentQueries dbSources";
        }
        return null;
    }

    private String sourceLabel(Long universeSourceId) {
        List<UniverseSourceDto> sources = dataOf(documents.sources());
        return (sources == null ? List.<UniverseSourceDto>of() : sources).stream()
                .filter(s -> Objects.equals(s.getUniverseSourceId(), universeSourceId))
                .map(s -> s.getLabel() == null ? String.valueOf(universeSourceId) : s.getLabel())
                .findFirst().orElse(null);
    }

    private static String unknownSource(Long universeSourceId) {
        return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "universeSourceId " + universeSourceId + " is not a "
                + "DB Source of this Universe — from ListDocuments view documentQueries dbSources");
    }

    private DocumentQueryDtos.View byName(Long versionId, String name, Long except) {
        List<DocumentQueryDtos.View> views = dataOf(documents.list(versionId));
        return (views == null ? List.<DocumentQueryDtos.View>of() : views).stream()
                .filter(v -> name.equals(v.name()) && !Objects.equals(v.id(), except))
                .findFirst().orElse(null);
    }

    private static String duplicateKeys(DocumentQueryDtos.Preview preview) {
        if (preview.duplicateKeys() <= 0) return null;
        return "The Document Key repeats on more than one row for " + preview.duplicateKeys() + " Documents — a "
                + "Document is one row, so the key must be unique in the result. Keep each row its own Document and "
                + "let their descriptions cite one another as [[name]].";
    }

    private static CardValue documentCount(DocumentQueryDtos.Preview preview) {
        return CardValue.word(preview.documentsCapped() ? "value.countOrMore" : "value.count", "n",
                preview.documents());
    }

    private static Said warned(DocumentQueryDtos.Preview preview) {
        List<String> warnings = preview.warnings();
        return warnings == null || warnings.isEmpty() ? null
                : Said.of("warn.documentQuery.trialRun", "warnings", String.join(" / ", warnings));
    }

    /** 카드에 보일 시각 — 분까지. */
    static String minute(LocalDateTime at) {
        return at == null ? null : at.format(MINUTE);
    }

    // 끝의 공백·세미콜론은 저장이 떼므로 같은 문장이다.
    private static boolean sameStatement(String a, String b) {
        return trimmed(a).equals(trimmed(b));
    }

    private static String trimmed(String sql) {
        String s = sql == null ? "" : sql.strip();
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).strip();
        }
        return s;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return DocumentQueryReadHandler.dataOf(response);
    }
}
