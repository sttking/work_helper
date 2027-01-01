package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.KeyPlacement;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.PagingKind;
import com.daquv.quvi.dto.pipeline.PipelineObjectKind;
import com.daquv.quvi.dto.pipeline.PipelinePreviewRequest;
import com.daquv.quvi.dto.pipeline.PipelineNotification;
import com.daquv.quvi.dto.pipeline.PipelinePreviewView;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.PipelineView;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.atrest.AgeMessage;
import com.daquv.quvi.service.atrest.SealedPasswordOpener;
import com.daquv.quvi.service.pipeline.PipelineDefinitionReader;
import com.daquv.quvi.service.pipeline.PipelineService;
import com.daquv.quvi.service.pipeline.SourceKeyDestination;
import com.daquv.quvi.service.tool.ToolAuditNote;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pipelines 화면 — Pipeline 의 저장(새것·고친 것)·켬/끔·삭제, 지금 실행·replay, Pipeline Object 의 drop. 그 화면처럼 System Admin 만
 * 읽고 누르며, 화면과 같은 {@link PipelineService} 길을 지난다. 저장 카드를 누르는 것이 곧 그 정의의 승인이다.
 *
 * <p>함정: 원천 key 는 비밀 칸이다 — agent 는 값을 넘기지 못하고(이 QUVI 에 봉인된 값만 넘긴다) 읽기에도 놓였는지만 싣는다. 실행의 원본(raw)은 고객 데이터라 읽기에
 * 싣지 않는다 — 실행마다 replay 할 수 있는지만 보인다.
 */
@Component
public class PipelinesSettingArea implements SettingArea {

    static final String NAME = "pipelines";
    static final String SOURCE_KEY = "sourceKey";
    static final String RUN_ID = "runId";
    static final String REPLAY = SettingEdit.REPLAY;
    static final String DROP_OBJECT = SettingEdit.DROP_OBJECT;
    static final String BACKFILL = "backfill";
    static final String RESET = "reset";
    static final String REVERT = SettingEdit.REVERT;
    static final String REMOVE_OBJECT = "removeObject";
    static final String RELEASE_OBJECT = "releaseObject";
    static final String STREAM = "stream";
    static final String FROM = "from";
    static final String TO = "to";
    static final String PREVIEW = "preview";
    static final String DEFINITION_REVISION = "definitionRevision";
    static final String UPSTREAM = "upstreamPipelineId";
    static final String OPERATOR = "operatorUserId";
    static final String NOTIFICATION = "notification";
    static final String FRESHNESS = "freshnessMinutes";
    private static final Set<String> NOTIFICATION_KEYS = Set.of("universeId", "recipient", "onFailure",
            "afterFailures", "onStale");

    private static final List<String> SOURCE_KINDS = names(PipelineSourceKind.values());
    private static final List<String> SYNC_MODES = names(SyncMode.values());

    private final PipelineService service;
    private final DbSourceService dbSources;
    private final SealedPasswordOpener sealedKeys;

    public PipelinesSettingArea(PipelineService service, DbSourceService dbSources, SealedPasswordOpener sealedKeys) {
        this.service = service;
        this.dbSources = dbSources;
        this.sealedKeys = sealedKeys;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.PIPELINES;
    }

    @Override
    public String summary() {
        return "Pipelines: definitions that fetch Streams from one HTTP source or another DB Source, map each "
                + "Stream's records to columns and load them into its own table of a target DB Source on a KST cron, "
                + "unattended — each with its last run, next schedule point and skipped count. add or update saves a whole definition (saving is "
                + "the System Admin's approval: runs execute exactly what was saved); enable, disable, delete; run starts one run "
                + "now; replay loads again from a past run's kept raw (one Stream with values.stream); backfill runs "
                + "a past period; reset fetches one Stream again from the start; revert swaps a Stream's set-aside "
                + "generation back; dropObject drops a Pipeline Object (a schema or table this server created or a Stream "
                + "adopted) from its DB Source, removeObject takes one the last read no longer found off the list, "
                + "releaseObject takes a table off the list and leaves it in the database; test preview fetches "
                + "one page. ReadPipelines with id: one Pipeline's definition, each Stream's state, recent runs and Pipeline Objects; views "
                + "runs, run, quarantine, objects, folders and history (System Admin).";
    }

    @Override
    public String screen() {
        return "Pipelines screen";
    }

    @Override
    public Set<QuviRole> readers() {
        return SYSTEM_ADMINS;
    }

    @Override
    public Set<QuviRole> editors() {
        return SYSTEM_ADMINS;
    }

    @Override
    public Set<String> ops() {
        return new LinkedHashSet<>(List.of(SettingEdit.ADD, SettingEdit.UPDATE, SettingEdit.ENABLE, SettingEdit.DISABLE,
                SettingEdit.DELETE, SettingEdit.RUN, REPLAY, BACKFILL, RESET, REVERT, DROP_OBJECT, REMOVE_OBJECT,
                RELEASE_OBJECT));
    }

    @Override
    public Map<String, String> tests() {
        return Map.of(PREVIEW, "Fetches one page of a Stream with the source key the Pipeline id holds (or with the "
                + "unsaved definition in values and that key) and returns how many records came and the fields found "
                + "(dot path, neutral type, the record array each sits in) — not the records; nothing is loaded or "
                + "kept. values.stream picks the Stream (the first when empty).");
    }

