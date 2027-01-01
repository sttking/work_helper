package com.daquv.quviagent.market;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.AccountDeletions;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.apps.AppPermissions;
import com.daquv.quviagent.apps.AppRejectedException;
import com.daquv.quviagent.apps.AppUploads;
import com.daquv.quviagent.apps.PickedApps;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.contract.MarketApi;
import com.daquv.quviagent.customcontext.CustomContextPermissions;
import com.daquv.quviagent.customcontext.CustomContextRejected;
import com.daquv.quviagent.customcontext.CustomContexts;
import com.daquv.quviagent.customcontext.PickedSkills;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.group.GroupFeature;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.support.Ids;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 마켓 — 누구나 앱·skill 을 올리고, 고른 사람에게만 닿는다. 두 탭이 한 규칙을 따른다: 고르기는 본 revision 에 잡힌 구독이고(업데이트
 * 따라가기는 구독마다), 이름은 탭 안에서 하나이며 겹치는 사람은 별칭으로 고르고, 유지 담당이 revision 을 저장하고 누구나 낸 수정 제안을
 * 결정하며, 유지 담당은 넘겨받은 사람이 받아야 바뀌고 떠난 유지 담당만 관리자가 정하며, 유지 담당이나 관리자가 내리면 구독이 함께
 * 지워진다.
 *
 * <p>불변식: 한 항목의 쓰기는 모두 그 항목 줄의 잠금을 먼저 잡고 검사한다 — 배포의 두 서버에서 온 쓰기도 줄을 선다. 오래된 revision 위의
 * 쓰기는 받지 않는다. 같은 이름·별칭·revision 번호가 겹치면 유일 키가 하나를 거절한다(부르는 쪽이 거절로 답한다).
 */
@Slf4j
@Service
public class Market implements PickedApps, PickedSkills, AccountDeletions {

    static final int REQUIREMENTS_MAX = 1024;
    static final int REQUIREMENTS_MAX_BYTES = 4000;
    static final int NOTE_MAX = 500;
    static final int ALIAS_MAX_BYTES = 200;
    private static final int APP_NAME_MAX = 64;
    private static final String MARKET_SUFFIX = "-market";

    private static final String REVISION_TEXT = "marketRevision";
    private static final String PROPOSAL_TEXT = "marketProposal";
    private static final String BODY = "body";

    /** revision 하나가 드는 것 — 앱은 번들과 그 manifest 의 이름, skill 은 적용 조건과 본문. */
    record Content(String bundleHash, String title, String description, String body) {

        boolean sameAs(Content other) {
            return Objects.equals(bundleHash, other.bundleHash) && Objects.equals(description, other.description)
                    && Objects.equals(body, other.body);
        }
    }

    /**
     * 올리기 한 건 — 앱이든 skill 이든 이 꼴로 {@link #register} 한 곳을 지난다. {@code moved} 는 마켓으로 옮겨 가는 개인 skill 의 id 다.
     */
    record PutUp(MarketKind kind, String name, String requirements, Content content, String moved) {
    }

    private final MarketItemRepository items;
    private final MarketRevisionRepository revisions;
    private final MarketPickRepository picks;
    private final MarketProposalRepository proposals;
    private final MarketUseRepository uses;
    private final LongTexts texts;
    private final Accounts accounts;
    private final Permissions permissions;
    private final CustomContexts contexts;
    private final AppUploads apps;
    private final MarketAudit audit;
    private final Memberships memberships;
    private final TransactionTemplate tx;
    private final Clock clock = Clock.systemUTC();

    Market(MarketItemRepository items, MarketRevisionRepository revisions, MarketPickRepository picks,
           MarketProposalRepository proposals, MarketUseRepository uses, LongTexts texts, Accounts accounts,
           Permissions permissions, CustomContexts contexts, AppUploads apps, MarketAudit audit,
           Memberships memberships, PlatformTransactionManager transactionManager) {
        this.items = items;
        this.revisions = revisions;
        this.picks = picks;
        this.proposals = proposals;
        this.uses = uses;
        this.texts = texts;
        this.accounts = accounts;
        this.permissions = permissions;
        this.contexts = contexts;
        this.apps = apps;
        this.audit = audit;
        this.memberships = memberships;
        this.tx = new TransactionTemplate(transactionManager);
    }

    // ===== 읽기 =====

    @Transactional(readOnly = true)
    public MarketApi.Overview overview(String me) {
        List<MarketItem> up = items.findByTakenDownAtIsNullOrderByCreatedAtAscItemIdAsc();
        Views views = new Views(me);
        List<MarketApi.Item> out = new ArrayList<>();
        for (MarketItem item : up) {
            if (item.getKind() == MarketKind.UNREAD) {
                continue;
            }
            out.add(views.item(item));
        }
        List<String> adminOf = new ArrayList<>();
        for (MarketKind kind : MarketKind.values()) {
            if (isAdmin(me, kind)) {
                adminOf.add(kind.name());
            }
        }
        List<MarketApi.OwnSkill> own = contexts.personal(me).stream().filter(i -> "SKILL".equals(i.kind()))
                .map(i -> new MarketApi.OwnSkill(i.id(), i.name())).toList();
        return new MarketApi.Overview(out, adminOf, contexts.personalEnabled(), own);
    }

