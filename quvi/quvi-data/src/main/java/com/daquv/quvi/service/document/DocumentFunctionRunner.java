package com.daquv.quvi.service.document;

import org.springframework.stereotype.Component;

import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.document.DocumentIndexService.DocumentReadRefusal;
import com.daquv.quvi.service.workspace.ReadBudget;

import lombok.RequiredArgsConstructor;

/**
 * 문서 함수를 부르는 agent 문장 하나를 돈다 — 고객 DB 가 아니라, 호출을 결과 행으로 풀어 낸 문장을 DuckDB 에서. 질의 agent 와
 * 그 밖의 ExecuteSql 자리가 같은 것을 쓴다: 어느 자리에서든 같은 문장이 같은 행을 내고 같은 까닭으로 거절된다.
 */
@Component
@RequiredArgsConstructor
public class DocumentFunctionRunner {

    public static final String NO_DOCUMENTS = "no_documents";
    public static final String READ_REFUSED = "document_read_refused";
    public static final String TABLE_REFUSED = "document_table_refused";
    public static final String SQL_ERROR = "document_sql_error";

    // 예산을 모르는 호출자의 DOCUMENT_READ 한 번 — 글자 수.
    private static final int DEFAULT_READ_CHARS = 8000;

    private final DocumentFunctions functions;
    private final DocumentIndexService index;

    /** 거절 — {@link #code()} 가 agent 에게 가는 오류 code, 메시지가 고칠 방법이다. */
    public static final class Refusal extends RuntimeException {

        private final String code;
        private final boolean ran;

        Refusal(String code, String message, boolean ran) {
            super(message);
            this.code = code;
            this.ran = ran;
        }

        public String code() {
            return code;
        }

        /** 문장을 풀기 시작했는가 — false 면 아무것도 읽지 않고 끝났다. */
        public boolean ran() {
            return ran;
        }
    }

    /**
     * @param versionId 이 문장이 보는 version — 그 version 의 항목으로 찾고 읽는다. null 이면 active main
     * @param readChars {@code DOCUMENT_READ} 한 번이 돌려줄 글자 수 상한 — {@link #readChars}
     * @throws Refusal 문서가 없거나, 읽을 수 없거나, 풀린 문장이 table 을 함께 읽거나 DuckDB 에서 틀렸을 때
     */
    public SqlResult run(Long universeId, Long versionId, String sql, int readChars) {
        if (!index.hasDocuments(universeId)) {
            throw new Refusal(NO_DOCUMENTS, "이 Universe 에는 등록된 Document 가 없어 찾을 것이 없습니다.", false);
        }
        try {
            return index.execute(functions.expand(universeId, versionId, sql, readChars));
        } catch (DocumentReadRefusal e) {
            throw new Refusal(READ_REFUSED, e.getMessage(), true);
        } catch (DocumentSqlRunner.TableReference e) {
            throw new Refusal(TABLE_REFUSED, e.getMessage(), true);
        } catch (DocumentSqlException e) {
            // 문법 오류는 그대로 돌려줘 다음 시도에서 고치게 한다.
            throw new Refusal(SQL_ERROR, e.getMessage(), true);
        }
    }

    /**
     * 문장을 돌리지 않고 형식만 본다 — {@link #run} 이 형식 때문에 거절할 문장을 같은 code 로 거절한다. 색인도 고객 DB 도 읽지 않는다.
     *
     * @throws Refusal 호출 수나 인자 형식이 어긋날 때 ({@link Refusal#ran()} 은 false)
     */
    public void checkForm(String sql) {
        try {
            DocumentFunctions.checkForm(sql);
        } catch (DocumentReadRefusal e) {
            throw new Refusal(READ_REFUSED, e.getMessage(), false);
        }
    }

    /** {@code DOCUMENT_READ} 한 번의 글자 수 — 읽기 예산(토큰)을 글자로 환산한 값의 8할. 예산을 모르면 고정 값이다. */
    public static int readChars(ReadBudget budget) {
        if (budget == null) {
            return DEFAULT_READ_CHARS;
        }
        return Math.max(1000, (int) (budget.estimator().tokensToChars(budget.tokens()) * 0.8));
    }
}