    @Override
    public Object test(SettingScope scope, String test, String id, Map<String, Object> values) {
        if (!PREVIEW.equals(test)) {
            return SettingArea.super.test(scope, test, id, values);
        }
        Long pipelineId = id == null || id.isBlank() ? null : find(id).id();
        // 시험은 카드가 없어 누르는 사람이 없다 — 봉인된 key 도 사람의 누름 뒤에만 열린다.
        if (values.containsKey(SOURCE_KEY)) {
            throw SettingRefusal.invalid("preview takes no " + SOURCE_KEY + ", sealed or not: it uses the key the "
                    + "Pipeline id holds. Save the key with add or update first. Nothing was run.");
        }
        Map<String, Object> definition = new LinkedHashMap<>(values);
        Object stream = definition.remove(STREAM);
        PipelineSaveRequest asked = definition.isEmpty()
                ? (pipelineId == null ? null : asSaved(service.get(pipelineId)))
                : requested(new SettingEdit(SettingEdit.ADD, null, definition), null);
        if (asked == null) {
            throw SettingRefusal.missing("preview takes id (a Pipeline whose source key it uses) or the definition "
                    + "in values.");
        }
        PipelinePreviewView seen = service.preview(scope.userId(), new PipelinePreviewRequest(pipelineId,
                stream == null ? null : String.valueOf(stream), asked));
        // 원천의 레코드는 고객 데이터라 agent 에게 주지 않는다(DP-C1) — 정의를 쓰는 데 필요한 것은 찾은 모양이다.
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stream", seen.stream());
        out.put("fetched", seen.fetched());
        out.put("fields", seen.fields());
        out.put("arrays", seen.arrays());
        out.put("note", "Sample records are not given to agents; the Pipelines screen's preview shows them.");
        return out;
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("name", "string").requiredOnAdd(),
                SettingField.of("sourceKind", "string").oneOf(SOURCE_KINDS).requiredOnAdd()
                        .note("HTTP: definition.http is called page by page; DB: definition.db's read-only statement "
                                + "runs on another DB Source; FILE: each Stream reads a file a System Admin uploaded on "
                                + "the Pipelines screen (the file is uploaded there, never through an agent); TABLE: "
                                + "each Stream reads the value table written in its constants."),
                SettingField.of("targetDbSourceId", "integer").requiredOnAdd()
                        .note("The DB Source loaded into: an id from ReadResources area dbSources, connected directly, "
                                + "with Writes on (area dbSourceWrites). The run uses that DB Source's own account."),
                SettingField.of("targetSchema", "string")
                        .note("Optional; created when missing and listed as a Pipeline Object. Empty clears it."),
                SettingField.of("scheduleCron", "string")
                        .note("A Spring 6-field cron (second minute hour day-of-month month day-of-week) in KST. Empty "
                                + "means no schedule: only run and replay run it."),
                SettingField.of(UPSTREAM, "integer")
                        .note("A Pipeline id whose success starts this one instead of a schedule (scheduleCron "
                                + "then empty). Empty clears it."),
                SettingField.of(OPERATOR, "string")
                        .note("User ID of the System Admin an unattended run goes out as. Empty: the one who "
                                + "confirms the card."),
                SettingField.of(NOTIFICATION, "object")
                        .note("{universeId, recipient, onFailure, afterFailures (failures in a row), onStale}; "
                                + "none of the three events chosen is no notification. null clears it."),
                SettingField.of(FRESHNESS, "integer")
                        .note("Minutes without a successful run after which the data is stale. Empty clears it."),
                SettingField.of("enabled", "boolean")
                        .note("A new Pipeline is saved off unless true. On, it runs at schedule points after the save "
                                + "only. To turn an existing one on or off alone, use op enable or disable."),
                SettingField.of("definition", "object").requiredOnAdd()
                        .note("The source and its Streams, whole: on update it replaces the stored one, so read it "
                                + "with ReadPipelines id first and pass it back changed. {http: {method GET|POST, url, "
                                + "query {name: value}, headers {name: value}, body, keyIn NONE|QUERY|HEADER|PATH, keyName "
                                + "(the parameter or header carrying sourceKey; not for PATH, where sourceKey fills "
                                + "the ${key} place in url or a Stream's path, after the host), keyPrefix (such as "
                                + "\"Bearer \"), recordsPath (dot path to the record array), format {kind "
                                + "JSON|CSV|XML (default JSON; the response is read as that and turned into JSON "
                                + "records: CSV one record per line, XML a tree from the root element whose recordsPath "
                                + "starts at the root element's name, a repeated element becomes an array, an attribute "
                                + "is @name), delimiter and header (CSV; header default true, false names the columns "
                                + "c1, c2, …), charset (default UTF-8) and fallbackCharset (such as CP949, used when "
                                + "the bytes are not charset), archive NONE|ZIP|GZIP and archiveEntry (the file to read "
                                + "inside a ZIP; empty = the only one)}, paging {kind "
                                + "NONE|PAGE|OFFSET|CURSOR|RANGE, param, start, sizeParam, size, totalPath, cursorPath; "
                                + "RANGE fills ${page.start} and ${page.end} in url or a Stream's path with the page's "
                                + "first and last record positions, both included, from start (default 1) in steps of "
                                + "size, which it needs}, minIntervalMs (least milliseconds between calls), "
                                + "windowSeconds and windowCalls (set together: at most windowCalls calls in any "
                                + "windowSeconds seconds; retries and parallel fetches count), callBudget (the most calls "
                                + "one run sends, retries included; at the cap the run ends BUDGET_STOPPED, not FAILED, "
                                + "keeps the slices it fetched, and the next run takes the kept slices of the same "
                                + "requests and loads once every slice is in), responseRules [{path (dot path in a 2xx "
                                + "response, JSON or XML whose root element name is the first part), values (the codes "
                                + "it matches), page (FIRST or LATER, blank for any page), action (RETRY like a "
                                + "transient error, EMPTY no records in this call — first page only, END the end of "
                                + "paging, FAIL), reason (appended to a FAIL's failure reason)}] (first matching line "
                                + "wins; a Stream's http.responseRules replaces the source's; none means a 2xx is a "
                                + "page)} for HTTP, or "
                                + "db: {dbSourceId, statement} for DB; streams: [{table (each Stream loads its own "
                                + "table, created on the first run; a table of that name this server did not create fails the "
                                + "Stream unless adoptTable is true), adoptTable (true: the table already exists — "
                                + "another loader or a person built it — and this Stream loads it in place: the save "
                                + "lists it as a Pipeline Object, the run writes into the table itself so its name, "
                                + "column types, indexes, grants and views stay, no generation is kept and revert is "
                                + "refused; columns only the table has are left alone, a mapped column the table lacks "
                                + "is refused under schemaChangePolicy STOP and added under WIDEN; no children; once "
                                + "saved the mark stays — to stop loading the table, take the Stream out and "
                                + "releaseObject it), "
                                + "syncMode " + SYNC_MODES + " (FULL_REFRESH_OVERWRITE: the table becomes "
                                + "this run's rows; FULL_REFRESH_APPEND: rows are added under the run date in "
                                + "dateColumn, replacing that date's rows; INCREMENTAL_APPEND: records past the cursor "
                                + "are added; INCREMENTAL_DEDUP: records past the cursor replace rows with the same "
                                + "keyColumns; HISTORY: each key keeps one row per version with valid_from and "
                                + "valid_to), http {path (appended to http.url), query, body, recordsPath, paging, "
                                + "format} or statement (DB) or file {fileId (an upload of this Pipeline, from "
                                + "ReadPipelines id's definition), format {kind CSV|XML|JSON, delimiter, header}, "
                                + "recordsPath (XML: the record element's path from the root name; JSON: the record "
                                + "array)} (FILE) or constants {columns [names], rows [[text or null, …]]} (TABLE, "
                                + "5000 rows at most; the columns' path names a constants column) — what is left out "
                                + "comes from the source; columns: [{name, type "
                                + names(NeutralType.values()) + ", length (TEXT), precision and scale (DECIMAL), overflow "
                                + "(DECIMAL: what a value with more fraction digits than scale becomes — QUARANTINE "
                                + "(default: the record is set aside), ROUND (rounded half up at scale) or "
                                + "ROUND_OR_NULL (rounded when its absolute value is at least overflowFloor, else null; "
                                + "overflowFloor is required and above 0); integer digits beyond precision are "
                                + "always quarantined; not for key or cursor columns), path "
                                + "(dot path in an HTTP record, or the DB result column; empty = name), expression "
                                + "(instead of path: the value computed by this server from the same record, in SQL form "
                                + "over its paths — paths, 'text', numbers, NULL, ||, + - * /, CASE, COALESCE, "
                                + "NULLIF, = <> < <= > >=, IN (list), IS [NOT] NULL, AND, OR, NOT, and the functions "
                                + "TRIM, UPPER, LOWER, LENGTH, SUBSTRING, STRPOS, REPLACE, REGEXP_EXTRACT(x, pattern"
                                + "[, group]), REGEXP_REPLACE(x, pattern, replacement[, 'gi']), NFKC(x), CAST and "
                                + "TRY_CAST (NULL for a value that does not read) to TEXT, INTEGER, DECIMAL or "
                                + "DATE, TO_DATE and TRY_TO_DATE(x, 'yyyyMMdd'), TO_CHAR(date, pattern), EXTRACT(YEAR|"
                                + "QUARTER|MONTH|DAY|DOW|ISODOW FROM date), ROUND(x[, n]), PLAIN(x) (a number as text "
                                + "without an exponent, trailing zeros removed: 3.1E-7 is 0.00000031), MD5(text) and "
                                + "SHA256(text) (lower-case hex), OCCURRENCE(expr, ...) (1, 2, 3 ... for records of the "
                                + "Stream's load whose listed values are equal, in received order; only in a Stream's "
                                + "own column, not in rowFilter or a child column); patterns are java.time and "
                                + "Java regular expressions written as text; a quoted "
                                + "name is one whole path, as in \"topics.0.value\"; a natural key is "
                                + "a || '|' || b, a content key MD5('tbl' || '|' || a || '|' || OCCURRENCE(a, b)); it may not read a NOT_LOADED or ENCRYPTED column's path), format "
                                + "(java.time pattern for DATE and TIMESTAMP text), handling LOAD|NOT_LOADED|ENCRYPTED "
                                + "(ENCRYPTED needs encryptionKeyName and gatewayDbSourceId, a PROXY DB Source that "
                                + "encrypts the value)}], keyColumns (INCREMENTAL_DEDUP, HISTORY, and any Stream with "
                                + "children), cursorColumn (incremental Streams; optional for HISTORY) and "
                                + "cursorInitial, dateColumn (FULL_REFRESH_APPEND; default run_date), "
                                + "rowFilter (a condition in expression's form; only records it holds true for "
                                + "load, the rest are counted as filtered, not quarantined), blankTextAsNull (true: "
                                + "blank text in the records reads as null in every column and expression), "
                                + "recordSteps (transforms across the records the Stream fetched in the run, run in "
                                + "listed order after rowFilter and before the columns; each is {kind, ...}: "
                                + "LATEST_PER_KEY {key [expressions], order [{expression, descending}]} keeps per key "
                                + "the record that comes first in the order, NUMBER_WITHIN_KEY {key, order, name} adds "
                                + "field name = the record's position (1, 2, ...) among its key's records in the order, "
                                + "GROUP {group [{name, expression}], aggregates [{function COUNT|SUM|MIN|MAX|AVG, "
                                + "expression (empty only for COUNT), name}]} replaces the records by one per key, "
                                + "KEEP_KEYS_WHERE {key, order, condition} keeps every record of each key whose first "
                                + "record in the order holds the condition, JOIN {other (a Stream's table), join INNER|"
                                + "LEFT, condition, fields [{name, expression}]} adds fields from the other Stream's "
                                + "matching records (a record with several matches becomes several), UNION {other} "
                                + "adds the other Stream's records; in a JOIN, paths read this Stream's record as "
                                + "this.x and the other's as other.x; the other Stream is read as its own steps left "
                                + "its records when it is in the run and not incremental, else as its table stands, "
                                + "named by column; a null never equals a null in a key or a condition, a null in an "
                                + "order sorts last; a field a step adds is read as a path; Streams may not read "
                                + "each other in a cycle), "
                                + "schemaChangePolicy STOP|WIDEN (default STOP), quarantineMaxCount and "
                                + "quarantineMaxPercent (bad records set aside before the Stream fails; empty = 0), "
                                + "rowDropLimitPercent, children [{path (array field), table, columns, children}]}]}. "
                                + "url, query, headers, body and statement may hold ${date:yyyyMMdd} or "
                                + "${date:yyyyMMdd:-1} (the run date, shifted by days) and ${cursor} (the Stream's "
                                + "cursor). Never put a key in url, path, headers or query: it goes in sourceKey."),
                SettingField.secret(SOURCE_KEY).orSealed()
                        .note("The HTTP source's key: {\"secret\": true}, or a text sealed to this server for the "
                                + "url's host. Needed when http.keyIn is not NONE and none is stored."),
                SettingField.of(RUN_ID, "string")
                        .note("replay only (required there): the id of a run with replayable true, from ReadPipelines "
                                + "id's runs; id is the Pipeline's."),
                SettingField.of(STREAM, "string")
                        .note("reset, revert (required there), replay (optional, for one Stream only): a Stream's "
                                + "table of the Pipeline, from ReadPipelines id's streams."),
                SettingField.of(FROM, "string").note("backfill only (required there): the period's first day, "
                        + "yyyy-MM-dd."),
                SettingField.of(TO, "string").note("backfill only (required there): the period's last day, yyyy-MM-dd; "
                        + "the run date."));
    }

    @Override
    public Object read(SettingScope scope) {
        return service.list().stream().map(PipelinesSettingArea::row).toList();
    }

    @Override
    public Object detail(SettingScope scope, String id) {
        PipelineView v = find(id);
        Map<String, Object> out = row(v);
        out.put("definition", v.definition());
        out.put("streams", v.streams() == null ? List.of()
                : v.streams().stream().map(PipelinesSettingArea::streamRow).toList());
        out.put("runs", v.runs() == null ? List.of() : v.runs().stream().map(PipelinesSettingArea::runRow).toList());
        out.put("objects", v.objects() == null ? List.of()
                : v.objects().stream().map(PipelinesSettingArea::objectRow).toList());
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        requireTakenValues(edit);
        return switch (edit.op()) {
            case SettingEdit.ADD -> planSave(edit, null);
            case SettingEdit.UPDATE -> planSave(edit, find(edit.id()));
            case SettingEdit.ENABLE, SettingEdit.DISABLE -> planEnabled(edit);
            case SettingEdit.DELETE -> planDelete(edit);
            case SettingEdit.RUN -> planRun(edit);
            case REPLAY -> planReplay(edit);
            case BACKFILL -> planBackfill(edit);
            case RESET -> planReset(edit);
            case REVERT -> planRevert(edit);
            case DROP_OBJECT -> planDrop(edit);
            case REMOVE_OBJECT -> planRemove(edit);
            case RELEASE_OBJECT -> planRelease(edit);
            default -> throw unknownOp(edit);
        };
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        String userId = scope.userId();
        return switch (edit.op()) {
            case SettingEdit.ADD -> {
                PipelineSaveRequest r = withKey(requested(edit, null), null, edit, secrets);
                yield row(service.save(userId, null, r));
            }
            case SettingEdit.UPDATE -> {
                PipelineView current = find(edit.id());
                // 카드는 띄울 때의 정의 위에 바뀐 칸을 얹어 보였다 — 그 뒤 정의가 바뀌었으면 누르는 사람이 보지 않은 정의가 저장된다(DP-C1).
                long shown = shownRevision(edit);
                if (shown != current.definitionRevision()) throw changedSinceShown(current);
                PipelineSaveRequest r = withKey(requested(edit, current), current.id(), edit, secrets);
                // 이 사이에 든 저장은 저장이 행을 잡은 뒤 같은 revision 으로 거절한다.
                yield row(service.save(userId, current.id(), r, shown));
            }
            case SettingEdit.ENABLE, SettingEdit.DISABLE ->
                    row(service.setEnabled(find(edit.id()).id(), SettingEdit.ENABLE.equals(edit.op())));
            case SettingEdit.DELETE -> {
                PipelineView v = find(edit.id());
                service.delete(v.id());
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("deleted", String.valueOf(v.id()));
                out.put("note", "Its Pipeline Objects stay in their DB Source and on view objects.");
                yield out;
            }
            case SettingEdit.RUN -> {
                PipelineView v = find(edit.id());
                yield started(v, service.runNow(userId, v.id()));
            }
            case REPLAY -> {
                PipelineView v = find(edit.id());
                yield started(v, service.replay(userId, v.id(), runId(edit), stream(edit, v, false)));
            }
            case BACKFILL -> {
                PipelineView v = find(edit.id());
                yield started(v, service.backfill(userId, v.id(), date(edit, FROM), date(edit, TO)));
            }
            case RESET -> {
                PipelineView v = find(edit.id());
                yield started(v, service.reset(userId, v.id(), stream(edit, v, true)));
            }
            case REVERT -> {
                PipelineView v = find(edit.id());
                String stream = stream(edit, v, true);
                PipelineView after = service.revert(v.id(), stream);
                Map<String, Object> out = row(after);
                out.put("reverted", stream);
                yield out;
            }
            case REMOVE_OBJECT -> {
                PipelineView.ObjectView o = object(edit.id());
                service.removeObject(o.id());
                Map<String, Object> out = objectRow(o);
                out.put("removedFromList", true);
                yield out;
            }
            case RELEASE_OBJECT -> {
                PipelineView.ObjectView o = object(edit.id());
                service.releaseObject(o.id());
                Map<String, Object> out = objectRow(o);
                out.put("released", true);
                out.put("note", "The table stays in its DB Source with its data; this server no longer lists it.");
                yield out;
            }
            case DROP_OBJECT -> {
                PipelineView.ObjectView o = object(edit.id());
                service.dropObject(o.id());
                Map<String, Object> out = objectRow(o);
                out.put("dropped", true);
                yield out;
            }
            default -> throw unknownOp(edit);
        };
    }

    private SettingRefusal unknownOp(SettingEdit edit) {
        return SettingRefusal.invalid("Pipelines take op " + ops() + ", not `" + edit.op() + "`");
    }

    // ── 저장 ──

    // 칸 목록은 op 마다 다르다 — 저장은 runId 를, replay 는 runId 만, 나머지는 아무 칸도 받지 않는다.
    private static void requireTakenValues(SettingEdit edit) {
        Set<String> given = edit.values().keySet();
        switch (edit.op()) {
            case SettingEdit.ADD, SettingEdit.UPDATE -> {
                for (String runField : List.of(RUN_ID, STREAM, FROM, TO)) {
                    if (given.contains(runField)) {
                        throw SettingRefusal.invalid(runField + " is for the run operations (replay, backfill, reset, "
                                + "revert), not a save.");
                    }
                }
            }
            case REPLAY -> {
                if (!Set.of(RUN_ID, STREAM).containsAll(given)) {
                    throw SettingRefusal.invalid("op replay takes id (the Pipeline), values." + RUN_ID + " and "
                            + "optionally values." + STREAM + ".");
                }
            }
            case BACKFILL -> {
                if (!Set.of(FROM, TO).equals(given)) {
                    throw SettingRefusal.invalid("op backfill takes id (the Pipeline) and values." + FROM + " and "
                            + "values." + TO + " (yyyy-MM-dd), both.");
                }
            }
            case RESET, REVERT -> {
                if (!Set.of(STREAM).equals(given)) {
                    throw SettingRefusal.invalid("op " + edit.op() + " takes id (the Pipeline) and values." + STREAM
                            + " (a Stream's table) only.");
                }
            }
            default -> {
                if (!given.isEmpty()) {
                    throw SettingRefusal.invalid("op " + edit.op() + " takes only id, no values.");
                }
            }
        }
    }

    private SettingPlan planSave(SettingEdit edit, PipelineView current) {
        PipelineSaveRequest asked = requested(edit, current);
        // 저장과 같은 검사(DP-C3) — 그 거절 문구는 화면의 것이라 한국어로 온다.
        PipelineSaveRequest saved = validated(asked, current == null ? null : current.id());
        requireKeyWhereSent(saved, current, edit.has(SOURCE_KEY));
        PipelineSaveRequest before = current == null ? null : asSaved(current);
        List<Change> changes = new ArrayList<>(rows(saved, before));
        changes.addAll(PipelineDefinitionRows.of(before == null ? null : before.definition(), saved.definition()));
        Change sealedKey = sealedChange(edit, saved, current);
        if (sealedKey != null) changes.add(sealedKey);
        if (current != null && changes.stream().allMatch(c -> Boolean.TRUE.equals(c.kept())) && !edit.has(SOURCE_KEY)) {
            throw new SettingRefusal(ToolResponse.NO_OP_EDIT, "These values are already saved for Pipeline "
                    + current.name() + " — nothing to change.");
        }
        // 바뀐 칸만이 아니라 정의 전체를 보인다 — 누르는 것이 그 정의 전체의 승인이다. 안 바뀐 칸은 뒤에 접혀 선다.
        changes.sort(Comparator.comparing(c -> Boolean.TRUE.equals(c.kept())));
        SettingPlan plan = SettingPlan.of(current == null ? saved.name() : current.name(), changes)
                .effect(saveEffect(saved, current));
        return current == null ? plan : plan.withCarry(Map.of(DEFINITION_REVISION, current.definitionRevision()));
    }

    // 카드가 들고 온 정의 revision — 없으면 이 plan 이 띄운 카드가 아니다.
    private static long shownRevision(SettingEdit edit) {
        Object card = edit.value(SettingEdit.CARD);
        Object shown = card instanceof Map<?, ?> m ? m.get(DEFINITION_REVISION) : null;
        if (shown instanceof Number n) return n.longValue();
        if (shown instanceof String t && t.matches("\\d+")) return Long.parseLong(t);
        throw SettingRefusal.invalid("This card does not say which definition it showed, so nothing was saved — put up "
                + "the update card again.");
    }

    private static SettingRefusal changedSinceShown(PipelineView current) {
        return SettingRefusal.invalid("Pipeline " + current.name() + " was saved or turned on or off after this card was "
                + "put up, so the card no longer shows the definition that would be saved. Nothing was saved — read it "
                + "again with ReadPipelines and put up a new update card.");
    }

    private Said saveEffect(PipelineSaveRequest r, PipelineView current) {
        boolean on = Boolean.TRUE.equals(r.enabled());
        Said when = !on ? Said.of("effect.pipelines.off") : r.scheduleCron() == null
                ? Said.of("effect.pipelines.onWithoutSchedule") : current == null || !current.enabled()
                ? Said.of("effect.pipelines.onFromNow") : null;
        List<String> adopted = r.definition() == null ? List.of() : r.definition().streamsOrEmpty().stream()
                .filter(PipelineDefinition.Stream::adopts).map(st -> table(r.targetSchema(), st.table())).toList();
        return Said.all(Said.of("effect.pipelines.save", "tables", tables(r), "dbSource",
                        dbSourceLabel(r.targetDbSourceId())), when, Said.of("effect.pipelines.saveRunsNothing"),
                adopted.isEmpty() ? null : Said.of("effect.pipelines.adopts", "tables", String.join(", ", adopted)));
    }

    // 원천 key 를 싣는 원천인데 저장된 key 도 카드에 넣을 key 도 없으면 실행마다 거절될 정의다 — 저장 전에 말한다.
    private static void requireKeyWhereSent(PipelineSaveRequest r, PipelineView current, boolean typed) {
        KeyPlacement keyIn = r.sourceKind() == PipelineSourceKind.HTTP && r.definition() != null
                && r.definition().http() != null && r.definition().http().keyIn() != null
                ? r.definition().http().keyIn() : KeyPlacement.NONE;
        if (keyIn == KeyPlacement.NONE) {
            if (typed) {
                throw SettingRefusal.invalid("This Pipeline sends no " + SOURCE_KEY + " (sourceKind HTTP with "
                        + "definition.http.keyIn QUERY, HEADER or PATH does); leave " + SOURCE_KEY + " out.");
            }
            return;
        }
        boolean stored = current != null && current.sourceKeySet();
        if (!typed && !stored) {
            throw SettingRefusal.missing("definition.http.keyIn is " + keyIn + " and no " + SOURCE_KEY + " is stored: "
                    + "pass " + SOURCE_KEY + " as {\"secret\": true} for the person to type on the card, or as a text sealed "
                    + "to this server.");
        }
        // 저장된 key 는 저장할 때의 주소로만 간다 — 주소를 바꾸는 저장은 DB Source 의 비밀번호처럼 key 를 다시 친다(DP-I9).
        if (!typed && SourceKeyDestination.movesKey(current.sourceKind(), current.definition(), r.sourceKind(),
                r.definition())) {
            throw SettingRefusal.missing("This change sends the source key to another address (scheme, host or port) "
                    + "than the one it was stored for, so the stored key is not sent there: pass " + SOURCE_KEY
                    + " as {\"secret\": true} for the person to type on the card.");
        }
    }

    private PipelineSaveRequest validated(PipelineSaveRequest r, Long id) {
        try {
            return service.validate(r, id);
        } catch (BusinessException e) {
            if (e.getHttpStatus() == null || e.getHttpStatus().is5xxServerError()) {
                throw e;
            }
            throw SettingRefusal.invalid("The Pipelines screen refuses this definition: " + e.getMessage()
                    + " Nothing was changed.");
        }
    }

    // 저장된 정의는 저장 때 이미 맞춘 모습이라 다시 검사하지 않는다 — 대상의 쓰기가 그 뒤 꺼져도 지금 값은 그대로 보인다.
    private static PipelineSaveRequest asSaved(PipelineView v) {
        return new PipelineSaveRequest(v.name(), v.sourceKind(), v.targetDbSourceId(), v.targetSchema(),
                v.scheduleCron(), v.enabled(), v.definition(), null, v.upstreamPipelineId(), v.operatorUserId(),
                v.notification(), v.freshnessMinutes());
    }

    /** 저장된 정의 위에 준 칸만 얹은 저장 요청 — 원천 key 는 싣지 않는다(apply 가 카드의 값으로 채운다). */
    private static PipelineSaveRequest requested(SettingEdit edit, PipelineView current) {
        if (current == null) {
            for (String field : List.of("name", "sourceKind", "targetDbSourceId", "definition")) {
                if (edit.value(field) == null || edit.text(field).isBlank()) {
                    throw SettingRefusal.missing(field + " is required to add a Pipeline. Nothing was changed.");
                }
            }
        }
        PipelineSaveRequest base = current == null ? new PipelineSaveRequest(null, null, null, null, null, false, null,
                null, null, null, null, null) : asSaved(current);
        PipelineDefinition definition = edit.has("definition") ? definition(edit.value("definition")) : base.definition();
        return new PipelineSaveRequest(
                edit.has("name") ? edit.text("name") : base.name(),
                edit.has("sourceKind") ? enumValue(PipelineSourceKind.class, "sourceKind", edit.text("sourceKind"),
                        SOURCE_KINDS) : base.sourceKind(),
                edit.has("targetDbSourceId") ? longValue("targetDbSourceId", edit.value("targetDbSourceId"))
                        : base.targetDbSourceId(),
                edit.has("targetSchema") ? blankToNull(edit.text("targetSchema")) : base.targetSchema(),
                edit.has("scheduleCron") ? blankToNull(edit.text("scheduleCron")) : base.scheduleCron(),
                edit.has("enabled") ? bool("enabled", edit.value("enabled")) : base.enabled(),
                definition,
                null,
                edit.has(UPSTREAM) ? optionalId(UPSTREAM, edit.value(UPSTREAM)) : base.upstreamPipelineId(),
                edit.has(OPERATOR) ? blankToNull(edit.text(OPERATOR)) : base.operatorUserId(),
                edit.has(NOTIFICATION) ? notification(edit.value(NOTIFICATION)) : base.notification(),
                edit.has(FRESHNESS) ? optionalMinutes(edit.value(FRESHNESS)) : base.freshnessMinutes());
    }

    private static Long optionalId(String field, Object value) {
        return value == null || String.valueOf(value).isBlank() ? null : longValue(field, value);
    }

    private static Integer optionalMinutes(Object value) {
        Long n = optionalId(FRESHNESS, value);
        if (n == null) {
            return null;
        }
        if (n < 1 || n > Integer.MAX_VALUE) {
            throw SettingRefusal.invalid(FRESHNESS + " is a number of minutes, 1 or more, not `" + value + "`");
        }
        return n.intValue();
    }

    // 알림은 화면처럼 한 묶음이다 — 칸 하나만 고치는 일이 없으므로 준 것이 통째로 새 알림이다.
    private static PipelineNotification notification(Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof Map<?, ?> m)) {
            throw SettingRefusal.invalid(NOTIFICATION + " must be an object " + NOTIFICATION_KEYS.stream().sorted().toList()
                    + " or null, not `" + value + "`");
        }
        List<String> extra = m.keySet().stream().map(String::valueOf).filter(k -> !NOTIFICATION_KEYS.contains(k))
                .sorted().toList();
        if (!extra.isEmpty()) {
            throw SettingRefusal.invalid(NOTIFICATION + " has no key " + extra + ". Keys: "
                    + NOTIFICATION_KEYS.stream().sorted().toList());
        }
        if (m.isEmpty()) {
            return null;
        }
        try {
            return JsonMappers.DEFAULT.convertValue(m, PipelineNotification.class);
        } catch (IllegalArgumentException e) {
            throw SettingRefusal.invalid(NOTIFICATION + " does not fit its shape: universeId and afterFailures are "
                    + "numbers, onFailure and onStale true or false, recipient text.");
        }
    }

    // 봉인된 key 면 풀어서 친 key 처럼 저장한다 — 봉인 값 자체는 저장하지 않는다. 카드를 세울 때 잰 것을 누름 뒤에 다시 잰다.
    private PipelineSaveRequest withKey(PipelineSaveRequest r, Long id, SettingEdit edit, Map<String, String> secrets) {
        String sealed = sealedValue(edit);
        if (sealed == null) {
            return r.withSourceKey(secrets.get(SOURCE_KEY));
        }
        SealedPasswordOpener.OpenedKey opened = openSealed(sealed, validated(r, id));
        ToolAuditNote.add(SOURCE_KEY + " came from a sealed value (slot " + opened.slot() + ", hosts "
                + opened.hosts() + ")");
        return r.withSourceKey(opened.key());
    }

    // 봉인된 key 는 카드를 세우기 전에 열어 host 까지 맞춘다 — 거절할 것은 사람이 누르기 전에 거절한다. 푼 key 는 쓰지 않고 버린다.
    private Change sealedChange(SettingEdit edit, PipelineSaveRequest saved, PipelineView current) {
        String sealed = sealedValue(edit);
        if (sealed == null) {
            return null;
        }
        SealedPasswordOpener.OpenedKey opened = openSealed(sealed, saved);
        return Change.of(SOURCE_KEY, current != null && current.sourceKeySet() ? CardValue.word("value.storedNotShown") : null,
                CardValue.word("value.sealedForHosts", "bytes", AgeMessage.size(sealed), "slot", opened.slot(),
                        "hosts", String.valueOf(opened.hosts())));
    }

    private static String sealedValue(SettingEdit edit) {
        return edit.value(SOURCE_KEY) instanceof String s && AgeMessage.looksArmored(s) ? s : null;
    }

    // host 는 저장될 정의(검사를 지난 모습)의 것이다 — 한 저장이 다른 주소를 적어 봉인된 key 를 거기로 보내지 못한다.
    private SealedPasswordOpener.OpenedKey openSealed(String sealed, PipelineSaveRequest saved) {
        try {
            return sealedKeys.openKey(sealed, SourceKeyDestination.hosts(saved.sourceKind(), saved.definition()));
        } catch (SealedPasswordOpener.Rejected r) {
            throw SettingRefusal.invalid(r.getMessage());
        }
    }

    // 카드의 줄 — 저장의 칸마다 한 줄. 새 Pipeline 은 비운 칸을 싣지 않는다. 원천 key 는 카드의 비밀 칸이 따로 묻는다.
    private List<Change> rows(PipelineSaveRequest next, PipelineSaveRequest before) {
        Map<String, CardValue> will = shape(next);
        Map<String, CardValue> was = before == null ? Map.of() : shape(before);
        List<Change> out = new ArrayList<>();
        will.forEach((field, value) -> {
            CardValue then = was.getOrDefault(field, CardValue.NONE);
            Change row = Change.of(field, then, value);
            if (before != null && Objects.equals(then.raw(), value.raw())) {
                if (value.raw() != null) out.add(row.unchanged());
            } else if (before != null || value.raw() != null) {
                out.add(row);
            }
        });
        return out;
    }

    private Map<String, CardValue> shape(PipelineSaveRequest r) {
        Map<String, CardValue> m = new LinkedHashMap<>();
        m.put("name", CardValue.of(r.name()));
        m.put("sourceKind", CardValue.code("sourceKind", r.sourceKind()));
        m.put("targetDbSourceId", r.targetDbSourceId() == null ? CardValue.NONE
                : CardValue.of(dbSourceLabel(r.targetDbSourceId())));
        m.put("targetSchema", CardValue.of(r.targetSchema()));
        m.put("scheduleCron", CardValue.cron(r.scheduleCron()));
        m.put("enabled", CardValue.on(Boolean.TRUE.equals(r.enabled())));
        // Operator 를 비운 저장은 누르는 System Admin 이 Operator 가 된다(DP-I22) — 카드가 그것을 말한다.
        m.put(OPERATOR, r.operatorUserId() != null ? CardValue.of(r.operatorUserId())
                : CardValue.word("value.operatorIsConfirmer"));
        m.put(UPSTREAM, r.upstreamPipelineId() == null ? CardValue.NONE
                : CardValue.of(pipelineLabel(r.upstreamPipelineId())));
        m.put(NOTIFICATION, notified(r.notification()));
        m.put(FRESHNESS, r.freshnessMinutes() == null ? CardValue.NONE
                : CardValue.word("value.minutes", "n", r.freshnessMinutes()));
        return m;
    }

    private static CardValue notified(PipelineNotification n) {
        if (n == null) {
            return CardValue.NONE;
        }
        List<Said> when = new ArrayList<>();
        if (Boolean.TRUE.equals(n.onFailure())) when.add(Said.of("value.notify.onFailure"));
        if (n.afterFailures() != null && n.afterFailures() > 0) {
            when.add(Said.of("value.notify.afterFailures", "n", n.afterFailures()));
        }
        if (Boolean.TRUE.equals(n.onStale())) when.add(Said.of("value.notify.onStale"));
        return when.isEmpty() ? CardValue.coded(json(n), Said.of("value.notify.never"))
                : CardValue.coded(json(n), Said.of("value.notify.sends", "recipient", n.recipient(), "when",
                        Said.list(when)));
    }

    // ── 켬·끔·삭제·실행 ──

    private SettingPlan planEnabled(SettingEdit edit) {
        PipelineView v = find(edit.id());
        boolean on = SettingEdit.ENABLE.equals(edit.op());
        if (v.enabled() == on) {
            throw new SettingRefusal(ToolResponse.NO_OP_EDIT, "Pipeline " + v.name() + " is already "
                    + (on ? "on" : "off") + " — nothing to change.");
        }
        List<Change> rows = new ArrayList<>(List.of(Change.of("enabled", v.enabled(), on)));
        if (v.scheduleCron() != null) {
            CardValue schedule = CardValue.cron(v.scheduleCron());
            rows.add(Change.of("scheduleCron", schedule, schedule).unchanged());
        }
        Said effect = !on ? Said.of("effect.pipelines.turnOff") : v.scheduleCron() == null
                ? Said.of("effect.pipelines.turnOnWithoutSchedule")
                : Said.of("effect.pipelines.turnOn", "schedule", CardValue.cron(v.scheduleCron()).said(), "savedBy",
                        v.savedBy());
        return SettingPlan.of(v.name(), rows).effect(effect);
    }

    private SettingPlan planDelete(SettingEdit edit) {
        PipelineView v = find(edit.id());
        requireNotRunning(v, "deleted");
        return SettingPlan.of(v.name(), List.of(Change.named(Said.data(v.name()), CardValue.word("value.exists"),
                        CardValue.word("value.deleted"))))
                .effect(Said.of("effect.pipelines.delete"))
                .forAgent("The tables it created stay on view objects, each still naming this Pipeline; op dropObject "
                        + "drops one.");
    }

    private SettingPlan planRun(SettingEdit edit) {
        PipelineView v = find(edit.id());
        requireNotRunning(v, "run");
        return SettingPlan.of(v.name(), List.of(Change.of("run", CardValue.word("value.notRunning"),
                        CardValue.word("value.runsNow"))))
                .effect(Said.of("effect.pipelines.run", "tables", tables(asSaved(v)), "dbSource",
                        v.targetDbSourceName()))
                .forAgent("The result returns the run id; read its state with ReadPipelines id " + v.id() + ".");
    }

    private SettingPlan planReplay(SettingEdit edit) {
        PipelineView v = find(edit.id());
        Long runId = runId(edit);
        requireNotRunning(v, "replayed");
        PipelineView.RunView from = v.runs() == null ? null
                : v.runs().stream().filter(r -> runId.equals(r.id())).findFirst().orElse(null);
        if (from != null && !from.replayable()) {
            throw SettingRefusal.invalid("Run " + runId + " of " + v.name() + " has no kept raw (it was removed, or "
                    + "the run is still running), so it cannot be replayed. Pick a run with replayable true.");
        }
        String stream = stream(edit, v, false);
        List<Change> rows = new ArrayList<>(List.of(Change.of("replay", CardValue.word("value.notRunning"),
                from == null ? CardValue.word("value.fromRun", "run", runId)
                        : CardValue.word("value.fromRunOf", "run", runId, "date", from.runDate()))));
        if (stream != null) {
            rows.add(Change.of(STREAM, null, stream));
        }
        return SettingPlan.of(v.name(), rows)
                .effect(Said.of("effect.pipelines.replay", "run", runId, "tables",
                        stream == null ? tables(asSaved(v)) : stream, "dbSource", v.targetDbSourceName()))
                .forAgent("The result returns the new run id.");
    }

    private SettingPlan planBackfill(SettingEdit edit) {
        PipelineView v = find(edit.id());
        requireNotRunning(v, "backfilled");
        LocalDate from = date(edit, FROM);
        LocalDate to = date(edit, TO);
        if (to.isBefore(from)) {
            throw SettingRefusal.invalid(TO + " is before " + FROM + ".");
        }
        return SettingPlan.of(v.name(), List.of(Change.of("backfill", CardValue.word("value.notRunning"),
                        from + " – " + to)))
                .effect(Said.of("effect.pipelines.backfill", "from", from, "to", to, "tables", tables(asSaved(v)),
                        "dbSource", v.targetDbSourceName()))
                .forAgent("The result returns the run id.");
    }

    private SettingPlan planReset(SettingEdit edit) {
        PipelineView v = find(edit.id());
        requireNotRunning(v, "reset");
        String stream = stream(edit, v, true);
        return SettingPlan.of(v.name() + " / " + stream, List.of(Change.of("cursor", streamView(v, stream).cursor(),
                        CardValue.word("value.cleared"))))
                .effect(Said.of("effect.pipelines.reset", "stream", stream))
                .forAgent("The result returns the run id.");
    }

    private SettingPlan planRevert(SettingEdit edit) {
        PipelineView v = find(edit.id());
        requireNotRunning(v, "reverted");
        String stream = stream(edit, v, true);
        if (streamView(v, stream).adoptTable()) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, "Stream " + stream + " of " + v.name()
                    + " loads an existing table in place (adoptTable) and keeps no generation, so it has no revert.");
        }
        List<OffsetDateTime> generations = streamView(v, stream).generations();
        if (generations == null || generations.isEmpty()) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, "Stream " + stream + " of " + v.name()
                    + " has no earlier generation set aside, so there is nothing to revert to.");
        }
        return SettingPlan.of(v.name() + " / " + stream, List.of(Change.named(Said.data(stream),
                        CardValue.word("value.currentTable"),
                        CardValue.word("value.generationAt", "at", CardValue.of(generations.get(0)).said()))))
                .effect(Said.of("effect.pipelines.revert"));
    }

    private SettingPlan planRemove(SettingEdit edit) {
        PipelineView.ObjectView o = object(edit.id());
        String what = o.kind() == PipelineObjectKind.SCHEMA ? "schema " + o.schemaName()
                : "table " + table(o.schemaName(), o.objectName());
        if (!Boolean.FALSE.equals(o.present())) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, what + " was still there when its DB Source "
                    + "was last read (present " + o.present() + "), so it is not taken off the list; op dropObject "
                    + "drops it.");
        }
        return objectPlan(o, "value.goneFromDb", "value.offTheList").effect(Said.of("effect.pipelines.removeObject"));
    }

    private SettingPlan planRelease(SettingEdit edit) {
        PipelineView.ObjectView o = object(edit.id());
        String what = o.kind() == PipelineObjectKind.SCHEMA ? "schema " + o.schemaName()
                : "table " + table(o.schemaName(), o.objectName());
        if (o.kind() != PipelineObjectKind.TABLE) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, what + " is a schema; only a table is released.");
        }
        if (Boolean.FALSE.equals(o.present())) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, what + " was not there when its DB Source was "
                    + "last read; op removeObject takes it off the list.");
        }
        return objectPlan(o, "value.managedByQuvi", "value.released").effect(Said.of("effect.pipelines.releaseObject"));
    }

    // Pipeline Object 하나 — 종류와 이름, 어느 DB Source 의 것인지까지가 사람이 알아보는 이름이다.
    private static SettingPlan objectPlan(PipelineView.ObjectView o, String was, String will) {
        boolean schema = o.kind() == PipelineObjectKind.SCHEMA;
        Said what = Said.of(schema ? "value.object.schema" : "value.object.table", "name",
                schema ? o.schemaName() : table(o.schemaName(), o.objectName()), "dbSource",
                o.dbSourceName() == null ? "#" + o.dbSourceId() : o.dbSourceName());
        return SettingPlan.of(what, List.of(Change.named(what, CardValue.word(was), CardValue.word(will))));
    }

    private static PipelineView.StreamView streamView(PipelineView v, String stream) {
        return v.streams() == null ? null
                : v.streams().stream().filter(s -> s.table().equals(stream)).findFirst().orElse(null);
    }

    // values.stream — 그 Pipeline 의 Stream 테이블 하나. required 가 아니면 비워 Stream 모두.
    private static String stream(SettingEdit edit, PipelineView v, boolean required) {
        Object value = edit.value(STREAM);
        if (value == null || String.valueOf(value).isBlank()) {
            if (required) {
                throw SettingRefusal.missing(STREAM + " is required: a Stream's table of " + v.name() + ", one of "
                        + streamNames(v) + ".");
            }
            return null;
        }
        String name = String.valueOf(value).strip();
        if (streamView(v, name) == null) {
            throw SettingRefusal.invalid("Pipeline " + v.name() + " has no Stream `" + name + "`. Streams: "
                    + streamNames(v) + ".");
        }
        return name;
    }

    private static List<String> streamNames(PipelineView v) {
        return v.streams() == null ? List.of() : v.streams().stream().map(PipelineView.StreamView::table).toList();
    }

    private static LocalDate date(SettingEdit edit, String field) {
        Object value = edit.value(field);
        try {
            return LocalDate.parse(String.valueOf(value).strip());
        } catch (RuntimeException e) {
            throw SettingRefusal.invalid(field + " is a date as yyyy-MM-dd, not `" + value + "`.");
        }
    }

    private SettingPlan planDrop(SettingEdit edit) {
        PipelineView.ObjectView o = object(edit.id());
        SettingPlan plan = objectPlan(o, "value.exists", "value.dropped");
        if (o.kind() == PipelineObjectKind.SCHEMA) {
            return plan.effect(Said.of("effect.pipelines.dropSchema"));
        }
        return plan.effect(Said.all(Said.of("effect.pipelines.dropTable"), o.pipelineId() == null ? null
                        : Said.of("effect.pipelines.dropTableComesBack", "pipeline", o.pipelineName())))
                .warning(Said.of("warn.pipelines.dropTable"));
    }

    private static void requireNotRunning(PipelineView v, String what) {
        if (v.running()) {
            throw new SettingRefusal(ToolResponse.PRECONDITION_NOT_MET, "A run of Pipeline " + v.name() + " is "
                    + "RUNNING; it cannot be " + what + " until that run ends.");
        }
    }

    private static Map<String, Object> started(PipelineView v, Long runId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pipeline", v.name());
        out.put("runId", String.valueOf(runId));
        out.put("note", "The run started and goes on without this conversation; ReadPipelines id "
                + v.id() + " shows its state, rows loaded and failure reason.");
        return out;
    }

    // ── 찾기·모양 ──

    private PipelineView find(String id) {
        Long key = parseId(id, "Pipeline");
        try {
            return service.get(key);
        } catch (BusinessException e) {
            if (e.getHttpStatus() == HttpStatus.NOT_FOUND) {
                throw SettingRefusal.notFound("Pipeline", id);
            }
            throw e;
        }
    }

    private PipelineView.ObjectView object(String id) {
        Long key = parseId(id, "Pipeline Object");
        return service.objects().stream().filter(o -> key.equals(o.id())).findFirst()
                .orElseThrow(() -> SettingRefusal.notFound("Pipeline Object", id));
    }

    private static Long runId(SettingEdit edit) {
        Object v = edit.value(RUN_ID);
        if (v == null || String.valueOf(v).isBlank()) {
            throw SettingRefusal.missing(RUN_ID + " is required for op replay: a run id with replayable true from "
                    + "ReadPipelines id <Pipeline id>.");
        }
        return longValue(RUN_ID, v);
    }

    private static Long parseId(String id, String what) {
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("id is required: a " + what + " id ReadPipelines returned"
                    + (what.equals("Pipeline") ? "." : ", view objects."));
        }
        try {
            return Long.valueOf(id.strip());
        } catch (NumberFormatException e) {
            throw SettingRefusal.notFound(what, id);
        }
    }

    private String pipelineLabel(Long id) {
        PipelineView upstream = service.get(id);
        return upstream == null ? "#" + id : upstream.name() + " (id " + id + ")";
    }

    private String dbSourceLabel(Long id) {
        String label = dbSources.labelsByConnectionId().get(id);
        return label == null ? "#" + id : label + " (id " + id + ")";
    }

    static Map<String, Object> row(PipelineView v) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", String.valueOf(v.id()));
        row.put("name", v.name());
        row.put("enabled", v.enabled());
        row.put("sourceKind", v.sourceKind());
        row.put("targetDbSourceId", v.targetDbSourceId());
        row.put("targetDbSourceName", v.targetDbSourceName());
        row.put("targetSchema", v.targetSchema());
        row.put("scheduleCron", v.scheduleCron());
        row.put("nextRunAt", v.nextRunAt());
        row.put("skippedCount", v.skippedCount());
        row.put("running", v.running());
        row.put("lastRun", v.lastRun() == null ? null : runRow(v.lastRun()));
        row.put(UPSTREAM, v.upstreamPipelineId() == null ? null : String.valueOf(v.upstreamPipelineId()));
        row.put("upstreamPipelineName", v.upstreamPipelineName());
        row.put(OPERATOR, v.operatorUserId());
        row.put(NOTIFICATION, v.notification());
        row.put(FRESHNESS, v.freshnessMinutes());
        row.put("minutesSinceSuccess", v.minutesSinceSuccess());
        row.put("stale", v.stale());
        // 값 대신 놓였는지만 — 원천 key 는 DB Source 비밀번호처럼 지킨다.
        row.put("sourceKeySet", v.sourceKeySet());
        row.put("savedBy", v.savedBy());
        row.put("savedAt", v.savedAt());
        row.put("state", v.state());
        return row;
    }

    // 원본(raw)은 싣지 않는다 — replay 할 수 있는지만.
    private static Map<String, Object> runRow(PipelineView.RunView r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", String.valueOf(r.id()));
        m.put("trigger", r.trigger());
        if (r.replayOfRunId() != null) m.put("replayOfRunId", String.valueOf(r.replayOfRunId()));
        m.put("state", r.state());
        m.put("runDate", r.runDate());
        m.put("startedBy", r.startedBy());
        m.put("startedAt", r.startedAt());
        m.put("endedAt", r.endedAt());
        m.put("rowsLoaded", r.rowsLoaded());
        m.put("failureReason", r.failureReason());
        m.put("replayable", r.replayable());
        return m;
    }

    // Stream 의 지금 — 실행이 남긴 cursor·원천 모양의 바뀜·되돌릴 수 있는 세대. 레코드는 싣지 않는다.
    private static Map<String, Object> streamRow(PipelineView.StreamView s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("table", s.table());
        m.put("syncMode", s.syncMode());
        m.put("keyColumns", s.keyColumns());
        m.put("cursorColumn", s.cursorColumn());
        m.put("columnCount", s.columnCount());
        m.put("notLoadedCount", s.notLoadedCount());
        m.put("encryptedCount", s.encryptedCount());
        m.put("cursor", s.cursor());
        m.put("addedFields", s.addedFields());
        m.put("widened", s.widened());
        m.put("generations", s.generations());
        m.put("adoptTable", s.adoptTable());
        return m;
    }

    /** view objects 와 한 Pipeline 의 상세가 함께 쓰는 Pipeline Object 한 줄 — id 는 op dropObject 가 받는다. */
    public static Map<String, Object> objectRow(PipelineView.ObjectView o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", String.valueOf(o.id()));
        m.put("kind", o.kind());
        m.put("dbSourceId", o.dbSourceId());
        m.put("dbSourceName", o.dbSourceName());
        m.put("schemaName", o.schemaName());
        m.put("objectName", o.objectName());
        m.put("pipelineId", o.pipelineId() == null ? null : String.valueOf(o.pipelineId()));
        m.put("pipelineName", o.pipelineName());
        m.put("pipelineDeleted", o.pipelineId() == null);
        m.put("createdAt", o.createdAt());
        m.put("streamTable", o.streamTable());
        m.put("setAsideAt", o.setAsideAt());
        m.put("present", o.present());
        m.put("rowCount", o.rowCount());
        m.put("checkedAt", o.checkedAt());
        m.put("lastLoadAt", o.lastLoadAt());
        return m;
    }

    private static PipelineDefinition definition(Object value) {
        if (!(value instanceof Map<?, ?>)) {
            throw SettingRefusal.invalid("definition must be an object: {http or db, columns, ...} as fields "
                    + "describes.");
        }
        try {
            return PipelineDefinitionReader.definition((Map<?, ?>) value);
        } catch (PipelineDefinitionReader.UnknownKeyException e) {
            throw SettingRefusal.invalid("definition has an unknown key `" + e.path() + "`. Keys "
                    + "allowed there: " + String.join(", ", e.allowed()) + ".");
        } catch (IllegalArgumentException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw SettingRefusal.invalid("definition does not fit its shape: " + cause.getMessage().lines().findFirst()
                    .orElse("") + ". Allowed: keyIn " + names(KeyPlacement.values()) + ", paging.kind "
                    + names(PagingKind.values()) + ", column type " + names(NeutralType.values()) + ".");
        }
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String field, String value, List<String> allowed) {
        if (value == null || value.isBlank()) {
            throw SettingRefusal.invalid(field + " cannot be emptied: one of " + allowed);
        }
        String v = value.strip();
        if (!allowed.contains(v)) {
            throw SettingRefusal.invalid(field + " `" + value + "` is not one of " + allowed);
        }
        return Enum.valueOf(type, v);
    }

    private static Long longValue(String field, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())) {
            return n.longValue();
        }
        try {
            return Long.valueOf(String.valueOf(value).strip());
        } catch (NumberFormatException e) {
            throw SettingRefusal.invalid(field + " must be an integer id, not `" + value + "`");
        }
    }

    private static Boolean bool(String field, Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        throw SettingRefusal.invalid(field + " must be true or false, not `" + value + "`");
    }

    private static String json(Object value) {
        if (value instanceof String s) {
            return s;
        }
        try {
            return JsonMappers.DEFAULT.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return String.valueOf(value);
        }
    }

    private static String table(String schema, String table) {
        return schema == null ? table : schema + "." + table;
    }

    private static Said tables(PipelineSaveRequest r) {
        return Said.list((r.definition() == null ? List.<PipelineDefinition.Stream>of() : r.definition().streamsOrEmpty()).stream()
                .map(st -> Said.of(st.adopts() ? "effect.pipelines.tableInPlace" : "effect.pipelines.table",
                        "table", table(r.targetSchema(), st.table()),
                        "mode", Said.of("value.def.syncMode." + st.syncModeOrDefault())))
                .toList());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }
}