    @Transactional(readOnly = true)
    public MarketApi.Item item(String me, long itemId) {
        return new Views(me).item(requireUp(items.findById(itemId)));
    }

    @Transactional(readOnly = true)
    public MarketApi.RevisionList revisions(long itemId) {
        MarketItem item = requireUp(items.findById(itemId));
        return new MarketApi.RevisionList(revisions.findByItemIdOrderByRevisionDesc(item.getItemId()).stream()
                .map(r -> revisionView(r, null)).toList());
    }

    @Transactional(readOnly = true)
    public MarketApi.Revision revision(long itemId, int number) {
        MarketItem item = requireUp(items.findById(itemId));
        MarketRevision r = revisions.findByItemIdAndRevision(item.getItemId(), number)
                .orElseThrow(MarketRefused::notFound);
        return revisionView(r, item.getKind() == MarketKind.SKILL ? revisionBody(r) : null);
    }

    @Transactional(readOnly = true)
    public MarketApi.ProposalList proposals(long itemId) {
        MarketItem item = requireUp(items.findById(itemId));
        Map<String, MarketApi.Person> people = new HashMap<>();
        return new MarketApi.ProposalList(proposals.findByItemIdOrderByNumberDesc(item.getItemId()).stream()
                .map(p -> proposalView(p, people)).toList());
    }

    /** 앱 revision 이나 수정 제안이 가리키는 번들의 파일마다 그 글. */
    public Map<String, String> appFiles(String bundleHash) {
        return apps.files(bundleHash).orElseThrow(MarketRefused::notFound);
    }

    /** 올라온 앱 본문이 이 이름의 앱의 새 번들이 될 때 드는 파일마다 그 글 — 저장하지 않는다. */
    public Map<String, String> appFiles(String name, JsonNode app) {
        try {
            return apps.filesOf(name, app, false);
        } catch (AppRejectedException e) {
            throw MarketRefused.invalid("market.appInvalid", e.getMessage());
        }
    }

    // ===== 올리기 — 두 탭이 지나는 한 길 =====

    /**
     * 앱을 올린다 — 누구나, 조직 앱의 게시 권한 없이. 이름은 앱의 주소 낱말이고 조직 앱의 주소·마켓의 다른 앱 이름과 겹치지 않는다.
     */
    @Transactional
    public MarketApi.Item putUpApp(String me, JsonNode app, String requirements) {
        String name = appName(app);
        if (apps.organizationHas(name)) {
            throw MarketRefused.conflict("market.nameTaken", "an organization app has the address '" + name + "'");
        }
        Content content = appContent(name, app);
        return register(me, new PutUp(MarketKind.APP, name, requirements, content, null));
    }

    /**
     * 자기 앱 하나의 지금 번들을 마켓에 올린다 — 자기 앱은 그대로 남고, 그 뒤 고친 것은 마켓에 가지 않는다. 앱의 주소는 살아 있는 앱끼리
     * 하나라 마켓의 이름으로 그대로 쓰지 못한다 — 주소에서 정해지는 이름을 쓰므로 같은 앱을 두 번 올리면 거절된다.
     */
    @Transactional
    public MarketApi.Item putUpOwnApp(String me, String appId, String requirements) {
        String name = marketNameOf(appId);
        if (items.findByKindAndNameKey(MarketKind.APP, key(MarketKind.APP, name)).isPresent()) {
            throw MarketRefused.conflict("market.alreadyUp", "this app is up in the market already, as '" + name + "'");
        }
        if (apps.organizationHas(name)) {
            throw MarketRefused.conflict("market.nameTaken", "an app has the address '" + name + "'");
        }
        try {
            AppUploads.Uploaded uploaded = apps.uploadOwned(me, appId, name)
                    .orElseThrow(() -> MarketRefused.invalid("market.noSuchApp", "no app of yours has this id"));
            return register(me, new PutUp(MarketKind.APP, name, requirements,
                    new Content(uploaded.hash(), uploaded.name(), null, null), null));
        } catch (AppRejectedException e) {
            throw MarketRefused.invalid("market.appInvalid", e.getMessage());
        }
    }

    private static String marketNameOf(String appId) {
        try {
            AppUploads.requireAppName(appId);
        } catch (AppRejectedException e) {
            throw MarketRefused.invalid("market.noSuchApp", "no app of yours has this id");
        }
        return appId.substring(0, Math.min(appId.length(), APP_NAME_MAX - MARKET_SUFFIX.length())) + MARKET_SUFFIX;
    }

