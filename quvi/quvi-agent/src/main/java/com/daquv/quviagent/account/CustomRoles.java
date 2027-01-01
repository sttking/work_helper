package com.daquv.quviagent.account;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.contract.AccessApi;
import com.daquv.quviagent.permission.Permission;
import com.daquv.quviagent.permission.PermissionCatalog;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.store.LongTexts;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Custom Role 의 정의 — 이름·설명·묶인 권한·Access Admin 이 준 보유자·IdP 매핑. 읽고 쓰는 것은 Access Admin 뿐이다.
 *
 * <p>불변식: 바꿀 때마다 정의 전체가 개정 하나로 덧붙고(앞 개정이 그 변경의 전), 감사 한 줄이 남는다. 묶을 수 있는 권한은 부품이
 * 선언한 것뿐이다. 지우는 길은 없다 — quvi-data 의 Approval Rule 이 Custom Role 의 id 를 가리킬 수 있는데 여기서 그것을 볼 수 없다.
 */
@Service
public class CustomRoles {

    static final String REVISION_TEXT = "customRoleRevision";
    private static final String BODY = "body";
    private static final int MAX_NAME = 100;
    private static final int MAX_DESCRIPTION = 500;
    private static final int MAX_HOLDERS = 1000;
    private static final int MAX_MAPPINGS = 200;
    private static final int MAX_ATTR_NAME = 100;
    private static final int MAX_ATTR_VALUE = 200;

    /** 호출자의 입력이 틀렸거나 할 수 없다 — {@code code} 는 오류 봉투의 코드, {@code status} 는 HTTP 상태. */
    public static final class Rejected extends RuntimeException {
        private final String code;
        private final int status;

        Rejected(String code, int status, String message) {
            super(message, null, false, false);
            this.code = code;
            this.status = status;
        }

        public String code() {
            return code;
        }

        public int status() {
            return status;
        }
    }

    private final QuringCustomRoleRepository roles;
    private final QuringCustomRoleMemberRepository members;
    private final QuringCustomRoleIdpHoldRepository idpHolds;
    private final QuringCustomRolePermissionRepository permissions;
    private final QuringCustomRoleIdpMappingRepository mappings;
    private final QuringCustomRoleRevisionRepository revisions;
    private final Accounts accounts;
    private final PermissionCatalog catalog;
    private final LongTexts texts;
    private final AuditLog audit;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    CustomRoles(QuringCustomRoleRepository roles, QuringCustomRoleMemberRepository members,
                QuringCustomRoleIdpHoldRepository idpHolds, QuringCustomRolePermissionRepository permissions,
                QuringCustomRoleIdpMappingRepository mappings, QuringCustomRoleRevisionRepository revisions,
                Accounts accounts,
                PermissionCatalog catalog, LongTexts texts, AuditLog audit, ObjectMapper json,
                PlatformTransactionManager txm) {
        this.roles = roles;
        this.members = members;
        this.idpHolds = idpHolds;
        this.permissions = permissions;
        this.mappings = mappings;
        this.revisions = revisions;
        this.accounts = accounts;
        this.catalog = catalog;
        this.texts = texts;
        this.audit = audit;
        this.json = json;
        this.tx = new TransactionTemplate(txm);
    }

    // ===== 판단이 읽는 것 =====

    /** 이 Custom Role 들에 묶인 권한 이름 — 선언에서 빠진 이름은 아무것도 열지 않으므로 거른다. */
    public Set<String> permissionsOf(Collection<Long> customRoleIds) {
        if (customRoleIds.isEmpty()) {
            return Set.of();
        }
        Set<String> out = new HashSet<>();
        for (QuringCustomRolePermission p : permissions.findByCustomRoleIdIn(customRoleIds)) {
            catalog.find(p.getPermissionCd()).ifPresent(declared -> out.add(declared.name()));
        }
        return out;
    }

    /** 그 권한을 묶은 Custom Role 을 지닌 계정의 id — 쓸 수 있는지는 보지 않는다. */
    public Set<String> holdersOf(String permission) {
        Set<String> out = new TreeSet<>();
        for (QuringCustomRole role : roles.findAllByOrderByRoleNmAsc()) {
            boolean binds = permissions.findByCustomRoleId(role.getCustomRoleId()).stream()
                    .anyMatch(p -> permission.equals(p.getPermissionCd()));
            if (binds) {
                members.findByCustomRoleId(role.getCustomRoleId()).forEach(m -> out.add(m.getUserId()));
            }
        }
        return out;
    }

    // ===== Access Admin 의 읽기·쓰기 =====

