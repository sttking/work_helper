package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — `SemanticIdentityHelper` 의 entity/map 식별자 해석 + name resolution
 *          contract. SL graph 의 어떤 element/model 도 두 식별자 (`name` logical / `column`
 *          또는 `tableName` physical) 를 가지며 일반적으로 *둘 다 같지만 다를 수 있다*. 본
 *          helper 가 이 비대칭을 일관되게 다뤄야 SL diff / merge / rename cascade / agent
 *          retrieval 모두 깨지지 않는다.
 *          잠그는 invariant (35 케이스):
 *            (1) **`forColumn` / `forTable`** — name 우선, blank 면 column / tableName 으로
 *                fallback. 양쪽 blank 면 null (entity 자체가 fallback 캡슐화). null entity 입력 → null.
 *            (2) Map 입력도 동일 정책 (export JSON / 분석 결과 같은 untyped path 지원).
 *            (3) **`columnMatches` / `tableMatches`** — name 또는 column 어느 쪽이라도 매칭
 *                + case-insensitive. SQL 의 case-insensitive convention 직접 적용.
 *            (4) **`resolveNextTableName` / `resolveNextColumnName`** — update DTO 의 새 name
 *                해석:
 *                  - dto.name non-blank → dto.name (rename 의도)
 *                  - dto.name null → current name 유지
 *                  - dto.name blank "" → current tableName / column 으로 fallback (의도 표현
 *                    의 "내가 명시한 빈 값" 처리: name 을 clear 해서 physical 식별자로 회귀)
 *                  - dto.name + dto.tableName 모두 blank 면 dto.tableName fallback (rename
 *                    체인의 끝)
 *            (5) **`indexTables` / `indexColumns`** — name + physical(tableName/column) 두 키
 *                모두 같은 entity 가리키게 등록. name == physical 일 때만 단일 키. 식별자
 *                없는 entity 는 skip (orphan).
 *            (6) **`tablesContainsTable`** — physical (tableName) / logical (name) 둘 다 매칭,
 *                case-insensitive. nulls 안전.
 *          매칭 정책 깨지면 retrieval 누락 / rename cascade 누락 / merge identity 오인.
 */
public class SemanticIdentityHelperTest {

    // ── forColumn(SemanticColumn) ──

    @Test
    public void forColumn_returnsName_whenNamePresent() {
        SemanticColumn el = SemanticColumn.builder()
                .versionId(1L)
                .name("phoneNumber")
                .column("phone_no")
                .visibility(ColumnVisibility.INCLUDED)
                .type("varchar")
                .build();

        assertThat(SemanticIdentityHelper.forColumn(el)).isEqualTo("phoneNumber");
    }

    @Test
    public void forColumn_returnsDerivedName_whenNameBlank() {
        SemanticColumn el = SemanticColumn.builder()
                .versionId(1L)
                .name("")
                .column("phone_no")
                .visibility(ColumnVisibility.INCLUDED)
                .type("varchar")
                .build();

        // entity 가 fallback 을 캡슐화: getName() 이 column 원본을 그대로 반환.
        assertThat(SemanticIdentityHelper.forColumn(el)).isEqualTo("phone_no");
    }

    @Test
    public void forColumn_returnsNull_whenBothBlank() {
        SemanticColumn el = SemanticColumn.builder()
                .versionId(1L)
                .name("")
                .column("  ")
                .visibility(ColumnVisibility.INCLUDED)
                .type("varchar")
                .build();

        assertThat(SemanticIdentityHelper.forColumn(el)).isNull();
    }

    @Test
    public void forColumn_returnsNull_whenEntityNull() {
        assertThat(SemanticIdentityHelper.forColumn((SemanticColumn) null)).isNull();
    }

    // ── forColumn(Map) ──

    @Test
    public void forColumn_map_fallsBackToColumn() {
        Map<String, Object> el = new LinkedHashMap<>();
        el.put("name", "");
        el.put("column", "amount");

        assertThat(SemanticIdentityHelper.forColumn(el)).isEqualTo("amount");
    }

