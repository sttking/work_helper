package com.daquv.quvi.service.notification;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.notification.NotificationConditionCheck;
import com.daquv.quvi.dto.notification.NotificationConditionRequest;
import com.daquv.quvi.dto.notification.NotificationGuardrailsRequest;
import com.daquv.quvi.dto.notification.NotificationIssueAlertRequest;
import com.daquv.quvi.dto.notification.NotificationMailRequest;
import com.daquv.quvi.dto.notification.NotificationMailStyleRequest;
import com.daquv.quvi.dto.notification.NotificationMailTestRequest;
import com.daquv.quvi.dto.notification.NotificationMailTestResult;
import com.daquv.quvi.dto.notification.NotificationRecipientRequest;
import com.daquv.quvi.dto.notification.NotificationSettingsView;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.IssueKind;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.daquv.quvi.service.notification.NotificationSettings.Change;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 운영자가 자기가 선 Universe 의 Notification 설정을 보고 고친다. 운영자인가는 호출자가 가린다 — 여기는 범위(Universe)만 푼다.
 *
 * <p>받는 곳과 보내기 전 조건의 값은 저장하는 즉시 쓰인다. 받는 곳에 거는 SQL 조건만은 요청 → 요청하지 않은 운영자의 승인을
 * 거친다 — 승인된 SELECT 만 남의 신원으로 돈다.
 */
@Service
public class NotificationSettingsService {

    static final int MAX_RECIPIENTS = 50;
    static final int MAX_ADDRESSES = 50;
    static final int MAX_CONDITIONS = 10;
    static final int MAX_NAME = 40;
    static final int MAX_CONDITION_NAME = 80;
    public static final int MAX_WINDOW_MINUTES = 43_200;
    public static final int MAX_DAILY_CAP = 10_000;
    public static final int MAX_EVIDENCE_ROWS = 1_000;
    static final int MAX_MAIL_STYLE = 500;

    private final SettingService settingService;
    private final NotificationSettingsStore store;
    private final NotificationLedger ledger;
    private final NotificationConditionRunner conditionRunner;
    private final NotificationSender sender;
    private final NotificationMailSettings mailSettings;
    private final McpServerVersionService mcpServerVersionService;
    private final DbSourceService dbConnectionService;
    private final UniverseSourceRepository universeSourceRepository;
    private final NotificationMailStyleStore mailStyleStore;
    private final Clock clock;

    @Autowired
    public NotificationSettingsService(SettingService settingService, NotificationSettingsStore store, NotificationLedger ledger,
                                       NotificationConditionRunner conditionRunner, NotificationSender sender,
                                       NotificationMailSettings mailSettings, McpServerVersionService mcpServerVersionService,
                                       DbSourceService dbConnectionService, UniverseSourceRepository universeSourceRepository,
                                       NotificationMailStyleStore mailStyleStore) {
        this(settingService, store, ledger, conditionRunner, sender, mailSettings, mcpServerVersionService,
                dbConnectionService, universeSourceRepository, mailStyleStore, Clock.systemUTC());
    }

    NotificationSettingsService(SettingService settingService, NotificationSettingsStore store, NotificationLedger ledger,
                                NotificationConditionRunner conditionRunner, NotificationSender sender,
                                NotificationMailSettings mailSettings, McpServerVersionService mcpServerVersionService,
                                DbSourceService dbConnectionService, UniverseSourceRepository universeSourceRepository,
                                NotificationMailStyleStore mailStyleStore, Clock clock) {
        this.settingService = settingService;
        this.store = store;
        this.ledger = ledger;
        this.conditionRunner = conditionRunner;
        this.sender = sender;
        this.mailSettings = mailSettings;
        this.mcpServerVersionService = mcpServerVersionService;
        this.dbConnectionService = dbConnectionService;
        this.universeSourceRepository = universeSourceRepository;
        this.mailStyleStore = mailStyleStore;
        this.clock = clock;
    }

    public NotificationSettingsView view(String userId) {
        Long universeId = universeOf(userId);
        NotificationSettingsStore.Loaded loaded = store.load(universeId);
        return view(universeId, loaded, userId);
    }

