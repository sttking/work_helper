package com.daquv.quviagent.permission;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 모든 부품이 선언한 권한 — 정적 선언은 시작할 때 한 번 모으고 같은 이름(옛 이름 포함)을 두 번 선언하면 서지 않는다. 등록된 MCP Server 의 scope 는
 * 읽을 때마다 지금의 것을 더한다({@link LivePermissions}) — 이름은 그 서버의 등록 이름으로 시작해 정적 선언과 겹치지 않는다.
 */
@Component
public class PermissionCatalog {

    private final Map<String, Permission> byName;
    private final List<LivePermissions> live;
    private final Map<String, Permission> byFormerName;

    @Autowired
    PermissionCatalog(Collection<PermissionSource> sources, ObjectProvider<LivePermissions> live) {
        this(sources, live.orderedStream().toList());
    }

    PermissionCatalog(Collection<PermissionSource> sources, List<LivePermissions> live) {
        this.live = List.copyOf(live);
        Map<String, Permission> out = new LinkedHashMap<>();
        sources.stream().flatMap(source -> source.declared().stream())
                .sorted(Comparator.comparing(Permission::name))
                .forEach(p -> {
                    if (out.putIfAbsent(p.name(), p) != null) {
                        throw new IllegalStateException("permission declared twice: " + p.name());
                    }
                });
        Map<String, Permission> former = new LinkedHashMap<>();
        out.values().forEach(p -> p.formerNames().forEach(name -> {
            if (out.containsKey(name) || former.putIfAbsent(name, p) != null) {
                throw new IllegalStateException("permission declared twice: " + name);
            }
        }));
        this.byName = Map.copyOf(out);
        this.byFormerName = Map.copyOf(former);
    }

    public static PermissionCatalog of(PermissionSource... sources) {
        return new PermissionCatalog(List.of(sources), List.<LivePermissions>of());
    }

    /** 이름 순. */
    public List<Permission> all() {
        return Stream.concat(byName.values().stream(), live.stream().flatMap(l -> l.declared().stream()))
                .sorted(Comparator.comparing(Permission::name)).toList();
    }

    /** 옛 이름이면 지금의 권한이다 — 이름은 {@link Permission#name()} 으로 읽는다. */
    public Optional<Permission> find(String name) {
        if (name == null) {
            return Optional.empty();
        }
        Permission declared = byName.get(name);
        if (declared == null) {
            declared = byFormerName.get(name);
        }
        if (declared != null) {
            return Optional.of(declared);
        }
        return live.stream().map(l -> l.find(name)).flatMap(Optional::stream).findFirst();
    }

    /** 부품이 시작할 때 선언한 권한의 첫 마디인가 — 등록 이름이 그 부품을 가리지 못하게 한다. */
    public boolean declaresComponent(String component) {
        return byName.values().stream().anyMatch(p -> p.component().equals(component));
    }

    /** @throws IllegalArgumentException 선언되지 않은 이름 — 코드가 틀렸다 */
    Permission require(String name) {
        return find(name).orElseThrow(() -> new IllegalArgumentException("undeclared permission: " + name));
    }
}
