package com.daquv.quviagent.apps;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.apps.ReportConversions.Outcome;
import com.daquv.quviagent.apps.ReportConversions.Refused;
import com.daquv.quviagent.contract.AppsApi.AppFolder;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.trigger.AppRefreshTriggers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 보고서 하나를 옮기고 그것이 가졌던 것을 앱에 옮긴다 — 일회성 이관 작업({@link ReportMigration})이 부른다. 대시보드로 지정한 보고서는
 * 별표를 달고, 보고서의 공유 범위와 폴더와 자동 갱신을 앱에 옮긴다. 읽기는 표에서, 쓰기는 앱과 Data Endpoint 행으로만 한다.
 *
 * <p>보고서의 자동 갱신은 주인의 SCHEDULE 트리거 하나가 된다 — 앱의 dataset 을 읽던 Data Endpoint 를 주인으로 다시 돌린다.
 *
 * <p>옮기지 못한 것(공유 거절, 별표가 이미 있는 것, 일정이 바뀐 것 등)은 그 보고서의 결과 줄에 "빠진 것"으로 덧붙는다 — 옮김은 되돌리지
 * 않는다.
 */
@Slf4j
@Service
public class ReportMoves {

    /** 데이터 표면의 보고서 목록 도구 — 이것이 없는 턴에는 옮긴 보고서의 원본을 지우는 도구가 서지 않는다. */
    public static final String LIST = "ListMyReports";

    private static final int LEFT_OUT_MAX = 1000;
    // quvi-data 의 보고서·Data Endpoint 가 쓰는 말이다 — 앱의 범위가 아니다.
    private static final String UNIVERSE_SCOPE = "UNIVERSE";
    private static final String DATASETS_PREFIX = "window." + ReportBundles.DATASETS_GLOBAL + " = ";

    /**
     * 보고서 하나의 결과 줄.
     *
     * @param starred 이번 옮김이 이 앱에 별표를 달았다
     * @param already 이번 호출 전에 이미 옮겨져 있었다 — 아무것도 쓰지 않았다
     */
    public record Line(long reportId, String title, Outcome outcome, String appId, String reason, List<String> leftOut,
                       boolean starred, boolean already) {

        public boolean partly() {
            return outcome == Outcome.CONVERTED && !leftOut.isEmpty();
        }
    }

    private final ReportConversions conversions;
    private final AppStore store;
    private final AppSharing sharing;
    private final AppStars stars;
    private final AppMarks marks;
    private final AppRefreshTriggers refreshTriggers;
    private final Accounts accounts;
    private final Groups groups;
    private final QuringReportMoveRepository moves;
    private final TransactionTemplate tx;

