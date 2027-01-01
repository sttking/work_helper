package com.daquv.quviagent.apps;

import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.daquv.quviagent.identity.PersonKey;

import lombok.extern.slf4j.Slf4j;

/**
 * 앱이 빈 대화의 시작 질문에 보태는 문장 — 그 사람의 앱 칸에 올라와 있는 앱({@link AppStore#visibleTo})의 {@code starters} 를 앱
 * id 순으로 잇는다. 다른 사람에게만 보이는 앱의 것은 싣지 않는다.
 *
 * <p>읽기는 실패하지 않는다: 읽지 못한 앱은 문장 없이 건너뛰고 나머지는 그대로 낸다.
 */
@Slf4j
@Service
public class AppStarters {

    private final AppStore store;
    private final AppManifests manifests;
    private final ObjectProvider<PickedApps> picked;

    AppStarters(AppStore store, AppManifests manifests, ObjectProvider<PickedApps> picked) {
        this.store = store;
        this.manifests = manifests;
        this.picked = picked;
    }

    public List<String> forPerson(PersonKey person) {
        List<String> out = new ArrayList<>();
        try {
            for (AppStore.View app : store.visibleTo(person)) {
                out.addAll(startersOf(app.id(), app.bundleHash()));
            }
            // 마켓에서 고른 앱도 그 사람의 앱 칸에 서므로 같이 보탠다 — 고르지 않은 사람에게는 오지 않는다.
            PickedApps market = picked.getIfAvailable();
            if (market != null) {
                for (PickedApps.Picked p : market.of(person.userId())) {
                    out.addAll(startersOf(p.alias(), p.bundleHash()));
                }
            }
        } catch (RuntimeException e) {
            log.warn("[StarterQuestion] 앱 목록을 못 읽어 앱의 문장 없이 낸다: {}", e.toString());
            return List.of();
        }
        return out;
    }

    private List<String> startersOf(String id, String bundleHash) {
        try {
            return manifests.of(bundleHash).map(AppManifest::starters).orElse(List.of());
        } catch (RuntimeException e) {
            log.warn("[StarterQuestion] 앱의 문장을 못 읽어 건너뛴다: app={} {}", id, e.toString());
            return List.of();
        }
    }
}
