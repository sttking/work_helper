#!/usr/bin/env python3
"""
daquv API Key 서명 도구.

비대칭 서명으로 API Key를 발급한다. 개인키는 daquv만 보유하고, 공개키는 quvi 애플리케이션에 내장된다.
고객사가 소스 코드와 DB를 가지고 있어도 개인키 없이는 키를 위조할 수 없다.

V3 키 포맷 (기본, ML-DSA-65): {uuid}.{exp}.v3.mldsa65.{sig}
  - 서명 페이로드: "v3:mldsa65:{uuid}:{exp}". exp 는 필수 — 무기한 V3 키는 발급하지 않고 quvi 도 받지 않는다.
  - 검증하는 quvi 는 ML-DSA-65 공개키가 든 빌드이고 JDK 17.0.21 이상이어야 한다. 그보다 옛 quvi 에는 V2 로 발급한다.
  - 서명 라이브러리는 cryptography 51 이상에서 확인했다.

V2 키 포맷 (--alg ed25519, Ed25519): {uuid}.{exp}.{installationId}.{sig}
  - exp: epoch seconds (0 = 무기한)
  - 서명 페이로드: "v2:{uuid}:{exp}:{installationId}"
  - exp가 서명에 포함되므로 DB의 expires_at을 고쳐도 우회할 수 없다.
  - installationId 세그먼트는 포맷 하위호환용으로 남기지만 발급 시 항상 빈 값이며
    quvi 검증에서도 쓰이지 않는다 (설치 바인딩 폐기 — on-prem 에서 강제 불가).

Usage:
    python sign_api_key.py generate-keypair            # ML-DSA-65 키쌍 최초 생성 (개인키가 이미 있으면 거절)
    python sign_api_key.py generate-keypair --alg ed25519 --rotate   # 의도된 Ed25519 서명키 회전
    python sign_api_key.py sign --key-name <name> --expires-at <ISO>
    python sign_api_key.py sign --alg ed25519 --key-name <name> --no-expiry   # V3 를 검증하지 못하는 quvi 용
"""

import argparse
import base64
import hashlib
import os
import sys
import uuid
from datetime import datetime, timezone
from zoneinfo import ZoneInfo
from pathlib import Path

from cryptography.hazmat.primitives.asymmetric.ed25519 import (
    Ed25519PrivateKey,
)
from cryptography.hazmat.primitives.asymmetric.mldsa import MLDSA65PrivateKey
from cryptography.hazmat.primitives import serialization

ALG_MLDSA65 = "mldsa65"
ALG_ED25519 = "ed25519"

SCRIPT_DIR = Path(__file__).parent
QUVI_KEYS_DIR = SCRIPT_DIR.parent / "quvi-data" / "src" / "main" / "resources" / "keys"
# 파일 이름은 quvi-data 가 읽는 classpath 이름과 같다 (SignedKeyVerifier).
KEY_FILE_STEM = {ALG_ED25519: "daquv-signing", ALG_MLDSA65: "daquv-signing-mldsa65"}


def private_key_path(alg: str) -> Path:
    return SCRIPT_DIR / f"{KEY_FILE_STEM[alg]}.key"


def public_key_paths(alg: str) -> tuple:
    name = f"{KEY_FILE_STEM[alg]}.pub"
    return SCRIPT_DIR / name, QUVI_KEYS_DIR / name


def load_private_key(alg: str):
    path = private_key_path(alg)
    if not path.exists():
        print(f"Error: Private key not found at {path}", file=sys.stderr)
        print(f"Run 'generate-keypair --alg {alg}' first.", file=sys.stderr)
        sys.exit(1)
    raw = base64.b64decode(path.read_text().strip())
    # ML-DSA 개인키는 32바이트 seed 로 둔다 — 확장 키보다 짧고 같은 키를 그대로 되살린다.
    if alg == ALG_MLDSA65:
        return MLDSA65PrivateKey.from_seed_bytes(raw)
    return Ed25519PrivateKey.from_private_bytes(raw)