    @Test
    public void forColumn_map_prefersName() {
        Map<String, Object> el = new LinkedHashMap<>();
        el.put("name", "totalAmount");
        el.put("column", "amount");

        assertThat(SemanticIdentityHelper.forColumn(el)).isEqualTo("totalAmount");
    }

    // ── forTable(SemanticTable) ──

    @Test
    public void forTable_returnsName_whenNamePresent() {
        SemanticTable m = SemanticTable.builder()
                .name("Companies")
                .tableName("co_master")
                .build();

        assertThat(SemanticIdentityHelper.forTable(m)).isEqualTo("Companies");
    }

    @Test
    public void forTable_returnsDerivedName_whenNameBlank() {
        SemanticTable m = SemanticTable.builder()
                .name("")
                .tableName("co_master")
                .build();

        // entity 가 fallback 을 캡슐화: getName() 이 tableName 원본을 그대로 반환.
        assertThat(SemanticIdentityHelper.forTable(m)).isEqualTo("co_master");
    }

    @Test
    public void forTable_returnsNull_whenBothBlank() {
        SemanticTable m = SemanticTable.builder()
                .name(null)
                .tableName("")
                .build();

        assertThat(SemanticIdentityHelper.forTable(m)).isNull();
    }

    // ── forTable(Map) — manifest 구조: tableName은 node_relation.alias ──

    @Test
    public void forTable_map_fallsBackToNodeRelationAlias() {
        Map<String, Object> nr = new LinkedHashMap<>();
        nr.put("alias", "co_master");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", "");
        m.put("node_relation", nr);

        assertThat(SemanticIdentityHelper.forTable(m)).isEqualTo("co_master");
    }

    @Test
    public void forTable_map_prefersName() {
        Map<String, Object> nr = new LinkedHashMap<>();
        nr.put("alias", "co_master");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", "Companies");
        m.put("node_relation", nr);

        assertThat(SemanticIdentityHelper.forTable(m)).isEqualTo("Companies");
    }

    // ── columnMatches ──

    @Test
    public void columnMatches_byName_caseInsensitive() {
        SemanticColumn el = SemanticColumn.builder()
                .versionId(1L)
                .name("phoneNumber")
                .column("phone_no")
                .visibility(ColumnVisibility.INCLUDED)
                .type("varchar")
                .build();

        assertThat(SemanticIdentityHelper.columnMatches(el, "PHONENUMBER")).isTrue();
    }

    @Test
    public void columnMatches_byColumn_caseInsensitive() {
        SemanticColumn el = SemanticColumn.builder()
                .versionId(1L)
                .name("phoneNumber")
                .column("phone_no")
                .visibility(ColumnVisibility.INCLUDED)
                .type("varchar")
                .build();

        assertThat(SemanticIdentityHelper.columnMatches(el, "Phone_No")).isTrue();
    }

    @Test
    public void columnMatches_returnsFalse_whenNoMatch() {
        SemanticColumn el = SemanticColumn.builder()
                .versionId(1L)
                .name("phoneNumber")
                .column("phone_no")
                .visibility(ColumnVisibility.INCLUDED)
                .type("varchar")
                .build();

        assertThat(SemanticIdentityHelper.columnMatches(el, "email")).isFalse();
    }

    // ── tableMatches ──

    @Test
    public void tableMatches_byName_caseInsensitive() {
        SemanticTable m = SemanticTable.builder()
                .name("Companies")
                .tableName("co_master")
                .build();

        assertThat(SemanticIdentityHelper.tableMatches(m, "companies")).isTrue();
    }

    @Test
    public void tableMatches_byTableName_caseInsensitive() {
        SemanticTable m = SemanticTable.builder()
                .name("Companies")
                .tableName("co_master")
                .build();

        assertThat(SemanticIdentityHelper.tableMatches(m, "CO_MASTER")).isTrue();
    }

    // ── resolveNextTableName: dto 적용 후 resolved name 시뮬레이션 ──

    @Test
    public void resolveNextTableName_returnsDtoName_whenNonBlank() {
        SemanticTable m = SemanticTable.builder().name("Companies").tableName("co_master").build();
        assertThat(SemanticIdentityHelper.resolveNextTableName(m, "Vendors", null)).isEqualTo("Vendors");
    }