    public List<AccessApi.CustomRole> list(String actor) {
        requireAccessAdmin(actor);
        return roles.findAllByOrderByRoleNmAsc().stream().map(this::view).toList();
    }

    /** 안에서 부른 쓰기를 한 변경으로 묶는다 — 하나라도 거절되면 정의도 개정도 감사 줄도 남지 않는다. */
    public AccessApi.CustomRole together(Supplier<AccessApi.CustomRole> writes) {
        return tx.execute(status -> writes.get());
    }

    public AccessApi.CustomRole create(String actor, AccessApi.CustomRoleInput input) {
        requireAccessAdmin(actor);
        String name = name(input.name());
        String description = description(input.description());
        List<String> granted = permissionNames(input.permissions() == null ? List.of() : input.permissions());
        Long id = write(actor, "create", () -> {
            requireFreeName(name, null);
            QuringCustomRole role = roles.saveAndFlush(QuringCustomRole.builder().roleNm(name)
                    .description(description).createdBy(actor).createdAt(now()).build());
            bindPermissions(role.getCustomRoleId(), granted, actor);
            return role.getCustomRoleId();
        });
        return view(find(id));
    }

    public AccessApi.CustomRole update(String actor, String id, AccessApi.CustomRoleInput input) {
        requireAccessAdmin(actor);
        QuringCustomRole existing = find(idOf(id));
        String name = input.name() == null ? existing.getRoleNm() : name(input.name());
        String description = input.description() == null ? existing.getDescription() : description(input.description());
        List<String> granted = input.permissions() == null ? null : permissionNames(input.permissions());
        write(actor, "update", () -> {
            QuringCustomRole role = find(existing.getCustomRoleId());
            requireFreeName(name, role.getCustomRoleId());
            role.describe(name, description);
            roles.saveAndFlush(role);
            if (granted != null) {
                Set<String> added = new HashSet<>(granted);
                added.removeAll(boundTo(role.getCustomRoleId()));
                if (opensASetting(added) && holds(actor, role.getCustomRoleId())) {
                    throw People.forbidden("nobody binds a System Admin setting's Permission to a Custom Role they hold");
                }
                permissions.deleteByCustomRoleId(role.getCustomRoleId());
                bindPermissions(role.getCustomRoleId(), granted, actor);
            }
            return role.getCustomRoleId();
        });
        return view(find(existing.getCustomRoleId()));
    }

    /** Access Admin 이 준 보유자를 통째로 바꾼다 — IdP 로그인이 준 보유는 그대로다. 새로 더하는 사람은 쓸 수 있는 계정이어야 한다. */
    public AccessApi.CustomRole replaceHolders(String actor, String id, List<String> holders) {
        String caller = requireAccessAdmin(actor).userId();
        Long roleId = find(idOf(id)).getCustomRoleId();
        if (holders == null) {
            throw invalid("holders is required");
        }
        if (holders.size() > MAX_HOLDERS) {
            throw invalid("holders has at most " + MAX_HOLDERS + " entries");
        }
        // 회수·만료된 보유자도 읽기에 나온다 — 읽은 목록을 다시 보낼 수 있어야 하고, 계정을 되살리면 Custom Role 도 돌아와야 한다.
        Set<String> already = new HashSet<>(directHolders(roleId));
        Set<String> wanted = new LinkedHashSet<>();
        for (String holder : holders) {
            // 찾은 계정의 id 로 판정하고 남긴다 — 대소문자를 가리지 않는 collation 에서는 다른 표기의 id 도 그 계정을 찾는다.
            Optional<String> usable = accounts.usable(holder).map(Account::userId);
            if (usable.isEmpty() && !already.contains(holder)) {
                throw invalid("a holder is not an active account: " + holder);
            }
            wanted.add(usable.orElse(holder));
        }
        write(actor, "holders", () -> {
            if (wanted.contains(caller) && !holds(caller, roleId) && opensASetting(boundTo(roleId))) {
                throw People.forbidden("nobody makes themself a holder of a Custom Role that opens a System Admin"
                        + " setting");
            }
            Map<Long, QuringCustomRoleIdpHold> idpHeld = new HashMap<>();
            idpHolds.findByCustomRoleId(roleId).forEach(h -> idpHeld.put(h.getCustomRoleMemberId(), h));
            // 사람이 준 줄은 통째로 바꾸고, IdP 가 준 줄은 원하는 사람의 것만 지운다 — 같은 사람의 줄은 하나뿐이라 그 줄을 사람이 준
            // 줄로 바꾼다(다음 IdP 로그인이 사람이 준 것을 빼지 못하게).
            for (QuringCustomRoleMember m : members.findByCustomRoleId(roleId)) {
                QuringCustomRoleIdpHold idp = idpHeld.get(m.getCustomRoleMemberId());
                if (idp == null || wanted.contains(m.getUserId())) {
                    if (idp != null) {
                        idpHolds.delete(idp);
                    }
                    members.delete(m);
                }
            }
            // 지운 줄을 먼저 내보낸다 — 같은 (역할, 사람)의 새 줄을 넣는 INSERT 가 앞서면 quvi 의 UNIQUE 에 걸린다.
            members.flush();
            LocalDateTime now = now();
            for (String holder : wanted) {
                members.save(QuringCustomRoleMember.builder().customRoleId(roleId).userId(holder)
                        .grantedBy(actor).grantedAt(now).build());
            }
            return roleId;
        });
        return view(find(roleId));
    }

