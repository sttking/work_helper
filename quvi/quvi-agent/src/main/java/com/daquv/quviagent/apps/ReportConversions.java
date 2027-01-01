package com.daquv.quviagent.apps;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.relay.GateWorkflow;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.Ids;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 보고서 하나를 그 주인의 앱 하나로 옮긴다 — 정의는 부른 쪽이 표에서 읽어 {@link Definitions} 로 건네고, dataset 마다 주인 소유의
 * Data Endpoint 행을 {@link Endpoints} 로 쓰고, 보기 파일과 그 표를 번들로 {@link AppSaves} 에 저장한다. SQL 은 돌리지 않는다.
 *
 * <p>불변식: 다 되거나 아무것도 남지 않는다 — 앱을 저장하지 못하면 만든 Data Endpoint 를 지우고, 결과를 적지 못하면 앱도 지운다. 보고서마다
 * 결과 한 줄(옮김·실패·건너뜀과 까닭, 옮기지 못한 것)이 남고, 옮긴 보고서는 한 앱만 가리킨다. 원본은 건드리지 않는다. 드라이런은 같은 판정을
 * 하되 아무것도 쓰지 않는다.
 */
@Slf4j
@Service
public class ReportConversions {

    /** 데이터 표면이 스스로 밝히는 이름 — 옮긴 앱의 manifest 가 이 이름 밑에 도구를 선언한다. */
    static final String DATA_SERVER = "quvi-data";
    static final String READ = "ReadMyReport";
    static final String LIST_ENDPOINTS = "ListDataEndpoints";
    static final String CREATE_ENDPOINT = "CreateDataEndpoint";
    static final String DELETE_ENDPOINT = "DeleteDataEndpoint";
    /** 공유 {@code _kit/} 의 호환 층이 문서의 dataset 읽기와 박힌 쓰기를, 동작 줄이 갱신을 이것으로 부른다. */
    static final String CALL_ENDPOINT = "CallDataEndpoint";
    static final String READ_ENDPOINT = "ReadDataEndpoint";
    /** 동작 줄의 공유하기 — 화면에서 읽은 것으로 PPT·HTML 을 만드는 데이터 표면의 일반 도구. */
    static final List<String> FILE_TOOLS = List.of("PlanReportPptx", "ExportReportPptx", "ExportReportHtml");
    static final String ADDRESS_PREFIX = "report-";

    private static final int TEXT_MAX = 1000;
    private static final String REPORT_ICON = "chart-column";
    private static final int TITLE_MAX = 500;

    /** 한 보고서의 정의를 읽는 곳 — 둘 다 {@code ReadMyReport} 의 {@code data} 와 같은 모양이다. */
    public interface Definitions {

        /** @return 이 보고서의 {@code version} 칸이 든 정의 — 읽을 수 없는 판이면 null */
        JsonNode version(long reportId, long versionId);

        /** @return 그 dataset 의 저장된 행 — 이 정의가 보고서의 저장된 행을 말하지 않으면 null(그때는 아무것도 나르지도 적지도 않는다) */
        default StoredRows storedRows(long reportId, int datasetIndex) {
            return null;
        }
    }

    /**
     * 보고서가 한 dataset 에 저장해 둔 소유자의 행 — 행 자체가 아니라 있다는 사실이다.
     *
     * @param columns 저장된 열 이름. 알 수 없으면 null
     */
    public record StoredRows(long rowCount, List<String> columns) {
    }

    /** Data Endpoint 하나가 남기는 결과의 행 상한 — quvi-data 의 {@code MAX_READ_ROWS} 와 같다(다른 module 이라 값을 맞춰 둔다). */
    static final int KEPT_ROWS_MAX = 10_000;

    /** 주인의 Data Endpoint 를 SQL 을 돌리지 않고 행으로 쓰는 곳. */
    public interface Endpoints {

        /** 쓰지 않고 이 dataset 을 Data Endpoint 로 쓸 수 있는지만 본다 — 드라이런의 판정. @throws Refused 쓸 수 없는 dataset 이다 */
        default void check(String owner, ReportBundles.Dataset dataset) {
        }