    @Test
    public void resolveNextTableName_returnsCurrent_whenDtoNameNull() {
        SemanticTable m = SemanticTable.builder().name("Companies").tableName("co_master").build();
        assertThat(SemanticIdentityHelper.resolveNextTableName(m, null, null)).isEqualTo("Companies");
    }

    @Test
    public void resolveNextTableName_fallsBackToCurrentTableName_whenDtoNameBlank() {
        // dto.name="" + dto.tableName=null → @PrePersist 가 entity.tableName 으로 채움.
        SemanticTable m = SemanticTable.builder().name("Companies").tableName("co_master").build();
        assertThat(SemanticIdentityHelper.resolveNextTableName(m, "", null)).isEqualTo("co_master");
    }

    @Test
    public void resolveNextTableName_fallsBackToDtoTableName_whenBothProvided() {
        // dto 가 tableName 도 함께 바꾸면 그 새 tableName 으로 떨어짐.
        SemanticTable m = SemanticTable.builder().name("Companies").tableName("co_master").build();
        assertThat(SemanticIdentityHelper.resolveNextTableName(m, "", "co_new")).isEqualTo("co_new");
    }

    // ── resolveNextColumnName: dto 적용 후 resolved name 시뮬레이션 ──

    @Test
    public void resolveNextColumnName_returnsDtoName_whenNonBlank() {
        SemanticColumn el = SemanticColumn.builder()
                .versionId(1L)
                .name("phoneNumber").column("phone_no")
                .visibility(ColumnVisibility.INCLUDED).type("varchar").build();
        assertThat(SemanticIdentityHelper.resolveNextColumnName(el, "tel")).isEqualTo("tel");
    }

    @Test
    public void resolveNextColumnName_returnsCurrent_whenDtoNameNull() {
        SemanticColumn el = SemanticColumn.builder()
                .versionId(1L)
                .name("phoneNumber").column("phone_no")
                .visibility(ColumnVisibility.INCLUDED).type("varchar").build();
        assertThat(SemanticIdentityHelper.resolveNextColumnName(el, null)).isEqualTo("phoneNumber");
    }

    @Test
    public void resolveNextColumnName_fallsBackToColumn_whenDtoNameBlank() {
        // dto.name="" → @PrePersist 가 element.column 으로 채움.
        SemanticColumn el = SemanticColumn.builder()
                .versionId(1L)
                .name("phoneNumber").column("phone_no")
                .visibility(ColumnVisibility.INCLUDED).type("varchar").build();
        assertThat(SemanticIdentityHelper.resolveNextColumnName(el, "")).isEqualTo("phone_no");
    }

    // ── indexTables: dual-key invariant (logical name + 물리 tableName 양쪽으로 lookup) ──

    @Test
    public void indexTables_registersBothNameAndTableName() {
        // 분석이 alias 를 풀어서 물리 tableName 을 돌려주므로 logical name 만 키로
        // 빌드하면 lookup 이 깨진다. 검증·cascade 의 단일 진실 원천 invariant.
        SemanticTable m = SemanticTable.builder().name("Companies").tableName("co_master").build();

        Map<String, SemanticTable> idx = SemanticIdentityHelper.indexTables(List.of(m));

        assertThat(idx.get("Companies")).isSameAs(m);
        assertThat(idx.get("co_master")).isSameAs(m);
    }

    @Test
    public void indexTables_singleKey_whenNameEqualsTableName() {
        // name 이 blank 면 entity 가 tableName 으로 fallback. dual-key 등록이 동일 키라 충돌 없음.
        SemanticTable m = SemanticTable.builder().name("").tableName("co_master").build();

        Map<String, SemanticTable> idx = SemanticIdentityHelper.indexTables(List.of(m));

        assertThat(idx).hasSize(1);
        assertThat(idx.get("co_master")).isSameAs(m);
    }

