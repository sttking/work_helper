# PC 가 켜질 때마다(로그인 없이도) 에이전트를 숨긴 창으로 띄우는 예약 작업을 등록한다. 관리자 PowerShell 에서 실행.
# 사용: .\local\install-autostart.ps1              → 작업 "work_helper-agent" 등록 (start.ps1 -Hidden -NoBridge)
#       .\local\install-autostart.ps1 -WithBridge  → 브리지도 같이 (그 PC 에서 Claude Code 로 답할 때만)
#       .\local\install-autostart.ps1 -Remove      → 작업 삭제
param([switch]$WithBridge, [switch]$Remove)

$taskName = "work_helper-agent"
$here = $PSScriptRoot
if ($Remove) {
    Unregister-ScheduledTask -TaskName $taskName -Confirm:$false -ErrorAction SilentlyContinue
    Write-Host "[autostart] $taskName 삭제"
    return
}
$args = "-NoProfile -ExecutionPolicy Bypass -File `"$here\start.ps1`" -Hidden" + $(if ($WithBridge) { "" } else { " -NoBridge" })
$action  = New-ScheduledTaskAction -Execute "powershell.exe" -Argument $args -WorkingDirectory (Split-Path $here)
# 부팅 뒤 Docker Desktop 이 뜰 시간을 준다 (DB 컨테이너가 그 안에 있다)
$trigger = New-ScheduledTaskTrigger -AtStartup
$trigger.Delay = "PT2M"
$settings = New-ScheduledTaskSettingsSet -ExecutionTimeLimit ([TimeSpan]::Zero) -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 2) `
    -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable
$user = "$env:USERDOMAIN\$env:USERNAME"
Write-Host "[autostart] 작업을 $user 계정으로 등록한다. 비밀번호를 물으면 Windows 로그인 비밀번호다 (로그인 없이 돌리려면 필요)."
Register-ScheduledTask -TaskName $taskName -Action $action -Trigger $trigger -Settings $settings -User $user -RunLevel Highest -Force | Out-Null
Write-Host "[autostart] 등록 끝. 지금 바로 시험: Start-ScheduledTask -TaskName $taskName ; 로그는 local\logs\"