        /** @return 새 Data Endpoint 의 endpointId @throws Refused 쓸 수 없는 dataset 이다 */
        String create(String owner, ReportBundles.Dataset dataset);

        /**
         * 이 Data Endpoint 가 처음 읽힐 때 그 보고서 dataset 의 저장된 행이 첫 값이 되도록 적어 둔다 — 행은 읽지도 옮기지도 않고 SQL 도
         * 돌리지 않는다. 적지 못해도 옮김은 이어지고, 그때는 거짓이다.
         *
         * @return 적었으면 true
         */
        default boolean carryStoredRows(String endpointId, long reportId, int datasetIndex, StoredRows rows) {
            return true;
        }

        /** 앱과 같은 사람에게 읽게 연다 — {@code visibility} 는 quvi-data 의 Data Endpoint 범위인 USERS 나 UNIVERSE. @throws Refused 열 수 없다 */
        void share(String endpointId, String visibility, List<String> users);

        /** 만든 Data Endpoint 를 지운다. @return 지우지 못한 것 */
        List<String> delete(Collection<String> endpointIds);
    }

    /** 데이터 표면을 주인의 권한으로 부르는 문 — 부른 쪽이 그 사람의 문을 연다. */
    @FunctionalInterface
    public interface DataSurface {

        /**
         * @return 도구의 결과 JSON
         * @throws Refused 서버가 거절했거나 닿지 않았거나 사람에게 물어야 했다 — 아무것도 쓰지 않았다
         */
        JsonNode call(String tool, Map<String, Object> arguments);

        /** 그 사람의 문으로 — 사람에게 묻는 호출은 묻지 않고 거절된다(옮기기는 묻지 않는 읽기와 SELECT 의 Data Endpoint 만 부른다). */
        static DataSurface over(ToolGate gate) {
            return (tool, arguments) -> {
                ToolGate.Read read = gate.read(null, tool, arguments);
                if (read instanceof ToolGate.Read.Done done) {
                    return done.structured() != null ? done.structured() : json(done.text());
                }
                if (read instanceof ToolGate.Read.Refused refused) {
                    throw new Refused(refused.text());
                }
                if (read instanceof ToolGate.Read.ActionRequired action) {
                    throw new Refused(action.message());
                }
                if (read instanceof ToolGate.Read.Unreachable unreachable) {
                    throw new Refused("the data server could not be reached: " + unreachable.reason());
                }
                throw new Refused(tool + " needs an answer the conversion cannot ask for");
            };
        }

        /**
         * 그 사람의 문으로, 서버가 사람에게 묻는 호출은 대화의 확인 카드로 묻는다 — 쓰는 Data Endpoint 를 만드는 가져오기가 쓴다(MSF-C8).
         * 사람이 거절하거나 묻지 못하면 {@link Refused} 다.
         */
        static DataSurface asking(ToolGate gate, GateWorkflow workflow, String toolCallId) {
            return (tool, arguments) -> {
                ToolGate.Called called = gate.callStructured(workflow, toolCallId, tool, arguments);
                if (ToolResponse.isError(called.text())) {
                    String message = ToolResponse.errorMessage(called.text());
                    throw new Refused(message != null ? message : called.text());
                }
                return called.structured() != null ? called.structured() : json(called.text());
            };
        }
    }

    /** 데이터 표면의 거절 — 메시지는 서버의 글이고 결과의 까닭에 실린다. */
    public static final class Refused extends RuntimeException {

        public Refused(String message) {
            super(message);
        }
    }

    public enum Outcome { CONVERTED, FAILED, SKIPPED }

    /**
     * @param appId   옮긴 앱 — CONVERTED 가 아니면 null
     * @param leftOut 옮겼지만 앱에서 되지 않는 것, 한 줄씩. CONVERTED 일 때만 있다
     */
    public record Result(long reportId, Outcome outcome, String appId, String reason, List<String> leftOut) {

