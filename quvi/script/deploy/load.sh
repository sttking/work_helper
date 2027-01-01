#!/bin/bash
# =============================================================
# load.sh — 에어갭 환경에서 tar 이미지 일괄 로드
#
# images/ 또는 지정 디렉토리의 .tar 파일을 docker load로 로드합니다.
#
# Usage:
#   ./load.sh              # images/ 내 모든 tar 로드
#   ./load.sh /path/to/dir # 지정 디렉토리 내 tar 로드
# =============================================================
set -e

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
IMAGES_DIR="${1:-$SCRIPT_DIR/images}"

if [ ! -d "$IMAGES_DIR" ]; then
  echo "[ERROR] 디렉토리가 존재하지 않습니다: $IMAGES_DIR"
  echo "Usage: ./load.sh [images-directory]"
  exit 1
fi

TAR_FILES=("$IMAGES_DIR"/*.tar)
if [ ! -f "${TAR_FILES[0]}" ]; then
  echo "[ERROR] $IMAGES_DIR 에 .tar 파일이 없습니다."
  exit 1
fi

echo "========================================"
echo " Air-Gap Image Load"
echo " Source: $IMAGES_DIR"
echo "========================================"
echo ""

# 이 tar 들이 싣는 이름표 — release.yml 의 docker save 와 같다. 정리 대상을 가르는 데만 쓴다.
OWN_REPOS=(quvi ghcr.io/daquv-core/quvi)
own_image_ids() {
  local filters=()
  for repo in "${OWN_REPOS[@]}"; do filters+=(--filter "reference=$repo"); done
  docker images --no-trunc -q "${filters[@]}" 2>/dev/null | sort -u || true
}
OWN_BEFORE=$(own_image_ids)

LOADED=0
FAILED=0

for TAR_FILE in "${TAR_FILES[@]}"; do
  BASENAME=$(basename "$TAR_FILE")
  echo -n "  [LOAD] $BASENAME ... "
  if docker load -i "$TAR_FILE"; then
    LOADED=$((LOADED + 1))
  else
    echo "FAILED"
    FAILED=$((FAILED + 1))
  fi
done

echo ""
echo "========================================"
echo " Load complete: $LOADED succeeded, $FAILED failed"
echo "========================================"

# 이번 로드가 같은 태그를 덮어써 이름표를 잃은 옛 quvi 이미지만 정리한다. 호스트의 다른 dangling 이미지는
# 고객 것이라(롤백용일 수 있고, 에어갭에선 다시 받을 수 없다) 건드리지 않는다.
DISPLACED=""
if [ -n "$OWN_BEFORE" ]; then
  DISPLACED=$(comm -12 <(echo "$OWN_BEFORE") <(docker images --no-trunc -q -f "dangling=true" 2>/dev/null | sort -u || true))
fi
if [ -n "$DISPLACED" ]; then
  echo ""
  echo "  [CLEANUP] 태그를 넘겨준 옛 quvi 이미지 정리 중..."
  docker rmi $DISPLACED 2>/dev/null || true
  echo "  [CLEANUP] 완료"
fi
echo ""
# 하나라도 실패했으면 시작 안내를 내지 않고 실패로 끝난다 — 같은 태그의 옛 이미지가 남아 있으면 `--pull never` 가 그것을
# 업그레이드된 것처럼 띄운다(DEP-C2). 종료 코드를 보는 감싸개도, 마지막 줄만 읽는 운영자도 부분 로드를 성공으로 받으면 안 된다.
if [ "$FAILED" -gt 0 ]; then
  echo "[ERROR] 이미지 $FAILED 개를 불러오지 못했다 — 서비스를 시작하지 말고 위의 FAILED 줄을 확인한 뒤 다시 실행하세요." >&2
  exit 1
fi
# 태그를 안내에 박는다 — compose 는 IMAGE_TAG 기본값이 없고, 브랜치 머리(latest)를 띄우면 검증된 태그가 아니다(DEP-D4).
echo "이미지 로드 후 서비스를 시작하세요 (<tag> = 불러온 Release 태그, .env 의 IMAGE_TAG 로 둬도 된다):"
echo "  IMAGE_TAG=<tag> docker compose up -d --pull never                        # quvi 만"
echo "  IMAGE_TAG=<tag> docker compose --profile with-nginx up -d --pull never   # + nginx"
