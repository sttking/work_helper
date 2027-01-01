package com.daquv.quvi.service.sql.rule;

import java.util.Arrays;
import java.util.Optional;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Exists;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.Subquery;

/**
 * DB Source 가 켤 수 있는 statement rule — 허용 키의 유일한 소유자다. 저장은 키 문자열이고 CHECK 제약이 없다.
 *
 * <p>⛔ 키는 저장된 값이다 — 이름을 바꾸거나 지우면 켜 둔 DB Source 의 규칙이 조용히 꺼진다.
 */
public enum StatementRule {

    SELECT_STAR("select-star") {
        @Override
        String violation(Expression parsed) {
            for (Select select : parsed.findAll(Select.class)) {
                if (!underExists(select) && projectsStar(select)) {
                    return "This DB Source refuses a SELECT that lists every column (statement rule "
                            + key() + "): the output list holds `*` or `t.*`. Name the columns you need and run it "
                            + "again — look up the table's columns first. COUNT(*) is allowed.";
                }
            }
            return null;
        }
    };

    private final String key;

    StatementRule(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }

    public static Optional<StatementRule> ofKey(String key) {
        return Arrays.stream(values()).filter(r -> r.key.equals(key)).findFirst();
    }

    /** @return 어긴 데 없으면 null, 어겼으면 에이전트가 고쳐 쓸 수 있는 안내 */
    abstract String violation(Expression parsed);

    private static boolean projectsStar(Select select) {
        for (Expression projection : select.projections()) {
            Expression inner = projection instanceof Alias alias ? alias.node("this") : projection;
            if (inner instanceof Star || (inner instanceof Column column && column.node("this") instanceof Star)) {
                return true;
            }
        }
        return false;
    }

    // EXISTS 아래 SELECT 는 컬럼을 돌려주지 않는다 — `EXISTS (SELECT * …)` 는 흔한 꼴이고 과다 조회가 아니다.
    private static boolean underExists(Select select) {
        Expression at = select.parent();
        while (at instanceof Subquery || at instanceof Paren) {
            at = at.parent();
        }
        return at instanceof Exists;
    }
}
