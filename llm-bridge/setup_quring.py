"""
quring-agent 에 로그인해 LLM 공급자(llm-bridge 또는 진짜 Anthropic)를 등록하고 기본 모델로 두고 연결 테스트까지 한다.

  python setup_quring.py                       # 브리지: http://127.0.0.1:8050/v1/messages, 키 'bridge'
  python setup_quring.py --url https://api.anthropic.com/v1/messages --api-key-env ANTHROPIC_API_KEY --name "Claude"

계정: local/.env.local 의 QUVI_AGENT_BOOTSTRAP_ADMIN_USER_ID / _PASSWORD. 첫 로그인이 비밀번호 변경을 요구하면 새 비밀번호를
만들어 .env.local 에 QUVI_ADMIN_PASSWORD 로 적어 둔다(그 뒤로는 그 값으로 로그인한다).
"""
from __future__ import annotations

import argparse
import base64
import json
import os
import secrets
import sys
import urllib.error
import urllib.request
from http.cookiejar import CookieJar
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")   # Windows 콘솔(cp949)에서 — 와 같은 글자가 깨지지 않게

ROOT = Path(__file__).resolve().parents[1]
ENV_LOCAL = ROOT / "local" / ".env.local"
AGENT = os.environ.get("QUVI_AGENT_URL", "http://localhost:8020")
MODEL_ID = "claude-opus-5-6"


def read_env() -> dict[str, str]:
    env: dict[str, str] = {}
    for line in ENV_LOCAL.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        env[k.strip()] = v.strip().strip('"')
    return env


def write_env_value(key: str, value: str) -> None:
    lines = ENV_LOCAL.read_text(encoding="utf-8").splitlines()
    out, found = [], False
    for line in lines:
        if line.split("=", 1)[0].strip() == key:
            out.append(f"{key}={value}")
            found = True
        else:
            out.append(line)
    if not found:
        out.append(f"{key}={value}")
    ENV_LOCAL.write_text("\n".join(out) + "\n", encoding="utf-8")


class Client:
    def __init__(self, base: str):
        self.base = base
        self.jar = CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))
        self.token: str | None = None

    def call(self, method: str, path: str, body: dict | None = None, auth: bool = True) -> tuple[int, dict | None]:
        data = json.dumps(body).encode("utf-8") if body is not None else None
        req = urllib.request.Request(self.base + path, data=data, method=method)
        if data is not None:
            req.add_header("Content-Type", "application/json")
        if auth and self.token:
            req.add_header("Authorization", "Bearer " + self.token)
        try:
            with self.opener.open(req, timeout=60) as res:
                raw = res.read()
                return res.status, (json.loads(raw) if raw else None)
        except urllib.error.HTTPError as e:
            raw = e.read()
            try:
                return e.code, json.loads(raw)
            except Exception:
                return e.code, {"raw": raw.decode("utf-8", "replace")}


