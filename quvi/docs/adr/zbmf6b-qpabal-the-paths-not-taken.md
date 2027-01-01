# zbmf6b. qpabal — the paths not taken — Decision Record

> Date: 2026-12-04
> Decision: qpabal relays between separated networks only through the customer's already-inspected inter-network file transfer (망간자료전송), inspected file by file, with an agent in each network.
> Rejected: a hardware box driving the field terminal by HDMI capture and USB HID · the box's own 5G/LTE uplink · sending screenshots out for inference · putting our code in, or running, the customer's relay server · building the network-link function ourselves · an attended mode · the agent keeping a person's OTP seed · a penetration demo against the transfer solution — each with its reason in the body below.
> Source: `daquv-core/qpabal` `README.md` (sections 「왜 이 모양인가 — 가지 않은 길」 and 「참고 모델」), moved as written. The source repository's `main` ended at `ab512c7595e3299ca4b64557deda2f07666f23e3` when this was moved.

## 왜 이 모양인가 — 가지 않은 길

아래는 검토했으나 접은 길이다. 되돌아 올라오면 이 목록으로 닫는다.

- **파견지 단말을 HDMI 캡처 + USB HID 로 조작하는 하드웨어 박스("AI Field Box")** — 한 장치가 망을
  가로질러, 지금 사람이 하는 망분리 무력화를 그대로 잇는다. 문제는 소프트웨어 설치가 아니라 통신이었다.
  구역마다 소프트웨어 에이전트를 두고 통신은 기존 망연계만 쓰는 쪽으로 간다.
- **박스의 자체 5G/LTE 송출** — 고객이 검사할 수 없는 새 통신로. 무선 반입도 걸린다.
- **스크린샷을 본사로 보내 추론** — 화면 전체가 밖으로 나간다. "필요한 것만 검사된 채로 나간다"는
  논지와 정면 충돌. 판단은 망 안에서 끝내고 밖으로는 정책이 허용한 것만 낸다.
- **연계서버 안에 우리 코드를 넣거나 연계서버를 우리가 운영** — 검사받는 쪽이 검사 장비를 쥐는 이해
  상충. 고객의 연계서버는 손대지 않고 그 옆에서 정식 접점만 쓴다.
- **망연계 기능을 우리가 직접 구현** — 새 통신로가 생기고 별도 인증 사업이 된다. 넷앤드·한싹 등 기존
  업체는 경쟁이 아니라 제휴·차용 대상으로 둔다.
- **사람이 입회해야 도는 형태(입회형)** — 우리 쪽 인력이 상주하지 않는다는 목표를 포기하는 것이라 제품
  모드로 만들 의미가 없다. 사람은 **밖에서 승인만** 하고(망 밖 사전결재·OTP 입력) 실행은 에이전트가 한다.
- **에이전트가 사람의 OTP 시드를 보관해 자동 입력** — 사람을 가장하는 구조. 감사 기록이 사람 것으로
  남는다. 에이전트는 자기 신원으로 움직이고 사람 승인은 요청해서 받는다.
- **망간자료전송 솔루션을 뚫어 보이는 침투 데모** — 반입 마지막 구간이 불확실해 성공이 불투명하고,
  제휴해야 할 벤더와 척진다. 증명할 명제는 "사람 기반이 취약하다"(모두가 안다)가 아니라 **"이제 사람을
  (실행에서) 치울 수 있다, 더 안전하게"** 이고, 무게 중심은 뚫기(진단)가 아니라 통제된 대체(해법)에 둔다.

## 참고 모델 (경쟁 아님)

CrowdStrike 는 연결된 세계에서 에이전트 신원·거버넌스의 그림을 그린다. 우리는 그 연결이 없는 망분리
세계에서 같은 사상을 구현한다. 고객·시장이 겹치지 않아 철학·언어(Continuous Identity, 상시 권한 제거)만
빌리고, 실시간 재평가 전제는 가져오지 못해 오프라인 서명 체계로 다시 짠다.
