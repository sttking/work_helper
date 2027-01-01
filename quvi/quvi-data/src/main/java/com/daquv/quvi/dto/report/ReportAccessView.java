package com.daquv.quvi.dto.report;

/**
 * 이 사람에게 이 보고서가 누구의 것이고 무엇을 할 수 있는가 — 목록 행과 상세가 같은 축으로 싣는다.
 * 두 응답에 {@code @JsonUnwrapped} 로 펴져 칸 이름이 그대로 최상위에 선다(화면이 그 이름으로 읽는다).
 *
 * @param shared      소유자 말고 누군가에게 열려 있나 — Universe 전체든 지정한 계정이든. 어느 쪽인지는 {@code shareScope}
 * @param shareScope  {@code UNIVERSE}(Universe 전체) · {@code USERS}(지정한 계정) · 개인이면 null
 * @param mine        내 것인가. 목록에는 남의 것도 섞여 있고, 남의 공유물을 연 화면은 고치는 버튼을 걷고 복사만 남긴다
 * @param writable    고칠 수 있나. {@code mine} 과 <b>같지 않다</b> — 운영자는 남의 보고서를 소유자 자리에서 대신
 *                    고친다(운영자가 아닌 사람에게 칩·소스 편집이 없어서 대신 해 주는 자리다). 화면은 편집 표면을 이
 *                    값으로 가르고, 소유 표시는 {@code mine}/{@code ownerName} 으로 따로 세운다
 * @param ownerUserId 남의 보고서의 소유자 계정. 내 것이면 null — 내 것에 내 이름을 붙이지 않는다. <b>화면에 서는 것은
 *                    이쪽이다</b> — 표시 이름은 필수 입력이 아니라 비어 있거나 겹칠 수 있고, 운영자가 하려는 일은
 *                    계정을 특정하는 것이다
 * @param ownerName   소유자의 표시 이름. 내 것이면 null. 있으면 툴팁에 곁들이는 값이고 계정을 대신하지 못한다
 * @param reexecuted  이 사람이 열면 <b>그 사람 권한으로 다시 조회</b>되나. 화면이 어느 문장을 세울지 가르는 값이라
 *                    서버가 판정한다 — Access Rule 이 이 Universe 에 있는지를 화면은 알 수 없다
 */
public record ReportAccessView(
        boolean shared,
        String shareScope,
        boolean mine,
        boolean writable,
        String ownerUserId,
        String ownerName,
        boolean reexecuted) {
}
