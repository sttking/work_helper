package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ChipUsageReference;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — `ChipUsageAnalyzer` 의 LLM 산출물 dataset 참조 추출 contract.
 *          CanvasRenderer 가 빌드하는 iframe template 안에서 어떤 chip
 *          (`dataset_0..N`) 이 *실제로 사용되는지* 판정하는 유일한 신호. 잘못 잡으면:
 *            - 미사용 dataset 까지 lazy fetch endpoint 호출 → BQ 비용 발생 (lazy-fetch 계약 위반)
 *            - 사용 중인 dataset 을 누락 → iframe 안 chart 가 빈 데이터로 깨짐
 *          잠그는 invariant:
 *            (1) fetch URL 외에도 `dataset_N` 식별자 *어디서든* 매치 (함수 인자, 비구조화,
 *                store 접근, template literal). LLM 산출 패턴이 다양해서 fetch override
 *                regex 한 곳에 의존하면 위양성/위음성 발생
 *            (2) word boundary — `mydataset_3` / `Dataset 3` (자연어) 매치 안 함
 *            (3) multi-digit 정확 매치 — `dataset_30` 과 `dataset_3` 구분
 *            (4) dedup — 같은 index 가 여러 번 등장해도 set 으로 집계 (`countReferences` 는
 *                별도 — occurrence 카운트)
 *            (5) Serialized VFS JSON (`{"data/x.js":"..","ui/y.js":".."}`) 전체 텍스트에
 *                직접 동작 — caller 가 deserialize 안 해도 됨
 *            (6) `findReferences` 는 file 경로 + 1-based line + snippet 까지 반환 — admin
 *                debug UI 의 "chip 어디서 쓰이나" view 의 source
 *
 * Rule: CR-C5
 */
public class ChipUsageAnalyzerTest {

    @Test
    public void extractUsedIndices_returnsEmpty_whenNullOrBlank() {
        assertThat(ChipUsageAnalyzer.extractUsedIndices(null)).isEmpty();
        assertThat(ChipUsageAnalyzer.extractUsedIndices("")).isEmpty();
    }

    @Test
    public void extractUsedIndices_findsSingleReference() {
        String src = "const r = await fetch('/api/datasets/dataset_3');";
        assertThat(ChipUsageAnalyzer.extractUsedIndices(src)).containsExactly(3);
    }

    @Test
    public void extractUsedIndices_dedupesRepeatedReferences() {
        String src = "fetch('/api/datasets/dataset_2'); fetch('/api/datasets/dataset_2');";
        assertThat(ChipUsageAnalyzer.extractUsedIndices(src)).containsExactly(2);
    }

    @Test
    public void extractUsedIndices_handlesMultipleIndices() {
        String src = "/api/datasets/dataset_0 /api/datasets/dataset_5 /api/datasets/dataset_1";
        assertThat(ChipUsageAnalyzer.extractUsedIndices(src))
                .containsExactly(0, 5, 1);
    }

    @Test
    public void extractUsedIndices_supportsMultiDigit() {
        String src = "/api/datasets/dataset_30 /api/datasets/dataset_3";
        assertThat(ChipUsageAnalyzer.extractUsedIndices(src))
                .containsExactlyInAnyOrder(30, 3);
    }

    @Test
    public void extractUsedIndices_acceptsAnyTrailingChar() {
        // fetch override regex 는 path 가 정확히 끝나야 매치하지만, analyzer 는 query
        // string / quote / 공백 어떤 trailing 도 허용 — LLM 코드가 URL 을 어떻게 조립하든
        // 안전하게 catch.
        String src = "url1='/api/datasets/dataset_4?page=0';"
                + "url2='/api/datasets/dataset_4/rows';";
        assertThat(ChipUsageAnalyzer.extractUsedIndices(src)).containsExactly(4);
    }

    @Test
    public void extractUsedIndices_matchesIdentifierAnywhere() {
        // dataset_N 식별자는 system prompt 가 expose key 로 강제하므로 어디에 등장하든
        // 그 idx 가 사용된다는 신호로 본다 — 비구조화, store 접근, 함수 인자 모두.
        String src = "const dataset_3 = store.dataset_3; var x = 'dataset_99';";
        assertThat(ChipUsageAnalyzer.extractUsedIndices(src))
                .containsExactlyInAnyOrder(3, 99);
    }