    @Test
    public void indexTables_skipsTableWithNoIdentifiers() {
        // 정상 manifest 에선 발생 안 하지만 방어 코드. forTable 의 null 케이스와 일관.
        SemanticTable ghost = SemanticTable.builder().name(null).tableName("").build();

        Map<String, SemanticTable> idx = SemanticIdentityHelper.indexTables(List.of(ghost));

        assertThat(idx).isEmpty();
    }

    @Test
    public void indexTables_handlesMultipleTables() {
        SemanticTable a = SemanticTable.builder().name("Companies").tableName("co_master").build();
        SemanticTable b = SemanticTable.builder().name("Vendors").tableName("vn_master").build();

        Map<String, SemanticTable> idx = SemanticIdentityHelper.indexTables(List.of(a, b));

        assertThat(idx.keySet()).containsExactlyInAnyOrder("Companies", "co_master", "Vendors", "vn_master");
        assertThat(idx.get("co_master")).isSameAs(a);
        assertThat(idx.get("Vendors")).isSameAs(b);
    }

    @Test
    public void indexTables_handlesNullCollection() {
        assertThat(SemanticIdentityHelper.indexTables(null)).isEmpty();
    }

    // ── indexColumns: 동일 invariant 를 element 의 name/column 에도 적용 ──

    @Test
    public void indexColumns_registersBothNameAndColumn() {
        SemanticColumn el = SemanticColumn.builder()
                .versionId(1L)
                .name("phoneNumber").column("phone_no")
                .visibility(ColumnVisibility.INCLUDED).type("varchar").build();

        Map<String, SemanticColumn> idx = SemanticIdentityHelper.indexColumns(List.of(el));

        assertThat(idx.get("phoneNumber")).isSameAs(el);
        assertThat(idx.get("phone_no")).isSameAs(el);
    }

    @Test
    public void indexColumns_singleKey_whenNameEqualsColumn() {
        SemanticColumn el = SemanticColumn.builder()
                .versionId(1L)
                .name("").column("phone_no")
                .visibility(ColumnVisibility.INCLUDED).type("varchar").build();

        Map<String, SemanticColumn> idx = SemanticIdentityHelper.indexColumns(List.of(el));

        assertThat(idx).hasSize(1);
        assertThat(idx.get("phone_no")).isSameAs(el);
    }

    // ── tablesContainsTable: references.tables() 양방향 멤버십 ──

    @Test
    public void tablesContainsTable_matchesPhysicalTableName() {
        // 이름 해소가 푼 references.tables() 에 물리 tableName 이 들어옴. logical name 만 들고 있어도
        // model 매칭이 성립해야 한다 — 이 invariant 위반이 TEST_TABLE_NOT_FOUND 오탐의 원인.
        SemanticTable m = SemanticTable.builder().name("Companies").tableName("co_master").build();

        assertThat(SemanticIdentityHelper.tablesContainsTable(Set.of("co_master"), m)).isTrue();
    }

    @Test
    public void tablesContainsTable_matchesLogicalName() {
        SemanticTable m = SemanticTable.builder().name("Companies").tableName("co_master").build();

        assertThat(SemanticIdentityHelper.tablesContainsTable(Set.of("Companies"), m)).isTrue();
    }

    @Test
    public void tablesContainsTable_caseInsensitive() {
        SemanticTable m = SemanticTable.builder().name("Companies").tableName("co_master").build();

        assertThat(SemanticIdentityHelper.tablesContainsTable(Set.of("CO_MASTER"), m)).isTrue();
    }

    @Test
    public void tablesContainsTable_returnsFalse_whenNoMatch() {
        SemanticTable m = SemanticTable.builder().name("Companies").tableName("co_master").build();

        assertThat(SemanticIdentityHelper.tablesContainsTable(Set.of("vendors"), m)).isFalse();
    }

    @Test
    public void tablesContainsTable_handlesNulls() {
        assertThat(SemanticIdentityHelper.tablesContainsTable(null, null)).isFalse();
        assertThat(SemanticIdentityHelper.tablesContainsTable(Set.of("any"), null)).isFalse();
        SemanticTable m = SemanticTable.builder().name("Companies").tableName("co_master").build();
        assertThat(SemanticIdentityHelper.tablesContainsTable(null, m)).isFalse();
    }
}