    ReportMoves(ReportConversions conversions, AppStore store, AppSharing sharing, AppStars stars, AppMarks marks,
                AppRefreshTriggers refreshTriggers, Accounts accounts, Groups groups, QuringReportMoveRepository moves,
                PlatformTransactionManager transactionManager) {
        this.conversions = conversions;
        this.store = store;
        this.sharing = sharing;
        this.stars = stars;
        this.marks = marks;
        this.refreshTriggers = refreshTriggers;
        this.accounts = accounts;
        this.groups = groups;
        this.moves = moves;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /**
     * 보고서 하나를 옮긴다. 하나가 실패해도 부른 쪽이 다음으로 간다 — 이 메서드는 실패를 결과 줄로 돌려준다.
     *
     * @param data   {@code ReadMyReport} 의 {@code data} 와 같은 모양의 보고서 정의. 읽지 못했으면 null
     * @param dryRun 참이면 판정만 한다 — 쓰는 것이 없고, 공유·폴더·별표·갱신은 옮기는 때에만 판정되어 빠진 것에 들지 않는다
     */
    public Line move(String owner, long reportId, JsonNode data, ReportConversions.Definitions definitions,
                     ReportConversions.Endpoints endpoints, boolean dryRun) {
        String title = data == null ? "" : data.path("bundle").path("report").path("title").asText("");
        // 이미 옮긴 보고서는 그 뒤 주인이 고른 공유·폴더·별표를 되덮지 않는다 — 앱도 줄도 그대로다.
        Optional<ReportConversions.Result> prior = conversions.alreadyMoved(owner, reportId);
        if (prior.isPresent()) {
            return new Line(reportId, title, Outcome.CONVERTED, prior.get().appId(), null, prior.get().leftOut(), false, true);
        }
        ReportConversions.Result result = conversions.convert(owner, reportId, null, data, definitions, endpoints, dryRun);
        if (result.outcome() != Outcome.CONVERTED) {
            return new Line(reportId, title, result.outcome(), null, result.reason(), result.leftOut(), false, false);
        }
        if (dryRun) {
            return new Line(reportId, title, Outcome.CONVERTED, null, null, result.leftOut(), false, false);
        }
        List<String> leftOut = new ArrayList<>(result.leftOut());
        boolean starred = false;
        try {
            starred = carry(owner, result.appId(), data, endpoints, leftOut);
        } catch (RuntimeException e) {
            log.warn("report {} moved to app '{}', but its sharing, folder or star could not be carried: {}", reportId,
                    result.appId(), e.toString());
            leftOut.add("its sharing, folder and dashboard could not be carried — the app is yours only");
        }
        // 같은 보고서를 두 번 옮기면 이미 적힌 줄이 다시 온다 — 같은 줄은 한 번만 남긴다.
        List<String> lines = List.copyOf(new LinkedHashSet<>(leftOut));
        if (!lines.equals(result.leftOut())) {
            note(reportId, result.appId(), lines);
        }
        return new Line(reportId, title, Outcome.CONVERTED, result.appId(), null, lines, starred, false);
    }

    /** 예외로 멈춘 옮김의 실패 줄을 적고 돌려준다 — 적지 못해도 던지지 않는다. */
    Line stopped(String owner, long reportId, String reason, boolean dryRun) {
        ReportConversions.Result result = conversions.stopped(owner, reportId, reason, dryRun);
        return new Line(reportId, "", result.outcome(), null, result.reason(), result.leftOut(), false, false);
    }

    /**
     * 옮긴 보고서의 원본을 지워도 되는가 — 보고서가 이 사람의 앱이 됐고 그 앱이 서 있으며 이 사람이 그 앱을 연 적이 있어야 한다.
     *
     * @return 지울 수 없는 까닭, 지워도 되면 null
     */
    public String cleanUpRefusal(String owner, long reportId) {
        Optional<QuringReportMove> move = tx.execute(status -> moves.findByReportId(reportId))
                .filter(m -> m.getOutcome() == QuringReportMove.Outcome.CONVERTED && owner.equals(m.getOwnerId()));
        if (move.isEmpty()) {
            return "report " + reportId + " has not been moved to an app of yours — move it first";
        }
        String appId = move.get().getAppId();
        Optional<AppStore.View> app = store.liveApp(appId);
        if (app.isEmpty()) {
            return "the app /app/" + appId + " made from it no longer stands — move the report again first";
        }
        // 주인이 옮긴 앱을 열어 본 뒤에만 — 열어 보지 않은 앱에 기대 원본을 지우면 되돌릴 길이 없다.
        boolean opened = marks.of(new PersonKey(owner)).stream()
                .anyMatch(m -> appId.equals(m.getAppId()) && m.getLastOpenedAt() != null);
        return opened ? null : "open its app /app/" + appId + " first and check it shows what the report did";
    }

    // 보고서가 가졌던 것을 앱의 같은 개념으로 — 공유·폴더·대시보드. 못 옮긴 것은 leftOut 에 한 줄씩. @return 별표를 달았는가
    private boolean carry(String owner, String appId, JsonNode definition, ReportConversions.Endpoints endpoints,
                          List<String> leftOut) {
        Account account = accounts.usable(owner).orElseThrow(() -> new IllegalStateException("account not usable"));
        boolean starred = definition.path("dashboard").asBoolean(false) && star(owner, appId, leftOut);
        share(owner, appId, definition, endpoints, leftOut);
        String folder = text(definition.path("folder").path("name"));
        if (folder != null) {
            file(owner, appId, folder, leftOut);
        }
        refresh(owner, account.universeId(), appId, definition.path("autoRefresh"), leftOut);
        return starred;
    }

    // 사람이 quring에서 이미 고른 별표가 있으면 옛 대시보드 지정이 그것을 덮지 않는다 — 나중에 고른 것이 그 사람의 뜻이다.
    private boolean star(String owner, String appId, List<String> leftOut) {
        PersonKey person = new PersonKey(owner);
        Optional<String> current = stars.of(person);
        if (current.isPresent() && !current.get().equals(appId)) {
            leftOut.add("it was your dashboard, but your first screen is already the app '" + current.get() + "', which still "
                    + "opens when you sign in — set this app as your first screen in the list of apps to open it instead");
            return false;
        }
        stars.star(person, appId);
        return true;
    }

    // 앱의 공유는 AppSharing 의 규칙 그대로(QAP-I11). 앱이 열리면 보고서의 dataset 을 읽던 Data Endpoint 도 같은 폭으로 연다 —
    // 공유받은 사람이 보고서에서 그랬듯 자기 권한으로 행을 읽는다. 문서에 박힌 쓰기는 열지 않는다: 공유받은 사람은 보고서에서도 그것을 돌리지 못했다.
    //
    // 보고서가 Universe 전체에 열렸으면 앱은 그 Universe 에 닿는 Group 들에게 연다 — 그 Group 이 없으면 아무에게도 열지 않는다(보고서보다 넓지 않게).
    // Data Endpoint 의 공유 범위는 quvi-data 의 것이라 보고서의 범위 그대로 건넨다.
    private void share(String owner, String appId, JsonNode definition, ReportConversions.Endpoints endpoints,
                       List<String> leftOut) {
        String scope = text(definition.path("shareScope"));
        if (scope == null || scope.equals(AppVisibility.PERSONAL.name())) {
            return;
        }
        List<String> users = new ArrayList<>();
        List<String> groupIds = new ArrayList<>();
        if (scope.equals(UNIVERSE_SCOPE)) {
            groups.linkedTo(definition.path("universeId").asLong()).forEach(id -> groupIds.add(String.valueOf(id)));
            if (groupIds.isEmpty()) {
                leftOut.add("the report was shared with its whole Universe, but no Group reaches that Universe, so the "
                        + "app is yours only — share it from the list of apps");
                return;
            }
        } else if (scope.equals(AppVisibility.USERS.name())) {
            List<String> gone = new ArrayList<>();
            for (JsonNode id : definition.path("shareUserIds")) {
                String userId = id.asText("").strip();
                if (userId.isEmpty() || userId.equals(owner) || users.contains(userId)) {
                    continue;
                }
                if (accounts.usable(userId).isPresent()) {
                    users.add(userId);
                } else {
                    gone.add(userId);
                }
            }
            if (!gone.isEmpty()) {
                leftOut.add("not shared with " + String.join(", ", gone) + " — no longer accounts that can be used");
            }
            if (users.isEmpty()) {
                leftOut.add("the report was shared with chosen accounts, none of which can read the app now, so it is "
                        + "yours only");
                return;
            }
        }
        try {
            sharing.share(owner, appId, scope.equals(UNIVERSE_SCOPE) ? AppVisibility.GROUPS.name() : scope, users,
                    groupIds);
        } catch (AppSharing.Rejected e) {
            leftOut.add("the report was shared " + (scope.equals(UNIVERSE_SCOPE) ? "with its whole Universe" : "with "
                    + String.join(", ", users)) + ", but the app could not be: " + e.getMessage()
                    + " — it is yours only; share it from the list of apps");
            return;
        }
        datasetEndpoints(appId).forEach((dataset, endpointId) -> {
            try {
                endpoints.share(endpointId, scope, users);
            } catch (Refused e) {
                leftOut.add(dataset + "'s Data Endpoint could not be shared like the app, so the people it is shared "
                        + "with see no rows for it: " + e.getMessage());
            }
        });
    }

    // 주인의 폴더 이름 그대로 — 같은 이름의 앱 폴더가 있으면 거기, 없으면 새로 둔다. 이미 어느 폴더에 있으면 건드리지 않는다.
    private void file(String owner, String appId, String folderName, List<String> leftOut) {
        PersonKey person = new PersonKey(owner);
        String name = folderName.strip();
        if (name.length() > AppFolderRules.MAX_NAME) {
            name = name.substring(0, AppFolderRules.MAX_NAME);
        }
        List<AppFolder> folders = new ArrayList<>(marks.foldersOf(person));
        if (folders.stream().anyMatch(f -> f.appIds() != null && f.appIds().contains(appId))) {
            return;
        }
        boolean placed = false;
        for (int i = 0; i < folders.size(); i++) {
            AppFolder folder = folders.get(i);
            if (name.equals(folder.name())) {
                List<String> apps = new ArrayList<>(folder.appIds() == null ? List.of() : folder.appIds());
                apps.add(appId);
                folders.set(i, new AppFolder(folder.id(), folder.name(), apps));
                placed = true;
                break;
            }
        }
        if (!placed) {
            folders.add(new AppFolder(newFolderId(), name, List.of(appId)));
        }
        AppFolderRules.Checked checked = AppFolderRules.check(folders);
        if (checked.reason() != null) {
            leftOut.add("not put in the folder '" + name + "': " + checked.reason());
            return;
        }
        marks.replaceFolders(person, checked.folders());
    }

    // 자동 갱신이 켜진 보고서만 — 앱이 읽는 Data Endpoint(dataset 이 된 것, 읽기만)를 주인의 트리거가 갱신한다. 문서에 박힌 쓰기는 들지 않는다.
    private void refresh(String owner, Long universeId, String appId, JsonNode autoRefresh, List<String> leftOut) {
        Optional<AppStore.View> app = store.liveApp(appId);
        if (!autoRefresh.isObject() || app.isEmpty()) {
            return;
        }
        AppRefreshTriggers.Schedule schedule = new AppRefreshTriggers.Schedule(text(autoRefresh.path("cron")),
                autoRefresh.path("intervalSec").isNumber() ? autoRefresh.path("intervalSec").asInt() : null,
                watched(autoRefresh.path("watched")));
        try {
            leftOut.addAll(refreshTriggers.carry(owner, universeId, appId, app.get().name(),
                    List.copyOf(datasetEndpoints(appId).values()), schedule).notes());
        } catch (RuntimeException e) {
            log.warn("report moved to app '{}', but its auto refresh trigger could not be made: {}", appId, e.toString());
            leftOut.add("its auto refresh was not carried, so nothing refreshes the app on a schedule: the trigger "
                    + "could not be saved");
        }
    }

    private static List<String> watched(JsonNode tables) {
        List<String> out = new ArrayList<>();
        for (JsonNode table : tables) {
            if (table.isTextual() && !table.asText().isBlank()) {
                out.add(table.asText().strip());
            }
        }
        return out;
    }

    /** 옮긴 앱의 번들에 변환이 적어 둔 dataset → Data Endpoint 표. 읽지 못하면 빈 표. */
    Map<String, String> datasetEndpoints(String appId) {
        Map<String, String> out = new LinkedHashMap<>();
        String script = store.liveApp(appId).flatMap(app -> store.bundleFiles(app.bundleHash()))
                .map(files -> files.get(ReportBundles.DATASETS_FILE)).orElse(null);
        if (script == null) {
            return out;
        }
        int start = script.indexOf(DATASETS_PREFIX);
        int end = script.lastIndexOf(';');
        if (start < 0 || end <= start) {
            return out;
        }
        try {
            JsonNode value = JsonMappers.DEFAULT.readTree(script.substring(start + DATASETS_PREFIX.length(), end));
            value.path("datasets").fields().forEachRemaining(e -> out.put(e.getKey(), e.getValue().asText()));
        } catch (JsonProcessingException e) {
            log.warn("the dataset map of app '{}' is unreadable: {}", appId, e.getOriginalMessage());
        }
        return out;
    }

    private void note(long reportId, String appId, List<String> leftOut) {
        String text = String.join("\n", leftOut);
        String cut = text.length() <= LEFT_OUT_MAX ? text : text.substring(0, LEFT_OUT_MAX - 1) + "…";
        tx.executeWithoutResult(status -> moves.noteLeftOut(reportId, appId, cut));
    }

    private Set<Long> movedWithLiveApp(String owner) {
        return tx.execute(status -> moves.findByOwnerIdOrderByMovedAtDescMoveIdDesc(owner).stream()
                .filter(m -> m.getOutcome() == QuringReportMove.Outcome.CONVERTED)
                .filter(m -> m.getAppId() != null && store.liveApp(m.getAppId()).isPresent())
                .map(QuringReportMove::getReportId).collect(Collectors.toSet()));
    }

    private static List<String> split(String text) {
        return text == null || text.isEmpty() ? List.of() : List.copyOf(Arrays.asList(text.split("\n")));
    }

    private static String text(JsonNode node) {
        return node == null || !node.isTextual() || node.asText().isBlank() ? null : node.asText();
    }

    private static String newFolderId() {
        return "f" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    private static JsonNode unwrap(JsonNode result) {
        if (result != null && result.has("success") && result.has("data")) {
            return result.get("data");
        }
        return Objects.requireNonNullElseGet(result, JsonMappers.DEFAULT::createObjectNode);
    }
}