    /** IdP 매핑을 통째로 바꾼다 — 그 매핑이 주는 보유는 각자의 다음 IdP 로그인에서 바뀐다. */
    public AccessApi.CustomRole replaceIdpMappings(String actor, String id, List<AccessApi.IdpMapping> wanted) {
        requireAccessAdmin(actor);
        Long roleId = find(idOf(id)).getCustomRoleId();
        if (wanted == null) {
            throw invalid("mappings is required");
        }
        if (wanted.size() > MAX_MAPPINGS) {
            throw invalid("mappings has at most " + MAX_MAPPINGS + " entries");
        }
        Set<AccessApi.IdpMapping> clean = new LinkedHashSet<>();
        for (AccessApi.IdpMapping m : wanted) {
            if (m == null || blank(m.attribute()) || blank(m.value())) {
                throw invalid("a mapping names an attribute and a value");
            }
            if (m.attribute().strip().length() > MAX_ATTR_NAME || m.value().strip().length() > MAX_ATTR_VALUE) {
                throw invalid("a mapping's attribute is at most " + MAX_ATTR_NAME + " characters and its value at most "
                        + MAX_ATTR_VALUE);
            }
            clean.add(new AccessApi.IdpMapping(m.attribute().strip(), m.value().strip()));
        }
        write(actor, "idpMappings", () -> {
            mappings.deleteByCustomRoleId(roleId);
            LocalDateTime now = now();
            for (AccessApi.IdpMapping m : clean) {
                mappings.save(QuringCustomRoleIdpMapping.builder().customRoleId(roleId).attrName(m.attribute())
                        .attrValue(m.value()).createdBy(actor).createdAt(now).build());
            }
            return roleId;
        });
        return view(find(roleId));
    }

    Account requireAccessAdmin(String actor) {
        return accounts.usable(actor).filter(a -> a.roles().contains(Role.ACCESS_ADMIN))
                .orElseThrow(() -> People.accessAdminRefused(audit, actor,
                        "only an Access Admin reads and changes Custom Roles"));
    }

    // ===== 쓰기 도우미 =====

    private interface Change {
        Long apply();
    }