    public List<NotificationLedger.RecentEntry> recent(String userId) {
        return ledger.recent(universeOf(userId));
    }

    public NotificationSettingsView saveGuardrails(String userId, NotificationGuardrailsRequest r) {
        Long universeId = universeOf(userId);
        if (r == null) throw invalid("nothing to save");
        Integer window = range(r.duplicateWindowMinutes(), 0, MAX_WINDOW_MINUTES, "duplicateWindowMinutes");
        Integer cap = range(r.dailyCapPerRecipient(), 0, MAX_DAILY_CAP, "dailyCapPerRecipient");
        Integer rows = range(r.maxEvidenceRows(), 1, MAX_EVIDENCE_ROWS, "maxEvidenceRows");
        store.update(universeId, s -> {
            s.setDuplicateWindowMinutes(window);
            s.setDailyCapPerRecipient(cap);
            s.setMaxEvidenceRows(rows);
            s.setUpdatedBy(userId);
            s.setUpdatedAt(clock.instant());
        });
        return view(userId);
    }

    /**
     * 칸 하나에라도 허용 목록 밖 선언이 있으면 아무것도 저장하지 않고 그 선언을 사유에 싣는다 — 메일에서 조용히 빠지면 운영자는
     * 왜 모양이 안 바뀌는지 모른다.
     */
    public NotificationSettingsView saveMailStyle(String userId, NotificationMailStyleRequest r) {
        Long universeId = universeOf(userId);
        if (r == null) throw invalid("nothing to save");
        NotificationMailStyle style = new NotificationMailStyle(styleSlot(r.table(), "표"), styleSlot(r.header(), "열 이름 칸"),
                styleSlot(r.cell(), "칸"), styleSlot(r.text(), "글"), styleSlot(r.title(), "표 제목"));
        mailStyleStore.save(universeId, style);
        return view(userId);
    }

    private static String styleSlot(String value, String slot) {
        if (value == null || value.isBlank()) return null;
        String v = value.strip();
        if (v.length() > MAX_MAIL_STYLE) {
            throw invalid("메일 서식 [" + slot + "]: " + MAX_MAIL_STYLE + "자까지 쓸 수 있습니다.");
        }
        String rejected = NotificationMailText.rejectedDeclaration(v);
        if (rejected != null) {
            throw invalid("메일 서식 [" + slot + "]: '" + rejected
                    + "' 는 쓸 수 없는 선언입니다. 허용 목록의 속성과 값으로 '속성:값' 만 씁니다.");
        }
        return v;
    }

    /** 메일 통로의 SMTP 설정은 배포 전체 한 벌이라 System Admin 인가는 호출자가 가린다. */
    public NotificationSettingsView saveMail(String userId, NotificationMailRequest r) {
        mailSettings.save(userId, r);
        return view(userId);
    }

    /**
     * 화면에 입력 중인 설정으로 정해진 시험 글 한 통을 보낸다. 저장하지 않고, 장부·최근 알림에 남지 않는다 — 받는 곳도 근거도
     * 없는 글이라 알림이 아니다. 보내지 못해도 예외가 아니라 까닭을 돌려준다.
     */
    public NotificationMailTestResult testMail(NotificationMailTestRequest r) {
        if (r == null || r.to() == null || r.to().isBlank()) throw invalid("an address to send the test mail to is required");
        String to = r.to().strip();
        try {
            new InternetAddress(to, true);
        } catch (AddressException e) {
            throw invalid("not an email address: " + to);
        }
        try {
            MailNotificationChannel.sendTrial(mailSettings.trial(r.relay()), to);
            return new NotificationMailTestResult(true, null);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            return new NotificationMailTestResult(false, reasonOf(e));
        }
    }

    // Spring 의 메일 예외는 "Authentication failed" 처럼 겉말만 싣는다 — 릴레이가 돌려준 말은 맨 안쪽 원인에 있다.
    private static String reasonOf(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        String outer = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        String inner = root.getMessage();
        return root == e || inner == null || outer.contains(inner) ? outer : outer + ": " + inner;
    }