        /** 옮겼지만 빠진 것이 있다. */
        public boolean partly() {
            return outcome == Outcome.CONVERTED && !leftOut.isEmpty();
        }
    }

    private final AppSaves saves;
    private final AppStore store;
    private final Accounts accounts;
    private final QuringReportMoveRepository moves;
    private final AppReportVersions versions;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ZoneId dataZone;

    /** @param dataZone quvi-data 의 벽시계 — Report Version 의 시각이 이 시간대로 온다. 대화 옮기기가 읽는 것과 같은 값이다 */
    ReportConversions(AppSaves saves, AppStore store, Accounts accounts, QuringReportMoveRepository moves,
                      AppReportVersions versions, PlatformTransactionManager transactionManager,
                      @Value("${quvi.agent.conversation-import.source-zone:Asia/Seoul}") String dataZone) {
        this.saves = saves;
        this.store = store;
        this.accounts = accounts;
        this.moves = moves;
        this.versions = versions;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = Clock.systemUTC();
        this.dataZone = ZoneId.of(dataZone);
    }

    /** 이 보고서를 이 사람이 이미 옮겼고 그 앱이 아직 서 있으면 그때의 결과 — 다시 옮기지 않는다. */
    public Optional<Result> alreadyMoved(String owner, long reportId) {
        return tx.execute(status -> moves.findByReportId(reportId))
                .filter(m -> m.getOutcome() == QuringReportMove.Outcome.CONVERTED && owner.equals(m.getOwnerId())
                        && store.liveApp(m.getAppId()).isPresent())
                .map(ReportConversions::result);
    }

