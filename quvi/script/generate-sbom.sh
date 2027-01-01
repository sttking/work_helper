#!/bin/bash
# =============================================================
# generate-sbom.sh — SBOM 생성 (CycloneDX 1.6)
#
# 배포 컨테이너 1:1. ⚠️ BOM 파일명·"QUVI GW" 라벨은 고객사가 쓰는 이름이다 —
# 내부 모듈명과 어긋나 보여도 개명하지 말 것. 내부가 바뀌면 이름이 아니라 아래 설명을 고친다.
#   bom.quvi-gw.json     : quvi 이미지        = Spring Boot(Java)
#
# Usage:
#   ./script/generate-sbom.sh                  # bom.quvi-gw.json 생성
#   ./script/generate-sbom.sh --tag v1.2.3     # 이미지 태그 지정
# =============================================================
set -e

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
TMP_DIR=$(mktemp -d)
trap 'rm -rf "$TMP_DIR"' EXIT

# ── 모든 bom 파일은 res:~/qvdev/docs/spec/bom/ 에 통일 ──
# 로컬이 res면 직접 쓰기, 아니면 scp로 업로드
RES_HOST="${SBOM_RES_HOST:-res}"
RES_SPEC_DIR="${SBOM_RES_SPEC_DIR:-\$HOME/qvdev/docs/spec/bom}"

if [[ -d "$HOME/qvdev/script" && "$SCRIPT_DIR" == "$HOME/qvdev/script" ]]; then
  ON_RES=true
  LOCAL_SPEC_DIR="$HOME/qvdev/docs/spec/bom"
  mkdir -p "$LOCAL_SPEC_DIR"
else
  ON_RES=false
  LOCAL_SPEC_DIR="$TMP_DIR/out"
  mkdir -p "$LOCAL_SPEC_DIR"
fi

# 생성 후 res에 업로드 (로컬이 res면 no-op)
publish() {
  local f="$1"
  if $ON_RES; then
    echo "  → $f"
  else
    # shellcheck disable=SC2029
    ssh "$RES_HOST" "mkdir -p $RES_SPEC_DIR"
    scp -q "$f" "$RES_HOST:$RES_SPEC_DIR/$(basename "$f")"
    echo "  → $RES_HOST:$RES_SPEC_DIR/$(basename "$f")"
  fi
}

# ── defaults ──
IMAGE_TAG="latest"

# ── parse args ──
while [[ $# -gt 0 ]]; do
  case "$1" in
    --tag)         IMAGE_TAG="$2"; shift 2 ;;
    -h|--help)
      awk 'NR>1 && /^#/ {print; next} NR>1 {exit}' "$0"
      exit 0
      ;;
    *) echo "Unknown option: $1"; exit 1 ;;
  esac
done

# ── images ──
GW_IMAGES=(
  "ghcr.io/daquv-core/quvi:${IMAGE_TAG}"
)

# ── check syft ──
if ! command -v syft &>/dev/null; then
  echo "ERROR: syft is not installed."
  echo ""
  echo "Install with:"
  echo "  curl -sSfL https://raw.githubusercontent.com/anchore/syft/main/install.sh | sh -s -- -b /usr/local/bin"
  echo ""
  echo "Or see: https://github.com/anchore/syft#installation"
  exit 1
fi

echo "========================================"
echo " SBOM Generator (CycloneDX 1.6)"
echo "  tag:    ${IMAGE_TAG}"
echo "========================================"

# ── helper: scan one docker image ──
scan_image() {
  local image="$1"
  local output="$2"

  if ! docker image inspect "$image" &>/dev/null; then
    echo "ERROR: Image not found: $image"
    echo "  Build it first, or specify --tag"
    exit 1
  fi

  echo "  Scanning image: $image"
  syft "$image" -o cyclonedx-json="$output" --quiet \
    --override-default-catalogers "language"
}

# ── generate bom.quvi-gw.json (quvi 이미지 — Java) ──
echo ""
echo "── Generating bom.quvi-gw.json ──"
GW_SBOMS=()
for img in "${GW_IMAGES[@]}"; do
  name=$(echo "$img" | sed 's|.*/||; s|:.*||')
  tmp="$TMP_DIR/${name}.json"
  scan_image "$img" "$tmp"
  GW_SBOMS+=("$tmp")
done

out="$LOCAL_SPEC_DIR/bom.quvi-gw.json"
python3 "$SCRIPT_DIR/merge_sbom.py" \
  -o "$out" --name "QUVI GW" "${GW_SBOMS[@]}"
publish "$out"
echo ""
echo "Done."
