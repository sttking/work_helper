package com.daquv.quviagent.apps;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 앱 목록에 서는 마켓에서 고른 앱 — 목록과 사람의 자국 읽기가 같은 판정을 쓴다. 고른 앱의 이름표는 그 사람이 실은 revision 의
 * manifest 다.
 */
@Component
class AppPicks {

    record Listed(PickedApps.Picked pick, AppManifest manifest) {
    }

    private final ObjectProvider<PickedApps> picked;
    private final AppManifests manifests;

    AppPicks(ObjectProvider<PickedApps> picked, AppManifests manifests) {
        this.picked = picked;
        this.manifests = manifests;
    }

    /**
     * 조직 앱과 주소가 겹친 것은 조직 앱이 서고(고를 때 겹침을 거절하지만 그 뒤에 생긴 조직 앱), 번들을 읽지 못한 것은 서지 않는다
     * (열어도 그릴 것이 없다).
     *
     * @param takenIds 이미 목록에 선 앱의 id — 대소문자를 가리지 않는다
     */
    List<Listed> shownTo(String userId, List<String> takenIds) {
        PickedApps market = picked.getIfAvailable();
        if (market == null) {
            return List.of();
        }
        Set<String> taken = new HashSet<>();
        takenIds.forEach(id -> taken.add(id.toLowerCase(Locale.ROOT)));
        List<Listed> out = new ArrayList<>();
        for (PickedApps.Picked p : market.of(userId)) {
            if (taken.add(p.alias().toLowerCase(Locale.ROOT))) {
                manifest(p).ifPresent(m -> out.add(new Listed(p, m)));
            }
        }
        return out;
    }

    private Optional<AppManifest> manifest(PickedApps.Picked p) {
        try {
            return manifests.of(p.bundleHash());
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }
}
