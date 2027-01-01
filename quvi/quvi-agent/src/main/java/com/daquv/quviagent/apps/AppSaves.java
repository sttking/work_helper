package com.daquv.quviagent.apps;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.ToolGate;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Canvas 의 초안을 그 사람의 앱으로 저장하는 한 길 — 에이전트의 {@code SaveAsApp} 과 Canvas 의 저장 단추가 같이 쓴다. 두 걸음이다:
 * {@link #plan} 이 모든 거절을 쓰기 전에 끝내고, {@link #commit} 이 쓴다 — 확인 카드는 그 사이에 선다.
 *
 * <p>불변식: 만드는 앱은 PERSONAL 로 나고 주인은 부른 사람이다. 이미 있는 앱을 고치는 것은 그 앱의 주인뿐이다(QAP-I10) — 남의 앱·조직 앱·
 * 마켓이 쥔 주소와 겹치면 고치지 않고 거절한다. 공유 범위를 넓히는 것은 {@link AppSharing} 의 규칙(QAP-I11)을 그대로 지난다.
 */
@Service
public class AppSaves {

    public enum Kind { INVALID, CONFLICT, FORBIDDEN }

    /** 저장하지 않은 까닭 — 메시지는 모델과 사람에게 그대로 나간다. 고객 데이터를 담지 않는다. */
    public static final class Rejected extends RuntimeException {
        private final Kind kind;

        public Rejected(Kind kind, String message) {
            super(message);
            this.kind = kind;
        }

        public Kind kind() {
            return kind;
        }
    }

    /**
     * @param visibility 없으면 새 앱은 PERSONAL, 이미 있는 앱은 지금 범위 그대로
     * @param sharedWith {@code USERS} 의 받는 사람 전부 — 그 밖의 범위에서는 보지 않는다
     * @param sharedWithGroups {@code GROUPS} 의 Group 전부(id 의 십진 글) — 그 밖의 범위에서는 보지 않는다
     * @param tools         앱이 부르는 도구 — 서버 이름 → 도구 이름. null 이면 이미 있는 앱의 선언 가운데 초안에 아직 나오는 것을 그대로 두고, 새
     *                      앱은 아무것도 부르지 않는다. 빈 것은 선언을 지운다
     * @param dataEndpoints 앱이 {@code CallDataEndpoint}·{@code ReadDataEndpoint} 로 부를 수 있는 Data Endpoint 의 id. null 이면 이미 있는 앱의 선언을 그대로
     *                      둔다 — 대화가 앱을 다시 저장해도 선언이 조용히 풀리지 않게. 빈 목록은 선언을 지운다
     * @param icon          {@link AppIcons} 의 이름. null 이면 앱이 가진 것을 두고, 가진 것이 없으면 초안의 {@code <meta name="app-icon">} 이다
     */
    public record Request(String id, String name, String visibility, List<String> sharedWith,
                          List<String> sharedWithGroups, Map<String, List<String>> tools, List<String> dataEndpoints,
                          String icon) {

        public Request(String id, String name, String visibility, List<String> sharedWith,
                       List<String> sharedWithGroups, Map<String, List<String>> tools) {
            this(id, name, visibility, sharedWith, sharedWithGroups, tools, null, null);
        }
    }

    /** 쓰기 전에 끝낸 판정 — 카드가 무엇이 써지는지 이것으로 적는다. */
    public static final class Plan {
        private final String userId;
        private final AppStore.View existing;
        private final AppUploads.Prepared prepared;
        private final AppVisibility visibility;
        private final List<String> sharedWith;
        private final List<Long> sharedWithGroups;
        private final List<String> sharedWithGroupNames;
        private final boolean reshares;
        private final boolean keepsFirst;
        private final List<String> currentDataEndpoints;

        /**
         * @param existing             저장이 덮는 이 사람의 앱. 새 앱이면 null
         * @param currentDataEndpoints 그 앱이 지금 선언한 것. 새 앱이면 비어 있다
         */
        Plan(String userId, AppStore.View existing, AppUploads.Prepared prepared,
             AppVisibility visibility, List<String> sharedWith, List<Long> sharedWithGroups,
             List<String> sharedWithGroupNames, boolean reshares, boolean keepsFirst,
             List<String> currentDataEndpoints) {
            this.userId = userId;
            this.existing = existing;
            this.prepared = prepared;
            this.visibility = visibility;
            this.sharedWith = sharedWith;
            this.sharedWithGroups = sharedWithGroups;
            this.sharedWithGroupNames = sharedWithGroupNames;
            this.reshares = reshares;
            this.keepsFirst = keepsFirst;
            this.currentDataEndpoints = currentDataEndpoints;
        }

        public String id() {
            return prepared.manifest().id();
        }

        public String name() {
            return prepared.manifest().name();
        }

        /** 저장한 뒤의 아이콘 — 정해진 것이 없거나 화면이 모르는 이름이면 null. */
        public String icon() {
            String icon = prepared.manifest().icon();
            return AppIcons.has(icon) ? icon : null;
        }

        /** 이미 있는 이 사람의 앱을 고치는가 — 아니면 새로 만든다. */
        public boolean replaces() {
            return existing != null;
        }

        /** 저장한 뒤의 범위. */
        public String visibility() {
            return visibility.name();
        }

        /** 저장하기 전의 범위 — 새 앱이면 null. */
        public String currentVisibility() {
            return existing == null || existing.visibility() == null ? null : existing.visibility().name();
        }

        /** 저장하기 전의 이름 — 새 앱이면 null. */
        public String currentName() {
            return existing == null ? null : existing.name();
        }

        /** 저장하기 전의 아이콘 — 새 앱이거나 정해진 것이 없으면 null. */
        public String currentIcon() {
            return existing == null ? null : existing.icon();
        }

        /** 이 저장이 공유 범위를 정하는가 — 범위를 말하지 않은 고치기는 지금 범위를 건드리지 않는다. */
        public boolean setsVisibility() {
            return reshares;
        }

        public List<String> sharedWith() {
            return sharedWith;
        }

        public List<String> sharedWithGroupNames() {
            return sharedWithGroupNames;
        }

        public Map<String, List<String>> tools() {
            return prepared.manifest().tools();
        }

        public List<String> dataEndpoints() {
            return prepared.manifest().dataEndpoints();
        }

        /** 저장하기 전에 앱이 선언한 Data Endpoint — 새 앱이거나 선언하지 않았으면 비어 있다. */
        public List<String> currentDataEndpoints() {
            return currentDataEndpoints;
        }

        /** 저장될 앱이 부르는 Data Endpoint — 화면의 글까지 본 것이라 manifest 가 적은 것보다 많을 수 있다. */
        public List<String> readsDataEndpoints() {
            return DraftScan.dataEndpoints(prepared.bundle().files(), prepared.manifest());
        }

        /** 보고서를 옮겨 만든 앱의 묶음인가. */
        boolean moved() {
            return prepared.bundle().files().containsKey(ReportBundles.DATASETS_FILE);
        }

        public int fileCount() {
            return prepared.bundle().files().size();
        }

        public long totalBytes() {
            return prepared.bundle().totalBytes();
        }

        Bundle bundle() {
            return prepared.bundle();
        }
    }

    /**
     * @param shareRefused 앱은 저장됐는데 요청한 범위로 열지 못한 까닭 — 앱은 PERSONAL(또는 그 전의 범위) 그대로다. 없으면 null
     * @param dataEndpoints 앱이 부르는 Data Endpoint — 저장한 뒤의 범위가 PERSONAL 이면 비어 있다. 앱의 공유가 이것을 열지는 않는다
     */
    public record Saved(String id, String name, boolean created, String visibility, int fileCount, long totalBytes,
                        String address, String shareRefused, List<String> dataEndpoints) {
    }

    /**
     * 사람이 가진 앱 하나의 Report Version 목록 — 최근 것이 앞.
     *
     * @param keeps 배포가 앱마다 두는 수
     */
    public record ReportVersions(String appId, String name, boolean owner, int keeps, List<ReportVersion> versions) {
    }

    /**
     * @param savedBy {@code OWNER}·{@code OPERATOR}(운영자가 주인 자리에서)·{@code UNTRACKED}(이력이 생기기 전의 모습, 누가 만들었는지 모른다)
     * @param savedAt UTC 벽시계
     * @param current 앱이 지금 이 정의다
     */
    public record ReportVersion(long number, String name, String savedBy, LocalDateTime savedAt, boolean current) {
    }

    /**
     * 불러온 Report Version 의 정의 — {@code files} 는 번들 그대로이되 서버가 짓는 {@code manifest.json} 은 빠졌다. 그 manifest 의 이름과
     * 선언한 도구는 따로 싣는다: 다시 저장할 때 그대로 건넨다.
     *
     * @param number 남은 Report Version 의 번호 — 앱이 지금 쓰는 정의를 읽었으면 null
     * @param owner 부른 사람이 앱의 주인이다 — 아니면 운영자이고, 대화의 저장은 남의 주소를 고치지 않는다(QAP-I15)
     */
    public record LoadedVersion(String appId, Long number, String name, Map<String, List<String>> tools,
                                Map<String, String> files, boolean owner) {
    }

    private static final int REFERENCES_SHOWN = 5;

    private final AppStore store;
    private final AppSharing sharing;
    private final AppUploads uploads;
    private final AppLimits limits;
    private final AppManifests manifests;
    private final Accounts accounts;
    private final ObjectProvider<PickedApps> picked;
    private final AuditLog audit;
    private final ObjectMapper json;
    private final AppReportVersions versions;
    private final AppDataShares dataShares;

    AppSaves(AppStore store, AppSharing sharing, AppUploads uploads, AppLimits limits, AppManifests manifests,
             Accounts accounts, ObjectProvider<PickedApps> picked, AuditLog audit, ObjectMapper json,
             AppReportVersions versions, AppDataShares dataShares) {
        this.store = store;
        this.sharing = sharing;
        this.uploads = uploads;
        this.limits = limits;
        this.manifests = manifests;
        this.accounts = accounts;
        this.picked = picked;
        this.audit = audit;
        this.json = json;
        this.versions = versions;
        this.dataShares = dataShares;
    }

    /** 이 저장이 앱을 열 때 함께 바뀌는 Data Endpoint — {@link #commit} 앞에서 부른다. */
    public AppDataShares.Plan dataPlan(Plan plan, ToolGate gate) {
        return dataShares.plan(plan.userId, plan, gate);
    }

    /** {@link #commit} 이 앱을 그 폭으로 연 뒤에 부른다. */
    public AppDataShares.Outcome shareData(AppDataShares.Plan plan, ToolGate gate) {
        return dataShares.apply(plan, gate);
    }

    /**
     * 초안의 폴더 파일을 번들 모양으로 — 진입 파일이 번들의 {@code index.html} 이 된다.
     *
     * @param entry 폴더 기준 진입 파일 경로
     * @param files 폴더 기준 경로 → 바이트
     * @throws Rejected 진입 파일이 없거나, 진입 파일이 아닌 {@code index.html} 이 이미 있을 때
     */
    public static Map<String, byte[]> asBundle(String entry, Map<String, byte[]> files) {
        if (!files.containsKey(entry)) {
            throw new Rejected(Kind.INVALID, "the draft's entry file '" + entry + "' is not among its files");
        }
        if (entry.equals("index.html")) {
            return new LinkedHashMap<>(files);
        }
        if (files.containsKey("index.html")) {
            throw new Rejected(Kind.INVALID, "the entry file is '" + entry + "', but the folder also holds an index.html "
                    + "— an app opens its index.html. Rename one of them, or save from the folder whose entry is index.html");
        }
        Map<String, byte[]> out = new LinkedHashMap<>();
        files.forEach((path, bytes) -> out.put(path.equals(entry) ? "index.html" : path, bytes));
        return out;
    }

    /**
     * 저장할 것을 읽고 모든 거절을 쓰기 전에 낸다. 아무것도 쓰지 않는다.
     *
     * @param files 번들 모양({@link #asBundle})의 경로 → 바이트. {@code manifest.json} 은 서버가 만든다
     * @throws Rejected 번들이 한도·글 규칙·바깥 주소 규칙을 어기거나, 선언과 초안의 호출이 맞지 않거나, 주소가 겹치거나, 이 사람이 그
     *                  범위로 열 수 없을 때
     */
    public Plan plan(String userId, Request request, Map<String, byte[]> files) {
        return plan(userId, request, files, false, null);
    }

    /**
     * 보고서를 옮긴 번들의 판정 — {@link #plan} 과 같되 초안의 검사(선언과 호출이 맞는가, 바깥 주소)를 하지 않고, 이미 있는 앱을 고치지
     * 않는다. 번들은 사람이 쓴 초안이 아니라 변환기가 지은 것이라 선언은 변환기가 정하고(공유 {@code _kit/} 가 부르는 도구), 바깥 주소는
     * 보고서에서도 문서의 CSP 가 막던 것이라 옮겨도 같다.
     *
     * @throws Rejected {@link #plan} 의 거절, 그리고 이 사람이 그 주소에 이미 앱을 가졌을 때({@link Kind#CONFLICT})
     */
    Plan planConverted(String userId, Request request, Map<String, byte[]> files) {
        return plan(userId, request, files, true, null);
    }

    /**
     * 내보낸 앱 파일을 가져온 번들의 판정 — {@link #planConverted} 와 같되 내보낸 앱의 아이콘·줄 이름·시작 질문을 싣는다. 번들은 그 앱이
     * 저장될 때 이미 판정을 지났고, 선언하는 도구는 확인 카드가 사람에게 보인다.
     */
    Plan planImported(String userId, Request request, Map<String, byte[]> files, AppManifest exported) {
        return plan(userId, request, files, true, exported);
    }

    private Plan plan(String userId, Request request, Map<String, byte[]> files, boolean converted,
                      AppManifest carried) {
        Account caller = accounts.usable(userId)
                .orElseThrow(() -> new Rejected(Kind.FORBIDDEN, "this account cannot save an app now"));
        try {
            AppUploads.requireAppName(request.id());
            Optional<AppStore.View> existing = existing(caller, request.id());
            if (converted && existing.isPresent()) {
                throw new Rejected(Kind.CONFLICT, "you already have an app at /app/" + request.id() + " — a report is "
                        + "moved to a new app, never over one. Choose another address");
            }
            AppManifest previous = carried != null ? carried
                    : existing.flatMap(app -> readManifest(app.bundleHash())).orElse(null);
            Map<String, byte[]> raw = new LinkedHashMap<>(converted ? files : DraftBundles.prepare(files));
            Map<String, List<String>> tools = request.tools() != null || previous == null || converted ? request.tools()
                    : DraftScan.stillMentioned(raw, previous.tools());
            AppManifest manifest = AppManifest.of(request.id(), request.name(), icon(request, previous, files),
                    previous == null ? null : previous.rail(), null, previous == null ? null : previous.starters(),
                    tools == null ? null : json.valueToTree(tools),
                    request.dataEndpoints() != null ? request.dataEndpoints()
                            : previous == null ? null : previous.dataEndpoints())
                    .withVoice(previous == null ? null : previous.voice());
            if (raw.containsKey(Bundle.MANIFEST)) {
                throw new AppRejectedException(Bundle.MANIFEST + " is made by the server from the other fields");
            }
            raw.put(Bundle.MANIFEST, manifest.toBytes(json));
            Bundle bundle = Bundle.of(raw, limits);
            if (!converted) {
                checkDraft(bundle, manifest);
            }
            boolean reshares = request.visibility() != null && !request.visibility().isBlank();
            AppVisibility wanted = visibility(request, existing.orElse(null));
            List<String> recipients = reshares && wanted == AppVisibility.USERS ? recipients(request, caller) : List.of();
            List<Long> groups = reshares && wanted == AppVisibility.GROUPS ? groups(request) : List.of();
            if (reshares) {
                checkShareable(caller, wanted, recipients, groups);
            }
            // 가져오기로 난 첫 모습은 남기지 않는다 — quvi-data 가 가져온 보고서에 그랬듯 첫 덮어쓰기가 그 모습을 남긴다. 옮긴 보고서는
            // 그 보고서의 판과 함께 옮기는 쪽이 남긴다.
            return new Plan(userId, existing.orElse(null),
                    new AppUploads.Prepared(manifest, bundle), wanted, recipients, groups,
                    sharing.groupNames(groups), reshares, !converted,
                    existing.isEmpty() || previous == null ? List.of() : previous.dataEndpoints());
        } catch (AppRejectedException e) {
            throw new Rejected(Kind.INVALID, e.getMessage());
        }
    }

    // 초안에 적힌 것이 맨 뒤다 — 사람이 말로 바꾼 아이콘을 화면을 고쳐 다시 저장한 초안이 되돌리지 않게.
    private static String icon(Request request, AppManifest previous, Map<String, byte[]> files) {
        if (request.icon() != null) {
            return AppIcons.require(request.icon());
        }
        String kept = previous == null ? null : previous.icon();
        if (AppIcons.has(kept)) {
            return kept;
        }
        String drafted = DraftBundles.iconOf(files);
        return AppIcons.has(drafted) ? drafted : kept;
    }

    /**
     * 판정한 것을 쓴다 — 번들을 먼저, 앱 줄을 나중에. 이 사이에 일어난 변화(다른 대화가 같은 주소를 만든 것 등)는 거절로 나온다.
     *
     * @throws Rejected 그 사이에 주소를 다른 앱이 쥐었거나 이 앱이 지워졌을 때
     */
    public Saved commit(Plan plan) {
        AppManifest manifest = plan.prepared.manifest();
        String hash = plan.prepared.bundle().hash();
        store.putBundle(plan.prepared.bundle());
        if (plan.replaces()) {
            AppStore.View current = store.liveApp(manifest.id()).orElseThrow(() -> gone(manifest.id()));
            versions.beforeOverwrite(current);
            if (store.update(manifest, hash).isEmpty()) {
                throw gone(manifest.id());
            }
            versions.afterWrite(manifest.id(), hash, manifest.name(), true);
        } else {
            try {
                store.createOwned(manifest, hash, plan.userId);
            } catch (AppStore.ConflictException e) {
                String reason = store.isDeleted(manifest.id())
                        ? "the address '" + manifest.id() + "' was used by an app that was deleted. Nothing was saved — choose another address"
                        : "the address '" + manifest.id() + "' was taken while this was being decided. Nothing was saved — choose another address";
                throw new Rejected(Kind.CONFLICT, reason);
            }
            if (plan.keepsFirst) {
                versions.afterWrite(manifest.id(), hash, manifest.name(), true);
            }
        }
        record(plan.userId, manifest.id(), plan.replaces() ? "update" : "create");
        String shareRefused = null;
        String visibility = plan.currentVisibility() == null ? AppVisibility.PERSONAL.name() : plan.currentVisibility();
        // 범위를 말하지 않았거나 이미 그 범위면 건드릴 것이 없다. USERS·GROUPS 는 범위가 같아도 목록이 바뀔 수 있어 늘 다시 한다.
        boolean listed = plan.visibility == AppVisibility.USERS || plan.visibility == AppVisibility.GROUPS;
        if (plan.reshares && (listed || !plan.visibility.name().equals(visibility))) {
            try {
                AppSharing.Shared shared = sharing.share(plan.userId, manifest.id(), plan.visibility.name(), plan.sharedWith,
                        plan.sharedWithGroups.stream().map(String::valueOf).toList());
                visibility = shared.now().app().visibility().name();
                record(plan.userId, manifest.id(), shared.code());
            } catch (AppSharing.Rejected e) {
                shareRefused = e.getMessage();
            }
        }
        return new Saved(manifest.id(), manifest.name(), !plan.replaces(), visibility, plan.fileCount(), plan.totalBytes(),
                "/app/" + manifest.id(), shareRefused,
                AppVisibility.PERSONAL.name().equals(visibility) ? List.of() : plan.readsDataEndpoints());
    }

    /** 이 사람이 고칠 수 있는 앱(주인, 또는 운영자)의 Report Version 목록. 그런 앱이 아니면 빈 것이다. */
    public Optional<ReportVersions> reportVersions(String userId, String appId) {
        return editable(userId, appId).map(gate -> new ReportVersions(gate.app().id(), gate.app().name(), gate.owner(),
                versions.keep(), versions.of(appId).stream()
                        .map(v -> new ReportVersion(v.number(), v.name(), v.savedBy().name(), v.savedAt(),
                                v.bundleHash().equals(gate.app().bundleHash())))
                        .toList()));
    }

    /**
     * Report Version 하나의 정의를 읽는다 — 아무것도 바꾸지 않는다: 불러오기는 저장이 아니다. 이 사람이 고칠 수 없는 앱이거나 그
     * 번호가 없으면 빈 것이다.
     */
    public Optional<LoadedVersion> reportVersion(String userId, String appId, long number) {
        Optional<Editable> gate = editable(userId, appId);
        if (gate.isEmpty()) {
            return Optional.empty();
        }
        return versions.one(appId, number).flatMap(v -> loaded(gate.get(), v.number(), v.bundleHash(), v.name()));
    }

    /**
     * 앱이 지금 쓰는 정의를 읽는다 — Report Version 이 하나도 없는 앱(복사·가져오기·옮긴 보고서)도 고칠 수 있게. 아무것도 바꾸지 않는다.
     * 이 사람이 고칠 수 없는 앱이면 빈 것이다.
     */
    public Optional<LoadedVersion> currentDefinition(String userId, String appId) {
        return editable(userId, appId)
                .flatMap(gate -> loaded(gate, null, gate.app().bundleHash(), gate.app().name()));
    }

    private Optional<LoadedVersion> loaded(Editable gate, Long number, String bundleHash, String keptName) {
        return store.bundleFiles(bundleHash).map(files -> {
            Map<String, String> view = new TreeMap<>(files);
            view.remove(Bundle.MANIFEST);
            AppManifest manifest = manifests.of(bundleHash).orElse(null);
            String name = manifest != null ? manifest.name() : keptName != null ? keptName : gate.app().name();
            return new LoadedVersion(gate.app().id(), number, name, manifest == null ? Map.of() : manifest.tools(), view,
                    gate.owner());
        });
    }

    private record Editable(AppStore.View app, boolean owner) {
    }

    // 고칠 수 있는 폭이 보는 폭이다 — 공유로 읽기만 열린 사람에게 이력은 없는 것이다: 불러오는 일은 고치는 일이다.
    private Optional<Editable> editable(String userId, String appId) {
        Optional<Account> caller = accounts.usable(userId);
        if (caller.isEmpty() || appId == null) {
            return Optional.empty();
        }
        return store.liveApp(appId).filter(app -> app.ownerUserId() != null)
                .filter(app -> AppAccess.writable(app, caller.get()))
                .map(app -> new Editable(app, ownedBy(app, caller.get())));
    }

    private static Rejected gone(String id) {
        return new Rejected(Kind.CONFLICT, "app '" + id + "' no longer exists — it was deleted while this was being "
                + "decided. Nothing was saved");
    }

    // 이 주소의 앱이 이미 있으면 — 이 사람의 것일 때만 고친다. 그 밖의 겹침은 어느 앱이 쥐었는지 밝히지 않고 거절한다.
    private Optional<AppStore.View> existing(Account caller, String id) {
        String key = id.toLowerCase(Locale.ROOT);
        PickedApps market = picked.getIfAvailable();
        Optional<AppStore.View> same = store.liveApp(id);
        boolean taken = market != null && market.claims(id);
        boolean otherCase = store.liveApps().stream()
                .anyMatch(a -> a.id().toLowerCase(Locale.ROOT).equals(key) && !a.id().equals(id));
        if (store.isDeleted(id)) {
            throw new Rejected(Kind.CONFLICT, "the address '" + id + "' was used by an app that was deleted — choose "
                    + "another address (an app's address is its name in the web address)");
        }
        if (taken || otherCase || (same.isPresent() && !ownedBy(same.get(), caller))) {
            throw new Rejected(Kind.CONFLICT, "the address '" + id + "' is already used by another app — choose another "
                    + "address (an app's address is its name in the web address)");
        }
        return same;
    }

    private static boolean ownedBy(AppStore.View app, Account caller) {
        return caller.userId().equals(app.ownerUserId());
    }

    private Optional<AppManifest> readManifest(String hash) {
        try {
            return manifests.of(hash);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    // 선언은 앱이 사람의 권한으로 부를 수 있는 문이다 — 초안이 실제로 부르는 것과 같아야 한다.
    private void checkDraft(Bundle bundle, AppManifest manifest) {
        Set<String> declared = Set.copyOf(manifest.tools().values().stream().flatMap(List::stream).toList());
        Set<String> called = DraftScan.calledTools(bundle.files());
        List<String> undeclared = called.stream().filter(t -> !DraftScan.declares(declared, t)).toList();
        if (!undeclared.isEmpty()) {
            throw new AppRejectedException("the draft calls " + String.join(", ", undeclared) + " but the tools it declares "
                    + "do not include " + (undeclared.size() == 1 ? "it" : "them") + " — the app's host would refuse the "
                    + "call. Declare " + (undeclared.size() == 1 ? "it" : "them") + " under the server's name, or take the "
                    + "call out of the draft");
        }
        if (DraftScan.readsReportDatasets(bundle.files()) && !DraftScan.declares(declared, DraftScan.READ_DATA_ENDPOINT)) {
            throw new AppRejectedException("the draft is an app made from a report and reads its data with "
                    + DraftScan.READ_DATA_ENDPOINT + ", which this save does not declare, so the app would open without its "
                    + "data. Save it at the address of the app it was opened from, or ask in the conversation to save it with "
                    + "that app's tools — when that app itself lost them, with those of an earlier Report Version");
        }
        // 선언한 목록이 있으면 호스트가 그 밖의 id 를 거절한다. Canvas 의 초안은 이 목록으로 가려지지 않아 저장 전에는 드러나지 않는다.
        if (!manifest.dataEndpoints().isEmpty() && DraftScan.declares(declared, DraftScan.READ_DATA_ENDPOINT)) {
            List<String> unlisted = DraftScan.namedDataEndpoints(bundle.files()).stream()
                    .filter(id -> !manifest.dataEndpoints().contains(id)).toList();
            if (!unlisted.isEmpty()) {
                throw new AppRejectedException("the draft names the Data Endpoints " + String.join(", ", unlisted)
                        + ", which the app's list of Data Endpoints does not include — the app's host would refuse the "
                        + "calls. Ask in the conversation to save it with dataEndpoints naming every one the app calls, or "
                        + "take them out of the draft. The list holds " + String.join(", ", manifest.dataEndpoints()));
            }
        }
        List<String> unused = DraftScan.neverMentioned(bundle.files(), declared);
        if (!unused.isEmpty()) {
            throw new AppRejectedException("the tools declare " + String.join(", ", unused) + " but the draft never calls "
                    + (unused.size() == 1 ? "it" : "them") + " — an app declares only what it calls");
        }
        List<String> outside = DraftScan.outsideReferences(bundle.files(), REFERENCES_SHOWN);
        if (!outside.isEmpty()) {
            throw new AppRejectedException("the draft loads from outside addresses, which an app's sandbox never reaches "
                    + "— put the data and code in the draft itself. " + String.join("; ", outside));
        }
    }

    private static AppVisibility visibility(Request request, AppStore.View existing) {
        if (request.visibility() == null || request.visibility().isBlank()) {
            return existing == null || existing.visibility() == null ? AppVisibility.PERSONAL : existing.visibility();
        }
        return AppVisibility.parse(request.visibility())
                .orElseThrow(() -> new AppRejectedException("visibility is PERSONAL, USERS, GROUPS or ALL"));
    }

    private static List<String> recipients(Request request, Account caller) {
        List<String> out = (request.sharedWith() == null ? List.<String>of() : request.sharedWith()).stream()
                .filter(Objects::nonNull).map(String::trim)
                .filter(id -> !id.isEmpty() && !id.equals(caller.userId())).distinct().toList();
        if (out.isEmpty()) {
            throw new AppRejectedException("USERS needs the accounts to share with (sharedWith)");
        }
        return out;
    }

    private static List<Long> groups(Request request) {
        List<Long> out;
        try {
            out = AppSharing.groupIds(request.sharedWithGroups());
        } catch (AppSharing.Rejected e) {
            throw new AppRejectedException(e.getMessage());
        }
        if (out.isEmpty()) {
            throw new AppRejectedException("GROUPS needs the Groups to share with (sharedWithGroups)");
        }
        return out;
    }

    // 쓰기 전에 알 수 있는 거절은 여기서 낸다 — 저장은 됐는데 열리지 않았다는 답을 되도록 줄인다. 마지막 판정은 commit 의 공유가 다시 한다.
    private void checkShareable(Account caller, AppVisibility wanted, List<String> recipients, List<Long> groups) {
        try {
            sharing.requireShareable(caller, wanted, recipients, groups);
        } catch (AppSharing.Rejected e) {
            throw new Rejected(e.kind() == AppSharing.Kind.FORBIDDEN ? Kind.FORBIDDEN : Kind.INVALID, e.getMessage());
        }
    }

    private void record(String userId, String appId, String kind) {
        audit.record(new AuditEntry(Instant.now(), null, null, userId, AuditEntry.Action.APP_CHANGED, "app:" + appId, null,
                kind, null, null));
    }
}
