param(
    [Parameter(Mandatory = $true)]
    [string]$AppDir,
    [string]$ExpectedVersion = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
try { $PSNativeCommandUseErrorActionPreference = $false } catch {}

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$Exe = Join-Path $AppDir 'zoneblade.exe'
$VerifyConfig = Join-Path $ScriptDir 'verify_config.py'
$MockServices = Join-Path $ScriptDir 'mock_services.py'
$ApiPort = 18100
$HttpPort = 18090
$RegPath = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings'
$AppData = Join-Path $env:APPDATA 'zoneblade'
$AppDataBackup = Join-Path $env:RUNNER_TEMP ("zoneblade-appdata-backup-" + $PID)
$Root = Join-Path $env:RUNNER_TEMP ("tomato-ci-windows-" + $PID)
$Evidence = Join-Path $env:RUNNER_TEMP 'desktop-windows-evidence'
$Logs = Join-Path $Evidence 'logs'

New-Item -ItemType Directory -Force -Path $Root, $Evidence, $Logs | Out-Null
Remove-Item -Recurse -Force -LiteralPath $AppDataBackup -ErrorAction SilentlyContinue

$Global:TotalFailures = 0
$Global:ModeFailures = 0
$Global:Mode = 'preflight'
$Global:ModesTested = 0
$Global:ModesPassed = 0
$Global:AppProc = $null
$Global:MockProc = $null
$script:VersionOutput = ''
$script:AppDataExisted = $false
$script:HaveRegistryBackup = $false
$script:OrigProxyEnable = $null
$script:OrigProxyServer = $null
$script:OrigProxyOverride = $null

function Write-Ok {
    param([string]$Message)
    Write-Host "PASS [windows][$($Global:Mode)] $Message"
}

function Write-Bad {
    param([string]$Message)
    Write-Host "FAIL [windows][$($Global:Mode)] $Message"
    $Global:ModeFailures++
    $Global:TotalFailures++
}

function Check-True {
    param([bool]$Condition, [string]$Label)
    if ($Condition) { Write-Ok $Label } else { Write-Bad $Label }
}

function Check-Contains {
    param([string]$Text, [string]$Needle, [string]$Label)
    if ($Text -and $Text.Contains($Needle)) {
        Write-Ok $Label
    } else {
        Write-Bad "$Label (missing: $Needle)"
    }
}

function Check-Equal {
    param([string]$Actual, [string]$Expected, [string]$Label)
    if ($Actual -ceq $Expected) {
        Write-Ok $Label
    } else {
        Write-Bad "$Label (expected [$Expected], got [$Actual])"
    }
}

function Invoke-Cli {
    param([string[]]$Arguments)
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $Exe
    $psi.Arguments = '--cli ' + ($Arguments -join ' ')
    $psi.UseShellExecute = $false
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.CreateNoWindow = $true
    $psi.WorkingDirectory = $AppDir
    $process = [System.Diagnostics.Process]::Start($psi)
    $stdout = $process.StandardOutput.ReadToEnd()
    $stderr = $process.StandardError.ReadToEnd()
    if (-not $process.WaitForExit(15000)) {
        try { $process.Kill() } catch {}
        return [pscustomobject]@{ ExitCode = -1; Text = $stdout + $stderr + "`n[TIMEOUT]" }
    }
    return [pscustomobject]@{ ExitCode = $process.ExitCode; Text = $stdout + $stderr; StdOut = $stdout; StdErr = $stderr }
}

function Run-Curl {
    param([string[]]$CurlArgs)
    $previousErrorAction = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $raw = @(& curl.exe @CurlArgs 2>&1)
        $rc = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previousErrorAction
    }
    $text = ($raw | ForEach-Object { $_.ToString() }) -join "`n"
    return [pscustomobject]@{ ExitCode = $rc; Output = $text.TrimEnd() }
}

