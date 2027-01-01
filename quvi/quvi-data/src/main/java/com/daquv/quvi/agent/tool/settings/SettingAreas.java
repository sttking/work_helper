package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.config.security.QuviRole;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** 이 배포에서 agent 가 읽고 카드로 바꾸는 설정 영역 — 이름마다 하나. {@link #in} 이 도구 한 쌍이 맡는 것만 남긴다. */
public final class SettingAreas {

    /** Settings 화면의 값 — 영역이 아니라 ReadResources·EditResources 의 본래 응답과 {@code settings} 인자가 다룬다. */
    public static final String SETTINGS = "settings";

    /**
     * 영역으로 서지 않는 권한 설정과 그 까닭 — 영역 이름처럼 부르면 읽기도 이 문장으로 거절한다. 아직 영역이 서지 않은 것은 영역이
     * 서면 여기서 뺀다.
     */
    public static final Map<String, String> PERMISSION_SETTINGS;

    static {
        Map<String, String> p = new LinkedHashMap<>();
        // 화면에 서는 설정이 아니다 — 어느 역할이 2차 인증을 꼭 거치는지는 배포 설정이 정하고, 한 사람의 등록을 푸는 것은 users 영역이다.
        p.put("secondFactor", "Which roles must sign in with a second factor is the deployment's setting, made on its "
                + "server, not on any screen, so it is neither read nor changed here. A person's lost second factor "
                + "is reset with area users, op update, values {\"resetSecondFactor\": true}.");
        PERMISSION_SETTINGS = Collections.unmodifiableMap(p);
    }

    private final List<SettingArea> areas;
    // 다른 쌍이 맡은 영역 — 그 이름으로 부르면 맡은 쌍을 알려 주려고만 든다.
    private final List<SettingArea> elsewhere;
    private final SettingBundle bundle;

    public SettingAreas(List<SettingArea> areas) {
        this(areas, List.of(), null);
    }

    private SettingAreas(List<SettingArea> areas, List<SettingArea> elsewhere, SettingBundle bundle) {
        this.areas = List.copyOf(areas);
        this.elsewhere = List.copyOf(elsewhere);
        this.bundle = bundle;
    }

    /** 그 쌍이 맡는 영역만 — 나머지는 이름이 불릴 때 맡은 쌍을 알려 주는 데만 쓴다. */
    public SettingAreas in(SettingBundle bundle) {
        List<SettingArea> all = new ArrayList<>(areas);
        all.addAll(elsewhere);
        return new SettingAreas(all.stream().filter(a -> a.bundle() == bundle).toList(),
                all.stream().filter(a -> a.bundle() != bundle).toList(), bundle);
    }

    /** 이 목록이 맡지 않는 이름에 하는 말 — 다른 쌍이 맡은 켜진 영역이면 그 쌍을, 아니면 맡는 이름을 든다. */
    public String unknown(String name) {
        Optional<SettingArea> other = elsewhere.stream()
                .filter(a -> (a.name().equals(name) || a.formerNames().contains(name)) && a.enabled()).findFirst();
        if (other.isPresent()) {
            SettingBundle owner = other.get().bundle();
            return "Area `" + name + "` is the " + other.get().screen() + ", read with " + owner.read().wire()
                    + " and changed with " + owner.edit().wire() + "; nothing was done here.";
        }
        return "No setting area `" + name + "` is on in this deployment. Areas: " + names();
    }

    public static SettingAreas none() {
        return new SettingAreas(List.of());
    }

    /** 켜진 영역만 — 꺼진 기능의 영역은 이름도 서지 않는다. */
    public Optional<SettingArea> find(String name) {
        return areas.stream().filter(a -> (a.name().equals(name) || a.formerNames().contains(name)) && a.enabled()).findFirst();
    }

    /** 켜진 영역 모두. */
    public List<SettingArea> enabled() {
        return areas.stream().filter(SettingArea::enabled).toList();
    }

    /** 이 사람이 읽는 켜진 영역. */
    public List<SettingArea> readableBy(Set<QuviRole> roles) {
        List<SettingArea> out = new ArrayList<>();
        for (SettingArea a : areas) {
            if (a.enabled() && roles.stream().anyMatch(a.readers()::contains)) {
                out.add(a);
            }
        }
        return out;
    }

    /** 켜진 영역 이름 — 모르는 이름을 거절할 때 맞는 값으로 싣는다. */
    public List<String> names() {
        List<String> out = new ArrayList<>();
        if (bundle == null || bundle.holdsSettingsScreen()) {
            out.add(SETTINGS);
        }
        areas.stream().filter(SettingArea::enabled).forEach(a -> out.add(a.name()));
        return out;
    }
}