    /** 자기 개인 skill 하나를 마켓으로 옮긴다 — 개인 것은 지워지고 마켓의 r1 이 된다. */
    @Transactional
    public MarketApi.Item putUpSkill(String me, String personalId, String requirements) {
        requireSkillsOpen();
        CustomContextApi.Item own = contexts.personalSkill(me, personalId == null ? "" : personalId)
                .orElseThrow(() -> MarketRefused.invalid("market.noSuchSkill", "no Skill of yours has this id"));
        String name = CustomContexts.skillName(own.name());
        Content content = skillContent(name, own.description(), own.body());
        return register(me, new PutUp(MarketKind.SKILL, name, requirements, content, own.id()));
    }

    /**
     * 올리기의 한 곳 — 검사 없이 받는다(아무도 미리 보지 않는다). 승인 단계가 생기면 여기 하나에 선다. 올린 사람이 유지 담당이 되고,
     * 업데이트를 따라가는 구독을 갖는다.
     */
    private MarketApi.Item register(String me, PutUp request) {
        String requirements = requirements(request.requirements());
        String nameKey = key(request.kind(), request.name());
        if (items.findByKindAndNameKey(request.kind(), nameKey).isPresent()) {
            throw MarketRefused.conflict("market.nameTaken", "the market has '" + request.name() + "' up");
        }
        if (seenBy(me, request.kind(), request.moved()).contains(nameKey)) {
            throw MarketRefused.conflict("market.nameClash", "you already see something named '" + request.name()
                    + "' — rename yours before putting it up");
        }
        LocalDateTime now = now();
        MarketItem item = items.saveAndFlush(MarketItem.builder().itemId(Ids.newLong()).kind(request.kind())
                .name(request.name()).nameKey(nameKey).requirements(requirements).maintainer(me).latestRevision(1)
                .createdBy(me).createdAt(now).build());
        writeRevision(item, 1, me, null, request.content(), null, now);
        picks.saveAndFlush(MarketPick.builder().pickId(Ids.newLong()).itemId(item.getItemId()).userId(me)
                .kind(request.kind()).alias(request.name()).aliasKey(nameKey).heldRevision(null).pickedAt(now).build());
        if (request.moved() != null) {
            try {
                contexts.deletePerson(me, me, Long.valueOf(request.moved()));
            } catch (CustomContextRejected e) {
                throw new MarketRefused(e.code(), e.status(), e.getMessage());
            }
        }
        audit.changed(me, item, "put-up");
        return new Views(me).item(item);
    }

    // ===== 구독 =====

    /** @param alias null 이면 마켓의 이름 그대로 */
    @Transactional
    public MarketApi.Item pick(String me, long itemId, String alias, Integer shown) {
        MarketItem item = lockUp(itemId);
        if (item.getKind() == MarketKind.SKILL) {
            requireSkillsOpen();
        }
        if (picks.findByItemIdAndUserId(item.getItemId(), me).isPresent()) {
            throw MarketRefused.conflict("market.alreadyPicked", "you already picked it");
        }
        requireLatest(item, shown);
        String name = alias == null || alias.isBlank() ? item.getName() : aliasOf(item.getKind(), alias);
        String aliasKey = key(item.getKind(), name);
        if (seenBy(me, item.getKind(), null).contains(aliasKey)
                || (item.getKind() == MarketKind.APP && appClash(aliasKey))) {
            throw MarketRefused.conflict("market.nameClash", "you already see something named '" + name
                    + "' — pick it under another name");
        }
        picks.saveAndFlush(MarketPick.builder().pickId(Ids.newLong()).itemId(item.getItemId()).userId(me)
                .kind(item.getKind()).alias(name).aliasKey(aliasKey).heldRevision(item.getLatestRevision())
                .pickedAt(now()).build());
        audit.changed(me, item, "pick");
        return new Views(me).item(item);
    }

    @Transactional
    public MarketApi.Item unpick(String me, long itemId) {
        MarketItem item = lockUp(itemId);
        MarketPick pick = requirePick(item, me);
        picks.delete(pick);
        audit.changed(me, item, "unpick");
        return new Views(me).item(item);
    }

    /** 잡아 둔 구독을 최신으로 — 사람이 본 것이 최신일 때만. */
    @Transactional
    public MarketApi.Item moveOn(String me, long itemId, Integer shown) {
        MarketItem item = lockUp(itemId);
        MarketPick pick = requirePick(item, me);
        requireLatest(item, shown);
        if (!pick.follows()) {
            pick.hold(item.getLatestRevision());
            picks.saveAndFlush(pick);
        }
        audit.changed(me, item, "move-on");
        return new Views(me).item(item);
    }

    /** 끄면 그때 싣던 revision(최신)을 잡는다. */
    @Transactional
    public MarketApi.Item follow(String me, long itemId, boolean on) {
        MarketItem item = lockUp(itemId);
        MarketPick pick = requirePick(item, me);
        pick.hold(on ? null : item.getLatestRevision());
        picks.saveAndFlush(pick);
        audit.changed(me, item, on ? "follow" : "hold");
        return new Views(me).item(item);
    }

