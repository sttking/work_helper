# llm-bridge 서버 (http://127.0.0.1:8050/v1/messages). Python 3.10+ 표준 라이브러리만 쓴다.
Set-Location $PSScriptRoot
$env:PYTHONIOENCODING = "utf-8"
& python bridge.py serve --port 8050 --timeout 900