    /**
     * @param owner   보고서의 주인 — 옮긴 앱의 주인이 된다
     * @param address 앱의 주소. null 이면 {@code report-<보고서 id>}
     * @param data    {@code ReadMyReport} 의 {@code data} 와 같은 모양의 보고서 정의. 읽지 못했으면 null — 실패로 적힌다
     * @param dryRun  참이면 판정만 한다 — 쓰는 것이 없고 결과 줄도 남지 않는다
     */
    public Result convert(String owner, long reportId, String address, JsonNode data, Definitions definitions,
                          Endpoints endpoints, boolean dryRun) {
        Optional<Account> account = accounts.usable(owner);
        if (account.isEmpty()) {
            return record(owner, reportId, null, Outcome.SKIPPED, null, "this account cannot make an app now", List.of(),
                    dryRun);
        }
        Optional<Result> prior = alreadyMoved(owner, reportId);
        if (prior.isPresent()) {
            return prior.get();
        }
        if (data == null) {
            return stopped(owner, reportId, "the report's definition could not be read", dryRun);
        }
        ReportBundles.Source source;
        try {
            source = ReportBundles.read(data);
        } catch (IllegalArgumentException e) {
            return record(owner, reportId, null, Outcome.FAILED, null, e.getMessage(), List.of(), dryRun);
        }
        String title = source.title();
        String id = address != null && !address.isBlank() ? address.strip() : ADDRESS_PREFIX + reportId;
        String name = nameOf(title, reportId);

        // 어떤 Data Endpoint 도 만들기 전에 저장이 거절될 것을 먼저 본다.
        Map<String, String> pending = new LinkedHashMap<>();
        source.datasets().forEach(d -> pending.put(d.key(), "pending"));
        try {
            saves.planConverted(owner, requestOf(id, name, source, pending), source.bundle(reportId, pending));
        } catch (AppSaves.Rejected e) {
            return record(owner, reportId, title, Outcome.FAILED, null, e.getMessage(), List.of(), dryRun);
        }
        Map<String, String> endpointIds = new LinkedHashMap<>();
        List<String> rowNotes = new ArrayList<>();
        for (ReportBundles.Dataset dataset : source.datasets()) {
            try {
                if (dryRun) {
                    endpoints.check(owner, dataset);
                    endpointIds.put(dataset.key(), "dry-run");
                } else {
                    endpointIds.put(dataset.key(), endpoints.create(owner, dataset));
                }
            } catch (Refused e) {
                return failed(owner, reportId, title, dataset.key() + " could not become a Data Endpoint: "
                        + e.getMessage(), endpointIds.values(), endpoints, dryRun);
            } catch (RuntimeException e) {
                log.warn("report {} dataset {} could not be written as a Data Endpoint: {}", reportId, dataset.key(),
                        e.toString());
                return failed(owner, reportId, title, dataset.key() + " could not become a Data Endpoint: the row "
                        + "could not be written", endpointIds.values(), endpoints, dryRun);
            }
            carryRows(reportId, dataset, endpointIds.get(dataset.key()), definitions, endpoints, dryRun, rowNotes);
        }
        List<String> leftOut = new ArrayList<>(source.leftOut());
        leftOut.addAll(rowNotes);
        AppSaves.Request request = requestOf(id, name, source, endpointIds);
        List<AppReportVersions.Earlier> earlier;
        try {
            earlier = earlierVersions(owner, reportId, data, definitions, request, endpointIds, source, leftOut, dryRun);
        } catch (RuntimeException e) {
            log.warn("the saved definitions of report {} could not be converted: {}", reportId, e.toString());
            return failed(owner, reportId, title, "its saved definitions (Report Version) could not be converted",
                    endpointIds.values(), endpoints, dryRun);
        }
        if (dryRun) {
            return new Result(reportId, Outcome.CONVERTED, null, null, List.copyOf(leftOut));
        }
        AppSaves.Saved saved;
        AppSaves.Plan plan;
        try {
            plan = saves.planConverted(owner, request, source.bundle(reportId, endpointIds));
            saved = saves.commit(plan);
        } catch (RuntimeException e) {
            String reason = e instanceof AppSaves.Rejected ? e.getMessage() : "the app could not be written";
            if (!(e instanceof AppSaves.Rejected)) {
                log.warn("report {} could not be saved as app '{}': {}", reportId, id, e.toString());
            }
            return failed(owner, reportId, title, reason, endpointIds.values(), endpoints, false);
        }
        keepVersions(saved, plan, earlier, leftOut);
        try {
            return record(owner, reportId, title, Outcome.CONVERTED, saved.id(), null, leftOut, false);
        } catch (RuntimeException e) {
            log.warn("the move of report {} to app '{}' could not be recorded, so the app is taken back: {}", reportId,
                    saved.id(), e.toString());
            store.delete(saved.id());
            return new Result(reportId, Outcome.FAILED, null, "the result could not be recorded, so nothing was kept"
                    + takeBack(endpointIds.values(), endpoints), List.of());
        }
    }

    /** 앱도 Data Endpoint 도 남기지 않고 멈춘 옮김을 실패 줄로 적는다. 줄을 적지 못해도 던지지 않는다. */
    Result stopped(String owner, long reportId, String reason, boolean dryRun) {
        return failed(owner, reportId, null, reason, List.of(), null, dryRun);
    }

    // 첫 값은 보고서가 마지막으로 보여 주던 소유자의 행이다. 나르지 못하는 까닭은 모두 결과 줄에 남는다 — 이 일은 옮김을 실패시키지 않는다.
    private void carryRows(long reportId, ReportBundles.Dataset dataset, String endpointId, Definitions definitions,
                           Endpoints endpoints, boolean dryRun, List<String> notes) {
        StoredRows stored;
        try {
            stored = definitions.storedRows(reportId, dataset.index());
        } catch (RuntimeException e) {
            log.warn("report {} dataset {}: its stored rows could not be read: {}", reportId, dataset.key(), e.toString());
            notes.add(dataset.key() + ": its stored rows could not be read, so the app reads it fresh when first opened, "
                    + "and that value can differ from what the report last showed");
            return;
        }
        if (stored == null) {
            return;
        }
        String fresh = "so the app reads it fresh when first opened, and that value can differ from what the report "
                + "last showed";
        if (stored.rowCount() <= 0) {
            notes.add(dataset.key() + ": the report held no stored rows for it, " + fresh);
            return;
        }
        boolean carried = true;
        if (!dryRun) {
            try {
                carried = endpoints.carryStoredRows(endpointId, reportId, dataset.index(), stored);
            } catch (RuntimeException e) {
                log.warn("report {} dataset {}: its stored rows could not be carried: {}", reportId, dataset.key(),
                        e.toString());
                carried = false;
            }
        }
        if (!carried) {
            notes.add(dataset.key() + ": its stored rows could not be carried, " + fresh);
        } else if (stored.rowCount() > KEPT_ROWS_MAX) {
            notes.add(dataset.key() + ": the report stored " + stored.rowCount() + " rows and an app keeps the first "
                    + KEPT_ROWS_MAX + " as its first value");
        }
    }

