package com.daquv.quviagent.areas;

/** 이 턴의 대화에 올라온 파일을 읽는 곳 — 파일로 하는 영역(가져오기)이 쓴다. 작업 공간이 없는 턴에는 주어지지 않는다. */
public interface AreaFiles {

    /**
     * @param name 작업 공간의 파일 이름({@code ls} 가 보여 주는 대로)
     * @throws SettingRefusal 없거나 {@code maxBytes} 를 넘거나 읽지 못한다
     */
    byte[] read(String name, long maxBytes);
}