    /** 허용 도메인만 저장한다 — 메일 통로의 SMTP 설정과 같이 배포 전체 한 벌이라 System Admin 인가는 호출자가 가린다. */
    public NotificationSettingsView saveAllowedDomains(String userId, List<String> domains) {
        mailSettings.saveDomains(domains);
        return view(userId);
    }

    public NotificationSettingsView clearMail(String userId) {
        mailSettings.clear();
        return view(userId);
    }

    /** @param id null 이면 새로 만든다 */
    public NotificationSettingsView saveRecipient(String userId, String id, NotificationRecipientRequest r) {
        Long universeId = universeOf(userId);
        NotificationSettings.Recipient edited = validated(r);
        store.update(universeId, s -> {
            NotificationSettings.Recipient target;
            if (id == null) {
                if (s.getRecipients().size() >= MAX_RECIPIENTS) throw invalid("at most " + MAX_RECIPIENTS + " recipients");
                target = new NotificationSettings.Recipient();
                target.setId(UUID.randomUUID().toString());
                s.getRecipients().add(target);
            } else {
                target = s.recipientById(id);
                if (target == null) throw new BusinessException(ExceptionMessage.NOT_FOUND, "no recipient with this id");
            }
            boolean taken = s.getRecipients().stream().anyMatch(o -> o != target
                    && NotificationSettings.sameName(o.getName(), edited.getName()));
            if (taken) throw new BusinessException(ExceptionMessage.DUPLICATE_RESOURCE, "a recipient named '"
                    + edited.getName() + "' already exists");
            // 이름을 바꾸고 옛 이름으로 새로 만들면 지우기와 같은 길이 된다 — 대소문자만 바꾸는 것은 옛 이름을 비우지 않는다.
            if (id != null && !NotificationSettings.sameName(target.getName(), edited.getName())
                    && hasApprovedCondition(target)) {
                throw invalid("this recipient has approved conditions — remove them through requests before renaming it");
            }
            target.setName(edited.getName());
            target.setDescription(edited.getDescription());
            target.setChannel(edited.getChannel());
            target.setAddresses(edited.getAddresses());
            target.setCcAddresses(edited.getCcAddresses());
            target.setBccAddresses(edited.getBccAddresses());
            target.setWebhookAlias(edited.getWebhookAlias());
            target.setFiles(edited.isFiles());
            target.setUpdatedBy(userId);
            target.setUpdatedAt(clock.instant());
        });
        return view(userId);
    }

    /** 승인된 조건이 남은 받는 곳은 지우지 않는다 — 그 조건부터 빼기 요청으로 걷어야 한다. 승인 전 조건은 함께 사라진다. */
    public NotificationSettingsView deleteRecipient(String userId, String id) {
        Long universeId = universeOf(userId);
        store.update(universeId, s -> {
            NotificationSettings.Recipient target = recipient(s, id);
            // 알림은 받는 곳을 이름으로 고른다 — 지우고 같은 이름으로 다시 만들면 승인 없이 조건만 빠진 채 같은 곳으로 나간다.
            if (hasApprovedCondition(target)) {
                throw invalid("this recipient has approved conditions — remove them through requests first");
            }
            s.getRecipients().remove(target);
        });
        return view(userId);
    }

    private static boolean hasApprovedCondition(NotificationSettings.Recipient recipient) {
        return recipient.getConditions().stream().anyMatch(c -> c.getActive() != null);
    }

