package com.daquv.quvi.service.notification;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Universe 의 메일 서식 — 알림 메일의 표·열 이름 칸·칸·글·표 제목에 다는 inline CSS 선언들. 칸마다 null 이면 기본 서식뿐이고,
 * 값이 있으면 기본 서식 뒤에 붙어 같은 속성을 덮는다. 값은 메일 글의 style 허용 목록을 지난 것만 저장된다.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class NotificationMailStyle {

    private String table;
    /** 열 이름 칸 — 칸 서식 위에 얹힌다. */
    private String header;
    private String cell;
    private String text;
    /** 표 제목. */
    private String title;

    @JsonIgnore
    public boolean isEmpty() {
        return table == null && header == null && cell == null && text == null && title == null;
    }
}