    // ===== 유지 담당의 쓰기 =====

    @Transactional
    public MarketApi.Item save(String me, long itemId, Integer base, String note, JsonNode app, String description,
                               String body) {
        MarketItem item = lockUp(itemId);
        requireMaintainer(item, me);
        requireBase(item, base);
        Content content = content(item, app, description, body);
        saveRevision(item, me, note, content, null);
        audit.changed(me, item, "save");
        return new Views(me).item(item);
    }

    /** 옛 revision 의 내용을 새 revision 으로 얹는다. */
    @Transactional
    public MarketApi.Item revert(String me, long itemId, Integer base, Integer to) {
        MarketItem item = lockUp(itemId);
        requireMaintainer(item, me);
        requireBase(item, base);
        MarketRevision old = revisions.findByItemIdAndRevision(item.getItemId(), to == null ? -1 : to)
                .orElseThrow(MarketRefused::notFound);
        Content content = new Content(old.getBundleHash(), old.getTitle(), old.getDescription(), revisionBody(old));
        saveRevision(item, me, "r" + to, content, null);
        audit.changed(me, item, "revert");
        return new Views(me).item(item);
    }

    @Transactional
    public MarketApi.Item editRequirements(String me, long itemId, String text) {
        MarketItem item = lockUp(itemId);
        requireMaintainer(item, me);
        item.requirements(requirements(text), now());
        items.saveAndFlush(item);
        audit.changed(me, item, "requirements");
        return new Views(me).item(item);
    }

    /** 유지 담당이나 그 탭의 관리자가 내린다 — 구독이 함께 지워지고 revision·수정 제안·사용은 남는다. */
    @Transactional
    public void takeDown(String me, long itemId) {
        MarketItem item = lockUp(itemId);
        if (!item.getMaintainer().equals(me) && !isAdmin(me, item.getKind())) {
            throw MarketRefused.forbidden("only its maintainer or an admin takes it down");
        }
        picks.deleteByItem(item.getItemId());
        item.takenDown(me, now());
        items.saveAndFlush(item);
        audit.changed(me, item, "take-down");
    }

    // ===== 수정 제안 =====

    @Transactional
    public MarketApi.Proposal propose(String me, long itemId, Integer base, String note, JsonNode app,
                                      String description, String body) {
        MarketItem item = lockUp(itemId);
        if (item.getMaintainer().equals(me)) {
            throw MarketRefused.invalid("market.maintainerSaves", "you keep it — save a revision instead");
        }
        requireBase(item, base);
        Content content = content(item, app, description, body);
        Integer last = proposals.lastNumber(item.getItemId());
        LocalDateTime now = now();
        MarketProposal proposal = proposals.saveAndFlush(MarketProposal.builder().proposalId(Ids.newLong())
                .itemId(item.getItemId()).number(last == null ? 1 : last + 1).author(me).baseRevision(base)
                .note(note(note)).bundleHash(content.bundleHash()).title(content.title())
                .description(content.description()).createdAt(now).build());
        if (content.body() != null) {
            texts.write(PROPOSAL_TEXT, String.valueOf(proposal.getProposalId()), BODY, content.body());
        }
        audit.changed(me, item, "propose:" + proposal.getNumber());
        return proposalView(proposal, new HashMap<>());
    }

    /** 유지 담당이 받아들인다 — 그 제안이 본 revision 이 아직 최신일 때만. */
    @Transactional
    public MarketApi.Item take(String me, long itemId, int number) {
        MarketItem item = lockUp(itemId);
        requireMaintainer(item, me);
        MarketProposal proposal = openProposal(item, number);
        if (!proposal.getBaseRevision().equals(item.getLatestRevision())) {
            throw MarketRefused.conflict("market.stale", "it was proposed on r" + proposal.getBaseRevision()
                    + " and r" + item.getLatestRevision() + " came since — its author proposes again on top");
        }
        Content content = new Content(proposal.getBundleHash(), proposal.getTitle(), proposal.getDescription(),
                proposalBody(proposal));
        int saved = saveRevision(item, me, proposal.getNote(), content, proposal.getNumber());
        proposal.decide(MarketProposal.State.TAKEN, me, saved, now());
        proposals.saveAndFlush(proposal);
        audit.changed(me, item, "take:" + number);
        return new Views(me).item(item);
    }

    @Transactional
    public MarketApi.Proposal decline(String me, long itemId, int number) {
        MarketItem item = lockUp(itemId);
        requireMaintainer(item, me);
        MarketProposal proposal = openProposal(item, number);
        proposal.decide(MarketProposal.State.DECLINED, me, null, now());
        proposals.saveAndFlush(proposal);
        audit.changed(me, item, "decline:" + number);
        return proposalView(proposal, new HashMap<>());
    }