    /**
     * 고른 종류의 Issue 가 열리면 이 받는 곳으로 알린다. 저장한 사람이 그 알림을 부른 사람이 된다 — 받는 곳의 SQL 조건이 그
     * 사람으로 돈다. 종류가 비면 끈다.
     */
    public NotificationSettingsView saveIssueAlert(String userId, String recipientId, NotificationIssueAlertRequest r) {
        Long universeId = universeOf(userId);
        List<String> kinds = new ArrayList<>();
        for (String k : r == null || r.kinds() == null ? List.<String>of() : r.kinds()) {
            IssueKind kind;
            try {
                kind = k == null ? null : IssueKind.valueOf(k.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                kind = null;
            }
            if (kind == null) throw invalid("not an Issue kind: " + k);
            if (!kinds.contains(kind.name())) kinds.add(kind.name());
        }
        store.update(universeId, s -> {
            NotificationSettings.Recipient recipient = recipient(s, recipientId);
            if (kinds.isEmpty()) {
                recipient.setIssueAlert(null);
                return;
            }
            NotificationSettings.IssueAlert alert = new NotificationSettings.IssueAlert();
            alert.setKinds(kinds);
            alert.setSavedBy(userId);
            alert.setSavedAt(clock.instant());
            recipient.setIssueAlert(alert);
        });
        return view(userId);
    }

    /**
     * 조건을 새로 걸거나({@code conditionId} null) 고치는 요청. 요청한 사람의 신원으로 한 번 돌려 돌지 않는 SQL 은 세우지
     * 않는다 — 승인 뒤에야 알면 그 받는 곳의 알림이 전부 "조건 확인 실패"로 보류된다.
     */
    public NotificationSettingsView requestCondition(String userId, String recipientId, String conditionId,
                                                     NotificationConditionRequest r) {
        Long universeId = universeOf(userId);
        if (r == null || r.name() == null || r.name().isBlank()) throw invalid("name is required");
        String name = r.name().strip();
        if (name.length() > MAX_CONDITION_NAME) throw invalid("name is longer than " + MAX_CONDITION_NAME);
        String problem = NotificationConditionRunner.selectOnlyProblem(r.sql());
        if (problem != null) throw invalid(problem);
        // 기본 좌표는 박지 않는다 — 소스가 여럿인 Universe 에서 첫 소스를 박으면 고르지 않은 조건이 엉뚱한 DB 로 간다.
        Long binding = dbConnectionService.savedCoordinateForTurn(userId, r.universeSourceId());
        if (binding == null) throw invalid("choose the DB Source — this Universe does not hold exactly one");
        NotificationConditionRunner.Check check = conditionRunner.check(userId, r.sql().strip(), binding, false);
        if (check.failure() != null) throw invalid("SQL 이 돌지 않아 요청하지 않았습니다: " + check.failure());
        store.update(universeId, s -> {
            NotificationSettings.Recipient recipient = recipient(s, recipientId);
            NotificationSettings.Condition condition;
            Change change;
            if (conditionId == null) {
                if (recipient.getConditions().size() >= MAX_CONDITIONS) {
                    throw invalid("at most " + MAX_CONDITIONS + " conditions per recipient");
                }
                condition = new NotificationSettings.Condition();
                condition.setId(UUID.randomUUID().toString());
                recipient.getConditions().add(condition);
                change = Change.CREATE;
            } else {
                condition = condition(recipient, conditionId);
                if (condition.getPending() != null) throw invalid("this condition already has a request waiting for approval");
                change = Change.UPDATE;
            }
            NotificationSettings.Pending pending = new NotificationSettings.Pending();
            pending.setChange(change);
            pending.setName(name);
            pending.setSql(r.sql().strip());
            pending.setUniverseSourceId(binding);
            pending.setRequestedBy(userId);
            pending.setRequestedAt(clock.instant());
            condition.setPending(pending);
        });
        return view(userId);
    }

    /** 조건을 걷는 것도 요청이다 — 조건 하나를 빼면 그 받는 곳이 더 많이 받는다. 승인 전까지 그 조건은 그대로 쓰인다. */
    public NotificationSettingsView requestConditionDelete(String userId, String recipientId, String conditionId) {
        Long universeId = universeOf(userId);
        store.update(universeId, s -> {
            NotificationSettings.Condition condition = condition(recipient(s, recipientId), conditionId);
            if (condition.getPending() != null) throw invalid("this condition already has a request waiting for approval");
            if (condition.getActive() == null) throw invalid("this condition is not approved yet — reject its request instead");
            NotificationSettings.Pending pending = new NotificationSettings.Pending();
            pending.setChange(Change.DELETE);
            pending.setRequestedBy(userId);
            pending.setRequestedAt(clock.instant());
            condition.setPending(pending);
        });
        return view(userId);
    }

    /** @param seenRequestedAt 승인하는 사람이 본 요청의 {@code requestedAt} — 그 사이 요청이 바뀌었으면 거절한다 */
    public NotificationSettingsView approve(String userId, String recipientId, String conditionId, Instant seenRequestedAt) {
        Long universeId = universeOf(userId);
        store.update(universeId, s -> {
            NotificationSettings.Recipient recipient = recipient(s, recipientId);
            NotificationSettings.Condition condition = condition(recipient, conditionId);
            NotificationSettings.Pending pending = condition.getPending();
            if (pending == null) throw invalid("this condition has no request waiting for approval");
            requireSeen(pending, seenRequestedAt);
            if (Objects.equals(userId, pending.getRequestedBy())) {
                throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "자기가 올린 요청은 승인할 수 없습니다");
            }
            if (pending.getChange() == Change.DELETE) {
                recipient.getConditions().remove(condition);
                return;
            }
            NotificationSettings.Definition active = new NotificationSettings.Definition();
            active.setName(pending.getName());
            active.setSql(pending.getSql());
            active.setUniverseSourceId(pending.getUniverseSourceId());
            active.setRequestedBy(pending.getRequestedBy());
            active.setApprovedBy(userId);
            active.setApprovedAt(clock.instant());
            condition.setActive(active);
            condition.setPending(null);
        });
        return view(userId);
    }