function Test-CommandLineContainsPath {
    param([string]$CommandLine, [string]$TargetPath)
    if (-not $CommandLine -or -not $TargetPath) { return $false }
    $normalizedCommand = $CommandLine.Replace('/', '\').ToLowerInvariant()
    $normalizedPath = $TargetPath.Replace('/', '\').ToLowerInvariant()
    return $normalizedCommand.Contains($normalizedPath)
}

function Get-ProxyRegistrySnapshot {
    $props = Get-ItemProperty -Path $RegPath
    $enable = if ($props.PSObject.Properties.Name -contains 'ProxyEnable') { [string]$props.ProxyEnable } else { '<missing>' }
    $server = if ($props.PSObject.Properties.Name -contains 'ProxyServer') { [string]$props.ProxyServer } else { '<missing>' }
    $override = if ($props.PSObject.Properties.Name -contains 'ProxyOverride') { [string]$props.ProxyOverride } else { '<missing>' }
    return [pscustomobject]@{ ProxyEnable = $enable; ProxyServer = $server; ProxyOverride = $override }
}

function Restore-ProxyRegistry {
    if (-not $script:HaveRegistryBackup) { return }
    if ($null -ne $script:OrigProxyEnable) {
        Set-ItemProperty -Path $RegPath -Name ProxyEnable -Value $script:OrigProxyEnable
    } else {
        Remove-ItemProperty -Path $RegPath -Name ProxyEnable -ErrorAction SilentlyContinue
    }
    if ($null -ne $script:OrigProxyServer) {
        Set-ItemProperty -Path $RegPath -Name ProxyServer -Value $script:OrigProxyServer
    } else {
        Remove-ItemProperty -Path $RegPath -Name ProxyServer -ErrorAction SilentlyContinue
    }
    if ($null -ne $script:OrigProxyOverride) {
        Set-ItemProperty -Path $RegPath -Name ProxyOverride -Value $script:OrigProxyOverride
    } else {
        Remove-ItemProperty -Path $RegPath -Name ProxyOverride -ErrorAction SilentlyContinue
    }
}

function Stop-SingBoxForProfile {
    try {
        $remaining = @(Get-CimInstance Win32_Process -Filter "Name = 'sing-box.exe'" -ErrorAction SilentlyContinue |
            Where-Object { Test-CommandLineContainsPath -CommandLine $_.CommandLine -TargetPath $AppData })
        foreach ($proc in $remaining) {
            try { Stop-Process -Id $proc.ProcessId -Force -ErrorAction SilentlyContinue } catch {}
            Start-Sleep -Milliseconds 100
            if (Get-Process -Id $proc.ProcessId -ErrorAction SilentlyContinue) {
                try {
                    $tk = Start-Process -FilePath 'taskkill.exe' -ArgumentList @('/PID', "$($proc.ProcessId)", '/F') -Verb RunAs -WindowStyle Hidden -PassThru
                    $null = $tk.WaitForExit(10000)
                } catch {}
            }
        }
    } catch {}
}

function Stop-AppProcess {
    if ($Global:AppProc) {
        try {
            if (-not $Global:AppProc.HasExited) {
                $null = Invoke-Cli @('quit')
                for ($i = 0; $i -lt 80; $i++) {
                    if ($Global:AppProc.HasExited) { break }
                    Start-Sleep -Milliseconds 250
                }
                if (-not $Global:AppProc.HasExited) {
                    try { $Global:AppProc.Kill($true) } catch { try { $Global:AppProc.Kill() } catch {} }
                }
            }
            $null = $Global:AppProc.WaitForExit(5000)
        } catch {}
        $Global:AppProc = $null
    }
}

function Stop-MockProcess {
    if ($Global:MockProc) {
        try {
            if (-not $Global:MockProc.HasExited) {
                Stop-Process -Id $Global:MockProc.Id -Force -ErrorAction SilentlyContinue
                $null = $Global:MockProc.WaitForExit(5000)
            }
        } catch {}
        $Global:MockProc = $null
    }
}

function Invoke-Cleanup {
    try { Stop-AppProcess } catch {}
    try { Stop-SingBoxForProfile } catch {}
    try { Stop-MockProcess } catch {}
    try { Restore-ProxyRegistry } catch {}
    try {
        if (Test-Path -LiteralPath $AppData) {
            Remove-Item -Recurse -Force -LiteralPath $AppData -ErrorAction SilentlyContinue
        }
        if ($script:AppDataExisted -and (Test-Path -LiteralPath $AppDataBackup)) {
            Move-Item -LiteralPath $AppDataBackup -Destination $AppData -Force
        }
    } catch {}
    Remove-Item -Recurse -Force -LiteralPath $Root -ErrorAction SilentlyContinue
}

function Write-Profile {
    param([string]$ConfigMode, [string]$UseSystemProxy, [int]$Port)
    $ini = @"
[General]
autoConnect=false
autoReconnect=false
autoStart=false
country=GB
mode=$ConfigMode
useSystemProxy=$UseSystemProxy
proxyInbound=mixed
proxyPort=$Port
blockQuic=false
blockIpv6=false
bypassList="127.0.0.1/32,1.1.1.1/32"
logLevel=debug
connectTimeoutSec=5
tunMtu=1500
tunStack=gvisor
tunStrictRoute=true
singBoxPath=
upstreamProxy=
dnsProvider=cloudflare
"@
    Set-Content -LiteralPath (Join-Path $AppData 'settings.ini') -Value $ini -Encoding ascii
    $session = '{"deviceId":"dev-ci-001","accessToken":"at-ci-001","accessTokenExpiresAt":"2035-01-01T00:00:00.000Z","refreshToken":"rt-ci-001-01234567890123456789","plan":"free","account":null,"label":"Tomato VPN Desktop (CI)"}'
    Set-Content -LiteralPath (Join-Path $AppData 'session.json') -Value $session -Encoding ascii
    foreach ($name in @('sing-box.json', 'sing-box.pid', 'system-proxy.active')) {
        $path = Join-Path $AppData $name
        if (Test-Path -LiteralPath $path) { Remove-Item -Force -LiteralPath $path -ErrorAction SilentlyContinue }
    }
}

function Invoke-LocalProxyCurl {
    param([string]$ModeLabel, [int]$Port)
    $bodyFile = Join-Path $Evidence "$ModeLabel-proxy-body.txt"
    $curlLog = Join-Path $Evidence "$ModeLabel-proxy-curl.log"
    $result = Run-Curl @('-v', '-sS', '--max-time', '15', '-x', "http://127.0.0.1:$Port", '-o', $bodyFile, "http://127.0.0.1:$HttpPort/hello.txt")
    Set-Content -LiteralPath $curlLog -Value $result.Output -Encoding utf8
    $body = ''
    if (Test-Path -LiteralPath $bodyFile) {
        $body = (Get-Content -Raw -LiteralPath $bodyFile).TrimEnd()
    }
    Check-Equal $body 'hello-through-tomato-ci' "data path through $ModeLabel local inbound (curl rc=$($result.ExitCode))"
}

function Invoke-Mode {
    param(
        [string]$Label,
        [string]$ConfigMode,
        [string]$Method,
        [string]$UseSystemProxy,
        [int]$Port
    )
    $Global:Mode = $Label
    $Global:ModeFailures = 0
    $eid = Join-Path $Evidence $Label
    $cfgPath = Join-Path $AppData 'sing-box.json'
    $marker = Join-Path $AppData 'system-proxy.active'

    Write-Host "=== BEGIN windows mode $Label (config_mode=$ConfigMode method=$Method useSystemProxy=$UseSystemProxy port=$Port) ==="
    Write-Profile -ConfigMode $ConfigMode -UseSystemProxy $UseSystemProxy -Port $Port
    Copy-Item -Force -LiteralPath (Join-Path $AppData 'settings.ini') -Destination "$eid-settings.ini"
    Copy-Item -Force -LiteralPath (Join-Path $AppData 'session.json') -Destination "$eid-session.json"

    $appOut = Join-Path $Logs "$Label-app.out.log"
    $appErr = Join-Path $Logs "$Label-app.err.log"
    $Global:AppProc = Start-Process -FilePath $Exe -WorkingDirectory $AppDir -PassThru -RedirectStandardOutput $appOut -RedirectStandardError $appErr

    $statusBefore = ''
    $controlled = $false
    for ($i = 0; $i -lt 120; $i++) {
        if ($Global:AppProc.HasExited) { break }
        $cli = Invoke-Cli @('status')
        if ($cli.Text -match '(?m)^Connection method:') {
            $statusBefore = $cli.Text.Trim()
            $controlled = $true
            break
        }
        Start-Sleep -Milliseconds 250
    }
    Set-Content -LiteralPath "$eid-before-status.txt" -Value $statusBefore -Encoding utf8
    Check-True $controlled 'app started and control socket reachable'
    Check-Contains $statusBefore "Connection method: $Method" "before connect: connection method is $Method"
    Check-Contains $statusBefore 'Proxy inbound: mixed' 'before connect: proxy inbound is mixed'
    Check-Contains $statusBefore 'Signed in: yes' 'before connect: signed in with fake CI session'
    Check-Contains $statusBefore 'Country: United Kingdom (GB)' 'before connect: selected country GB'

    $connect = Invoke-Cli @('connect')
    Set-Content -LiteralPath "$eid-connect.txt" -Value $connect.Text -Encoding utf8
    Check-True ($connect.Text.Trim().StartsWith('Connecting')) "CLI connect accepted (got: $($connect.Text.Trim()))"

    $ready = $false
    $controller = ''
    $secret = ''
    for ($i = 0; $i -lt 100; $i++) {
        if ($Global:AppProc.HasExited) { break }
        if (Test-Path -LiteralPath $cfgPath) {
            try {
                $cfgObj = Get-Content -Raw -LiteralPath $cfgPath | ConvertFrom-Json
                $controller = [string]$cfgObj.experimental.clash_api.external_controller
                $secret = [string]$cfgObj.experimental.clash_api.secret
                if ($controller -and $secret) {
                    $version = Run-Curl @('--noproxy', '*', '-fsS', '--connect-timeout', '1', '--max-time', '1', '-H', "Authorization: Bearer $secret", "http://$controller/version")
                    if ($version.ExitCode -eq 0) {
                        Set-Content -LiteralPath "$eid-clash-version.json" -Value $version.Output -Encoding utf8
                        $ready = $true
                        break
                    }
                }
            } catch {}
        }
        Start-Sleep -Milliseconds 250
    }
    if ($ready) {
        $versionText = (Get-Content -Raw -LiteralPath "$eid-clash-version.json").Trim()
        Write-Ok "sing-box ready via Clash API $controller ($versionText)"
    } else {
        Write-Bad 'sing-box ready via Clash API'
        if (Test-Path -LiteralPath $appOut) { Get-Content -LiteralPath $appOut -Tail 40 | Write-Host }
        if (Test-Path -LiteralPath $appErr) { Get-Content -LiteralPath $appErr -Tail 40 | Write-Host }
    }

    $statusAfter = ''
    $statusReachable = $false
    for ($i = 0; $i -lt 40; $i++) {
        $statusAfter = (Invoke-Cli @('status')).Text.Trim()
        if ($statusAfter -match '(?m)^Connection method:') {
            $statusReachable = $true
            break
        }
        $Global:AppProc.Refresh()
        if ($Global:AppProc.HasExited) { break }
        Start-Sleep -Milliseconds 250
    }
    Set-Content -LiteralPath "$eid-after-connect-status.txt" -Value $statusAfter -Encoding utf8
    Check-True $statusReachable 'connected status: control socket reachable'
    Check-Contains $statusAfter "Connection method: $Method" "connected status: connection method is $Method"
    Check-Contains $statusAfter 'Proxy inbound: mixed' 'connected status: proxy inbound is mixed'
    $Global:AppProc.Refresh()
    if ($Global:AppProc.HasExited) {
        $exitInfo = "pid=$($Global:AppProc.Id) exited=true exitCode=$($Global:AppProc.ExitCode)"
        Set-Content -LiteralPath "$eid-app-after-connect.txt" -Value $exitInfo -Encoding utf8
        Write-Bad "app process still running after connect ($exitInfo)"
        try {
            $since = (Get-Date).AddMinutes(-5)
            $events = @(Get-WinEvent -FilterHashtable @{LogName = 'Application'; StartTime = $since} -ErrorAction SilentlyContinue |
                Where-Object { $_.Message -match 'zoneblade' -or $_.ProviderName -match 'Application Error|Windows Error Reporting' } |
                Select-Object -First 10 | Format-List TimeCreated, ProviderName, Id, Message | Out-String)
            Set-Content -LiteralPath "$eid-app-crash-events.txt" -Value ($events -join "`n") -Encoding utf8
        } catch {}
    } else {
        Set-Content -LiteralPath "$eid-app-after-connect.txt" -Value "pid=$($Global:AppProc.Id) exited=false" -Encoding utf8
        Write-Ok 'app process still running after connect'
    }

    if ($ready) {
        Copy-Item -Force -LiteralPath $cfgPath -Destination "$eid-sing-box.json"
        $cfgRaw = @(& python $VerifyConfig $cfgPath $ConfigMode 'mixed' "$Port" 2>&1)
        $cfgRc = $LASTEXITCODE
        $cfgOut = ($cfgRaw | ForEach-Object { $_.ToString() }) -join "`n"
        Set-Content -LiteralPath "$eid-config-check.txt" -Value $cfgOut -Encoding utf8
        if ($cfgRc -eq 0) {
            Write-Ok $cfgOut.Trim()
        } else {
            Write-Bad "generated sing-box config: $cfgOut"
        }

        $singProcs = @(Get-CimInstance Win32_Process -Filter "Name = 'sing-box.exe'" -ErrorAction SilentlyContinue |
            Where-Object { Test-CommandLineContainsPath -CommandLine $_.CommandLine -TargetPath $cfgPath })
        $procLines = @()
        foreach ($sp in $singProcs) {
            $owner = ''
            try {
                $ownerInfo = Invoke-CimMethod -InputObject $sp -MethodName GetOwner -ErrorAction SilentlyContinue
                if ($ownerInfo) { $owner = "$($ownerInfo.Domain)\$($ownerInfo.User)" }
            } catch {}
            $procLines += "pid=$($sp.ProcessId) owner=$owner name=$($sp.Name) cmd=$($sp.CommandLine)"
        }
        Set-Content -LiteralPath "$eid-singbox-process.txt" -Value ($procLines -join "`n") -Encoding utf8
        if ($procLines.Count -gt 0) {
            Write-Ok "sing-box process running: $($procLines[0])"
        } else {
            Write-Bad 'sing-box process running with generated config'
        }
    }

    switch ($Label) {
        'system-proxy' {
            if ($ready) {
                $markerWaited = $false
                for ($i = 0; $i -lt 80; $i++) {
                    if (Test-Path -LiteralPath $marker) { $markerWaited = $true; break }
                    Start-Sleep -Milliseconds 250
                }
                if ($markerWaited) {
                    $markerText = (Get-Content -Raw -LiteralPath $marker).Trim()
                    Set-Content -LiteralPath "$eid-marker.txt" -Value $markerText -Encoding ascii
                    Check-Equal $markerText "$Port mixed" 'system proxy marker records port and inbound'
                } else {
                    Write-Bad 'system proxy marker was written'
                }
                $regSnap = Get-ProxyRegistrySnapshot
                $regSnap | ConvertTo-Json | Set-Content -LiteralPath "$eid-proxy-registry.json" -Encoding utf8
                Check-Equal $regSnap.ProxyEnable '1' 'WinINet ProxyEnable is 1'
                $expectedServer = "http=127.0.0.1:$Port;https=127.0.0.1:$Port;socks=127.0.0.1:$Port"
                Check-Equal $regSnap.ProxyServer $expectedServer 'WinINet ProxyServer points at local mixed inbound'
                Check-Equal $regSnap.ProxyOverride '<local>' 'WinINet ProxyOverride is <local>'
                Invoke-LocalProxyCurl -ModeLabel $Label -Port $Port
            }
        }
        'proxy-server' {
            if ($ready) {
                Check-True (-not (Test-Path -LiteralPath $marker)) 'no system proxy marker written in Proxy Server mode'
                $regSnap = Get-ProxyRegistrySnapshot
                $regSnap | ConvertTo-Json | Set-Content -LiteralPath "$eid-proxy-registry.json" -Encoding utf8
                Check-Equal $regSnap.ProxyEnable '0' 'WinINet ProxyEnable stays 0 in Proxy Server mode'
                Invoke-LocalProxyCurl -ModeLabel $Label -Port $Port
            }
        }
        'tunnel' {
            if ($ready) {
                $ifaceIndex = $null
                $ifaceAlias = ''
                $tunFound = $false
                for ($i = 0; $i -lt 80; $i++) {
                    try {
                        $addr = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
                            Where-Object { $_.IPAddress -eq '172.31.255.1' } |
                            Select-Object -First 1
                        if ($addr) {
                            $ifaceIndex = [int]$addr.InterfaceIndex
                            $ifaceAlias = [string]$addr.InterfaceAlias
                            $tunFound = $true
                            break
                        }
                    } catch {}
                    Start-Sleep -Milliseconds 250
                }
                if ($tunFound) {
                    Write-Ok "TUN interface exists with 172.31.255.1: $ifaceAlias (ifIndex $ifaceIndex)"
                    $adapter = Get-NetAdapter -InterfaceIndex $ifaceIndex -ErrorAction SilentlyContinue
                    $addrs = @(Get-NetIPAddress -InterfaceIndex $ifaceIndex -AddressFamily IPv4 -ErrorAction SilentlyContinue)
                    $routes = @(Get-NetRoute -InterfaceIndex $ifaceIndex -AddressFamily IPv4 -ErrorAction SilentlyContinue)
                    $foundRoutes = @(Find-NetRoute -RemoteIPAddress '1.1.1.1' -ErrorAction SilentlyContinue)
                    $adapterText = if ($adapter) { "Adapter: $($adapter.Name) | $($adapter.InterfaceDescription) | status=$($adapter.Status)" } else { 'Adapter: <not found>' }
                    @(
                        $adapterText
                        "Addresses:"
                        ($addrs | Format-Table -AutoSize | Out-String)
                        "Routes:"
                        ($routes | Format-Table -AutoSize | Out-String)
                        "Find-NetRoute 1.1.1.1:"
                        ($foundRoutes | Format-Table -AutoSize | Out-String)
                    ) | Set-Content -LiteralPath "$eid-tun-network.txt" -Encoding utf8

                    Check-True ($adapter -and $adapter.Status -eq 'Up') 'TUN adapter status is Up'
                    $hasDefaultRoute = @($routes | Where-Object { $_.DestinationPrefix -in @('0.0.0.0/0', '0.0.0.0/1', '128.0.0.0/1') }).Count -gt 0
                    Check-True $hasDefaultRoute 'TUN interface has an auto-route default/override route'
                    $routeIndices = @($foundRoutes | ForEach-Object { [int]$_.InterfaceIndex })
                    Check-True ($routeIndices -contains $ifaceIndex) 'Windows route lookup for 1.1.1.1 points at TUN interface'

                    $statsBefore = Get-NetAdapterStatistics -Name $adapter.Name
                    $sentBefore = [int64]$statsBefore.SentBytes
                    $recvBefore = [int64]$statsBefore.ReceivedBytes
                    $traceHdr = Join-Path $Evidence "$Label-trace-headers.txt"
                    $traceBody = Join-Path $Evidence "$Label-trace-body.txt"
                    $trace = Run-Curl @('-sS', '--noproxy', '*', '--max-time', '20', '-D', $traceHdr, '-o', $traceBody, '-w', '%{http_code}', 'http://1.1.1.1/cdn-cgi/trace')
                    Set-Content -LiteralPath "$eid-trace-result.txt" -Value "http_code=$($trace.Output) curl_rc=$($trace.ExitCode)" -Encoding utf8
                    $traceCode = $trace.Output.Trim()
                    $traceOk = ($trace.ExitCode -eq 0 -and $traceCode -match '^(200|301|302|307|308)$')
                    Check-True $traceOk "bypassed HTTP request through TUN completed (HTTP $traceCode, rc=$($trace.ExitCode))"

                    Start-Sleep -Milliseconds 500
                    $statsAfter = Get-NetAdapterStatistics -Name $adapter.Name
                    $sentAfter = [int64]$statsAfter.SentBytes
                    $recvAfter = [int64]$statsAfter.ReceivedBytes
                    Set-Content -LiteralPath "$eid-tun-stats.txt" -Encoding utf8 -Value "sent_before=$sentBefore sent_after=$sentAfter received_before=$recvBefore received_after=$recvAfter"
                    Check-True ($sentAfter -gt $sentBefore -and $recvAfter -gt $recvBefore) "TUN adapter counters increased (sent $sentBefore->$sentAfter, received $recvBefore->$recvAfter)"
                } else {
                    Write-Bad 'TUN interface exists with 172.31.255.1'
                    try {
                        $allAddrs = @(Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue)
                        ($allAddrs | Format-Table -AutoSize | Out-String) | Set-Content -LiteralPath "$eid-tun-network.txt" -Encoding utf8
                    } catch {}
                }
            }
        }
    }

    $disconnect = Invoke-Cli @('disconnect')
    Set-Content -LiteralPath "$eid-disconnect.txt" -Value $disconnect.Text -Encoding utf8

    $disconnected = $false
    $out = ''
    for ($i = 0; $i -lt 100; $i++) {
        $out = (Invoke-Cli @('status')).Text.Trim()
        if ($out -match '(?m)^State: disconnected') {
            $disconnected = $true
            break
        }
        Start-Sleep -Milliseconds 250
    }
    Set-Content -LiteralPath "$eid-after-disconnect-status.txt" -Value $out -Encoding utf8
    Check-True $disconnected 'app returned to disconnected state'

    Check-True (-not (Test-Path -LiteralPath $marker)) 'system proxy marker removed after disconnect'
    $regAfter = Get-ProxyRegistrySnapshot
    $regAfter | ConvertTo-Json | Set-Content -LiteralPath "$eid-proxy-registry-after.json" -Encoding utf8
    Check-Equal $regAfter.ProxyEnable '0' 'WinINet ProxyEnable is 0 after disconnect'

    $procsGone = $false
    for ($i = 0; $i -lt 100; $i++) {
        $remaining = @(Get-CimInstance Win32_Process -Filter "Name = 'sing-box.exe'" -ErrorAction SilentlyContinue |
            Where-Object { Test-CommandLineContainsPath -CommandLine $_.CommandLine -TargetPath $cfgPath })
        if ($remaining.Count -eq 0) {
            $procsGone = $true
            break
        }
        Start-Sleep -Milliseconds 250
    }
    Check-True $procsGone 'sing-box process stopped after disconnect'
    if (-not $procsGone) {
        $remaining | ForEach-Object { "pid=$($_.ProcessId) cmd=$($_.CommandLine)" } |
            Set-Content -LiteralPath "$eid-stuck-singbox.txt" -Encoding utf8
    }

    if ($Label -eq 'tunnel') {
        $ifaceGone = $false
        for ($i = 0; $i -lt 100; $i++) {
            $addr = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
                Where-Object { $_.IPAddress -eq '172.31.255.1' } | Select-Object -First 1
            if (-not $addr) {
                $ifaceGone = $true
                break
            }
            Start-Sleep -Milliseconds 250
        }
        Check-True $ifaceGone 'TUN interface removed after disconnect'
        try {
            @(
                'All adapters:'
                (Get-NetAdapter -ErrorAction SilentlyContinue | Format-Table -AutoSize | Out-String)
                'Find-NetRoute 1.1.1.1 after disconnect:'
                (Find-NetRoute -RemoteIPAddress '1.1.1.1' -ErrorAction SilentlyContinue | Format-Table -AutoSize | Out-String)
            ) | Set-Content -LiteralPath "$eid-tun-network-after.txt" -Encoding utf8
        } catch {}
    }

    $quit = Invoke-Cli @('quit')
    Set-Content -LiteralPath "$eid-quit.txt" -Value $quit.Text -Encoding utf8
    $appGone = $false
    for ($i = 0; $i -lt 80; $i++) {
        if ($Global:AppProc.HasExited) { $appGone = $true; break }
        Start-Sleep -Milliseconds 250
    }
    if ($appGone) {
        Write-Ok 'app exited after CLI quit'
    } else {
        Write-Bad 'app exited after CLI quit'
    }
    Stop-AppProcess

    foreach ($pair in @(
            @((Join-Path $AppData 'settings.ini'), "$eid-settings-after.ini"),
            @((Join-Path $AppData 'sing-box.json'), "$eid-sing-box-after.json")
        )) {
        if (Test-Path -LiteralPath $pair[0]) {
            Copy-Item -Force -LiteralPath $pair[0] -Destination $pair[1] -ErrorAction SilentlyContinue
        }
    }

    $Global:ModesTested++
    if ($Global:ModeFailures -eq 0) {
        Write-Host "RESULT windows $Label PASS"
        $Global:ModesPassed++
    } else {
        Write-Host "RESULT windows $Label FAIL ($($Global:ModeFailures) checks failed)"
    }
    Write-Host "=== END windows mode $Label ==="
}

# ---- Main ---------------------------------------------------------------

$fatal = $false
try {
    if (-not (Test-Path -LiteralPath $Exe)) { throw "zoneblade.exe not found at $Exe" }
    if (-not (Test-Path -LiteralPath (Join-Path $AppDir 'sing-box.exe'))) { throw "sing-box.exe not found beside $Exe" }

    $env:ZONEBLADE_API_BASE = "http://127.0.0.1:$ApiPort"
    $env:TOMATO_DISABLE_UPDATE_CHECK = '1'
    $env:ZONEBLADE_DISABLE_UPDATE_CHECK = '1'
    $env:TOMATO_CONTROL_SOCKET = "tomato-ci-windows-$PID"
    foreach ($name in @('HTTP_PROXY', 'HTTPS_PROXY', 'ALL_PROXY', 'NO_PROXY', 'http_proxy', 'https_proxy', 'all_proxy', 'no_proxy')) {
        Remove-Item -Path ("Env:" + $name) -ErrorAction SilentlyContinue
    }

    $script:AppDataExisted = Test-Path -LiteralPath $AppData
    if ($script:AppDataExisted) {
        Move-Item -LiteralPath $AppData -Destination $AppDataBackup -Force
    }
    New-Item -ItemType Directory -Force -Path $AppData | Out-Null

    $props = Get-ItemProperty -Path $RegPath
    $script:OrigProxyEnable = if ($props.PSObject.Properties.Name -contains 'ProxyEnable') { $props.ProxyEnable } else { $null }
    $script:OrigProxyServer = if ($props.PSObject.Properties.Name -contains 'ProxyServer') { $props.ProxyServer } else { $null }
    $script:OrigProxyOverride = if ($props.PSObject.Properties.Name -contains 'ProxyOverride') { $props.ProxyOverride } else { $null }
    $script:HaveRegistryBackup = $true
    try {
        & reg.exe export 'HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings' (Join-Path $Evidence 'registry-before.reg') /y | Out-Null
    } catch {}
    New-ItemProperty -Path $RegPath -Name ProxyEnable -PropertyType DWord -Value 0 -Force | Out-Null
    Remove-ItemProperty -Path $RegPath -Name ProxyServer -ErrorAction SilentlyContinue
    Remove-ItemProperty -Path $RegPath -Name ProxyOverride -ErrorAction SilentlyContinue

    $script:VersionOutput = (Invoke-Cli @('version')).Text.Trim()
    $isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
    $uac = (Get-ItemProperty -Path 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Policies\System' -ErrorAction SilentlyContinue).EnableLUA
    @(
        "AppDir=$AppDir"
        "ExeVersionOutput: $($script:VersionOutput)"
        "RunnerPrincipalAdmin=$isAdmin"
        "UAC_EnableLUA=$uac"
        "AppData=$AppData"
        "APPDATA=$($env:APPDATA)"
    ) | Set-Content -LiteralPath (Join-Path $Evidence 'host-info.txt') -Encoding utf8
    Get-Content -LiteralPath (Join-Path $Evidence 'host-info.txt') | Write-Host
    if ($ExpectedVersion) {
        $versionPattern = 'Tomato VPN\s+' + [regex]::Escape($ExpectedVersion) + '(\s|$)'
        Check-True ($script:VersionOutput -match $versionPattern) "installed version matches release $ExpectedVersion ($($script:VersionOutput))"
    }

    $probeOut = Join-Path $Root 'elevation-probe.txt'
    $probeScript = Join-Path $Root 'elevation-probe.ps1'
    $probeTemplate = @'
whoami | Out-File -FilePath "__OUT__" -Encoding ascii
([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator) | Out-File -FilePath "__OUT__" -Append -Encoding ascii
'@
    Set-Content -LiteralPath $probeScript -Value ($probeTemplate.Replace('__OUT__', $probeOut.Replace("'", "''"))) -Encoding ascii
    $probeOk = $false
    $probeText = ''
    try {
        $probeProc = Start-Process -FilePath 'powershell.exe' -ArgumentList @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $probeScript) -Verb RunAs -WindowStyle Hidden -PassThru
        if ($probeProc.WaitForExit(30000)) {
            if (Test-Path -LiteralPath $probeOut) {
                $probeText = (Get-Content -Raw -LiteralPath $probeOut).Trim()
            }
            $probeOk = ($probeProc.ExitCode -eq 0 -and $probeText -match 'True')
        } else {
            try { $probeProc.Kill() } catch {}
            $probeText = 'timed out waiting for elevated probe'
        }
    } catch {
        $probeText = "elevated probe exception: $($_.Exception.Message)"
    }
    Set-Content -LiteralPath (Join-Path $Evidence 'elevation-probe.txt') -Value $probeText -Encoding utf8
    Check-True $probeOk "real UAC Start-Process -Verb RunAs probe returned an elevated token ($($probeText -replace '\s+', ' '))"

    $Global:MockProc = Start-Process -FilePath 'python' -ArgumentList @($MockServices, "$ApiPort", "$HttpPort") -WorkingDirectory $Root -PassThru -RedirectStandardOutput (Join-Path $Logs 'mock-services.log') -RedirectStandardError (Join-Path $Logs 'mock-services.err.log') -WindowStyle Hidden
    $mockReady = $false
    for ($i = 0; $i -lt 80; $i++) {
        $apiCheck = Run-Curl @('--noproxy', '*', '-fsS', '--max-time', '2', "http://127.0.0.1:$ApiPort/api/v1/devices/current")
        $targetCheck = Run-Curl @('--noproxy', '*', '-fsS', '--max-time', '2', "http://127.0.0.1:$HttpPort/hello.txt")
        if ($apiCheck.ExitCode -eq 0 -and $targetCheck.ExitCode -eq 0) {
            $mockReady = $true
            break
        }
        Start-Sleep -Milliseconds 250
    }
    if (-not $mockReady) {
        throw "mock API/target did not start (see $Logs)"
    }
    Write-Host "mock services ready on API :$ApiPort and target :$HttpPort"

    Invoke-Mode -Label 'system-proxy' -ConfigMode 'proxy' -Method 'system-proxy' -UseSystemProxy 'true' -Port 17990
    Invoke-Mode -Label 'proxy-server' -ConfigMode 'proxy' -Method 'proxy' -UseSystemProxy 'false' -Port 17991
    Invoke-Mode -Label 'tunnel' -ConfigMode 'tun' -Method 'tun' -UseSystemProxy 'false' -Port 17992
} catch {
    Write-Host "FATAL: $($_.Exception.Message)"
    $fatal = $true
} finally {
    Invoke-Cleanup
}

$summary = @(
    "Platform: windows"
    "App: $AppDir"
    "Version: $($script:VersionOutput)"
    "Modes tested: $($Global:ModesTested)"
    "Modes passed: $($Global:ModesPassed)"
    "Total failing checks: $($Global:TotalFailures)"
)
$summary | Set-Content -LiteralPath (Join-Path $Evidence 'summary.txt') -Encoding utf8
$summary | Write-Host

if ($fatal -or $Global:TotalFailures -ne 0 -or $Global:ModesTested -ne 3 -or $Global:ModesPassed -ne $Global:ModesTested) {
    exit 1
}
exit 0