    /**
     * 보고서의 Report Version 을 앱의 정의로 — 각 판의 보기 파일을 지금 정의와 같은 변환으로 번들로 만들고 저장소에 둔다. 판마다 Data
     * Endpoint 를 새로 만들지 않고 지금 dataset 이 된 표를 그대로 싣는다. 보고서에서 판을 불러와도 data 는 지금 것이었다. 그래서 dataset 이
     * 지금과 다른 판은 그 다름을 결과 줄에 적는다.
     *
     * @return 오래된 것부터, 배포가 앱마다 두는 수까지
     */
    private List<AppReportVersions.Earlier> earlierVersions(String owner, long reportId, JsonNode data,
                                                            Definitions definitions, AppSaves.Request request,
                                                            Map<String, String> endpoints, ReportBundles.Source current,
                                                            List<String> leftOut, boolean dryRun) {
        List<JsonNode> heads = new ArrayList<>();
        data.path("versions").forEach(heads::add);
        if (heads.isEmpty()) {
            return List.of();
        }
        int keep = versions.keep();
        if (heads.size() > keep) {
            int older = heads.size() - keep;
            leftOut.add("the oldest " + older + " saved definition" + (older == 1 ? "" : "s") + " (Report Version) of "
                    + "the report " + (older == 1 ? "was" : "were") + " not carried — an app keeps the newest " + keep
                    + "; the report still holds them");
            heads = heads.subList(0, keep);
        }
        JsonNode report = data.path("bundle").path("report");
        JsonNode text = report.path("textFields");
        JsonNode savedSqlIds = data.path("savedSqlIds");
        Map<Integer, String> now = ReportBundles.datasetIdentities(text.path("datasetsJson").asText(null),
                textOrNull(report.path("bookmarkPlaceholder")), text.path("sqlQuery").asText(""), savedSqlIds);
        List<AppReportVersions.Earlier> out = new ArrayList<>();
        Map<Long, String> unread = new LinkedHashMap<>();
        Map<Long, List<String>> differing = new LinkedHashMap<>();
        Map<Long, String> partly = new LinkedHashMap<>();
        for (int i = heads.size() - 1; i >= 0; i--) {
            JsonNode head = heads.get(i);
            long versionId = head.path("id").asLong(0);
            if (versionId <= 0) {
                continue;
            }
            JsonNode definition = definitions.version(reportId, versionId);
            if (definition == null) {
                unread.put(versionId, "the definition could not be read");
                continue;
            }
            String page = textOrNull(definition.path("templateSource"));
            if (page == null) {
                unread.put(versionId, "it has no page");
                continue;
            }
            ObjectNode then = data.deepCopy();
            ((ObjectNode) then.path("bundle").path("report").path("textFields")).put("templateSource", page);
            ReportBundles.Source source;
            AppSaves.Plan plan;
            try {
                source = ReportBundles.read(then);
                plan = saves.planConverted(owner, requestOf(request.id(), request.name(), source, endpoints),
                        source.bundle(reportId, endpoints));
            } catch (IllegalArgumentException | AppSaves.Rejected e) {
                unread.put(versionId, e.getMessage());
                continue;
            }
            Map<Integer, String> datasetsThen = ReportBundles.datasetIdentities(
                    definition.path("datasetsJson").asText(null),
                    definition.path("bookmarkId").isNumber() ? definition.path("bookmarkId").asText() : null,
                    definition.path("sqlQuery").asText(""), savedSqlIds);
            Set<Integer> indexes = new TreeSet<>(now.keySet());
            indexes.addAll(datasetsThen.keySet());
            List<String> changed = indexes.stream().filter(index -> !Objects.equals(now.get(index), datasetsThen.get(index)))
                    .map(index -> "dataset_" + index).toList();
            if (!changed.isEmpty()) {
                differing.put(versionId, changed);
            }
            source.leftOut().stream().filter(line -> !current.leftOut().contains(line)).findFirst()
                    .ifPresent(line -> partly.put(versionId, line));
            // 판정만 한 번들이다 — 이력의 줄이 가리키기 전에 저장소에 둔다. 드라이런은 두지 않는다.
            if (!dryRun) {
                store.putBundle(plan.bundle());
            }
            String title = textOrNull(head.path("title"));
            out.add(new AppReportVersions.Earlier(plan.bundle().hash(), title != null ? title : request.name(),
                    savedBy(head), savedAt(head)));
        }
        if (!unread.isEmpty()) {
            leftOut.add(unread.size() + " saved definition" + (unread.size() == 1 ? "" : "s") + " (Report Version "
                    + join(unread.keySet()) + ") of the report could not be carried: "
                    + unread.values().iterator().next() + " — the report still holds "
                    + (unread.size() == 1 ? "it" : "them"));
        }
        if (!differing.isEmpty()) {
            Set<String> datasets = new TreeSet<>();
            differing.values().forEach(datasets::addAll);
            leftOut.add("Report Version " + join(differing.keySet()) + " of the report read " + String.join(", ", datasets)
                    + " differently from now; " + (differing.size() == 1 ? "it was" : "they were") + " carried with the "
                    + "app's current Data Endpoints, so going back to " + (differing.size() == 1 ? "it" : "one")
                    + " shows today's rows there, and none for a dataset the report no longer has");
        }
        if (!partly.isEmpty()) {
            leftOut.add("Report Version " + join(partly.keySet()) + " of the report had parts of the page an app cannot "
                    + "run and " + (partly.size() == 1 ? "was" : "were") + " carried without them, such as: "
                    + partly.values().iterator().next());
        }
        return out;
    }

