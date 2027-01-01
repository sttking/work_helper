# knowledge-mcp 서버 실행 (127.0.0.1:8040/mcp). 최초 1회: python -m venv .venv; .venv\Scripts\pip install "mcp[cli]"
$env:Path = "C:\Program Files\Git\cmd;$env:Path"
Set-Location $PSScriptRoot
& .\.venv\Scripts\python.exe server.py --host 127.0.0.1 --port 8040
