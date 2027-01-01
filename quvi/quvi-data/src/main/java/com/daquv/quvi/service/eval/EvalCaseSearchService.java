package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.EvalCaseListResponse;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.dto.eval.EvalCaseSearch;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 어느 Eval Case 가 검색·좁히기({@link EvalCaseSearch})에 드는지 — 화면 목록·navigator·거른 파일 내보내기가 같은 답을 받는 한 곳이다.
 * 좁히기를 푸는 데 실패하면 예외로 올린다: 덜 좁힌 목록을 맞는 것처럼 내지 않는다.
 */
@Service
@RequiredArgsConstructor
public class EvalCaseSearchService {

    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+");
    private static final int MAX_EXPANDED_NUMBERS = 100_000;
    // 검색어 안의 번호 조건 — `#12`, `#12-30`, `#5,7,12-30`. 낱말 맨 앞의 `#` 만 (C#3 은 글자다).
    private static final Pattern NUMBER_SPEC = Pattern.compile("(?<!\\S)#\\d+(?:\\s*[-,]\\s*\\d+)*");

    private final EvalCaseClassificationService classificationService;
    private final EvalCaseImpactService impactService;
    private final EvalRunComparisonService comparisonService;

    /** {@code list} 의 Eval Case 를 거른 사본. 목록의 나머지 값(version·전역 채점 설정 등)은 그대로다. */
    public EvalCaseListResponse search(EvalCaseListResponse list, EvalCaseSearch search) {
        List<EvalCaseItem> items = list.getTests() == null ? List.of() : list.getTests();
        Set<Integer> scopeIds = resolveScope(list.getUniverseId(), list.getVersionId(), search, items);
        return new EvalCaseListResponse(list.getUniverseId(), applyFilters(items, search, scopeIds),
                list.getGlobalEvalSettings(), list.getVersionId(), list.isWritable());
    }

    /** 조건이 좁히지 않으면 null(거르지 않음). 좁혔는데 드는 것이 없으면 빈 집합이다. */
    Set<Integer> resolveScope(Long universeId, Long versionId, EvalCaseSearch search, List<EvalCaseItem> items) {
        if (!search.narrows()) return null;
        Set<Integer> ids = new LinkedHashSet<>();
        items.forEach(it -> { if (it.getId() != null) ids.add(it.getId()); });
        if (!search.groups().isEmpty()) {
            Map<Integer, String> keyOf = classificationService.classify(universeId, versionId, search.axis())
                    .getEvalCaseIdToGroupKey();
            Set<String> wanted = new HashSet<>(search.groups());
            ids.removeIf(id -> keyOf == null || !wanted.contains(keyOf.get(id)));
        }
        if (search.changed() && !ids.isEmpty()) {
            ids.retainAll(evalCaseIds(impactService.reachOfBranchChange(versionId)));
        }
        if (search.hasColumn() && !ids.isEmpty()) {
            ids.retainAll(evalCaseIds(impactService.reachOfColumn(versionId, search.table(), search.column())));
        }
        if (search.hasRun() && !ids.isEmpty()) {
            // 고른 run 이 낸 Eval Case — 이 version 에서 본 id 로 짝지어 받는다.
            ids.retainAll(runCaseIds(comparisonService.compareCases(search.run(), null, null, versionId)));
        }
        return ids;
    }

    private static Set<Integer> runCaseIds(EvalRunCaseComparisonDto runCases) {
        Set<Integer> ids = new HashSet<>();
        if (runCases == null || runCases.getRows() == null) return ids;
        for (EvalRunCaseComparisonDto.Row row : runCases.getRows()) {
            // 기준 run 에만 결과가 있는 짝(now 없음)도 행으로 온다 — 그 Eval Case 는 고른 run 이 낸 것이 아니다.
            if (row.getNow() != null && row.getViewEvalCaseId() != null) ids.add(row.getViewEvalCaseId());
        }
        return ids;
    }

    private static Set<Integer> evalCaseIds(EvalCaseImpactService.Reach reach) {
        return reach == null || reach.evalCaseIds() == null ? Set.of() : new HashSet<>(reach.evalCaseIds());
    }