    // 옮긴 앱의 이력 — 보고서의 판들, 그다음 지금 정의(마지막 판과 같으면 다시 남지 않는다). 판이 없는 보고서는 아무것도 남기지 않는다:
    // 가져온 앱처럼 첫 덮어쓰기가 지금 모습을 남긴다. 앱은 이미 섰으므로 실패해도 옮김을 되돌리지 않고 결과 줄에 적는다.
    private void keepVersions(AppSaves.Saved saved, AppSaves.Plan plan, List<AppReportVersions.Earlier> earlier,
                              List<String> leftOut) {
        if (earlier.isEmpty()) {
            return;
        }
        List<AppReportVersions.Earlier> all = new ArrayList<>(earlier);
        all.add(new AppReportVersions.Earlier(plan.bundle().hash(), saved.name(), AppReportVersions.SavedBy.UNTRACKED,
                LocalDateTime.now(clock).withNano(0)));
        try {
            versions.carry(saved.id(), all);
        } catch (RuntimeException e) {
            log.warn("app '{}' was made, but its Report Versions could not be recorded: {}", saved.id(), e.toString());
            leftOut.add("the saved definitions (Report Version) of the report could not be kept on the app — the report "
                    + "still holds them");
        }
    }

    private static AppReportVersions.SavedBy savedBy(JsonNode head) {
        if ("UNTRACKED".equals(head.path("trigger").asText())) {
            return AppReportVersions.SavedBy.UNTRACKED;
        }
        return head.path("byOwner").asBoolean(true) ? AppReportVersions.SavedBy.OWNER
                : AppReportVersions.SavedBy.OPERATOR;
    }

