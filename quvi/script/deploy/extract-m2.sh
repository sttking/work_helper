#!/bin/bash
set -euo pipefail

# ============================================================
# Air-gap 환경용 clean .m2 추출 스크립트
# Usage: script/deploy/extract-m2.sh [quvi|quring-agent|quring-web|all]
# ============================================================

RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m'

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"
OUTPUT_DIR="$ROOT_DIR/airgap-m2"

usage() {
    echo "Usage: $0 [quvi|quring-agent|quring-web|all]"
    echo ""
    echo "Docker의 deps stage까지만 빌드하여 clean .m2/repository를 추출합니다."
    echo "결과물: $OUTPUT_DIR/<module>-m2.tar.gz"
    exit 1
}

extract_module() {
    local module="$1"
    local dockerfile="$2"
    local image_tag="m2-extract-${module}"
    local container_name="m2-extract-${module}-tmp"

    echo -e "${YELLOW}[$module] deps stage 빌드 중...${NC}"
    docker build \
        --target deps \
        -t "$image_tag" \
        -f "$dockerfile" \
        "$ROOT_DIR"

    echo -e "${YELLOW}[$module] .m2/repository 추출 중...${NC}"
    # 이전 임시 컨테이너 정리
    docker rm -f "$container_name" 2>/dev/null || true
    docker create --name "$container_name" "$image_tag" true
    docker cp "$container_name:/root/.m2/repository" "$OUTPUT_DIR/${module}-m2-repo"
    docker rm -f "$container_name"

    echo -e "${YELLOW}[$module] 압축 중...${NC}"
    tar -czf "$OUTPUT_DIR/${module}-m2.tar.gz" \
        -C "$OUTPUT_DIR" "${module}-m2-repo"
    rm -rf "$OUTPUT_DIR/${module}-m2-repo"

    # 빌드 이미지 정리
    docker rmi "$image_tag" 2>/dev/null || true

    echo -e "${GREEN}[$module] 완료 → $OUTPUT_DIR/${module}-m2.tar.gz${NC}"
}

merge_all() {
    echo -e "${YELLOW}[merge] 모든 모듈의 .m2를 통합 중...${NC}"

    local merged_dir="$OUTPUT_DIR/merged-m2-repo"
    rm -rf "$merged_dir"
    mkdir -p "$merged_dir"

    # 모듈 archive 만 합친다 — 이전 실행의 all-m2.tar.gz 를 glob 으로 집으면 빠진 artifact 가 되살아난다.
    for module in quvi quring-agent quring-web; do
        local archive="$OUTPUT_DIR/${module}-m2.tar.gz"
        local tmpdir
        tmpdir=$(mktemp -d)
        tar -xzf "$archive" -C "$tmpdir"
        # 두 모듈이 같은 좌표를 가지면 내용도 같으므로 덮어써도 된다.
        cp -a "$tmpdir/${module}-m2-repo/." "$merged_dir/"
        rm -rf "$tmpdir"
    done

    tar -czf "$OUTPUT_DIR/all-m2.tar.gz" \
        -C "$OUTPUT_DIR" "merged-m2-repo"
    rm -rf "$merged_dir"

    echo -e "${GREEN}[merge] 완료 → $OUTPUT_DIR/all-m2.tar.gz${NC}"
}

# ── Main ───────────────────────────────────────────────────
MODULE="${1:-}"

if [ -z "$MODULE" ]; then
    usage
fi

mkdir -p "$OUTPUT_DIR"

case "$MODULE" in
    quvi)
        extract_module "quvi" "$ROOT_DIR/quvi-data/Dockerfile"
        ;;
    quring-agent)
        extract_module "quring-agent" "$ROOT_DIR/quvi-agent/Dockerfile"
        ;;
    quring-web)
        extract_module "quring-web" "$ROOT_DIR/quvi-web/Dockerfile"
        ;;
    all)
        extract_module "quvi" "$ROOT_DIR/quvi-data/Dockerfile"
        extract_module "quring-agent" "$ROOT_DIR/quvi-agent/Dockerfile"
        extract_module "quring-web" "$ROOT_DIR/quvi-web/Dockerfile"
        merge_all
        ;;
    *)
        echo -e "${RED}Unknown module: $MODULE${NC}"
        usage
        ;;
esac

echo ""
echo -e "${GREEN}=== 추출 결과 ===${NC}"
ls -lh "$OUTPUT_DIR"/*.tar.gz
