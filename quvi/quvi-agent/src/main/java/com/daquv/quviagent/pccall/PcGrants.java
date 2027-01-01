package com.daquv.quviagent.pccall;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.daquv.quviagent.settings.PcThing;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 기록에 적는 PC 허용의 id(PCF-C6) — 앱이 보낸 글 가운데 id 의 꼴인 것만 적는다. 다른 글은 자리의 이름일 수 있다. */
final class PcGrants {

    private static final Pattern ID = Pattern.compile("(?:g|" + Arrays.stream(PcThing.values()).map(PcThing::getId)
            .collect(Collectors.joining("|")) + ")-[A-Za-z0-9]{12}");
    // 찾은 답에서 파일이 드는 두 칸 — 이름을 말하는 것과 말하지 않는 것(PCF-I6).
    private static final List<String> LISTS = List.of("files", "withheld");
    // 기록의 칸은 64자다.
    private static final int TOLD = 2;

    private PcGrants() {
    }

    static boolean isId(String id) {
        return id != null && ID.matcher(id).matches();
    }

    /** 이 답의 파일들을 내준 허용의 id. */
    static Set<String> used(JsonNode said) {
        Set<String> ids = new LinkedHashSet<>();
        ids.add(said.path("grant").asText(""));
        for (String list : LISTS) {
            said.path(list).forEach(file -> ids.add(file.path("grant").asText("")));
        }
        ids.removeIf(id -> !isId(id));
        return ids;
    }

    /** 이 답이 말하는 허용의 id 전부 — 파일이 없는 자리도 든다. */
    static Set<String> known(JsonNode said) {
        Set<String> ids = used(said);
        said.path("places").forEach(place -> ids.add(place.path("id").asText("")));
        said.path("granted").forEach(grant -> ids.add(grant.path("id").asText("")));
        ids.removeIf(id -> !isId(id));
        return ids;
    }

    /**
     * 찾은 것에서 {@code ended} 의 자리와 그 안의 파일을 뺀다. 파일이 어느 허용의 것인지 말하지 않으면 자리의 경로로 가른다 — 남은 자리의 안에도 있으면
     * 둔다. 이름을 말하지 않는 파일은 가를 수 없어 모두 뺀다.
     */
    static JsonNode without(JsonNode said, Set<String> ended) {
        ObjectNode left = said.deepCopy();
        List<String> closed = new ArrayList<>();
        List<String> open = new ArrayList<>();
        said.path("places").forEach(p -> (ended.contains(p.path("id").asText("")) ? closed : open).add(p.path("path").asText("")));
        dropIf(left.path("files"), f -> f.path("grant").isMissingNode() && in(closed, f) && !in(open, f));
        dropIf(left.path("withheld"), f -> f.path("grant").isMissingNode());
        for (String list : LISTS) {
            drop(left.path(list), "grant", ended);
        }
        drop(left.path("places"), "id", ended);
        return left;
    }

    private static void drop(JsonNode list, String field, Set<String> ended) {
        dropIf(list, item -> ended.contains(item.path(field).asText("")));
    }

    // Windows 의 경로는 대소문자를 가리지 않는다.
    private static boolean in(List<String> places, JsonNode file) {
        String path = file.path("path").asText("").toLowerCase(Locale.ROOT);
        return places.stream().map(p -> p.toLowerCase(Locale.ROOT)).anyMatch(p -> path.equals(p)
                || path.startsWith(p.endsWith("\\") ? p : p + "\\"));
    }

    private static void dropIf(JsonNode list, Predicate<JsonNode> gone) {
        for (Iterator<JsonNode> it = list.isArray() ? list.iterator() : Collections.emptyIterator(); it.hasNext();) {
            if (gone.test(it.next())) {
                it.remove();
            }
        }
    }

    /** 이 답이 어느 허용으로 한 일인가 — 기록에 덧붙일 글, 없으면 빈 글. */
    static String ranBy(JsonNode said) {
        if (said == null) {
            return "";
        }
        Set<String> ids = new LinkedHashSet<>(used(said));
        said.path("granted").forEach(grant -> ids.add(grant.path("id").asText("")));
        return named(ids);
    }

    /** 기록의 code 뒤에 붙일 허용의 id 들 — id 의 꼴인 것이 없으면 빈 글. */
    static String named(Collection<String> ids) {
        List<String> known = ids.stream().filter(PcGrants::isId).toList();
        return known.isEmpty() ? "" : ":" + String.join(".", known.subList(0, Math.min(TOLD, known.size())))
                + (known.size() > TOLD ? ".more" : "");
    }
}
