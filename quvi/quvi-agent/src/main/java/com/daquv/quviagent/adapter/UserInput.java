package com.daquv.quviagent.adapter;

import java.util.List;

import com.daquv.quviagent.adapter.event.Entry;

/**
 * 사람이 보낸 말.
 *
 * @param speaker     말한 사람의 키. 이 사람이 새 턴을 일으키고, 그 턴의 도구 호출·쓰기 확인은 이 사람의 권한이다. null 이면 세션을
 *                    연 요청의 소유자다
 * @param language    말한 사람의 화면 언어({@code ko}·{@code en}) — 말의 언어를 알 수 없을 때 답할 언어다. 모르면 null
 * @param attachments 이 말과 함께 보낸 작업 공간의 파일 이름(올린 그대로의 상대 경로). 새 턴을 여는 말에도 도는 턴에 합류하는
 *                    말에도 싣는다
 * @param timeZone    말한 사람이 고른 시간대(지역 이름, 예: {@code Asia/Seoul}) — 오늘 날짜를 정한다. 모르면 null — 제품의 기본 시간대다
 * @param followUps   말한 사람이 개인 설정에서 이어 물을 질문을 끄지 않았다 — 그 사람이 일으킨 턴 뒤에만 쓴다. 배포 설정이 꺼져
 *                    있으면 켜도 나오지 않는다
 * @param notices     이 말 앞에서 대화에 일어난 일(다른 오케스트레이터로 옮겨졌다, 앞 사람의 백그라운드 작업을 끝냈다) — 새 턴의 기록
 *                    첫머리에 한 줄씩 남긴다
 * @param ahead       새 턴을 여는 말이면 그 앞에 실어 에이전트에게만 보일 글 — 대화에는 남지 않는다. 없으면 빈 글이다
 * @param appScreen   저장된 앱을 띄운 화면이 그 사람을 대신해 한 말이다 — 이 말이 여는 턴은 그 앱의 동작을 부를 수 있다
 * @param screen      말할 때 그 사람의 화면에 있던 것 — {@code ahead} 와 같되 도는 턴에 합류하는 말에도 싣고, 말을 거두면 함께 사라져도 된다
 */
public record UserInput(String text, String speaker, String language, List<String> attachments, String timeZone,
                        boolean followUps, List<Entry.Failure> notices, String ahead, boolean appScreen,
                        String screen) {

    public UserInput(String text, String speaker, String language, List<String> attachments, String timeZone,
                     boolean followUps, List<Entry.Failure> notices, String ahead) {
        this(text, speaker, language, attachments, timeZone, followUps, notices, ahead, false, null);
    }

    public UserInput(String text, String speaker, String language, List<String> attachments, String timeZone,
                     boolean followUps, List<Entry.Failure> notices) {
        this(text, speaker, language, attachments, timeZone, followUps, notices, null);
    }

    public UserInput(String text, String speaker, String language, List<String> attachments, String timeZone,
                     boolean followUps) {
        this(text, speaker, language, attachments, timeZone, followUps, List.of());
    }

    public UserInput(String text) {
        this(text, null, null, null, null, true);
    }

    public UserInput(String text, String speaker) {
        this(text, speaker, null, null, null, true);
    }

    public UserInput(String text, String speaker, String language) {
        this(text, speaker, language, List.of(), null, true);
    }

    public UserInput(String text, String speaker, String language, List<String> attachments) {
        this(text, speaker, language, attachments, null, true);
    }

    public UserInput(String text, String speaker, String language, boolean followUps) {
        this(text, speaker, language, List.of(), null, followUps);
    }

    public UserInput withText(String other) {
        return new UserInput(other, speaker, language, attachments, timeZone, followUps, notices, ahead, appScreen, screen);
    }

    public UserInput {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("text 가 비었다");
        }
        attachments = attachments == null ? List.of()
                : attachments.stream().filter(n -> n != null && !n.isBlank()).distinct().toList();
        notices = notices == null ? List.of() : List.copyOf(notices);
        ahead = ahead == null ? "" : ahead;
        screen = screen == null ? "" : screen;
    }
}