    private LocalDateTime savedAt(JsonNode head) {
        try {
            return LocalDateTime.parse(head.path("at").asText()).atZone(dataZone)
                    .withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime().withNano(0);
        } catch (DateTimeParseException e) {
            return LocalDateTime.now(clock).withNano(0);
        }
    }

    private static String join(Collection<Long> ids) {
        return ids.stream().map(String::valueOf).collect(Collectors.joining(", "));
    }

    private static String textOrNull(JsonNode node) {
        return node == null || !node.isTextual() || node.asText().isBlank() ? null : node.asText();
    }

    /** 옮긴 보고서가 가리키는 앱 — 옛 보고서 주소가 이것으로 간다. 옮기지 않았으면 비어 있다. */
    public Optional<String> appOf(long reportId) {
        return tx.execute(status -> moves.findByReportId(reportId)
                .filter(m -> m.getOutcome() == QuringReportMove.Outcome.CONVERTED).map(QuringReportMove::getAppId));
    }

    /** 이 사람이 옮긴(옮기려 한) 보고서마다의 결과 — 최근 것부터. */
    public List<Result> of(String owner) {
        return tx.execute(status -> moves.findByOwnerIdOrderByMovedAtDescMoveIdDesc(owner).stream()
                .map(ReportConversions::result).toList());
    }

    /**
     * 옮긴 앱의 저장 요청 — 선언하는 Data Endpoint 는 만든 것과 문서가 품은 쓰기다. 호환 층이 문서 안에서 거르는 것은 문서의 코드와 한
     * 창이라 문이 아니므로(QAP-C14), 호스트가 지킬 문은 이 선언이다.
     *
     * @param endpoints dataset 키 → 만든 Data Endpoint 의 id
     */
    static AppSaves.Request requestOf(String id, String name, ReportBundles.Source source, Map<String, String> endpoints) {
        return new AppSaves.Request(id, name, null, null, null, toolsOf(source), source.dataEndpointIds(endpoints),
                REPORT_ICON);
    }

    // 공유하기는 dataset 이 없는 보고서에도 선다(보이는 화면이 파일이 된다). CallDataEndpoint 는 dataset 읽기나 문서에 박힌 쓰기가
    // 있을 때만 — 부르지 않을 도구를 선언하지 않는다. 읽는 길은 ReadDataEndpoint 라 둘을 함께 선언한다.
    static Map<String, List<String>> toolsOf(ReportBundles.Source source) {
        List<String> tools = new ArrayList<>();
        if (source.callsEndpoints()) {
            tools.add(CALL_ENDPOINT);
            tools.add(READ_ENDPOINT);
        }
        tools.addAll(FILE_TOOLS);
        return Map.of(DATA_SERVER, List.copyOf(tools));
    }

    /** 만든 Data Endpoint 를 지운다. @return 결과의 까닭에 덧붙일 글 — 다 지웠으면 빈 글 */
    static String takeBack(Collection<String> endpointIds, Endpoints endpoints) {
        if (endpointIds.isEmpty()) {
            return "";
        }
        List<String> left = endpoints.delete(endpointIds);
        return left.isEmpty() ? "" : ". These Data Endpoints it made could not be deleted: " + String.join(", ", left);
    }

    /** 만든 Data Endpoint 를 지운다. @return 결과의 까닭에 덧붙일 글 — 다 지웠으면 빈 글 */
    static String takeBack(Iterable<String> endpointIds, DataSurface surface) {
        List<String> left = new ArrayList<>();
        for (String endpointId : endpointIds) {
            try {
                surface.call(DELETE_ENDPOINT, Map.of("endpointId", endpointId));
            } catch (RuntimeException e) {
                left.add(endpointId);
            }
        }
        return left.isEmpty() ? "" : ". These Data Endpoints it made could not be deleted — delete them with "
                + "DeleteDataEndpoint: " + String.join(", ", left);
    }

