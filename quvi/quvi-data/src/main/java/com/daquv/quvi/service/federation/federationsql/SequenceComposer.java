package com.daquv.quvi.service.federation.federationsql;

import com.daquv.quvi.service.federation.AssemblyFunctions;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService.ItemIndexEntry;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService.ItemMeta;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 대화 turn 이 추출·적재·조립으로 낸 답을 혼자 다시 돌 수 있는 한 문장으로 쓴다 — 조립이 읽은 적재 표마다 그것을 만든 추출을
 * 같은 이름의 CTE 로 앞에 둔다. 조립 문장은 한 글자도 고치지 않는다.
 *
 * <p>적재가 두 소스 이상에서 왔으면 그 문장은 Gold 가 소스를 걸칠 때 쓰는 꼴과 같아, 실행 코어가 다시 조각으로 나눠 조각마다
 * 자기 소스에서 돌린다. 적재가 모두 한 소스에서 왔으면 조립 SQL 이 분포 함수를 부를 때만 그렇게 나뉘고, 아니면 조립 SQL 까지
 * 통째로 그 소스에서 돈다. 나눌지는 문장 꼴로만 정해진다 — 조각 이름·적재 이름은 판정에 들지 않는다. 적재 이름은 semantic table
 * 이름공간을 피해 만들어지므로 조각 이름이 semantic table 과 겹치지 않는다.
 *
 * <p>함정: 앞 추출의 결과 행을 보고 다음 추출에 값을 적어 넣은 순서는 여기서 알아보지 못한다 — 다시 돌리면 앞 추출은 새 데이터를
 * 읽는데 뒤 추출에 적힌 값은 그대로다.
 */
@Component
@RequiredArgsConstructor
public class SequenceComposer {

    private static final String READS_FIT = "이 답은 fit 함수(LOGISTIC_FIT·LINEAR_FIT·COX_FIT·KMEANS_FIT)가 계산한 표를"
            + " 읽습니다. 그 계산은 SQL 한 문장으로 다시 돌릴 수 없습니다.";

    private final Nl2sqlResultStorageService resultStorage;
    private final FederationQueryExecutor federation;

    /**
     * @return 그 항목이 적재 표를 읽는 조립이 아니면 empty — 이미 혼자 도는 문장이다
     * @throws IllegalArgumentException 조립인데 한 문장으로 쓸 수 없을 때. 메시지가 곧 작성자에게 가는 사유다
     */
    public Optional<String> compose(String workflowId, int index, String userId) {
        List<ItemIndexEntry> items = resultStorage.readItemIndex(workflowId);
        ItemIndexEntry target = items.stream().filter(e -> e.i() == index).findFirst().orElse(null);
        if (target == null || !target.successfulDataSql() || !target.dependent()) {
            return Optional.empty();
        }
        String assembly = strip(resultStorage.readCanonicalSql(workflowId, index));
        if (assembly == null) {
            throw new IllegalArgumentException("이 답의 조립 SQL 이 남아 있지 않습니다.");
        }
        if (AssemblyFunctions.mentions(assembly)) {
            throw new IllegalArgumentException(READS_FIT);
        }
        Set<String> refs = federation.analyzeAssembly(userId, assembly).references();
        if (refs.isEmpty()) {
            throw new IllegalArgumentException("이 답의 조립 SQL 이 읽는 표를 알아내지 못했습니다.");
        }
        List<String> ctes = new ArrayList<>();
        for (String ref : refs) {
            ItemIndexEntry extraction = extractionOf(items, ref, index);
            if (extraction == null) {
                // fit 표는 앞 항목의 조립이 계산해 실은 것이라 추출이 없다 — "추출 없음"으로 두면 소스를 나눠 다시 시도하게 된다.
                if (AssemblyFunctions.computedName(ref)) {
                    throw new IllegalArgumentException(READS_FIT);
                }
                throw new IllegalArgumentException("조립 SQL 이 읽는 '" + ref + "' 를 적재한 추출을 이 답에서 찾지 못했습니다.");
            }
            ItemMeta meta = resultStorage.readItemMeta(workflowId, extraction.i());
            if (extraction.documentIndex()) {
                throw new IllegalArgumentException("'" + ref + "' 는 고객 DB 가 아니라 Document Index 에서 왔습니다."
                        + " 그 표는 다시 읽어 올 곳이 없습니다.");
            }
            // 첨부 표시는 첨부가 SQL 에이전트에 들어가던 때의 turn 에만 남아 있다 — 그 출처는 이제 없으니 이름하지 않는다.
            if (meta != null && meta.attachment()) {
                throw new IllegalArgumentException("'" + ref + "' 는 고객 DB 에서 온 표가 아니라 다시 읽어 올 곳이 없습니다.");
            }
            String body = strip(resultStorage.readCanonicalSql(workflowId, extraction.i()));
            if (body == null) {
                throw new IllegalArgumentException("'" + ref + "' 를 적재한 추출 SQL 이 남아 있지 않습니다.");
            }
            ctes.add(extraction.loadName() + " AS (\n" + body + "\n)");
        }
        return Optional.of(prepend(ctes, assembly));
    }

    // 같은 이름이 둘이면 앞의 것은 거부돼 걷힌 적재다 — 적재 이름은 걷힌 뒤에만 다시 쓰인다.
    // Document Index 추출도 찾아야 한다 — 놓치면 그 거부가 "추출 없음"으로 나간다.
    private static ItemIndexEntry extractionOf(List<ItemIndexEntry> items, String ref, int before) {
        ItemIndexEntry found = null;
        for (ItemIndexEntry e : items) {
            if (e.i() < before && e.ok() && !e.dependent() && e.loadName() != null
                    && e.loadName().equalsIgnoreCase(ref)) {
                found = e;
            }
        }
        return found;
    }

    private static String prepend(List<String> ctes, String assembly) {
        String head = String.join(",\n", ctes);
        if (assembly.regionMatches(true, 0, "with", 0, 4)
                && (assembly.length() == 4 || !Character.isLetterOrDigit(assembly.charAt(4)))) {
            String rest = assembly.substring(4).stripLeading();
            if (rest.toLowerCase(Locale.ROOT).startsWith("recursive")) {
                throw new IllegalArgumentException("WITH RECURSIVE 로 쓴 조립 SQL 은 한 문장으로 쓸 수 없습니다.");
            }
            return "WITH " + head + ",\n" + rest;
        }
        return "WITH " + head + "\n" + assembly;
    }

    private static String strip(String sql) {
        if (sql == null) {
            return null;
        }
        String s = sql.strip();
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).strip();
        }
        return s.isEmpty() ? null : s;
    }
}
