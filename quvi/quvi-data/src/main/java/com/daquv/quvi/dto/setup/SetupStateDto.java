package com.daquv.quvi.dto.setup;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import lombok.Builder;

/**
 * 첫 이용자가 어디까지 왔는가. <b>전부 지금 DB 를 읽어 판정한다 — 진행 상태를 따로 저장하지
 * 않는다.</b> 저장하면 저장물과 실제가 갈리고(Universe 를 지웠는데 "완료" 로 남는 식), 그 어긋남은
 * 사용자가 다음 질의에서 빈 결과를 볼 때에야 드러난다.
 *
 * @param step   지금 서 있어야 할 칸. 이 값 하나가 화면의 진입점이다 — 프론트가 조건을 다시
 *               조립하면 판정이 두 곳이 된다.
 * @param tables 방금 들여온 semantic table 이름 몇 개. 화면이 "이게 맞나요" 로 되묻는 재료다.
 * @param host 저장된 접속 좌표. 화면이 <b>연결 칸으로 되돌아온 사람의 입력을 다시 채우는</b> 데
 *             쓴다 — 새로고침 뒤에는 화면에 남은 값이 없어, 안 주면 되돌아온 사람이 빈 폼 앞에
 *             선다. <b>비밀번호는 여기 없다</b>: 되돌려주지 않는 대신 빈 비밀번호로 온 수정은
 *             저장된 값을 그대로 둔다.
 * @param contextReady 이 Universe 가 질문을 받을 수 있는가 — 프롬프트·도구·응답형식이 다 있는가.
 *                     <b>false 면 화면이 다른 무엇을 갖췄든 첫 질문이 죽는다</b>: node 가
 *                     {@code sql_agent} 프롬프트를 못 찾아 실패하고, 그 실패는 설정 화면이 아니라
 *                     질문 화면에서 난다. 그래서 이 값은 단계 판정보다 먼저 걸린다.
 * @param warnings 방금 한 DB Source 저장이 남긴 경고 코드(저장은 됐다). 그 저장의 응답에만 실린다 — 상태를 다시 읽으면
 *                 비어 있으므로, 화면이 이 응답에서 띄우지 않으면 운영자는 경고를 못 본다.
 */
@Builder(toBuilder = true)
public record SetupStateDto(
        String step,
        boolean completed,
        Long universeId,
        String universeName,
        Long connectionId,
        String connectionLabel,
        String dbType,
        String defaultSchema,
        String host,
        Integer port,
        String databaseName,
        String sid,
        String dbUserId,
        Long versionId,
        int tableCount,
        List<String> tables,
        boolean contextReady,
        int contextMissing,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> warnings) {

    /**
     * 설 자리가 아직 없는 사람 — 배정도 없고 배포 기본 Universe 도 없다. 화면은 여기서 DB Source부터
     * 묻는다. 배포가 기본 Universe 를 정했으면 배정이 비어도 여기 오지 않는다(그 배포는 배정 공백을
     * 정상 상태로 선언한 것이다).
     */
    public static final String STEP_DATASOURCE = "datasource";
    /** Universe 는 섰지만 semantic table 이 0 개 — 볼 테이블을 아직 안 골랐다. */
    public static final String STEP_TABLES = "tables";
    /**
     * 갖출 것은 다 갖췄는데 표준 context(프롬프트·도구·응답형식)가 빠져 있다. 배포가 부팅 시드를
     * 꺼 둔 상태에서 태어난 Universe 만 여기 온다 — 조립이 이제 시드를 강제하므로 신규 Universe 는 안 온다.
     */
    public static final String STEP_CONTEXT = "context";
    /** 전부 갖춰졌다. 남은 것은 첫 질문뿐이고 그건 chat 이 받는다. */
    public static final String STEP_DONE = "done";
}