def sign_payload_v2(
    private_key: Ed25519PrivateKey,
    uuid_str: str,
    exp_epoch: int,
    installation_id: str,
) -> str:
    """v2:{uuid}:{exp}:{installationId} 을 서명하여 base64url 인코딩된 서명을 반환한다."""
    payload = f"v2:{uuid_str}:{exp_epoch}:{installation_id}".encode("utf-8")
    signature = private_key.sign(payload)
    return base64.urlsafe_b64encode(signature).decode("ascii").rstrip("=")


def sign_payload_v3(private_key: MLDSA65PrivateKey, uuid_str: str, exp_epoch: int) -> str:
    """v3:mldsa65:{uuid}:{exp} 을 서명하여 base64url 인코딩된 서명을 반환한다."""
    payload = f"v3:{ALG_MLDSA65}:{uuid_str}:{exp_epoch}".encode("utf-8")
    return base64.urlsafe_b64encode(private_key.sign(payload)).decode("ascii").rstrip("=")


def parse_expires_at(iso_str: str) -> int:
    """ISO 8601 문자열을 epoch seconds로 변환. 타임존이 없으면 UTC로 간주."""
    dt = datetime.fromisoformat(iso_str)
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return int(dt.timestamp())


def write_private_key(path: Path, text: str) -> None:
    # write_text 는 umask(보통 0644)를 따른다 — 만들 때부터 0600 으로 열고, 이미 있던 파일(회전)도 0600 으로 되돌린다.
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as f:
        os.fchmod(f.fileno(), 0o600)
        f.write(text)


def cmd_generate_keypair(args):
    alg = args.alg
    private_path = private_key_path(alg)
    public_script, public_quvi = public_key_paths(alg)
    # 개인키는 git 에 없어 이 파일이 유일한 사본이다 — 덮어쓰면 현장에 발급된 그 알고리즘의 전 키가 검증 실패한다. 회전은 명시한 때만.
    if private_path.exists() and not args.rotate:
        print(f"Error: Private key already exists at {private_path}", file=sys.stderr)
        print("generate-keypair 는 현장에 발급된 이 알고리즘의 모든 키를 무효화한다. 덮어쓸 파일:", file=sys.stderr)
        for path in (private_path, public_script, public_quvi):
            print(f"  · {path}", file=sys.stderr)
        print("의도된 서명키 회전이면 --rotate 를 붙여 다시 실행할 것.", file=sys.stderr)
        sys.exit(1)

    if alg == ALG_MLDSA65:
        private_key = MLDSA65PrivateKey.generate()
        private_bytes = private_key.private_bytes_raw()
        # quvi-data 는 X.509 SubjectPublicKeyInfo 로 읽는다 (KeyFactory "ML-DSA").
        public_bytes = private_key.public_key().public_bytes(
            serialization.Encoding.DER,
            serialization.PublicFormat.SubjectPublicKeyInfo,
        )
    else:
        private_key = Ed25519PrivateKey.generate()
        private_bytes = private_key.private_bytes(
            serialization.Encoding.Raw,
            serialization.PrivateFormat.Raw,
            serialization.NoEncryption(),
        )
        public_bytes = private_key.public_key().public_bytes(
            serialization.Encoding.Raw,
            serialization.PublicFormat.Raw,
        )

    private_b64 = base64.b64encode(private_bytes).decode("ascii")
    public_b64 = base64.b64encode(public_bytes).decode("ascii")

    write_private_key(private_path, private_b64 + "\n")
    print(f"Private key saved: {private_path}")

    public_script.write_text(public_b64 + "\n")
    print(f"Public key saved: {public_script}")

    public_quvi.parent.mkdir(parents=True, exist_ok=True)
    public_quvi.write_text(public_b64 + "\n")
    print(f"Public key copied: {public_quvi}")

    print()
    print(f"IMPORTANT: Keep {private_path.name} private. Never deploy to customer servers.")