    // 정의를 바꾸는 일과 그 뒤의 정의를 담은 개정을 한 트랜잭션에 둔다 — 개정 없는 변경도, 변경 없는 개정도 남지 않는다.
    private Long write(String actor, String kind, Change change) {
        Long id;
        try {
            id = tx.execute(status -> {
                Long roleId = change.apply();
                int next = revisions.findFirstByCustomRoleIdOrderByRevisionNoDesc(roleId)
                        .map(r -> r.getRevisionNo() + 1).orElse(1);
                String revisionId = "crv-" + UUID.randomUUID();
                revisions.saveAndFlush(QuringCustomRoleRevision.builder().revisionId(revisionId).customRoleId(roleId)
                        .revisionNo(next).kind(kind).actorId(actor).createdAt(now()).build());
                texts.write(REVISION_TEXT, revisionId, BODY, body(view(find(roleId))));
                return roleId;
            });
        } catch (DataIntegrityViolationException e) {
            // 같은 이름·같은 번호를 두 곳에서 동시에 썼다 — UNIQUE 가 한 쪽만 남겼다.
            throw new Rejected("customRole.conflict", 409,
                    "the Custom Role was changed at the same time; read it again and retry");
        }
        changed(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.CUSTOM_ROLE_CHANGED,
                "custom-role:" + id, null, kind, null, null));
        return id;
    }

    private void changed(AuditEntry entry) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            audit.record(entry);
            return;
        }
        // 감사는 자기 트랜잭션으로 쓰여 바깥이 되돌려져도 남는다 — 커밋된 변경만 남긴다.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                audit.record(entry);
            }
        });
    }

    private void bindPermissions(Long roleId, List<String> names, String actor) {
        LocalDateTime now = now();
        for (String name : names) {
            permissions.save(QuringCustomRolePermission.builder().customRoleId(roleId).permissionCd(name)
                    .grantedBy(actor).grantedAt(now).build());
        }
    }

    // 주는 사람과 받는 사람이 같으면 역할을 나눈 뜻이 없다 — 기본 역할을 자기에게 붙이지 못하는 것과 같은 까닭이다. 이미 가진 것을 다시
    // 보내는 것은 새로 주는 것이 아니라 막지 않는다.
    private static boolean opensASetting(Collection<String> names) {
        return names.stream().anyMatch(SettingPermissions.ALL::contains);
    }

    private Set<String> boundTo(Long roleId) {
        Set<String> out = new HashSet<>();
        for (QuringCustomRolePermission p : permissions.findByCustomRoleId(roleId)) {
            out.add(catalog.find(p.getPermissionCd()).map(Permission::name).orElse(p.getPermissionCd()));
        }
        return out;
    }

    // 권한 판단과 같은 질의로 본다 — 다른 표기로 남은 보유도 DB 가 같은 사람으로 보면 권한을 연다.
    private boolean holds(String userId, Long roleId) {
        return roles.idsHeldBy(userId).contains(roleId);
    }

    private void requireFreeName(String name, Long self) {
        for (QuringCustomRole other : roles.findByNameIgnoreCase(name)) {
            if (!other.getCustomRoleId().equals(self)) {
                throw invalid("another Custom Role has that name");
            }
        }
    }

    private QuringCustomRole find(Long id) {
        return roles.findById(id).orElseThrow(() -> new Rejected("customRole.notFound", 404, "no such Custom Role"));
    }

    private static Long idOf(String id) {
        try {
            return Long.valueOf(id);
        } catch (NumberFormatException e) {
            throw new Rejected("customRole.notFound", 404, "no such Custom Role");
        }
    }

    private List<String> directHolders(Long roleId) {
        Set<Long> byIdp = new HashSet<>();
        idpHolds.findByCustomRoleId(roleId).forEach(h -> byIdp.add(h.getCustomRoleMemberId()));
        return members.findByCustomRoleId(roleId).stream()
                .filter(m -> !byIdp.contains(m.getCustomRoleMemberId()))
                .map(QuringCustomRoleMember::getUserId).sorted().toList();
    }

    private AccessApi.CustomRole view(QuringCustomRole role) {
        Long id = role.getCustomRoleId();
        // 옛 이름으로 묶인 줄은 지금 이름으로 보인다 — 선언에서 빠진 이름은 묶인 그대로 보인다.
        List<String> granted = permissions.findByCustomRoleId(id).stream()
                .map(QuringCustomRolePermission::getPermissionCd)
                .map(cd -> catalog.find(cd).map(Permission::name).orElse(cd)).distinct().sorted().toList();
        List<String> holders = directHolders(id);
        List<AccessApi.IdpMapping> idp = mappings.findByCustomRoleId(id).stream()
                .map(m -> new AccessApi.IdpMapping(m.getAttrName(), m.getAttrValue()))
                .sorted(Comparator.comparing(AccessApi.IdpMapping::attribute).thenComparing(AccessApi.IdpMapping::value))
                .toList();
        return new AccessApi.CustomRole(String.valueOf(id), role.getRoleNm(), role.getDescription(), granted, holders,
                idp);
    }

    private String body(AccessApi.CustomRole definition) {
        try {
            return json.writeValueAsString(definition);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    // ===== 검사 =====

    private List<String> permissionNames(List<String> names) {
        Set<String> out = new TreeSet<>();
        for (String name : names) {
            Optional<Permission> declared = catalog.find(name);
            if (declared.isEmpty()) {
                throw invalid("permissions names only declared permissions");
            }
            out.add(declared.get().name());
        }
        return List.copyOf(out);
    }

    private static String name(String name) {
        if (blank(name)) {
            throw invalid("name is required");
        }
        String clean = name.strip();
        if (clean.length() > MAX_NAME) {
            throw invalid("name is at most " + MAX_NAME + " characters");
        }
        return clean;
    }

    private static String description(String description) {
        if (description != null && description.length() > MAX_DESCRIPTION) {
            throw invalid("description is at most " + MAX_DESCRIPTION + " characters");
        }
        return description == null || description.isBlank() ? null : description;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static Rejected invalid(String message) {
        return new Rejected("request.invalid", 400, message);
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