    /** 요청한 사람이 하면 거두기다. 처음 요청이 반려되면 그 조건은 남지 않는다. */
    public NotificationSettingsView reject(String userId, String recipientId, String conditionId, Instant seenRequestedAt) {
        Long universeId = universeOf(userId);
        store.update(universeId, s -> {
            NotificationSettings.Recipient recipient = recipient(s, recipientId);
            NotificationSettings.Condition condition = condition(recipient, conditionId);
            if (condition.getPending() == null) throw invalid("this condition has no request waiting for approval");
            requireSeen(condition.getPending(), seenRequestedAt);
            if (condition.getActive() == null) {
                recipient.getConditions().remove(condition);
            } else {
                condition.setPending(null);
            }
        });
        return view(userId);
    }

    // 승인은 조건 id 가 아니라 본 요청에 묶인다 — 요청한 사람이 화면을 연 승인자 몰래 요청을 거두고 다른 SQL 로 다시 올리면,
    // id 만 받는 승인은 승인자가 보지 않은 SQL 을 남의 신원으로 고객 DB 에 돌게 켠다.
    private static void requireSeen(NotificationSettings.Pending pending, Instant seenRequestedAt) {
        if (seenRequestedAt == null || !seenRequestedAt.equals(pending.getRequestedAt())) {
            throw invalid("the request changed after you opened it — reload and review it again");
        }
    }

    /**
     * [조건 시험] — 지금 보는 사람의 신원으로 돌려 맞는지와 행 수만 돌려준다.
     *
     * @param pending 승인 대기 정의를 돌릴까 — 아니면 쓰이는 정의
     */
    public NotificationConditionCheck testCondition(String userId, String recipientId, String conditionId, boolean pending) {
        Long universeId = universeOf(userId);
        NotificationSettings settings = store.load(universeId).settings();
        NotificationSettings.Condition condition = condition(recipient(settings, recipientId), conditionId);
        String sql;
        Long binding;
        if (pending) {
            if (condition.getPending() == null || condition.getPending().getChange() == Change.DELETE) {
                throw invalid("this condition has no requested SQL");
            }
            sql = condition.getPending().getSql();
            binding = condition.getPending().getUniverseSourceId();
        } else {
            if (condition.getActive() == null) throw invalid("this condition is not approved yet");
            sql = condition.getActive().getSql();
            binding = condition.getActive().getUniverseSourceId();
        }
        NotificationConditionRunner.Check check = conditionRunner.check(userId, sql, binding, true);
        return new NotificationConditionCheck(check.met(), check.rows(), check.more(), check.failure());
    }

