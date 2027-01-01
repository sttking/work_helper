package com.daquv.quvi.service.queryguard.gate.similarity.fingerprint;

import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 지문의 알파벳 — <b>파서가 아니라 여기가 소유한다</b>.
 *
 * <p>라운드 0 라벨은 "이 node 가 무엇인가"를 말한다. 그 이름을 파서의 클래스 이름에서 곧장 가져오면
 * 안전 SQL pool 의 지문 전량이 파서 내부 분류의 부산물이 된다 — 파서를 갈거나 node 클래스 하나가
 * 이름을 바꾸면 알파벳이 <b>조용히</b> 달라진다. 이 백엔드는 게이트라서 그런 변화는 아무것도
 * 실패시키지 않고 통과·차단할 질의만 뒤바꾼다.
 *
 * <p><b>모든 항목이 항등이다.</b> 자리채움이 아니라 의도다 — 표는 지금 파서에서 뽑아 만들었고,
 * 그래서 오늘의 라벨이 어제와 같다. 표가 사는 이유는 <i>다음</i> 분류 변경이 이 파일의 한 줄
 * 수정으로 드러나기 때문이다.
 *
 * <p><b>전수성이 잠금이다.</b> 표 밖의 node 클래스가 없다는 것을 테스트가 잡는다.
 */
public final class LabelAlphabet {

    private LabelAlphabet() {
    }

    // 파서가 내는 node 클래스 이름 → 우리 라벨.
    // ⛔ 손으로 이름을 고치지 말 것 — 한 줄을 바꾸면 그 node 를 쓰는 pool 전량이 재색인 대상이 된다.
    private static final Set<String> PARSER_CLASSES = Set.of(
            "Abs", "Add", "AggFunc", "Alias", "All", "And", "Anonymous", "Any", "Array",
            "AtTimeZone", "Avg", "BareTableHint", "Between", "Binary", "Boolean", "Bracket", "CTE",
            "Case", "Cast",
            "Ceil", "CharacterSet", "Coalesce", "Collate", "Column", "Compute", "Concat", "Condition", "Connect",
            "ConnectByRoot", "Count", "Cube", "CurrentDate", "CurrentTime", "CurrentTimestamp",
            "CurrentUser",
            "DPipe", "DataType", "DataTypeParam", "DateStrToDate", "Distinct", "Div", "Dot", "EQ",
            "Except", "Exists", "Extract", "Fetch", "Filter", "Floor", "From", "Func", "GT", "GTE",
            "Greatest", "Group", "GroupingSets", "Having", "Hint", "ILike", "Identifier", "If",
            "IgnoreNulls", "In", "Includes", "IndexTableHint", "IntDiv", "Intersect", "Interval", "Is", "JSONExtract",
            "JSONExtractScalar", "Join", "Keep", "Kwarg", "LT", "LTE", "Lambda", "Lateral",
            "Least", "Length", "Like", "Limit", "Literal", "Lock", "Lower", "Max", "Min", "Mod",
            "Mul", "Multiset", "NEQ", "National", "Neg", "NiladicConstant", "Not", "Null",
            "NullSafeEQ", "NullSafeNEQ", "Offset", "Or", "Order", "Ordered", "Overlaps",
            "Parameter", "Paren", "ParenTableHint", "Pivot", "PivotAlias", "Placeholder", "Prior",
            "PropertyEQ",
            "Qualify",
            "RegexpILike", "RegexpLike", "RespectNulls", "Rollup", "Round", "RowNumber", "Select", "SetOperation",
            "Slice", "Sqrt", "Star", "StddevSamp", "Struct", "Sub", "Subquery", "Substring", "Sum",
            "Table", "TableAlias", "TableSample", "Top", "Trim", "TryCast", "Tuple", "Unary",
            "Union", "Upper", "Values", "Var", "Variance", "Where", "Window", "WindowSpec", "With",
            "WithTableHint", "WithinGroup", "Xor",
            // 쓰기·정의·권한 문장 — 안전 SQL pool 은 조회만 담아 이 라벨을 쓰는 지문이 없다.
            "Alter", "ColumnDef", "Command", "Constraint", "Create", "Delete", "Drop", "Grant", "Insert",
            "Merge", "OnConflict", "Revoke", "TruncateTable", "Update", "When");

    private static final Map<String, String> LABELS =
            PARSER_CLASSES.stream().collect(Collectors.toMap(Function.identity(), Function.identity()));

    /**
     * 표에 없는 node 에 붙는 접두. 판별력은 유지하되(클래스 이름을 그대로 실어서) <b>표 밖이라는
     * 사실을 히스토그램에 남긴다</b> — 조용히 섞이면 알파벳이 우리 것이라는 주장이 거짓이 된다.
     */
    public static final String UNOWNED_PREFIX = "?";

    /** 표에 없으면 던지지 않고 {@code ?} 접두를 달아 통과시킨다 — 가용성 &gt; 엄밀성, 게이트가 멈추면 안 된다. */
    public static String labelFor(String parserClassName) {
        String owned = LABELS.get(parserClassName);
        return owned != null ? owned : UNOWNED_PREFIX + parserClassName;
    }

    /** 전수성 잠금이 대조하는 표 자체. */
    public static Set<String> ownedClasses() {
        return PARSER_CLASSES;
    }
}