def cmd_sign(args):
    if not args.no_expiry and not args.expires_at:
        print("Error: --expires-at or --no-expiry is required", file=sys.stderr)
        sys.exit(1)
    if args.alg == ALG_MLDSA65 and args.no_expiry:
        print("Error: V3(ML-DSA-65) 키는 무기한으로 발급하지 않는다 — --expires-at 를 줄 것", file=sys.stderr)
        sys.exit(1)

    exp_epoch = 0 if args.no_expiry else parse_expires_at(args.expires_at)

    private_key = load_private_key(args.alg)
    uuid_str = str(uuid.uuid4())
    if args.alg == ALG_MLDSA65:
        full_key = f"{uuid_str}.{exp_epoch}.v3.{ALG_MLDSA65}.{sign_payload_v3(private_key, uuid_str, exp_epoch)}"
    else:
        # installationId 세그먼트는 빈 값으로 발급. 포맷(4-part)·서명은 유지되지만 검증에는 쓰이지 않는다.
        sig = sign_payload_v2(private_key, uuid_str, exp_epoch, "")
        full_key = f"{uuid_str}.{exp_epoch}..{sig}"

    # DB 에는 키 전문이 아니라 SHA-256 hex 와 앞 12자(목록 표시용)만 넣는다 — 이 출력이 키 전문을 볼 수 있는 유일한 자리다.
    key_hash = hashlib.sha256(full_key.encode("utf-8")).hexdigest()
    key_prefix = full_key[:12]

    print(f"API Key: {full_key}")
    print("  (DB 에는 해시만 저장된다 — 이 키 문자열은 지금 전달하고 따로 보관할 것)")
    print(f"  uuid           : {uuid_str}")
    print(f"  exp (epoch)    : {exp_epoch}" + (" (no expiry)" if exp_epoch == 0 else ""))
    print()

    # DB의 expires_at 컬럼은 UI 표시용. 실제 만료 검증은 서명의 exp로 이루어진다.
    # 입력 문자열을 그대로 옮기지 않고 서명에 박힌 exp 를 quvi-data 서버의 시간대로 적는다 — quvi-data 도 그 칸을 서버 시간대로 채운다
    # (ApiKeyToken.expiryOf). 그대로 옮기면 시간대 없는 입력은 UTC 로 서명되는데 화면엔 서버 시각으로 읽혀 KST 에서 9시간 이르다.
    shown = (datetime.fromtimestamp(exp_epoch, ZoneInfo(args.server_zone)).strftime("%Y-%m-%dT%H:%M:%S")
             if exp_epoch else None)
    psql_expires = f"'{shown}'" if shown else "NULL"
    ora_expires = (
        f"TO_TIMESTAMP('{shown}', 'YYYY-MM-DD\"T\"HH24:MI:SS')"
        if shown
        else "NULL"
    )
    # 라벨은 자유 문자열이라 작은따옴표를 겹쳐 SQL 문자열 리터럴로 적는다 — 그대로 넣으면 O'Brien 같은 라벨이 문장을 깨거나 바꾼다.
    key_name_sql = args.key_name.replace("'", "''")
    # ⛔ quvi_api_key 에 user 바인딩 컬럼을 되살리지 말 것 — 키는 user 에 묶이지 않고,
    # 가장 대상은 매 REST 호출의 X-Quvi-User-Id 헤더가 결정한다.
    print("-- SQL (PostgreSQL)")
    print(f"""INSERT INTO quvi_api_key (id, key_hash, key_prefix, key_name, created_at, expires_at, status)
VALUES (nextval('seq_quvi_api_key'), '{key_hash}', '{key_prefix}', '{key_name_sql}', CURRENT_TIMESTAMP, {psql_expires}, 'ACTIVE');""")
    print()
    print("-- SQL (Oracle)")
    print(f"""INSERT INTO quvi_api_key (id, key_hash, key_prefix, key_name, created_at, expires_at, status)
VALUES (seq_quvi_api_key.NEXTVAL, '{key_hash}', '{key_prefix}', '{key_name_sql}', SYSDATE, {ora_expires}, 'ACTIVE');""")