    @Test
    public void extractUsedIndices_findsTemplateLiteralFetchPattern() {
        // 실제 LLM 산출 패턴: fetch URL 은 동적 조립, 식별자는 함수 인자 literal 로 등장.
        String src = "async function getDataset(id){ return fetch(`/api/datasets/${id}`); }\n"
                + "const [dataset_0, dataset_1] = await Promise.all([\n"
                + "  getDataset('dataset_0'),\n"
                + "  getDataset('dataset_1')\n"
                + "]);";
        assertThat(ChipUsageAnalyzer.extractUsedIndices(src))
                .containsExactlyInAnyOrder(0, 1);
    }

    @Test
    public void extractUsedIndices_doesNotMatchSubstrings() {
        // 단어 경계 — 다른 식별자에 substring 으로 포함되거나 자연어 표기는 매치 안 됨.
        String src = "var mydataset_3 = 1; // Dataset 3 means the third one";
        assertThat(ChipUsageAnalyzer.extractUsedIndices(src)).isEmpty();
    }

    @Test
    public void countReferences_countsEveryOccurrence() {
        String src = "/api/datasets/dataset_2 /api/datasets/dataset_2 /api/datasets/dataset_2";
        assertThat(ChipUsageAnalyzer.countReferences(src, 2)).isEqualTo(3);
        assertThat(ChipUsageAnalyzer.countReferences(src, 5)).isZero();
    }

    @Test
    public void skipsIndicesBeyondIntRange() {
        // #2944: dataset_99999999999 가 든 template 에서 chip 삭제 미리보기가 NumberFormatException 으로 500
        String src = "const a = dataset_99999999999; const b = dataset_2;";
        assertThat(ChipUsageAnalyzer.countReferences(src, 2)).isEqualTo(1);
        assertThat(ChipUsageAnalyzer.extractUsedIndices(src)).containsExactly(2);
    }

    @Test
    public void worksOverSerializedVfsJson() {
        // CanvasVirtualFs 의 serialized 결과 (templateSource) 가 그대로 들어와도 동작.
        String src = "{\"data/engine.js\":\"await fetch('/api/datasets/dataset_0');\","
                + "\"ui/render.js\":\"fetch('/api/datasets/dataset_1')\"}";
        assertThat(ChipUsageAnalyzer.extractUsedIndices(src)).containsExactly(0, 1);
    }

    @Test
    public void findReferences_returnsFileLineSnippet() {
        String engineJs = "const dataset_0 = await getDataset('dataset_0');\n"
                + "const x = dataset_1;\n";
        String renderJs = "const { dataset_0 } = store;\n"
                + "dataset_0.data.forEach(d => {});\n";
        String src = "{\"data/engine.js\":" + jsonEscape(engineJs)
                + ",\"ui/render.js\":" + jsonEscape(renderJs) + "}";

        List<ChipUsageReference> refs = ChipUsageAnalyzer.findReferences(src, 0);
        assertThat(refs).hasSize(3);
        assertThat(refs.get(0).file()).isEqualTo("data/engine.js");
        assertThat(refs.get(0).line()).isEqualTo(1);
        assertThat(refs.get(0).snippet()).contains("dataset_0");
        // ui/render.js 에서 두 라인
        assertThat(refs.get(1).file()).isEqualTo("ui/render.js");
        assertThat(refs.get(1).line()).isEqualTo(1);
        assertThat(refs.get(2).file()).isEqualTo("ui/render.js");
        assertThat(refs.get(2).line()).isEqualTo(2);
    }

    @Test
    public void findReferences_emptyForUnusedIndex() {
        String src = "{\"data/engine.js\":\"getDataset('dataset_0')\"}";
        assertThat(ChipUsageAnalyzer.findReferences(src, 5)).isEmpty();
    }

    @Test
    public void findReferences_handlesEmptyOrNull() {
        assertThat(ChipUsageAnalyzer.findReferences(null, 0)).isEmpty();
        assertThat(ChipUsageAnalyzer.findReferences("", 0)).isEmpty();
    }

    private static String jsonEscape(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        sb.append("\"");
        return sb.toString();
    }
}
