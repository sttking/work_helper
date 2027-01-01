package com.daquv.quviagent.account;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.contract.PeopleApi;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.IdpConnectionSettings;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 내장 역할의 IdP 매핑 — "IdP 속성이 이 값이면 이 역할". 읽고 쓰는 것은 Access Admin 뿐이다.
 *
 * <p>불변식: 배포 전체 역할은 매핑으로 받지 못하므로 그 줄은 저장하지 않는다. 미리보기는 로그인과 같은 판정으로 줄마다 맞는지 말하고,
 * 실어 온 속성은 저장하지 않는다.
 */
@Service
public class RoleIdpMappings {

    private static final int MAX_LINES = 200;
    private static final int MAX_ATTR_NAME = 100;
    private static final int MAX_ATTR_VALUE = 200;

    private final QuringRoleIdpMappingRepository mappings;
    private final People people;
    private final IdpConnectionSettings idp;
    private final AuditLog audit;
    private final TransactionTemplate tx;

    RoleIdpMappings(QuringRoleIdpMappingRepository mappings, People people, IdpConnectionSettings idp,
                    AuditLog audit, PlatformTransactionManager txm) {
        this.mappings = mappings;
        this.people = people;
        this.idp = idp;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
    }

    public PeopleApi.RoleIdpMappingList list(String actor) {
        people.requireAccessAdmin(actor);
        return new PeopleApi.RoleIdpMappingList(current(), idp.get().isPresent());
    }

    /** 통째로 바꾼다 — 각자의 IdP 역할은 그 사람의 다음 IdP 로그인에서 바뀐다. */
    public PeopleApi.RoleIdpMappingList replace(String actor, List<PeopleApi.RoleIdpMapping> wanted) {
        people.requireAccessAdmin(actor);
        if (wanted == null) {
            throw People.invalid("mappings is required");
        }
        if (wanted.size() > MAX_LINES) {
            throw People.invalid("mappings has at most " + MAX_LINES + " lines");
        }
        Set<Line> clean = new LinkedHashSet<>();
        for (PeopleApi.RoleIdpMapping m : wanted) {
            Line line = line(m);
            if (line.role().deploymentWide()) {
                throw People.invalid("System Admin and Access Admin never come through an IdP mapping");
            }
            clean.add(line);
        }
        tx.executeWithoutResult(s -> {
            if (mappings.findAll().stream().anyMatch(m -> !m.getRole().known())) {
                throw People.newerVersion();
            }
            mappings.deleteAllLines();
            LocalDateTime now = People.now();
            for (Line line : clean) {
                mappings.save(QuringRoleIdpMapping.builder().role(line.role()).attrName(line.attribute())
                        .attrValue(line.value()).createdBy(actor).createdAt(now).build());
            }
        });
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.ROLE_IDP_MAPPING_CHANGED,
                "role-idp-mappings", null, "replace", null, null));
        return list(actor);
    }

    /** 저장하지 않은 줄을 실어 온 속성으로 잰다 — 로그인과 같은 판정이라 여기서 맞은 줄은 저장 뒤 로그인에서도 맞는다. */
    public PeopleApi.RoleIdpPreview preview(String actor, List<PeopleApi.RoleIdpMapping> lines, JsonNode attributes) {
        people.requireAccessAdmin(actor);
        if (lines == null || lines.size() > MAX_LINES) {
            throw People.invalid("mappings is required and has at most " + MAX_LINES + " lines");
        }
        Set<Role> given = EnumSet.noneOf(Role.class);
        List<PeopleApi.RoleIdpPreviewLine> out = lines.stream().map(m -> {
            Line line = line(m);
            String result;
            if (line.role().deploymentWide()) {
                result = "deploymentWide";
            } else if (attributes != null && IdpIdentities.matches(attributes, line.attribute(), line.value())) {
                result = "takes";
                given.add(line.role());
            } else {
                result = "noMatch";
            }
            return new PeopleApi.RoleIdpPreviewLine(line.wire(), result);
        }).toList();
        return new PeopleApi.RoleIdpPreview(out, People.names(given));
    }

    private List<PeopleApi.RoleIdpMapping> current() {
        return mappings.findAll().stream().filter(m -> m.getRole().known())
                .map(m -> new PeopleApi.RoleIdpMapping(m.getRole().name(), m.getAttrName(), m.getAttrValue()))
                .sorted(Comparator.comparing(PeopleApi.RoleIdpMapping::role)
                        .thenComparing(PeopleApi.RoleIdpMapping::attribute)
                        .thenComparing(PeopleApi.RoleIdpMapping::value))
                .toList();
    }

    private record Line(Role role, String attribute, String value) {
        PeopleApi.RoleIdpMapping wire() {
            return new PeopleApi.RoleIdpMapping(role.name(), attribute, value);
        }
    }

    private static Line line(PeopleApi.RoleIdpMapping m) {
        if (m == null || m.attribute() == null || m.attribute().isBlank() || m.value() == null || m.value().isBlank()) {
            throw People.invalid("a mapping names a role, an attribute and a value");
        }
        Role role = Role.parse(m.role()).orElseThrow(() -> People.invalid("a mapping names an unknown role"));
        String attribute = m.attribute().strip();
        String value = m.value().strip();
        if (attribute.length() > MAX_ATTR_NAME || value.length() > MAX_ATTR_VALUE) {
            throw People.invalid("a mapping's attribute is at most " + MAX_ATTR_NAME + " characters and its value at most "
                    + MAX_ATTR_VALUE);
        }
        return new Line(role, attribute, value);
    }
}
