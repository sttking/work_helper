# 이 저장소가 띄운 것만 끈다: 8020·8030·8199 의 java, 8040·8050 의 python. 다른 프로그램은 건드리지 않는다.
foreach ($port in 8020, 8030, 8199, 8040, 8050) {
    $conns = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue
    foreach ($c in $conns) {
        $p = Get-Process -Id $c.OwningProcess -ErrorAction SilentlyContinue
        if ($p -and $p.ProcessName -in @("java", "python")) {
            Write-Host "[stop] $port  $($p.ProcessName) pid=$($p.Id)"
            Stop-Process -Id $p.Id -Force -Confirm:$false
        }
    }
}
Write-Host "[stop] 끝. DB 컨테이너는 그대로 둔다."