    private static List<EvalCaseItem> applyFilters(List<EvalCaseItem> items, EvalCaseSearch search, Set<Integer> scopeIds) {
        Set<Integer> numberFilter = parseNumbers(search.numbers());
        String rawQuery = search.q() == null ? "" : search.q();
        Matcher numberSpecs = NUMBER_SPEC.matcher(rawQuery);
        // #번호를 모아 한 번에 풀어야 총량 상한이 검색어 전체에 걸린다 — # 마다 따로 풀면 # 개수만큼 커진다.
        StringJoiner typedSpecs = new StringJoiner(",");
        while (numberSpecs.find()) {
            typedSpecs.add(numberSpecs.group().substring(1));
        }
        boolean hasTypedNumbers = typedSpecs.length() > 0;
        Set<Integer> typedNumbers = parseNumbers(typedSpecs.toString());
        List<String> tokens = searchTokens(numberSpecs.replaceAll(" "));
        boolean needleEmpty = tokens.isEmpty();
        if (numberFilter.isEmpty() && !hasTypedNumbers && needleEmpty && scopeIds == null) {
            return items;
        }
        String searchIn = search.searchIn();
        String mode = (searchIn == null || searchIn.isBlank()) ? "question" : searchIn.trim().toLowerCase(Locale.ROOT);
        // "번호" 필터(evalCaseIds·검색어의 #번호)는 사용자가 화면에서 보는 display_no 로만 맞춘다 — DB id 까지 받으면 15번이라 친
        // 사람에게 id 가 15 인 다른 케이스가 섞인다. 좁히기(scopeIds)는 DB id 공간이다.
        return items.stream()
                .filter(it -> scopeIds == null || (it.getId() != null && scopeIds.contains(it.getId())))
                .filter(it -> numberFilter.isEmpty() || hasNumber(it, numberFilter))
                .filter(it -> !hasTypedNumbers || hasNumber(it, typedNumbers))
                .filter(it -> needleEmpty || matchesTokens(it, tokens, mode))
                .collect(Collectors.toList());
    }

    private static boolean hasNumber(EvalCaseItem item, Set<Integer> numbers) {
        return item.getDisplayNo() != null && numbers.contains(item.getDisplayNo());
    }

    private static boolean matchesTokens(EvalCaseItem item, List<String> tokens, String mode) {
        String question = foldForSearch(item.getInputQuestion());
        String sql = foldForSearch(item.getGoldSql());
        switch (mode) {
            case "question": return containsAll(question, tokens);
            case "sql": return containsAll(sql, tokens);
            default: return containsAll(question, tokens) || containsAll(sql, tokens);
        }
    }

    // 검색어는 공백으로 쪼갠 토큰이 전부 들어 있으면 통과(AND) — 단어 순서·공백 개수에 기대지 않는다.
    private static List<String> searchTokens(String q) {
        String folded = foldForSearch(q);
        return folded.isEmpty() ? Collections.emptyList() : List.of(folded.split(" "));
    }

    // NFC·소문자·연속 공백(줄바꿈·들여쓰기 포함) 한 칸 — SQL 은 저장된 공백이 제각각이다.
    private static String foldForSearch(String text) {
        if (text == null) return "";
        return WHITESPACE_RUN.matcher(Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT))
                .replaceAll(" ").trim();
    }

    private static boolean containsAll(String text, List<String> tokens) {
        for (String token : tokens) {
            if (!text.contains(token)) return false;
        }
        return true;
    }

    // 사람이 친 번호라 틀린 토큰은 거절하지 않고 건너뛴다 — 호출자가 묶어 보낸 id 를 읽는 EvalCaseFileService#parseEvalCaseIds 와
    // 계약이 다르다. 토큰 수는 호출자 몫이라 상한은 모든 토큰을 펼친 합에 건다(중복도 세어 CPU 도 묶는다); 상한을 넘길 토큰은
    // 통째로 건너뛴다 — 상한보다 넓은 구간 하나(오타 "1-99999999")는 어차피 들어가지 않는다.
    static Set<Integer> parseNumbers(String raw) {
        if (raw == null || raw.isBlank()) return Collections.emptySet();
        Set<Integer> result = new HashSet<>();
        long budget = MAX_EXPANDED_NUMBERS;
        for (String token : raw.split(",")) {
            String t = token.trim();
            if (t.isEmpty()) continue;
            int dash = t.indexOf('-');
            try {
                int from;
                int to;
                if (dash > 0) {
                    from = Integer.parseInt(t.substring(0, dash).trim());
                    to = Integer.parseInt(t.substring(dash + 1).trim());
                    if (from > to) { int tmp = from; from = to; to = tmp; }
                } else {
                    from = to = Integer.parseInt(t);
                }
                long span = (long) to - from + 1;
                if (span > budget) continue;
                budget -= span;
                // long counter: an int one never passes Integer.MAX_VALUE, so a range ending there would loop forever.
                for (long i = from; i <= to; i++) result.add((int) i);
            } catch (NumberFormatException ignored) {
                // skip malformed token
            }
        }
        return result;
    }
}