    private NotificationSettingsView view(Long universeId, NotificationSettingsStore.Loaded loaded, String userId) {
        NotificationSettingsStore.Guardrails g = loaded.guardrails();
        String mailNotReady = sender.notReady(MailNotificationChannel.ID);
        MailNotificationChannel.NotReady mailNotReadyCode;
        try {
            mailNotReadyCode = MailNotificationChannel.notReadyCode(mailSettings.current());
        } catch (IllegalStateException e) {
            mailNotReadyCode = MailNotificationChannel.NotReady.SETTINGS_UNREADABLE;
        }
        List<NotificationSettingsView.WebhookOption> webhooks = mcpServerVersionService.catalog().servers().stream()
                .filter(v -> v.webhook() && v.active() != null)
                .map(v -> new NotificationSettingsView.WebhookOption(v.alias(), v.name(), v.enabled()))
                .toList();
        return new NotificationSettingsView(universeId, loaded.stored(), g.duplicateWindow().toMinutes(),
                g.dailyCapPerRecipient(), g.maxEvidenceRows(), mailNotReady, mailNotReadyCode,
                mailSettings.view(AuthContext.hasRole(QuviRole.SYSTEM_ADMIN)), loaded.settings().getRecipients(), webhooks,
                sources(universeId, userId), userId, outsideDomains(loaded.settings().getRecipients()),
                savedMailStyle(universeId),
                NotificationMailHtml.defaults(), NotificationMailText.styleProperties());
    }

    private NotificationMailStyle savedMailStyle(Long universeId) {
        NotificationMailStyle saved = mailStyleStore.load(universeId);
        return saved == null ? new NotificationMailStyle() : saved;
    }

    // 잠그기 전에 저장된 받는 곳은 보낼 때에야 거절된다 — 그 전에 목록에서 보여야 고칠 수 있다.
    private Map<String, List<String>> outsideDomains(List<NotificationSettings.Recipient> recipients) {
        List<String> allowed;
        try {
            allowed = mailSettings.current().allowedDomains();
        } catch (IllegalStateException e) {
            // 설정을 못 읽는 까닭은 mailNotReady 가 보인다.
            return Map.of();
        }
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (NotificationSettings.Recipient r : recipients) {
            if (!MailNotificationChannel.ID.equals(r.getChannel())) continue;
            List<String> outside = NotificationMailDomains.outsideDomains(allowed, r.allTargets());
            if (!outside.isEmpty()) out.put(r.getId(), outside);
        }
        return out;
    }

    private List<NotificationSettingsView.SourceOption> sources(Long universeId, String userId) {
        Map<Long, String> labels = dbConnectionService.labelsByConnectionId();
        Long defaultBinding;
        try {
            defaultBinding = dbConnectionService.bindingIdForTurn(userId, null);
        } catch (RuntimeException e) {
            defaultBinding = null;
        }
        List<NotificationSettingsView.SourceOption> out = new ArrayList<>();
        for (UniverseSource b : universeSourceRepository.findByUniverseIdAndSourceKindOrderByUniverseSourceIdAsc(
                universeId, UniverseSourceKind.DB)) {
            out.add(new NotificationSettingsView.SourceOption(b.getUniverseSourceId(),
                    labels.getOrDefault(b.getSourceId(), String.valueOf(b.getSourceId())),
                    b.getUniverseSourceId().equals(defaultBinding),
                    dbConnectionService.findById(b.getSourceId()).map(DbSource::isActive).orElse(false)));
        }
        return out;
    }