    @Transactional
    public MarketApi.Proposal withdraw(String me, long itemId, int number) {
        MarketItem item = lockUp(itemId);
        MarketProposal proposal = openProposal(item, number);
        if (!proposal.getAuthor().equals(me)) {
            throw MarketRefused.forbidden("only its author withdraws a proposal");
        }
        proposal.decide(MarketProposal.State.WITHDRAWN, me, null, now());
        proposals.saveAndFlush(proposal);
        audit.changed(me, item, "withdraw:" + number);
        return proposalView(proposal, new HashMap<>());
    }

    // ===== 유지 담당 바꾸기 =====

    /** @param to null 이면 서 있는 제안을 거둔다 */
    @Transactional
    public MarketApi.Item handOver(String me, long itemId, String to) {
        MarketItem item = lockUp(itemId);
        requireMaintainer(item, me);
        if (to == null || to.isBlank()) {
            item.offer(null, now());
            items.saveAndFlush(item);
            audit.changed(me, item, "offer-withdrawn");
            return new Views(me).item(item);
        }
        String target = requireUsable(to);
        if (target.equals(me)) {
            throw MarketRefused.invalid("market.self", "you already keep it");
        }
        item.offer(target, now());
        items.saveAndFlush(item);
        audit.changed(me, item, "offer");
        return new Views(me).item(item);
    }

    /** 제안받은 사람이 답한다 — 그 제안이 아직 자기에게 서 있을 때만. */
    @Transactional
    public MarketApi.Item answer(String me, long itemId, boolean accept) {
        MarketItem item = lockUp(itemId);
        if (!me.equals(item.getOfferedTo())) {
            throw MarketRefused.conflict("market.noOffer", "no handover is offered to you now");
        }
        if (accept) {
            item.maintainer(me, now());
        } else {
            item.offer(null, now());
        }
        items.saveAndFlush(item);
        audit.changed(me, item, accept ? "accept" : "decline-offer");
        return new Views(me).item(item);
    }

    /** 유지 담당이 떠났을 때만 그 탭의 관리자가 정한다. */
    @Transactional
    public MarketApi.Item setMaintainer(String me, long itemId, String to) {
        MarketItem item = lockUp(itemId);
        if (!isAdmin(me, item.getKind())) {
            throw MarketRefused.forbidden("only an admin sets a maintainer");
        }
        if (accounts.usable(item.getMaintainer()).isPresent()) {
            throw MarketRefused.conflict("market.maintainerHere", "its maintainer has not left — they hand it over");
        }
        item.maintainer(requireUsable(to), now());
        items.saveAndFlush(item);
        audit.changed(me, item, "set-maintainer");
        return new Views(me).item(item);
    }

    // ===== 다른 domain 이 보는 것 =====

