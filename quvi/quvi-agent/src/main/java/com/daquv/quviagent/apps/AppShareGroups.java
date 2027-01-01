package com.daquv.quviagent.apps;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Group 지정 공유(GROUPS)의 Group — 앱·Group 마다 한 줄, 목록은 고른 순서다. 쓰기는 앱 줄을 잠근 트랜잭션 안에서 부른다. */
@Component
class AppShareGroups {

    private final QuringAppShareGroupRepository repository;

    AppShareGroups(QuringAppShareGroupRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    List<Long> read(String appId) {
        return repository.findGroupIds(appId);
    }

    /** 여러 앱을 한 번에 — 없는 앱은 빈 목록이다. */
    @Transactional(readOnly = true)
    Map<String, List<Long>> readAll(List<String> appIds) {
        if (appIds.isEmpty()) {
            return Map.of();
        }
        Map<String, List<QuringAppShareGroup>> byApp = new LinkedHashMap<>();
        repository.findByAppIds(appIds).forEach(g -> byApp.computeIfAbsent(g.getAppId(), k -> new ArrayList<>()).add(g));
        Map<String, List<Long>> out = new LinkedHashMap<>();
        for (String id : appIds) {
            out.put(id, byApp.getOrDefault(id, List.of()).stream()
                    .sorted(Comparator.comparingInt(QuringAppShareGroup::getSortOrder)
                            .thenComparing(QuringAppShareGroup::getGroupId))
                    .map(QuringAppShareGroup::getGroupId).toList());
        }
        return out;
    }

    /** Group 목록을 {@code groupIds} 로 바꾼다. */
    @Transactional
    void write(String appId, List<Long> groupIds) {
        repository.deleteByAppId(appId);
        int order = 0;
        for (Long groupId : new LinkedHashSet<>(groupIds)) {
            repository.saveAndFlush(new QuringAppShareGroup(appId, groupId, order++));
        }
    }

    @Transactional
    void clear(String appId) {
        repository.deleteByAppId(appId);
    }

    @Transactional(readOnly = true)
    List<String> appsSharedWith(Long groupId) {
        return repository.findAppIdsByGroupId(groupId);
    }

    @Transactional
    void remove(String appId, Long groupId) {
        repository.delete(appId, groupId);
    }
}
