package com.daquv.quviagent.remotedir;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.words.Words;

/**
 * 후보 목록과 대화의 원격 서버 설정(RD-I8, RD-C1).
 */
@Component
public class SessionRemoteDirs {

    private static final Pattern ALIAS_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]{0,31}$");
    private static final int MAX_DIR_LENGTH = 1024;
    /** How many of 자주 쓴 곳 are answered — a bound on the window's list, not a policy. */
    static final int RECENT_MAX = 20;

    public record Candidate(String host, String kind, Integer tier, String route, boolean usable, String reason, String account,
                            String defaultDir) {}

    public record AttachedDir(String alias, String host, String kind, String dir, Integer tier, String account, String unusableReason) {}

    /** One of 자주 쓴 곳: a {@code host:dir} the person's conversations hold, in how many, and the latest attach (ISO, UTC). */
    public record RecentDir(String host, String dir, int uses, String lastAt) {}

    public record RemoteDirsState(boolean linked, String device, List<AttachedDir> dirs, List<Candidate> candidates,
                                  List<RecentDir> recent) {}

    public record MutationResult(boolean ok, String reason, RemoteDirsState state) {

        public static MutationResult success(RemoteDirsState state) {
            return new MutationResult(true, null, state);
        }

        public static MutationResult failure(String reason) {
            return new MutationResult(false, reason, null);
        }
    }

    private final QuringSessionRemoteDirRepository rows;
    private final ReachFileReader reach;
    private final CustomerDomainStore domains;
    private final CustomerDomainAccess access;
    private final BoxSwitches boxes;
    private final NativeLinks links;

    public SessionRemoteDirs(QuringSessionRemoteDirRepository rows, ReachFileReader reach, CustomerDomainStore domains,
                             CustomerDomainAccess access, BoxSwitches boxes, NativeLinks links) {
        this.rows = rows;
        this.reach = reach;
        this.domains = domains;
        this.access = access;
        this.boxes = boxes;
        this.links = links;
    }

    /**
     * 한 사람이 대화에 붙일 수 있는 후보 목록(RD-C1): 그 사람이 쓸 수 있는 고객사 도메인 먼저, 그다음 어느 도메인도 등록되지 않은 그
     * 사람의 {@code jump} 행(흐리게), 그다음 사내 박스. 쓸 수 없는 도메인은 목록에 없다(RD-I29).
     */
    public List<Candidate> candidates(String ownerId) {
        List<Candidate> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (CustomerDomainAccess.UsableDomain u : access.usableBy(ownerId)) {
            CustomerDomainStore.CustomerDomain d = u.domain();
            seen.add(d.name());
            boolean usable = d.agentEnabled();
            String reason = usable ? null : Words.say("dirs.agentsOff");
            out.add(new Candidate(d.name(), "customer", null, u.route(), usable, reason, null, d.targetDir()));
        }

        List<ReachFileReader.ReachRow> personRows = reach.forPerson(ownerId).hosts();
        Set<String> projects = new LinkedHashSet<>();
        for (CustomerDomainStore.CustomerDomain d : domains.list()) {
            projects.add(d.jumpProject());
        }
        for (ReachFileReader.ReachRow row : personRows) {
            if (!row.isInternalBox() && row.isJumpRoute() && !projects.contains(row.host()) && seen.add(row.host())) {
                out.add(new Candidate(row.host(), "customer", row.tier(), "jump", false,
                        Words.say("dirs.domainMissing"), null, null));
            }
        }

        Set<String> seenInternal = new LinkedHashSet<>();
        Boolean personOn = null;
        for (ReachFileReader.ReachRow row : personRows) {
            if (row.isInternalBox() && !seen.contains(row.host()) && seenInternal.add(row.host())) {
                if (personOn == null) {
                    personOn = boxes.isOnFor(ownerId);
                }
                // 박스의 스위치를 먼저 말한다(q-play 의 usableWhy 와 같은 차례).
                String reason = !boxes.isOn(row.host()) ? Words.say("dirs.boxOff")
                        : !personOn ? Words.say("dirs.personOff") : null;
                out.add(new Candidate(row.host(), "fleet", row.tier(), row.route(), reason == null, reason, row.user(), null));
            }
        }

        return List.copyOf(out);
    }

    public RemoteDirsState state(String sessionId, String ownerId) {
        List<NativeLinks.Device> devices = links.devicesAnywhere(ownerId);
        String device = devices.isEmpty() ? null : devices.get(devices.size() - 1).device();
        List<Candidate> candidateList = candidates(ownerId);
        Map<String, Candidate> byHost = new LinkedHashMap<>();
        for (Candidate c : candidateList) {
            byHost.putIfAbsent(c.host(), c);
        }
        List<AttachedDir> attached = new ArrayList<>();
        for (QuringSessionRemoteDir row : rows.findBySessionIdOrderByAttachedAtAscAliasAsc(sessionId)) {
            Candidate c = byHost.get(row.getHost());
            if (c == null) {
                attached.add(new AttachedDir(row.getAlias(), row.getHost(), "unknown", row.getDir(), null, null,
                        Words.say("dirs.hostUnusable")));
            } else {
                attached.add(new AttachedDir(row.getAlias(), row.getHost(), c.kind(), row.getDir(), c.tier(), c.account(),
                        c.usable() ? null : c.reason()));
            }
        }
        return new RemoteDirsState(!devices.isEmpty(), device, List.copyOf(attached), candidateList, recent(ownerId, byHost.keySet()));
    }

    /**
     * 자주 쓴 곳(RD-C9): the {@code host:dir} pairs the person's conversations hold, counted as q-play counts a setup's picks —
     * once per conversation — the most used first, a tie by the latest attach, then by name. A host no longer offered is left
     * out; at most {@link #RECENT_MAX}.
     */
    List<RecentDir> recent(String ownerId, Set<String> offered) {
        record Use(String host, String dir, long uses, LocalDateTime last) {}
        List<Use> uses = new ArrayList<>();
        for (Object[] r : rows.usesBy(ownerId)) {
            String host = (String) r[0];
            if (offered.contains(host)) {
                uses.add(new Use(host, (String) r[1], ((Number) r[2]).longValue(), (LocalDateTime) r[3]));
            }
        }
        return uses.stream()
                .sorted(Comparator.comparingLong(Use::uses).reversed()
                        .thenComparing(Use::last, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(u -> u.host() + ":" + u.dir()))
                .limit(RECENT_MAX)
                .map(u -> new RecentDir(u.host(), u.dir(), (int) u.uses(),
                        u.last() == null ? null : u.last().toInstant(ZoneOffset.UTC).toString()))
                .toList();
    }

    @Transactional
    public MutationResult add(String sessionId, String ownerId, String rawAlias, String rawHost, String rawDir) {
        String alias = rawAlias == null ? "" : rawAlias.trim();
        if (!ALIAS_PATTERN.matcher(alias).matches()) {
            return MutationResult.failure(Words.say("dirs.badAlias"));
        }
        String host = rawHost == null ? "" : rawHost.trim();
        if (host.isEmpty()) {
            return MutationResult.failure(Words.say("dirs.pickHost"));
        }
        String dir = normalizeDir(rawDir);
        if (dir == null) {
            return MutationResult.failure(Words.say("dirs.badDir"));
        }
        Optional<Candidate> candidate = candidates(ownerId).stream().filter(c -> c.host().equals(host)).findFirst();
        if (candidate.isEmpty()) {
            return MutationResult.failure(Words.say("dirs.notACandidate"));
        }
        if (!candidate.get().usable()) {
            return MutationResult.failure(candidate.get().reason() != null ? candidate.get().reason() : Words.say("dirs.hostUnusable"));
        }
        List<QuringSessionRemoteDir> existing = rows.findBySessionIdOrderByAttachedAtAscAliasAsc(sessionId);
        for (QuringSessionRemoteDir row : existing) {
            if (row.getAlias().equals(alias)) {
                return MutationResult.failure(Words.say("dirs.aliasTaken"));
            }
            if (row.getHost().equals(host) && normalizeDir(row.getDir()).equals(dir)) {
                return MutationResult.failure(Words.say("dirs.attachedAlready"));
            }
        }
        rows.save(new QuringSessionRemoteDir(sessionId, alias, host, dir, LocalDateTime.now(ZoneOffset.UTC)));
        return MutationResult.success(state(sessionId, ownerId));
    }

    @Transactional
    public MutationResult remove(String sessionId, String ownerId, String rawAlias) {
        String alias = rawAlias == null ? "" : rawAlias.trim();
        QuringSessionRemoteDir.Key key = new QuringSessionRemoteDir.Key(sessionId, alias);
        if (!rows.existsById(key)) {
            return MutationResult.failure(Words.say("dirs.noSuchAlias"));
        }
        rows.deleteById(key);
        return MutationResult.success(state(sessionId, ownerId));
    }

    static String normalizeDir(String raw) {
        if (raw == null) {
            return null;
        }
        String dir = raw.trim();
        if (dir.isEmpty() || dir.length() > MAX_DIR_LENGTH) {
            return null;
        }
        if (!dir.startsWith("/") && !dir.equals("~") && !dir.startsWith("~/")) {
            return null;
        }
        for (int i = 0; i < dir.length(); i++) {
            char c = dir.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                return null;
            }
        }
        if (dir.length() > 1 && dir.endsWith("/")) {
            dir = dir.replaceAll("/+$", "");
            if (dir.isEmpty()) {
                dir = "/";
            }
        }
        return dir;
    }
}