OVERVIEW = """\
daquv API Key 서명 도구 (V3 기본, V2 는 --alg ed25519)

서명된 API Key 를 발급한다. 키 생성 = 서명 = daquv 개인키(daquv-signing-mldsa65.key / daquv-signing.key)
보유가 필요하며, 개인키가 있는 이 위치에서만 발급 가능하다. quvi 런타임은 이미지에 내장된
공개키로 '검증만' 한다.

서브커맨드
  sign              새 API Key 발급. DB 는 건드리지 않고 키 문자열 + INSERT SQL 을 출력하며,
                    INSERT 는 고객사 DBA 가 quvi DB 에 실행한다.  (일상 작업은 이것만 사용)
  generate-keypair  서명키 회전(키쌍 재생성). 기존 키를 덮어쓰고 현장의 전 키를 무효화하므로
                    평상시 실행 금지 — 최초 부트스트랩 / 의도된 회전 전용.
                    개인키가 이미 있으면 --rotate 없이는 거절한다.

빠른 시작
  python sign_api_key.py sign \\
      --key-name <어느-시스템에-주는지> \\
      --expires-at 2027-06-15T00:00:00      # V3 는 만료 필수. 무기한은 --alg ed25519 --no-expiry (V2) 만

  · --key-name        키 정체성 라벨 (quvi_api_key.key_name 에 저장)
  · --expires-at      서명에 박히는 만료 상한 (연장 불가). --no-expiry 는 V2(--alg ed25519) 만

출력된 INSERT SQL(PostgreSQL · Oracle) 중 대상 DB 용을 DBA 에게 전달해 실행한다.

옵션 전체:  python sign_api_key.py sign -h
"""


