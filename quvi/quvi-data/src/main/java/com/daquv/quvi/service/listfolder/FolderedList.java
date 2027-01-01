package com.daquv.quvi.service.listfolder;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;

import java.util.Arrays;

/**
 * 공통 폴더 엔드포인트({@code /list-folders/{list}})로 폴더를 다는 목록. Trigger·MCP Event 조건·Notification 받는 곳은 자기 목록의
 * 엔드포인트와 lock 을 쓰므로 여기 없다.
 *
 * <p>함정: {@code field} 는 저장된 칸의 이름이다 — 바꾸면 배포에 남은 폴더를 못 읽는다.
 */
public enum FolderedList {
    DOCUMENT_QUERY("document-query", "documentQuery"),
    CODE_MAPPING("code-mapping", "codeMapping"),
    USER("user", "user"),
    API_KEY("api-key", "apiKey"),
    DB_SOURCE("db-source", "dbSource"),
    MCP_SERVER("mcp-server", "mcpServer"),
    SAVED_SQL("saved-sql", "savedSql"),
    PIPELINE("pipeline", "pipeline");

    private final String path;
    private final String field;

    FolderedList(String path, String field) {
        this.path = path;
        this.field = field;
    }

    public String path() {
        return path;
    }

    public String field() {
        return field;
    }

    public static FolderedList ofPath(String path) {
        return Arrays.stream(values()).filter(l -> l.path.equals(path)).findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }
}