    private NotificationSettings.Recipient validated(NotificationRecipientRequest r) {
        if (r == null || r.name() == null || r.name().isBlank()) throw invalid("name is required");
        String name = r.name().strip();
        if (name.length() > MAX_NAME) throw invalid("name is longer than " + MAX_NAME);
        if (name.chars().anyMatch(Character::isISOControl)) throw invalid("name has a control character");
        NotificationSettings.Recipient out = new NotificationSettings.Recipient();
        out.setName(name);
        out.setDescription(r.description() == null || r.description().isBlank() ? null : r.description().strip());
        String channel = r.channel() == null ? MailNotificationChannel.ID : r.channel().strip().toLowerCase(Locale.ROOT);
        out.setChannel(channel);
        // Webhook 은 파일 링크를 싣지 않는다 — 켜 두면 받는 것처럼 보인다.
        out.setFiles(MailNotificationChannel.ID.equals(channel) && Boolean.TRUE.equals(r.files()));
        if (MailNotificationChannel.ID.equals(channel)) {
            List<String> to = addressList(r.addresses());
            List<String> cc = addressList(r.ccAddresses());
            List<String> bcc = addressList(r.bccAddresses());
            if (to.isEmpty()) throw invalid("a mail recipient needs at least one address");
            List<String> all = new ArrayList<>(to);
            all.addAll(cc);
            all.addAll(bcc);
            if (all.size() > MAX_ADDRESSES) throw invalid("at most " + MAX_ADDRESSES + " addresses in To, Cc and Bcc together");
            // 같은 주소가 두 칸에 있으면 메일은 한 통에 두 번 실리거나, 숨은 참조로 넣은 사람이 받는 사람으로 보인다.
            Set<String> seen = new HashSet<>();
            for (String a : all) {
                if (!seen.add(bareAddress(a))) throw invalid("the address is in more than one of To, Cc and Bcc: " + a);
            }
            List<String> allowed;
            try {
                allowed = mailSettings.current().allowedDomains();
            } catch (IllegalStateException e) {
                throw invalid(e.getMessage());
            }
            List<String> outside = NotificationMailDomains.outsideDomains(allowed, all);
            // 허용 목록은 메일 통로 탭에 있다 — 고칠 사람이 그 탭에 가지 않고 어느 도메인이 되는지 읽게 함께 싣는다.
            if (!outside.isEmpty()) {
                throw invalid("허용 도메인(" + String.join(", ", allowed) + ") 밖의 주소입니다: " + String.join(", ", outside));
            }
            out.setAddresses(new ArrayList<>(to));
            out.setCcAddresses(new ArrayList<>(cc));
            out.setBccAddresses(new ArrayList<>(bcc));
        } else if (WebhookChannel.ID.equals(channel)) {
            String alias = r.webhookAlias() == null ? "" : r.webhookAlias().strip();
            // 승인된 정의가 있는 Webhook 만 — 꺼진 것은 고를 수 있다(켜면 그때부터 나간다).
            boolean approved = !alias.isEmpty() && mcpServerVersionService.webhook(alias)
                    .map(t -> t.active() != null).orElse(false);
            if (!approved) throw invalid("no approved Webhook with the alias '" + alias + "'");
            out.setWebhookAlias(alias);
        } else {
            throw invalid("channel is mail or webhook");
        }
        return out;
    }

    private static List<String> addressList(List<String> raw) {
        List<String> addresses = raw == null ? List.of() : raw.stream()
                .filter(Objects::nonNull).map(String::strip).filter(a -> !a.isEmpty()).distinct().toList();
        for (String a : addresses) {
            try {
                new InternetAddress(a, true).validate();
            } catch (AddressException e) {
                throw invalid("not an email address: " + a);
            }
        }
        return addresses;
    }

    // "이름 <a@b.com>" 꼴도 저장되므로 같은 주소인지는 쓴 글자가 아니라 파싱한 주소 부분으로 본다. addressList 를 거친 값만 받는다.
    private static String bareAddress(String address) {
        try {
            return new InternetAddress(address, true).getAddress().toLowerCase(Locale.ROOT);
        } catch (AddressException e) {
            throw invalid("not an email address: " + address);
        }
    }

    private static NotificationSettings.Recipient recipient(NotificationSettings s, String recipientId) {
        NotificationSettings.Recipient recipient = s.recipientById(recipientId);
        if (recipient == null) throw new BusinessException(ExceptionMessage.NOT_FOUND, "no recipient with this id");
        if (recipient.getConditions() == null) recipient.setConditions(new ArrayList<>());
        return recipient;
    }

    private static NotificationSettings.Condition condition(NotificationSettings.Recipient recipient, String conditionId) {
        NotificationSettings.Condition condition = recipient.conditionById(conditionId);
        if (condition == null) throw new BusinessException(ExceptionMessage.NOT_FOUND, "no condition with this id");
        return condition;
    }

    private static Integer range(Integer value, int min, int max, String field) {
        if (value == null) return null;
        if (value < min || value > max) throw invalid(field + " must be between " + min + " and " + max);
        return value;
    }

    private Long universeOf(String userId) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) throw new BusinessException(ExceptionMessage.NOT_FOUND);
        return universeId;
    }

    private static BusinessException invalid(String reason) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, reason);
    }
}