def main():
    parser = argparse.ArgumentParser(
        prog="sign_api_key.py",
        description="daquv API Key 서명 도구. ML-DSA-65(V3, 기본) 또는 Ed25519(V2) 개인키로 API Key 를 발급한다.",
        epilog=(
            "발급 모델\n"
            "  · 키 생성 = 서명 = daquv 개인키(daquv-signing-mldsa65.key, V2 는 daquv-signing.key) 보유 필요.\n"
            "    개인키가 있는 이 위치에서만 발급 가능. quvi 런타임은 공개키로 '검증만' 한다.\n"
            "  · 'sign' 은 DB 를 건드리지 않는다 — 키 문자열 + INSERT SQL 을 출력만 하며,\n"
            "    INSERT 는 고객사 DBA 가 quvi DB 에 실행한다.\n"
            "\n"
            "일상 발급은 'sign' 만 쓴다. 'generate-keypair' 는 서명키 회전용 — 평상시 실행 금지.\n"
            "\n"
            "빠른 시작\n"
            "  python sign_api_key.py sign --key-name <시스템명> \\\n"
            "      --expires-at 2027-06-15T00:00:00\n"
            "  (V3 는 만료 필수. 무기한은 V2 만: --alg ed25519 --no-expiry)\n"
            "\n"
            "서브커맨드 상세:  sign_api_key.py sign -h   /   sign_api_key.py generate-keypair -h"
        ),
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    sub = parser.add_subparsers(dest="command", metavar="{generate-keypair,sign}")

    keypair_parser = sub.add_parser(
        "generate-keypair",
        help="서명 키쌍 생성 (최초 생성 또는 서명키 회전 — 평상시 사용 금지)",
        description="새 키쌍을 생성한다(기본 ML-DSA-65). 그 알고리즘의 개인키가 이미 있으면 --rotate 없이는 거절한다.",
        epilog=(
            "⚠️  발급 도구가 아니라 '서명키 회전' 작업이다. 덮어쓰는 파일 3개 (ed25519 는 이름에 -mldsa65 없음):\n"
            "    · script/daquv-signing-mldsa65.key                        (개인키)\n"
            "    · script/daquv-signing-mldsa65.pub                        (공개키)\n"
            "    · quvi-data/src/main/resources/keys/daquv-signing-mldsa65.pub  (quvi 이미지 검증용)\n"
            "\n"
            "영향: 현장에 이미 발급된 모든 키는 옛 개인키 서명이라, 새 공개키로 교체된 quvi 가\n"
            "      배포되는 순간 전부 검증 실패(일괄 무효화)한다. 회전은 반드시\n"
            "      [키쌍 재생성 → quvi 재빌드/재배포 → 전 키 재발급 → DBA 재INSERT] 를 한 세트로 수행.\n"
            "정당한 사용처: (1) 최초 부트스트랩, (2) 의도된 서명키 회전(유출/정책). 그 외엔 실행 금지.\n"
            "개인키가 이미 있으면 --rotate 를 붙이지 않는 한 아무것도 덮어쓰지 않고 거절한다."
        ),
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    keypair_parser.add_argument(
        "--alg", choices=[ALG_MLDSA65, ALG_ED25519], default=ALG_MLDSA65,
        help="키쌍의 알고리즘. 기본값: mldsa65 (V3 발급용)",
    )
    keypair_parser.add_argument(
        "--rotate", action="store_true",
        help="개인키가 이미 있어도 덮어쓴다 (서명키 회전). 현장의 전 키가 무효화된다.",
    )

    sign_parser = sub.add_parser(
        "sign",
        help="새 서명된 API Key 발급 (기본 V3)",
        description="서명된 API Key 1개를 발급한다(기본 V3 ML-DSA-65). DB 는 건드리지 않고 키 + INSERT SQL 을 출력한다.",
        epilog=(
            "출력물:\n"
            "  · API Key 문자열   — 연동 시스템에 전달 (HTTP 호출 시 Authorization: Bearer <key>)\n"
            "  · INSERT SQL (PostgreSQL / Oracle) — 고객사 DBA 가 quvi DB 에 실행\n"
            "\n"
            "예시:\n"
            "  sign_api_key.py sign --key-name quring-agent \\\n"
            "      --expires-at 2027-06-15T00:00:00\n"
            "  sign_api_key.py sign --alg ed25519 --key-name batch-loader --no-expiry"
        ),
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    sign_parser.add_argument(
        "--key-name", default="signed-key",
        help="키 정체성 라벨(어느 시스템/채널에 발급하는지). quvi_api_key.key_name 에 저장. "
             "키↔user 바인딩은 없음 — 가장 대상은 호출마다 X-Quvi-User-Id 헤더가 결정. 기본값: signed-key",
    )
    # 둘을 함께 받으면 키는 exp=0(무기한)으로 서명되는데 SQL 은 입력한 날짜를 적어, 화면이 서명이 지키지 않을 만료를 보였다.
    expiry = sign_parser.add_mutually_exclusive_group(required=True)
    expiry.add_argument(
        "--expires-at", default=None,
        help="만료 시각 ISO 8601 (예: 2027-06-15T00:00:00, 타임존 없으면 UTC). 서명에 박히는 만료 "
             "상한이라 연장 불가. --expires-at 또는 --no-expiry 중 하나 필수.",
    )
    expiry.add_argument(
        "--no-expiry", action="store_true",
        help="무기한 키 (exp=0). V2(--alg ed25519) 만. --expires-at 와 택일.",
    )
    sign_parser.add_argument(
        "--alg", choices=[ALG_MLDSA65, ALG_ED25519], default=ALG_MLDSA65,
        help="서명 알고리즘. mldsa65 = V3 (만료 필수, JDK 17.0.21 이상 + ML-DSA 공개키가 든 quvi 필요), "
             "ed25519 = V2 (그보다 옛 quvi 용). 기본값: mldsa65",
    )
    sign_parser.add_argument(
        "--server-zone", default="Asia/Seoul",
        help="이 키를 쓸 quvi 서버의 시간대(IANA). 화면용 expires_at 칸을 서명된 exp 의 그 시간대 시각으로 적는다. 기본값: Asia/Seoul",
    )

    args = parser.parse_args()

    if args.command == "generate-keypair":
        cmd_generate_keypair(args)
    elif args.command == "sign":
        cmd_sign(args)
    else:
        print(OVERVIEW)
        sys.exit(1)


if __name__ == "__main__":
    main()
