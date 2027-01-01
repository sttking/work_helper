#!/bin/sh
# 오피스 문서가 흔히 부르는 글꼴을 이미지에 담는다 — 표준 이미지와 오케스트레이터 이미지의 Dockerfile 이 함께 쓴다. 모두 OFL 1.1 이다.
# 글꼴이 없으면 문서의 줄바꿈이 원본과 달라진다. Windows 의 글꼴은 재배포할 수 없어 폭이 같은 것으로 잇는다.
set -eu
here="$(dirname "$0")"
PRETENDARD=1.3.9
PRETENDARD_SHA256=04be351a74d6bf7d60c480a3087e51d185485d35a52023142af1df19eb8c428a

export DEBIAN_FRONTEND=noninteractive
apt-get update
# Carlito=Calibri, Caladea=Cambria, Liberation=Arial·Times New Roman·Courier New 와 폭이 같다.
apt-get install -y --no-install-recommends fonts-nanum fonts-crosextra-carlito fonts-crosextra-caladea fonts-liberation curl ca-certificates unzip
apt-get install -y --no-install-recommends python3-fonttools

nanum=/usr/share/fonts/truetype/nanum
own=/usr/share/fonts/truetype/quring
mkdir -p "$own" /usr/share/fonts/opentype/pretendard /usr/share/doc/quring-fonts
python3 "$here/substitute.py" "$nanum/NanumGothic.ttf" regular "$own/QuringGothic-Regular.ttf"
python3 "$here/substitute.py" "$nanum/NanumGothicBold.ttf" bold "$own/QuringGothic-Bold.ttf"
cp /usr/share/doc/fonts-nanum/copyright /usr/share/doc/quring-fonts/QuringGothic-OFL.txt
cp "$here/30-quring-office.conf" /etc/fonts/conf.d/
# 코딩용 나눔은 문서에 드물다.
rm -f "$nanum"/NanumGothicCoding*.ttf

zip="$(mktemp)"
curl -fsSL --retry 3 -o "$zip" "https://github.com/orioncactus/pretendard/releases/download/v$PRETENDARD/Pretendard-$PRETENDARD.zip"
echo "$PRETENDARD_SHA256  $zip" | sha256sum -c -
for weight in Regular Medium SemiBold Bold; do
  unzip -jqo "$zip" "public/static/Pretendard-$weight.otf" -d /usr/share/fonts/opentype/pretendard
done
unzip -p "$zip" LICENSE.txt > /usr/share/doc/quring-fonts/Pretendard-OFL.txt
rm -f "$zip"

apt-mark auto python3-fonttools > /dev/null
apt-get purge -y --auto-remove python3-fonttools
rm -rf /var/lib/apt/lists/*
fc-cache -f
# 이름이 이어지지 않은 이미지는 만들지 않는다.
[ "$(fc-match -f '%{family}' '맑은 고딕')" = "Quring Gothic" ]
[ "$(fc-match -f '%{family}' 'Calibri')" = "Carlito" ]
[ "$(fc-match -f '%{family}' 'Times New Roman')" = "Liberation Serif" ]
fc-match -f '%{family}' '함초롬바탕' | grep -q 'Noto Serif CJK KR'
fc-match -f '%{family}' '굴림' | grep -q 'Noto Sans CJK KR'
fc-match -f '%{family}' 'Pretendard' | grep -q Pretendard
