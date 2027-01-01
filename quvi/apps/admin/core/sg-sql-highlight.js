/**
 * 가벼운 read-only SQL 토크나이저. Join/Expression display 셀에서 IDE-style
 * 키워드 강조용. 풀 SQL parser 가 아니라 keyword/string/number/comment 4종만 구분.
 *
 * 사용:
 *   <td class="sg__sql-cell">SUM(orders.amount)</td>
 *   SgSqlHighlight.apply(tdEl)  → 내부를 토큰화된 span 트리로 교체
 *
 *   또는 string → string:
 *   SgSqlHighlight.toHtml('SELECT ... FROM x')
 */
(function () {
    if (typeof window === 'undefined') return;
    if (window.SgSqlHighlight) return;

    // ANSI SQL + 자주 쓰는 dialect 키워드. 대소문자 무관 매칭.
    // sg-sql-completer.js 도 이 셋을 그대로 자동완성 후보로 사용하므로
    // 새 키워드/함수는 여기 한 곳에만 추가하면 syntax highlight + autocomplete 양쪽에 반영된다.
    var KEYWORD_LIST = [
        'SELECT','FROM','WHERE','GROUP','BY','ORDER','HAVING','LIMIT','OFFSET','UNION','ALL','INTERSECT','EXCEPT',
        'JOIN','INNER','LEFT','RIGHT','FULL','OUTER','CROSS','NATURAL','ON','USING','LATERAL',
        'AND','OR','NOT','IS','NULL','TRUE','FALSE','IN','BETWEEN','LIKE','ILIKE','EXISTS','ANY','SOME',
        'CASE','WHEN','THEN','ELSE','END','IF','IIF',
        'AS','DISTINCT','WITH','RECURSIVE','OVER','PARTITION','WINDOW','ROWS','RANGE','UNBOUNDED','PRECEDING','FOLLOWING','CURRENT',
        'INTERVAL','DATE','TIME','TIMESTAMP','TIMEZONE',
        'ASC','DESC','NULLS','FIRST','LAST',
        'INSERT','UPDATE','DELETE','MERGE','VALUES','INTO','SET','RETURNING',
        'CREATE','TABLE','VIEW','INDEX','SEQUENCE','SCHEMA','DROP','ALTER','RENAME','ADD',
        'PRIMARY','FOREIGN','KEY','REFERENCES','CONSTRAINT','UNIQUE','CHECK','DEFAULT'
    ];
    var KEYWORDS = new Set(KEYWORD_LIST);

    var FUNC_LIST = [
        'SUM','COUNT','AVG','MAX','MIN','ABS','ROUND','CEIL','CEILING','FLOOR','MOD','POWER','SQRT',
        'LENGTH','LOWER','UPPER','TRIM','LTRIM','RTRIM','SUBSTRING','SUBSTR','REPLACE','CONCAT',
        'NOW','CURRENT_DATE','CURRENT_TIME','CURRENT_TIMESTAMP','DATEADD','DATEDIFF',
        'TO_CHAR','TO_DATE','TO_NUMBER','EXTRACT','CAST','CONVERT',
        'ROW_NUMBER','RANK','DENSE_RANK','LAG','LEAD','FIRST_VALUE','LAST_VALUE','NTILE',
        'COALESCE','NULLIF','IFNULL','NVL','NVL2','GREATEST','LEAST',
        'JSON_EXTRACT','JSON_VALUE','ARRAY','UNNEST',
        'YEAR','MONTH','DAY','HOUR','MINUTE','SECOND'
    ];
    var FUNCS = new Set(FUNC_LIST);

    function escapeHtml(s) {
        return DOMUtils.escapeHtml(s);
    }

    // /* */ 주석 속 [[이름]]·[[테이블.컬럼]] 인용 — 눌러서 같은 이름의 항목으로 가는 자리다. 판정은 붙이지 않는다:
    // 깨진 인용은 저장할 때 경고로 말한다.
    function commentHtml(text) {
        return escapeHtml(text).replace(/\[\[([^\[\]\r\n]+)\]\]/g, function (all, target) {
            return '<span class="cite" data-cite="' + target.trim() + '">[[' + target + ']]</span>';
        });
    }

    function toHtml(sql) {
        if (sql == null) return '';
        var src = String(sql);
        var out = '';
        var i = 0;
        var n = src.length;

        while (i < n) {
            var c = src[i];

            // 라인 코멘트 -- ...\n
            if (c === '-' && src[i + 1] === '-') {
                var nl = src.indexOf('\n', i);
                var end = nl < 0 ? n : nl;
                out += '<span class="sg-sql-cm">' + escapeHtml(src.slice(i, end)) + '</span>';
                i = end;
                continue;
            }

            // 블록 코멘트 /* ... */
            if (c === '/' && src[i + 1] === '*') {
                var close = src.indexOf('*/', i + 2);
                var end2 = close < 0 ? n : close + 2;
                out += '<span class="sg-sql-cm">' + commentHtml(src.slice(i, end2)) + '</span>';
                i = end2;
                continue;
            }

            // 작은따옴표 문자열 (SQL 표준)
            if (c === '\'') {
                var j = i + 1;
                while (j < n) {
                    if (src[j] === '\'') {
                        // SQL escape: '' = literal '
                        if (src[j + 1] === '\'') { j += 2; continue; }
                        j++;
                        break;
                    }
                    j++;
                }
                out += '<span class="sg-sql-str">' + escapeHtml(src.slice(i, j)) + '</span>';
                i = j;
                continue;
            }

            // 큰따옴표 식별자 (PostgreSQL "name")
            if (c === '"') {
                var k = i + 1;
                while (k < n && src[k] !== '"') k++;
                if (k < n) k++;
                out += '<span class="sg-sql-id">' + escapeHtml(src.slice(i, k)) + '</span>';
                i = k;
                continue;
            }

            // 숫자
            if (/[0-9]/.test(c) || (c === '.' && /[0-9]/.test(src[i + 1] || ''))) {
                var m = i;
                while (m < n && /[0-9.eE+\-]/.test(src[m])) {
                    // 부호는 직전 문자가 e/E 일 때만 숫자에 포함
                    if ((src[m] === '+' || src[m] === '-') && m > i) {
                        var prev = src[m - 1];
                        if (prev !== 'e' && prev !== 'E') break;
                    }
                    m++;
                }
                out += '<span class="sg-sql-num">' + escapeHtml(src.slice(i, m)) + '</span>';
                i = m;
                continue;
            }

            // 식별자 / 키워드 / 함수
            if (/[\p{L}_]/u.test(c)) {
                var p = i;
                while (p < n && /[\p{L}\p{N}_]/u.test(src[p])) p++;
                var word = src.slice(i, p);
                var upper = word.toUpperCase();
                var cls;
                if (KEYWORDS.has(upper)) {
                    cls = 'sg-sql-kw';
                } else if (FUNCS.has(upper) && src[p] === '(') {
                    cls = 'sg-sql-fn';
                } else {
                    cls = 'sg-sql-id';
                }
                out += '<span class="' + cls + '">' + escapeHtml(word) + '</span>';
                i = p;
                continue;
            }

            // 연산자/구분자
            if (/[+\-*\/%<>=!,;()\[\]]/.test(c)) {
                out += '<span class="sg-sql-op">' + escapeHtml(c) + '</span>';
                i++;
                continue;
            }

            // 공백 등 그대로 출력
            out += escapeHtml(c);
            i++;
        }

        return out;
    }

    function apply(el) {
        if (!el) return;

        // .sg-sql-actions 자식은 highlight 대상이 아니라 위에 떠있는 액션 버튼 영역.
        // textContent 추출 시 제외하고, innerHTML 교체 후 첫 child 로 다시 끼워 넣어
        // float:right + 텍스트 wrap-around 가 정상 작동하도록 보존한다.
        var preserved = null;
        var sqlText = '';
        var children = el.childNodes;
        for (var ci = 0; ci < children.length; ci++) {
            var node = children[ci];
            if (node.nodeType === 1 && node.classList && node.classList.contains('sg-sql-actions')) {
                preserved = node;
                continue;
            }
            sqlText += node.textContent || '';
        }

        if (!sqlText.trim()) return; // 빈 셀은 dark box 안 그림
        el.classList.add('sg-sql');
        el.innerHTML = toHtml(sqlText);
        if (preserved) el.insertBefore(preserved, el.firstChild);
    }

    function applyAll(root, selector) {
        var scope = root || document;
        scope.querySelectorAll(selector).forEach(apply);
    }

    window.SgSqlHighlight = {
        toHtml: toHtml,
        apply: apply,
        applyAll: applyAll,
        KEYWORDS: KEYWORD_LIST,
        FUNCS: FUNC_LIST
    };
})();
