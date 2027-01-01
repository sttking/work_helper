package com.daquv.quvi.entity;

/**
 * 고객 화면 자리들이 운영 설정에서 묶여 서는 <b>섹션</b>. 선언 순서가 곧 섹션의 차례다.
 *
 * <p>보여 주는 묶음일 뿐이라 저장되지 않고 하한선 판정에도 안 쓰인다 — 자리 하나가 무엇을 열고
 * 닫는지는 {@link ChatSurface} 가 홀로 정한다. 섹션이 있는 이유는 자리 수십 줄이 한 줄기로
 * 이어져 있으면 운영자가 고칠 줄을 눈으로 찾아야 해서다.
 *
 * <p>함정: 한 섹션의 자리들은 {@link ChatSurface} 목록에서 <b>붙어 서 있어야 한다</b>. 화면은
 * 받은 차례대로 줄을 그으며 섹션이 갈릴 때마다 머리를 세우므로, 흩어지면 같은 섹션이 두 번 선다.
 */
public enum ChatSurfaceGroup {

    SQL_AND_CODE("sqlAndCode"),
    REPORT_EDITING("reportEditing"),
    REPORT_UPDATES("reportUpdates"),
    DATA_TRANSFER("dataTransfer"),
    FEEDBACK("feedback"),
    PERSONAL("personal");

    private final String key;

    ChatSurfaceGroup(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }
}