    // Data Endpoint 를 만들기 시작한 뒤의 실패 — 만든 것을 지우고 실패 줄을 적는다. 줄을 적지 못해도 던지지 않는다: 던지면 지우지 못한
    // Data Endpoint 의 이름이 아무 데도 남지 않는다.
    private Result failed(String owner, long reportId, String title, String reason, Collection<String> endpointIds,
                          Endpoints endpoints, boolean dryRun) {
        String full = dryRun ? reason : reason + takeBack(endpointIds, endpoints);
        try {
            return record(owner, reportId, title, Outcome.FAILED, null, full, List.of(), dryRun);
        } catch (RuntimeException e) {
            log.warn("the failed move of report {} could not be recorded: {}", reportId, e.toString());
            return new Result(reportId, Outcome.FAILED, null, full, List.of());
        }
    }

    // 옮김이 한 번 서면 그 줄은 실패로 덮이지 않는다 — 옛 보고서 주소가 가리킬 앱이 하나여야 한다. 둘이 함께 적으면 키가 하나만 세운다.
    private Result record(String owner, long reportId, String title, Outcome outcome, String appId,
                          String reason, List<String> leftOut, boolean dryRun) {
        if (dryRun) {
            return new Result(reportId, outcome, appId, reason, List.copyOf(leftOut));
        }
        QuringReportMove row = QuringReportMove.builder().moveId(Ids.newLong()).reportId(reportId).ownerId(owner)
                .reportTitle(cut(title, TITLE_MAX))
                .outcome(QuringReportMove.Outcome.valueOf(outcome.name())).appId(appId).reason(cut(reason, TEXT_MAX))
                .leftOut(leftOut.isEmpty() ? null : cut(String.join("\n", leftOut), TEXT_MAX))
                .movedAt(LocalDateTime.now(clock)).build();
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                tx.executeWithoutResult(status -> {
                    Optional<QuringReportMove> prior = moves.findByReportId(reportId);
                    if (prior.isPresent()) {
                        if (prior.get().getOutcome() == QuringReportMove.Outcome.UNREAD) {
                            return;
                        }
                        if (prior.get().getOutcome() == QuringReportMove.Outcome.CONVERTED
                                && outcome != Outcome.CONVERTED) {
                            return;
                        }
                        moves.delete(prior.get());
                        moves.flush();
                    }
                    moves.saveAndFlush(row);
                });
                return new Result(reportId, outcome, appId, reason, List.copyOf(leftOut));
            } catch (DataIntegrityViolationException lost) {
                // 다른 요청이 먼저 적었다 — 다시 읽어 판단한다.
            }
        }
        throw new IllegalStateException("the move of report " + reportId + " kept changing while it was recorded");
    }

    private static Result result(QuringReportMove row) {
        List<String> leftOut = row.getLeftOut() == null ? List.of() : Arrays.asList(row.getLeftOut().split("\n"));
        Outcome outcome = switch (row.getOutcome()) {
            case CONVERTED -> Outcome.CONVERTED;
            case FAILED -> Outcome.FAILED;
            case SKIPPED, UNREAD -> Outcome.SKIPPED;
        };
        return new Result(row.getReportId(), outcome, row.getAppId(), row.getReason(),
                List.copyOf(leftOut));
    }

    private static String nameOf(String title, long reportId) {
        String name = title == null || title.isBlank() ? "Report " + reportId : title.strip();
        return name.length() > AppManifest.NAME_MAX ? name.substring(0, AppManifest.NAME_MAX) : name;
    }

    // 화면 도구는 {success, data} 로 싸서 답하고 Data Endpoint 도구는 그대로 답한다.
    static JsonNode unwrap(JsonNode result) {
        if (result != null && result.has("success") && result.has("data")) {
            return result.get("data");
        }
        return Objects.requireNonNullElseGet(result, JsonMappers.DEFAULT::createObjectNode);
    }

    private static JsonNode json(String text) {
        try {
            return JsonMappers.DEFAULT.readTree(text);
        } catch (JsonProcessingException e) {
            throw new Refused("the data server answered with something that is not JSON");
        }
    }

    private static String cut(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
