/**
 * PDF/DOCX/PPTX 파일 → 텍스트 추출. quvi-data 가 소유한다.
 *
 * <p>추출이 약한 경우(텍스트 레이어 없는 스캔 PDF, 이미지만 있는 docx, 암호 PDF)는 빈 문자열을
 * 성공인 척 돌려주지 않고 {@code extracted=false} + 사유로 <b>명시 신호</b>한다. 호출자가 그
 * 신호를 사용자에게 그대로 전달해야 조용한 부실이 생기지 않는다. OCR·멀티모달은 범위 밖이다.
 *
 * <p>XML 파서를 직접 만드는 경로는 {@link SafeXml} 를 지나야 한다. POI 가 자기 파서로 읽는 part 는
 * 여기를 지나지 않는다. 외부 엔티티 차단이 "의존성 트리에 파서가 없어서" 성립하던 시절이 있었는데,
 * 그건 계약이 아니라 우연이었다 — 여기서는 명시 설정이고 테스트가 추출 결과를 두고 잠근다.
 *
 * <p>⛔ <b>이 패키지는 quvi domain 코드(entity·service·dto)를 import 하지 않는다.</b> 소비자가 한 쪽 경로만이 아니라
 * 작업 공간 파일 읽기이기도 해서, 어느 한쪽 domain 타입이 들어오면 다른 쪽이 막힌다.
 * {@code ArchitectureRulesTest} 가 잠근다.
 */
package com.daquv.quvi.fileextract;