    @Override
    @Transactional(readOnly = true)
    public List<PickedApps.Picked> of(String userId) {
        List<PickedApps.Picked> out = new ArrayList<>();
        for (Carried c : carried(userId, MarketKind.APP)) {
            if (c.revision().getBundleHash() != null) {
                out.add(new PickedApps.Picked(c.pick().getAlias(), c.revision().getBundleHash()));
            }
        }
        return out;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean claims(String id) {
        String key = key(MarketKind.APP, id);
        return items.findByKindAndNameKey(MarketKind.APP, key).isPresent()
                || picks.existsByKindAndAliasKey(MarketKind.APP, key);
    }

    @Override
    public void opened(String userId, String id) {
        String key = key(MarketKind.APP, id);
        Optional<MarketPick> pick = tx.execute(status -> picks
                .findByUserIdAndKindOrderByPickedAtAscPickIdAsc(userId, MarketKind.APP).stream()
                .filter(p -> p.getAliasKey().equals(key)).findFirst());
        pick.ifPresent(p -> used(p.getItemId(), userId, LocalDate.now(clock).toString()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<TurnCustomContext.Item> carried(String userId) {
        List<Carried> carried = carried(userId, MarketKind.SKILL);
        Map<String, String> bodies = texts.readMany(REVISION_TEXT,
                carried.stream().map(c -> String.valueOf(c.revision().getRevisionId())).toList(), BODY);
        List<TurnCustomContext.Item> out = new ArrayList<>();
        for (Carried c : carried) {
            String body = bodies.get(String.valueOf(c.revision().getRevisionId()));
            if (body != null && !body.isBlank()) {
                out.add(new TurnCustomContext.Item(c.pick().getAlias(), c.revision().getDescription(), body,
                        c.pick().getItemId()));
            }
        }
        return out;
    }

    @Override
    public void used(String userId, String workflowId, List<Long> itemIds) {
        itemIds.forEach(itemId -> used(itemId, userId, workflowId));
    }

    /** 계정을 지우면 그 사람의 구독과 그 사람에게 선 넘기기 제안이 함께 사라진다 — 유지 담당 자리는 남아 떠난 것으로 보인다. */
    @Override
    @Transactional
    public void accountDeleted(String userId) {
        for (Long itemId : items.idsOfferedTo(userId)) {
            // 기다리는 사이 제안이 거둬지거나 답이 났으면 그 쓰기를 그대로 둔다.
            items.lockById(itemId).filter(i -> userId.equals(i.getOfferedTo())).ifPresent(item -> {
                item.offer(null, now());
                items.saveAndFlush(item);
            });
        }
        // 항목을 잠근 뒤에 지운다 — 내리기가 항목 다음에 구독을 지우므로, 거꾸로 잡으면 서로를 기다린다.
        picks.deleteByUser(userId);
    }

    // ===== 안쪽 =====

    private record Carried(MarketPick pick, MarketRevision revision) {
    }

    private List<Carried> carried(String userId, MarketKind kind) {
        List<Carried> out = new ArrayList<>();
        if (memberships.isOff(GroupFeature.MARKET, userId)) {
            return out;
        }
        for (MarketPick pick : picks.findByUserIdAndKindOrderByPickedAtAscPickIdAsc(userId, kind)) {
            Optional<MarketItem> item = items.findById(pick.getItemId()).filter(MarketItem::isUp);
            if (item.isEmpty()) {
                continue;
            }
            revisions.findByItemIdAndRevision(pick.getItemId(), pick.carried(item.get().getLatestRevision()))
                    .ifPresent(r -> out.add(new Carried(pick, r)));
        }
        return out;
    }

    // 같은 열쇠는 한 번만 — 먼저 본 것이 이긴다. 유일 키에 걸린 것(다른 서버가 먼저 넣었다)도 이미 센 것이다.
    private void used(Long itemId, String userId, String useKey) {
        try {
            tx.executeWithoutResult(status -> {
                if (!uses.existsByItemIdAndUserIdAndUseKey(itemId, userId, useKey)) {
                    uses.saveAndFlush(MarketUse.builder().useId(Ids.newLong()).itemId(itemId).userId(userId)
                            .useKey(useKey).usedAt(now()).build());
                }
            });
        } catch (DataIntegrityViolationException e) {
            log.debug("market use already counted: item={} user={}", itemId, userId);
        }
    }

    /** 새 revision 을 최신 다음 번호로 쓰고, 유지 담당이 잡아 둔 자기 구독을 그리로 옮긴다. @return 그 번호 */
    private int saveRevision(MarketItem item, String me, String note, Content content, Integer proposal) {
        MarketRevision latest = revisions.findByItemIdAndRevision(item.getItemId(), item.getLatestRevision())
                .orElseThrow();
        Content current = new Content(latest.getBundleHash(), latest.getTitle(), latest.getDescription(),
                revisionBody(latest));
        if (current.sameAs(content)) {
            throw MarketRefused.invalid("market.unchanged", "nothing changed from r" + item.getLatestRevision());
        }
        int next = item.getLatestRevision() + 1;
        LocalDateTime now = now();
        writeRevision(item, next, me, note, content, proposal, now);
        item.saved(next, now);
        items.saveAndFlush(item);
        picks.findByItemIdAndUserId(item.getItemId(), item.getMaintainer()).filter(p -> !p.follows()).ifPresent(p -> {
            p.hold(next);
            picks.saveAndFlush(p);
        });
        return next;
    }

    private void writeRevision(MarketItem item, int number, String me, String note, Content content, Integer proposal,
                               LocalDateTime at) {
        MarketRevision r = revisions.saveAndFlush(MarketRevision.builder().revisionId(Ids.newLong())
                .itemId(item.getItemId()).revision(number).savedBy(me).savedAt(at).note(note(note))
                .bundleHash(content.bundleHash()).title(content.title()).description(content.description())
                .proposal(proposal).build());
        if (content.body() != null) {
            texts.write(REVISION_TEXT, String.valueOf(r.getRevisionId()), BODY, content.body());
        }
    }

    private Content content(MarketItem item, JsonNode app, String description, String body) {
        return item.getKind() == MarketKind.APP ? appContent(item.getName(), app)
                : skillContent(item.getName(), description, body);
    }

    private Content appContent(String name, JsonNode app) {
        try {
            AppUploads.Uploaded uploaded = apps.upload(name, app, false);
            return new Content(uploaded.hash(), uploaded.name(), null, null);
        } catch (AppRejectedException e) {
            throw MarketRefused.invalid("market.appInvalid", e.getMessage());
        }
    }

    private static Content skillContent(String name, String description, String body) {
        try {
            CustomContexts.requireMarketSkill(name, description, body);
        } catch (CustomContextRejected e) {
            throw new MarketRefused(e.code(), e.status(), e.getMessage());
        }
        return new Content(null, null, description, body);
    }

    private static String appName(JsonNode app) {
        JsonNode id = app == null ? null : app.get("id");
        String name = id != null && id.isTextual() ? id.asText() : null;
        try {
            AppUploads.requireAppName(name);
        } catch (AppRejectedException e) {
            throw MarketRefused.invalid("market.appInvalid", e.getMessage());
        }
        return name;
    }

    private static String aliasOf(MarketKind kind, String alias) {
        if (kind == MarketKind.APP) {
            try {
                AppUploads.requireAppName(alias);
            } catch (AppRejectedException e) {
                throw MarketRefused.invalid("market.aliasInvalid", e.getMessage());
            }
            return alias;
        }
        String name = CustomContexts.skillName(alias);
        if (name.isEmpty() || name.getBytes(StandardCharsets.UTF_8).length > ALIAS_MAX_BYTES) {
            throw MarketRefused.invalid("market.aliasInvalid", "a name is 1 to " + ALIAS_MAX_BYTES + " UTF-8 bytes");
        }
        return name;
    }

    /**
     * 그 사람에게 이미 보이는 이름의 열쇠 — 앱은 조직 앱의 주소와 자기의 다른 구독, skill 은 앞에 서는 skill(Product·조직·든 Group·
     * 개인)과 자기의 다른 구독.
     */
    private Set<String> seenBy(String me, MarketKind kind, String movedPersonal) {
        Set<String> keys = new HashSet<>();
        if (kind == MarketKind.SKILL) {
            keys.addAll(contexts.skillNameKeysSeenBy(me, movedPersonal));
        }
        picks.findByUserIdAndKindOrderByPickedAtAscPickIdAsc(me, kind).forEach(p -> keys.add(p.getAliasKey()));
        return keys;
    }

    // 앱 탭은 조직 앱의 주소와 따로 견준다(그 목록은 이 사람만의 것이 아니라 전부다) — 고를 때 겹치면 별칭이 필요하다.
    private boolean appClash(String aliasKey) {
        return apps.organizationHas(aliasKey);
    }

    private static String key(MarketKind kind, String name) {
        return kind == MarketKind.APP ? name.toLowerCase(Locale.ROOT) : CustomContexts.skillNameKey(name);
    }

    private static String requirements(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.strip();
        if (trimmed.codePointCount(0, trimmed.length()) > REQUIREMENTS_MAX
                || trimmed.getBytes(StandardCharsets.UTF_8).length > REQUIREMENTS_MAX_BYTES) {
            throw MarketRefused.invalid("market.requirementsTooLong", "what it needs is at most " + REQUIREMENTS_MAX
                    + " characters");
        }
        return trimmed;
    }

    private static String note(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.strip();
        return trimmed.length() > NOTE_MAX ? trimmed.substring(0, NOTE_MAX) : trimmed;
    }

    private void requireSkillsOpen() {
        if (!contexts.personalEnabled()) {
            throw MarketRefused.conflict("market.personalContextOff",
                    "a System Admin turned personal memories and skills off in this deployment, so a Skill from the "
                            + "market would not load");
        }
    }

    private MarketItem lockUp(long itemId) {
        return requireUp(items.lockById(itemId));
    }

    private static MarketItem requireUp(Optional<MarketItem> item) {
        return item.filter(MarketItem::isUp).filter(i -> i.getKind() != MarketKind.UNREAD)
                .orElseThrow(MarketRefused::notFound);
    }

    private MarketPick requirePick(MarketItem item, String me) {
        return picks.findByItemIdAndUserId(item.getItemId(), me)
                .orElseThrow(() -> MarketRefused.conflict("market.notPicked", "you have not picked it"));
    }

    private static void requireMaintainer(MarketItem item, String me) {
        if (!item.getMaintainer().equals(me)) {
            throw MarketRefused.forbidden("only its maintainer does this");
        }
    }

    private static void requireLatest(MarketItem item, Integer shown) {
        if (shown == null || !shown.equals(item.getLatestRevision())) {
            throw MarketRefused.conflict("market.stale", "r" + item.getLatestRevision()
                    + " is the latest now — look at it first");
        }
    }

    private static void requireBase(MarketItem item, Integer base) {
        if (base == null || !base.equals(item.getLatestRevision())) {
            throw MarketRefused.conflict("market.stale", "your edit started from r" + base + " and r"
                    + item.getLatestRevision() + " is the latest now");
        }
    }

    private MarketProposal openProposal(MarketItem item, int number) {
        MarketProposal proposal = proposals.findByItemIdAndNumber(item.getItemId(), number)
                .orElseThrow(MarketRefused::notFound);
        if (proposal.getState() != MarketProposal.State.OPEN) {
            throw MarketRefused.conflict("market.decided", "proposal #" + number + " is already "
                    + proposal.getState().name().toLowerCase(Locale.ROOT));
        }
        return proposal;
    }

    private String requireUsable(String to) {
        return accounts.usable(to).map(Account::userId)
                .orElseThrow(() -> MarketRefused.invalid("market.noSuchPerson", "no usable account has this id"));
    }

    boolean isAdmin(String me, MarketKind kind) {
        return kind != MarketKind.UNREAD && permissions.holds(me, kind == MarketKind.APP ? AppPermissions.APP_PUBLISH
                : CustomContextPermissions.SHARED_CONTEXT_WRITE);
    }

    private String revisionBody(MarketRevision r) {
        return texts.read(REVISION_TEXT, String.valueOf(r.getRevisionId()), BODY);
    }

    private String proposalBody(MarketProposal p) {
        return texts.read(PROPOSAL_TEXT, String.valueOf(p.getProposalId()), BODY);
    }

    private static MarketApi.Revision revisionView(MarketRevision r, String body) {
        return revisionView(r, body, null);
    }

    private static MarketApi.Revision revisionView(MarketRevision r, String body, String icon) {
        return new MarketApi.Revision(r.getRevision(), r.getSavedBy(), millis(r.getSavedAt()), r.getNote(),
                r.getBundleHash(), r.getTitle(), r.getDescription(), body, r.getProposal(),
                icon);
    }

    private MarketApi.Proposal proposalView(MarketProposal p, Map<String, MarketApi.Person> people) {
        return new MarketApi.Proposal(p.getNumber(), person(p.getAuthor(), people), p.getBaseRevision(), p.getNote(),
                p.getState().name(), millis(p.getCreatedAt()), p.getDecidedBy(), millis(p.getDecidedAt()),
                p.getTakenRevision(), p.getBundleHash(), p.getTitle(), p.getDescription(), proposalBody(p));
    }

    private MarketApi.Person person(String id, Map<String, MarketApi.Person> people) {
        if (id == null) {
            return null;
        }
        return people.computeIfAbsent(id, k -> accounts.usable(k)
                .map(a -> new MarketApi.Person(k, a.name(), false))
                .orElseGet(() -> new MarketApi.Person(k, null, true)));
    }

    /** 한 사람이 보는 항목들 — 이름 찾기와 집계를 한 번 읽어 나눠 쓴다. */
    private final class Views {

        private final String me;
        private final Map<String, MarketApi.Person> people = new HashMap<>();
        private Map<Long, List<MarketPick>> picksByItem;
        private Map<Long, Integer> openByItem;
        private Map<Long, List<MarketUseRepository.ByPerson>> usesByItem;
        private Set<String> seenSkills;

        Views(String me) {
            this.me = me;
        }

        MarketApi.Item item(MarketItem item) {
            load();
            MarketRevision latest = revisions.findByItemIdAndRevision(item.getItemId(), item.getLatestRevision())
                    .orElseThrow();
            String body = item.getKind() == MarketKind.SKILL ? revisionBody(latest) : null;
            List<MarketPick> its = picksByItem.getOrDefault(item.getItemId(), List.of());
            MarketApi.Pick mine = its.stream().filter(p -> p.getUserId().equals(me)).findFirst()
                    .map(p -> new MarketApi.Pick(p.getAlias(), p.follows(), p.carried(item.getLatestRevision()),
                            hidden(item, p)))
                    .orElse(null);
            List<MarketApi.Use> used = usesByItem.getOrDefault(item.getItemId(), List.of()).stream()
                    .sorted(Comparator.comparing(MarketUseRepository.ByPerson::getLastUsedAt).reversed())
                    .map(u -> new MarketApi.Use(person(u.getUserId(), people), u.getUses(),
                            millis(u.getLastUsedAt())))
                    .toList();
            return new MarketApi.Item(String.valueOf(item.getItemId()), item.getKind().name(), item.getName(),
                    item.getRequirements(), person(item.getMaintainer(), people), person(item.getOfferedTo(), people),
                    revisionView(latest, body, iconOf(latest)), its.size(), openByItem.getOrDefault(item.getItemId(), 0), mine, used,
                    millis(item.getCreatedAt()));
        }

        private String iconOf(MarketRevision r) {
            return r.getBundleHash() == null ? null
                    : apps.shown(r.getBundleHash()).map(AppUploads.Shown::icon).orElse(null);
        }

        // 고른 뒤 같은 이름을 쥔 것이 생겼다 — 앞에 선 것이 이 구독을 가린다.
        private boolean hidden(MarketItem item, MarketPick pick) {
            if (item.getKind() == MarketKind.APP) {
                return appClash(pick.getAliasKey());
            }
            if (seenSkills == null) {
                seenSkills = contexts.skillNameKeysSeenBy(me, null);
            }
            return seenSkills.contains(pick.getAliasKey());
        }

        private void load() {
            if (picksByItem != null) {
                return;
            }
            picksByItem = new HashMap<>();
            openByItem = new HashMap<>();
            usesByItem = new HashMap<>();
            for (MarketItem up : items.findByTakenDownAtIsNullOrderByCreatedAtAscItemIdAsc()) {
                picksByItem.put(up.getItemId(), picks.findByItemId(up.getItemId()));
                int open = (int) proposals.findByItemIdOrderByNumberDesc(up.getItemId()).stream()
                        .filter(p -> p.getState() == MarketProposal.State.OPEN).count();
                openByItem.put(up.getItemId(), open);
            }
            for (MarketUseRepository.ByPerson u : uses.byPerson()) {
                usesByItem.computeIfAbsent(u.getItemId(), k -> new ArrayList<>()).add(u);
            }
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private static Long millis(LocalDateTime at) {
        return at == null ? null : at.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