def login(c: Client, env: dict[str, str]) -> None:
    user = env.get("QUVI_AGENT_BOOTSTRAP_ADMIN_USER_ID", "admin")
    candidates = [p for p in (env.get("QUVI_ADMIN_PASSWORD"), env.get("QUVI_AGENT_BOOTSTRAP_ADMIN_PASSWORD")) if p]
    last = None
    for pw in candidates:
        status, res = c.call("POST", "/api/auth/login", {"loginId": user, "password": pw}, auth=False)
        last = (status, res)
        if status != 200:
            continue
        step = res.get("status")
        if step == "changePassword":
            new_pw = base64.urlsafe_b64encode(secrets.token_bytes(15)).decode().rstrip("=") + "!a1"
            status, res = c.call("POST", "/api/auth/password", {"ticket": res.get("ticket"), "password": new_pw}, auth=False)
            if status != 200 or res.get("status") != "signedIn":
                sys.exit(f"password change failed: {status} {res}")
            write_env_value("QUVI_ADMIN_PASSWORD", new_pw)
            print(f"[setup] first sign-in: password changed and saved to {ENV_LOCAL.name} as QUVI_ADMIN_PASSWORD")
        elif step != "signedIn":
            sys.exit(f"login needs step {step} which this script does not handle")
        status, res = c.call("POST", "/api/auth/token", auth=False)
        if status != 200:
            sys.exit(f"token failed: {status} {res}")
        c.token = res["accessToken"]
        print(f"[setup] signed in as {user}")
        return
    sys.exit(f"login failed with every known password: {last}")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--name", default="Claude Code bridge")
    ap.add_argument("--url", default="http://127.0.0.1:8050/v1/messages")
    ap.add_argument("--api-key", default="bridge")
    ap.add_argument("--api-key-env", help="환경변수 이름 — 키를 명령줄에 두지 않으려면 이것을 쓴다")
    ap.add_argument("--model", default=MODEL_ID)
    ap.add_argument("--max-tokens", type=int, default=16000)
    ap.add_argument("--context-window", type=int, default=200_000)
    ap.add_argument("--no-test", action="store_true")
    a = ap.parse_args()
    api_key = os.environ.get(a.api_key_env, "") if a.api_key_env else a.api_key

    env = read_env()
    c = Client(AGENT)
    login(c, env)

    status, view = c.call("GET", "/api/admin/llm")
    if status != 200:
        sys.exit(f"cannot read LLM settings: {status} {view}")
    existing = next((p for p in view.get("providers", []) if p.get("name") == a.name), None)
    provider_body = {"name": a.name, "modelType": "claude", "url": a.url,
                     "credentials": {"type": "api_key", "api_key": api_key}}
    if existing:
        status, res = c.call("POST", f"/api/admin/llm/providers/{existing['id']}", provider_body)
        provider_id = existing["id"]
        print(f"[setup] provider updated: {provider_id} ({status})")
    else:
        status, res = c.call("POST", "/api/admin/llm/providers", provider_body)
        if status != 200:
            sys.exit(f"provider create failed: {status} {res}")
        status, view = c.call("GET", "/api/admin/llm")
        provider_id = next(p["id"] for p in view["providers"] if p["name"] == a.name)
        print(f"[setup] provider created: {provider_id}")

    status, view = c.call("GET", "/api/admin/llm")
    provider = next(p for p in view["providers"] if p["id"] == provider_id)
    model = next((m for m in provider.get("models", []) if m.get("modelName") == a.model), None)
    model_body = {"providerId": provider_id, "name": a.model, "modelName": a.model, "maxTokens": a.max_tokens,
                  "contextWindowTokens": a.context_window, "streaming": True}
    if model:
        c.call("POST", f"/api/admin/llm/models/{model['id']}", model_body)
        model_id = model["id"]
        print(f"[setup] model updated: {model_id}")
    else:
        status, res = c.call("POST", "/api/admin/llm/models", model_body)
        if status != 200:
            sys.exit(f"model create failed: {status} {res}")
        status, view = c.call("GET", "/api/admin/llm")
        provider = next(p for p in view["providers"] if p["id"] == provider_id)
        model_id = next(m["id"] for m in provider["models"] if m["modelName"] == a.model)
        print(f"[setup] model created: {model_id}")

    status, res = c.call("POST", "/api/admin/llm/default", {"modelId": model_id})
    print(f"[setup] default model set ({status})")

    if not a.no_test:
        # 시험은 저장한 공급자를 읽지 않고 body 의 종류·주소를 쓴다 — 자격만 providerId 로 저장된 것을 가져온다
        status, res = c.call("POST", "/api/admin/llm/test", {"providerId": provider_id, "modelType": "claude", "url": a.url,
                                                            "modelName": a.model, "maxTokens": 256})
        print(f"[setup] connection test: {status} {json.dumps(res, ensure_ascii=False)}")


if __name__ == "__main__":
    main()
