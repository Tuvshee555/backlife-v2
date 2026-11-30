<# : batch part. Windows runs these few lines, which hand the rest of the file to PowerShell.
@echo off
setlocal
title BackLife PC lock
set "BL_SELF=%~f0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -Command "Invoke-Expression ([IO.File]::ReadAllText($env:BL_SELF))"
if errorlevel 1 pause
exit /b
#>

# BackLife PC lock: adult-content filter for a Windows 10/11 computer.
#
# What it sets up:
#   1. DNS on every network adapter points at a family filter (AdGuard Family, with
#      Cloudflare Family and CleanBrowsing Family as fallbacks), so adult sites do not
#      resolve in any browser or program.
#   2. Browsers (Chrome, Edge, Brave, Firefox...) are told by policy not to use their own
#      private DNS or an extension's proxy, which would go around (1).
#   3. The best-known sites are also blocked in the hosts file.
#   4. A scheduled task ("BackLife Guard", runs as SYSTEM every 2 minutes and at startup)
#      puts all of the above back whenever something changes it.
#   5. Turning it off: ask here, wait 7 days (counted by internet time), and the guard
#      removes everything itself.
#
# Limits, stated plainly: this version leaves the Windows account an administrator, so
# someone who knows Windows well can still take it apart. It stops the easy ways.

$ErrorActionPreference = 'Continue'
$Dir   = Join-Path $env:ProgramData 'BackLife'
$Guard = Join-Path $Dir 'guard.ps1'
$Flag  = Join-Path $Dir 'on.flag'
$Req   = Join-Path $Dir 'request.txt'
$Log   = Join-Path $Dir 'guard.log'
$Task  = 'BackLife Guard'
$WaitDays = 7

# ------------------------------------------------------------------ the guard
# Written to C:\ProgramData\BackLife\guard.ps1 and run by the scheduled task.
$GuardText = @'
# BackLife PC guard. Do not edit: it is rewritten by BackLifePC.cmd.
$ErrorActionPreference = 'SilentlyContinue'
$Dir   = Join-Path $env:ProgramData 'BackLife'
$Flag  = Join-Path $Dir 'on.flag'
$Req   = Join-Path $Dir 'request.txt'
$Log   = Join-Path $Dir 'guard.log'
$Mode  = Join-Path $Dir 'dns-mode.txt'
$Orig  = Join-Path $Dir 'dns-before.txt'
$HostsFail = Join-Path $Dir 'hosts-failed.txt'
$Task  = 'BackLife Guard'
$WaitDays = 7

$Providers = @(
    @{ Name = 'AdGuard Family';      V4 = @('94.140.14.15', '94.140.15.16');     V6 = @('2a10:50c0::bad1:ff', '2a10:50c0::bad2:ff') },
    @{ Name = 'Cloudflare Family';   V4 = @('1.1.1.3', '1.0.0.3');               V6 = @('2606:4700:4700::1113', '2606:4700:4700::1003') },
    @{ Name = 'CleanBrowsing Family'; V4 = @('185.228.168.168', '185.228.169.168'); V6 = @('2a0d:2a00:1::', '2a0d:2a00:2::') }
)

$Sites = @(
    'pornhub.com', 'xvideos.com', 'xnxx.com', 'xhamster.com', 'redtube.com', 'youporn.com', 'tube8.com',
    'spankbang.com', 'eporner.com', 'hqporner.com', 'porntrex.com', 'txxx.com', 'beeg.com', 'youjizz.com',
    'tnaflix.com', 'porn.com', 'porndig.com', 'pornone.com', 'motherless.com', 'rule34.xxx', 'nhentai.net',
    'hentaihaven.xxx', 'hanime.tv', 'e-hentai.org', 'gelbooru.com', 'chaturbate.com', 'stripchat.com',
    'bongacams.com', 'cam4.com', 'livejasmin.com', 'onlyfans.com', 'fansly.com', 'brazzers.com',
    'xhamster.desi', 'xvideos2.com', 'daftsex.com', 'sxyprn.com', 'thumbzilla.com', 'pornhubpremium.com'
)

$ChromiumKeys = @(
    'HKLM:\SOFTWARE\Policies\Google\Chrome',
    'HKLM:\SOFTWARE\Policies\Microsoft\Edge',
    'HKLM:\SOFTWARE\Policies\BraveSoftware\Brave',
    'HKLM:\SOFTWARE\Policies\Chromium',
    'HKLM:\SOFTWARE\Policies\Vivaldi'
)
# name, value, registry type. The same list is used to set and, on unlock, to remove.
$ChromiumValues = @(
    @('DnsOverHttpsMode', 'off', 'String'),
    @('ForceGoogleSafeSearch', 1, 'DWord'),
    @('ProxySettings', '{"ProxyMode":"system"}', 'String')
)
$ExtraValues = @(
    @('HKLM:\SOFTWARE\Policies\Microsoft\Edge', 'ForceBingSafeSearch', 2, 'DWord'),
    @('HKLM:\SOFTWARE\Policies\BraveSoftware\Brave', 'TorDisabled', 1, 'DWord'),
    @('HKLM:\SOFTWARE\Policies\BraveSoftware\Brave', 'BraveVPNDisabled', 1, 'DWord'),
    @('HKLM:\SOFTWARE\Policies\Mozilla\Firefox\DNSOverHTTPS', 'Enabled', 0, 'DWord'),
    @('HKLM:\SOFTWARE\Policies\Mozilla\Firefox\DNSOverHTTPS', 'Locked', 1, 'DWord'),
    @('HKLM:\SOFTWARE\Policies\Mozilla\Firefox\Proxy', 'Mode', 'system', 'String'),
    @('HKLM:\SOFTWARE\Policies\Mozilla\Firefox\Proxy', 'Locked', 1, 'DWord')
)

function Log([string]$m) {
    try {
        if ((Test-Path $Log) -and ((Get-Item $Log).Length -gt 200kb)) {
            $keep = @(Get-Content -Path $Log -Tail 300)
            Set-Content -Path $Log -Value $keep -Encoding ASCII
        }
        Add-Content -Path $Log -Value ((Get-Date).ToString('yyyy-MM-dd HH:mm:ss') + '  ' + $m) -Encoding ASCII
    } catch { }
}

function Same($a, $b) { return ((@($a) -join ',') -eq (@($b) -join ',')) }

# Does this DNS server answer at all? Two tries, so one lost packet is not a verdict.
function Test-Dns([string]$server) {
    foreach ($try in 1, 2) {
        try {
            $r = Resolve-DnsName -Name 'example.com' -Type A -Server $server -DnsOnly -QuickTimeout -ErrorAction Stop
            if (@($r | Where-Object { $_.IPAddress }).Count -gt 0) { return $true }
        } catch { }
    }
    return $false
}

# Every real network card (connected or not, so the setting is already there when it
# connects), plus anything else that is up, such as a VPN adapter or a phone tether.
function Get-Adapters {
    $list = @()
    try { $list += @(Get-NetAdapter -Physical -ErrorAction Stop) } catch { }
    try { $list += @(Get-NetAdapter -ErrorAction Stop | Where-Object { $_.Status -eq 'Up' }) } catch { }
    return @($list | Where-Object { $_ -and $_.ifIndex -and ($_.Status -ne 'Disabled') -and ($_.Status -ne 'Not Present') } | Sort-Object -Property ifIndex -Unique)
}

# DNS servers typed in by hand on an adapter (not the ones the network hands out), as
# Windows stores them. Empty for the usual "automatic" setting.
function Get-StaticDns($a) {
    try {
        $key = 'HKLM:\SYSTEM\CurrentControlSet\Services\Tcpip\Parameters\Interfaces\' + $a.InterfaceGuid
        $v = "$((Get-ItemProperty -Path $key -Name NameServer -ErrorAction Stop).NameServer)"
        return @($v -split '[,\s]+' | Where-Object { $_ })
    } catch { return @() }
}

function Is-Ours($list) {
    foreach ($p in $Providers) { if (Same $list $p.V4) { return $true } }
    return $false
}

# Before an adapter is changed for the first time: note what was typed in by hand, so it
# can be given back. An adapter with a fixed address has no "automatic" DNS to fall back to.
function Save-Before($a) {
    try {
        $id = "$($a.InterfaceGuid)"
        if (-not $id) { return }
        if ((Test-Path $Orig) -and (@(Get-Content -Path $Orig | Where-Object { $_ -like ($id + '=*') }).Count -gt 0)) { return }
        $static = @(Get-StaticDns $a)
        if (Is-Ours $static) { $static = @() }
        Add-Content -Path $Orig -Value ($id + '=' + ($static -join ',')) -Encoding ASCII
    } catch { }
}

function Get-Before($a) {
    try {
        $id = "$($a.InterfaceGuid)"
        $line = @(Get-Content -Path $Orig -ErrorAction Stop | Where-Object { $_ -like ($id + '=*') }) | Select-Object -First 1
        if ($line) { return @(("$line".Substring($id.Length + 1)) -split ',' | Where-Object { $_ }) }
    } catch { }
    return @()
}

function Set-Dns($p) {
    $changed = $false
    foreach ($a in Get-Adapters) {
        $i = $a.ifIndex
        $v4 = @((Get-DnsClientServerAddress -InterfaceIndex $i -AddressFamily IPv4).ServerAddresses)
        if (-not (Same $v4 $p.V4)) {
            Save-Before $a
            Set-DnsClientServerAddress -InterfaceIndex $i -ServerAddresses $p.V4
            $after = @((Get-DnsClientServerAddress -InterfaceIndex $i -AddressFamily IPv4).ServerAddresses)
            if (Same $after $p.V4) {
                Log ("DNS on '" + $a.Name + "' was [" + ($v4 -join ' ') + "] -> " + $p.Name)
                $changed = $true
            }
        }
        # IPv6: only where the network handed out its own IPv6 DNS server, which Windows
        # would otherwise prefer. (fec0:... are placeholders Windows shows when there is none.)
        $v6 = @((Get-DnsClientServerAddress -InterfaceIndex $i -AddressFamily IPv6).ServerAddresses | Where-Object { $_ -and ($_ -notlike 'fec0:*') })
        if (($v6.Count -gt 0) -and -not (Same $v6 $p.V6)) {
            Set-DnsClientServerAddress -InterfaceIndex $i -ServerAddresses $p.V6
            $changed = $true
        }
    }
    if ($changed) { Clear-DnsClientCache }
}

# Hands DNS back: to what was typed in by hand before, else to "automatic".
function Reset-Dns {
    foreach ($a in Get-Adapters) {
        Set-DnsClientServerAddress -InterfaceIndex $a.ifIndex -ResetServerAddresses
        $before = @(Get-Before $a)
        if ($before.Count -gt 0) { Set-DnsClientServerAddress -InterfaceIndex $a.ifIndex -ServerAddresses $before }
    }
    Clear-DnsClientCache
}

function Set-Reg([string]$path, [string]$name, $value, [string]$type) {
    try {
        if (-not (Test-Path $path)) { New-Item -Path $path -Force | Out-Null }
        $cur = (Get-ItemProperty -Path $path -Name $name -ErrorAction SilentlyContinue).$name
        if ("$cur" -ne "$value") {
            New-ItemProperty -Path $path -Name $name -Value $value -PropertyType $type -Force | Out-Null
            $now = (Get-ItemProperty -Path $path -Name $name -ErrorAction SilentlyContinue).$name
            if ("$now" -eq "$value") { Log ("policy " + $name + " set under " + $path) }
        }
    } catch { }
}

function Remove-Reg([string]$path, [string]$name) {
    try { if (Test-Path $path) { Remove-ItemProperty -Path $path -Name $name -ErrorAction SilentlyContinue } } catch { }
}

function Get-HostsPath { return (Join-Path $env:SystemRoot 'System32\drivers\etc\hosts') }

# Rewrites the block between the two marker lines; everything else in the file is kept.
function Set-HostsBlock([bool]$on) {
    try {
        $file = Get-HostsPath
        $enc = [Text.Encoding]::Default
        $old = @()
        if (Test-Path $file) { $old = @([IO.File]::ReadAllLines($file, $enc)) }
        $rest = New-Object System.Collections.Generic.List[string]
        $inside = $false
        foreach ($line in $old) {
            if ($line -eq '# BackLife start') { $inside = $true; continue }
            if ($line -eq '# BackLife end') { $inside = $false; continue }
            if (-not $inside) { $rest.Add($line) }
        }
        if ($on) {
            $rest.Add('# BackLife start')
            foreach ($s in $Sites) { $rest.Add('0.0.0.0 ' + $s); $rest.Add('0.0.0.0 www.' + $s) }
            $rest.Add('# BackLife end')
        }
        if (-not (Same $old $rest)) {
            [IO.File]::WriteAllLines($file, $rest.ToArray(), $enc)
            Log ('hosts file ' + $(if ($on) { 'block written' } else { 'block removed' }))
        }
        Remove-Item -Path $HostsFail -Force -ErrorAction SilentlyContinue
    } catch {
        # Said once, not every two minutes.
        if (-not (Test-Path $HostsFail)) {
            Log ('hosts file could not be changed: ' + $_.Exception.Message)
            Set-Content -Path $HostsFail -Value 'x' -Encoding ASCII
        }
    }
}

# The time according to the internet, so moving the PC clock does not shorten the wait.
function Get-NetTime {
    try { [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12 } catch { }
    foreach ($u in 'https://www.google.com', 'https://www.cloudflare.com', 'https://www.microsoft.com') {
        try {
            $q = [Net.WebRequest]::Create($u)
            $q.Method = 'HEAD'
            $q.Timeout = 7000
            $resp = $q.GetResponse()
            $d = $resp.Headers['Date']
            $resp.Close()
            if ($d) {
                $styles = [Globalization.DateTimeStyles]::AssumeUniversal -bor [Globalization.DateTimeStyles]::AdjustToUniversal
                return [DateTime]::ParseExact($d, 'r', [Globalization.CultureInfo]::InvariantCulture, $styles)
            }
        } catch { }
    }
    return $null
}

function Read-Stamp([string]$file) {
    try {
        $s = (Get-Content -Path $file -ErrorAction Stop | Select-Object -First 1)
        return [DateTime]::Parse($s, [Globalization.CultureInfo]::InvariantCulture, [Globalization.DateTimeStyles]::RoundtripKind).ToUniversalTime()
    } catch { return $null }
}

function Remove-Lock {
    Log 'unlock: removing the lock'
    Reset-Dns
    Set-HostsBlock $false
    foreach ($k in $ChromiumKeys) { foreach ($v in $ChromiumValues) { Remove-Reg $k $v[0] } }
    foreach ($v in $ExtraValues) { Remove-Reg $v[0] $v[1] }
    Remove-Item -Path $Flag, $Req, $Mode, $Orig, $HostsFail -Force -ErrorAction SilentlyContinue
    try { Unregister-ScheduledTask -TaskName $Task -Confirm:$false -ErrorAction Stop } catch { schtasks.exe /Delete /TN $Task /F | Out-Null }
    Log 'unlock: done'
}

# ---- run
if (-not (Test-Path $Flag)) { return }

if (Test-Path $Req) {
    $asked = Read-Stamp $Req
    $now = Get-NetTime
    if ($asked -and $now -and (($now - $asked).TotalDays -ge $WaitDays)) {
        Remove-Lock
        return
    }
}

# DNS. First filter that answers wins. Connected but none answers (a network that blocks
# outside DNS, or a Wi-Fi login page): hand DNS back to the network so the internet still
# works, and try again next time. Not connected at all: leave the filter in place.
$online = $false
try { $online = [bool](@(Get-NetRoute -DestinationPrefix '0.0.0.0/0' -ErrorAction Stop).Count -gt 0) } catch { }
if (-not $online) { try { $online = [bool](@(Get-NetRoute -DestinationPrefix '::/0' -ErrorAction Stop).Count -gt 0) } catch { } }
$pick = $null
if ($online) {
    foreach ($p in $Providers) {
        if ((Test-Dns $p.V4[0]) -or (Test-Dns $p.V4[1])) { $pick = $p; break }
    }
}
$was = ''
if (Test-Path $Mode) { $was = "$(Get-Content -Path $Mode | Select-Object -First 1)" }
if ($pick) {
    Set-Dns $pick
    if ($was -ne $pick.Name) { Set-Content -Path $Mode -Value $pick.Name -Encoding ASCII; Log ('filter in use: ' + $pick.Name) }
} elseif ($online) {
    if ($was -ne 'network') {
        Reset-Dns
        Set-Content -Path $Mode -Value 'network' -Encoding ASCII
        Log 'no filter server answers on this network: using the network DNS until one does'
    }
} elseif ($was -ne 'network') {
    $keep = @($Providers | Where-Object { $_.Name -eq $was })
    if ($keep.Count -gt 0) { Set-Dns $keep[0] } else { Set-Dns $Providers[0] }
}

foreach ($k in $ChromiumKeys) { foreach ($v in $ChromiumValues) { Set-Reg $k $v[0] $v[1] $v[2] } }
foreach ($v in $ExtraValues) { Set-Reg $v[0] $v[1] $v[2] $v[3] }
Set-HostsBlock $true
'@

# ------------------------------------------------------------------ this window

function Test-Admin {
    $me = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
    return $me.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

function Get-NetTimeHere {
    try { [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12 } catch { }
    foreach ($u in 'https://www.google.com', 'https://www.cloudflare.com', 'https://www.microsoft.com') {
        try {
            $q = [Net.WebRequest]::Create($u)
            $q.Method = 'HEAD'
            $q.Timeout = 7000
            $resp = $q.GetResponse()
            $d = $resp.Headers['Date']
            $resp.Close()
            if ($d) {
                $styles = [Globalization.DateTimeStyles]::AssumeUniversal -bor [Globalization.DateTimeStyles]::AdjustToUniversal
                return [DateTime]::ParseExact($d, 'r', [Globalization.CultureInfo]::InvariantCulture, $styles)
            }
        } catch { }
    }
    return $null
}

function Read-StampHere {
    try {
        $s = (Get-Content -Path $Req -ErrorAction Stop | Select-Object -First 1)
        return [DateTime]::Parse($s, [Globalization.CultureInfo]::InvariantCulture, [Globalization.DateTimeStyles]::RoundtripKind).ToUniversalTime()
    } catch { return $null }
}

# Is an adult site answered by the filter instead of its real address?
function Test-Filter {
    try {
        # -NoHostsFile: ask the DNS filter itself, not the hosts-file block.
        $r = Resolve-DnsName -Name 'pornhub.com' -Type A -DnsOnly -NoHostsFile -ErrorAction Stop
        $ips = @($r | Where-Object { $_.IPAddress } | ForEach-Object { $_.IPAddress })
        if ($ips.Count -eq 0) { return $true }
        foreach ($ip in $ips) {
            if (-not (($ip -eq '0.0.0.0') -or ($ip -like '94.140.14.*') -or ($ip -like '94.140.15.*') -or ($ip -like '185.228.*') -or ($ip -like '127.*'))) { return $false }
        }
        return $true
    } catch {
        # "No such name" is what a filter answers. Anything else (no internet) proves nothing.
        $code = 0
        try { $code = [int]$_.Exception.NativeErrorCode } catch { }
        if (($code -eq 9003) -or ($code -eq 9501) -or ("$($_.Exception.Message)" -match 'not exist|NXDOMAIN|No such')) { return $true }
        return $null
    }
}

function Run-Guard {
    & powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File $Guard
}

function Register-Guard {
    $arg = '-NoProfile -NonInteractive -ExecutionPolicy Bypass -File "' + $Guard + '"'
    try {
        $action = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument $arg
        $boot = New-ScheduledTaskTrigger -AtStartup
        try {
            $every = New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(1) -RepetitionInterval (New-TimeSpan -Minutes 2) -ErrorAction Stop
        } catch {
            $every = New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(1) -RepetitionInterval (New-TimeSpan -Minutes 2) -RepetitionDuration (New-TimeSpan -Days 9000)
        }
        $settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable -MultipleInstances IgnoreNew -ExecutionTimeLimit (New-TimeSpan -Minutes 10)
        # S-1-5-18 is SYSTEM under any Windows language.
        $who = New-ScheduledTaskPrincipal -UserId 'S-1-5-18' -LogonType ServiceAccount -RunLevel Highest
        # Also run the moment the computer joins a network, so a new Wi-Fi is not left
        # waiting for the next two-minute turn. If Windows will not take this trigger, do without.
        $joined = $null
        try {
            $class = Get-CimClass -ClassName MSFT_TaskEventTrigger -Namespace 'Root/Microsoft/Windows/TaskScheduler' -ErrorAction Stop
            $joined = New-CimInstance -CimClass $class -ClientOnly
            $joined.Enabled = $true
            $joined.Subscription = '<QueryList><Query Id="0" Path="Microsoft-Windows-NetworkProfile/Operational"><Select Path="Microsoft-Windows-NetworkProfile/Operational">*[System[(EventID=10000)]]</Select></Query></QueryList>'
        } catch { $joined = $null }
        if ($joined) {
            try {
                Register-ScheduledTask -TaskName $Task -Action $action -Trigger @($boot, $every, $joined) -Settings $settings -Principal $who -Force -ErrorAction Stop | Out-Null
                return $true
            } catch { }
        }
        Register-ScheduledTask -TaskName $Task -Action $action -Trigger @($boot, $every) -Settings $settings -Principal $who -Force -ErrorAction Stop | Out-Null
        return $true
    } catch {
        Write-Host ('  (first way of adding the task failed: ' + $_.Exception.Message + ')')
    }
    # Plain fallback, without the battery setting, so less good on a laptop.
    $tr = 'powershell.exe ' + $arg.Replace('"', '')
    schtasks.exe /Create /TN $Task /TR $tr /SC MINUTE /MO 2 /RU SYSTEM /RL HIGHEST /F | Out-Null
    return ($LASTEXITCODE -eq 0)
}

function Show-Status {
    Write-Host ''
    if (-not (Test-Path $Flag)) {
        Write-Host '  The lock is OFF on this computer.'
        return
    }
    Write-Host '  The lock is ON.'
    $t = $null
    try { $t = Get-ScheduledTask -TaskName $Task -ErrorAction Stop } catch { }
    if ($t) {
        $info = $null
        try { $info = Get-ScheduledTaskInfo -TaskName $Task -ErrorAction Stop } catch { }
        Write-Host ('  Guard task: present, ' + $t.State + $(if ($info) { ', last ran ' + $info.LastRunTime } else { '' }))
    } else {
        Write-Host '  Guard task: MISSING. Choose 1 to repair.'
    }
    try {
        foreach ($c in @(Get-NetIPConfiguration -ErrorAction Stop | Where-Object { $_.IPv4DefaultGateway -or $_.IPv6DefaultGateway })) {
            $dns = @((Get-DnsClientServerAddress -InterfaceIndex $c.InterfaceIndex -AddressFamily IPv4).ServerAddresses)
            Write-Host ('  DNS on "' + $c.InterfaceAlias + '": ' + ($dns -join ', '))
        }
    } catch { }
    $f = Test-Filter
    if ($f -eq $true) { Write-Host '  Filter check: WORKING (an adult site is being blocked).' }
    elseif ($f -eq $false) { Write-Host '  Filter check: NOT BLOCKING right now. If this stays after 5 minutes, tell Claude.' }
    else { Write-Host '  Filter check: could not test (no internet?).' }
    if (Test-Path $Req) {
        $asked = Read-StampHere
        if ($asked) {
            Write-Host ('  Unlock was asked for. It comes off on ' + $asked.AddDays($WaitDays).ToLocalTime().ToString('dddd d MMMM, HH:mm') + '.')
        }
    }
    foreach ($o in @((Join-Path $env:LOCALAPPDATA 'Programs\Opera'), (Join-Path $env:LOCALAPPDATA 'Programs\Opera GX'), (Join-Path $env:ProgramFiles 'Opera'))) {
        if ($o -and (Test-Path $o)) {
            Write-Host '  Note: Opera is installed. Its built-in VPN goes around this filter. Uninstall Opera.'
            break
        }
    }
    if (Test-Path $Log) {
        Write-Host '  Last lines of the guard log:'
        Get-Content -Path $Log -Tail 6 | ForEach-Object { Write-Host ('    ' + $_) }
    }
}

function Turn-On {
    $repair = Test-Path $Flag
    if (-not $repair) {
        Write-Host ''
        Write-Host '  This blocks adult sites on this whole computer, for every browser and every'
        Write-Host '  Windows user. It puts itself back if changed. To turn it off you have to ask'
        Write-Host ('  here and then wait ' + $WaitDays + ' days.')
        Write-Host ''
        $a = Read-Host '  Type YES to turn it on'
        if ($a -ne 'YES') { Write-Host '  Nothing was changed.'; return }
    }
    try {
        if (-not (Test-Path $Dir)) { New-Item -ItemType Directory -Path $Dir -Force | Out-Null }
        Set-Content -Path $Guard -Value $GuardText -Encoding ASCII -ErrorAction Stop
        if (-not $repair) { Set-Content -Path $Flag -Value ((Get-Date).ToString('o')) -Encoding ASCII -ErrorAction Stop }
    } catch {
        Write-Host ('  Could not write to ' + $Dir + ': ' + $_.Exception.Message)
        Write-Host '  Nothing else was changed.'
        return
    }
    if (Register-Guard) { Write-Host '  Guard task added.' } else { Write-Host '  The guard task could NOT be added. Send Claude a photo of this window.' }
    Write-Host '  Applying the filter (takes a few seconds)...'
    Run-Guard
    Start-Sleep -Seconds 2
    Show-Status
    Write-Host ''
    Write-Host '  Close and reopen your browsers. They will say "managed by your organization";'
    Write-Host '  that is this lock.'
}

function Ask-Unlock {
    if (-not (Test-Path $Flag)) { Write-Host '  The lock is not on.'; return }
    if (Test-Path $Req) {
        $asked = Read-StampHere
        if ($asked) { Write-Host ('  Already asked. It comes off on ' + $asked.AddDays($WaitDays).ToLocalTime().ToString('dddd d MMMM, HH:mm') + '.'); return }
    }
    $now = Get-NetTimeHere
    if (-not $now) { Write-Host '  Needs the internet to note the time. Connect and try again.'; return }
    $a = Read-Host ('  The lock will come off in ' + $WaitDays + ' days. Type UNLOCK to start the wait')
    if ($a -ne 'UNLOCK') { Write-Host '  Nothing was changed.'; return }
    Set-Content -Path $Req -Value $now.ToString('o') -Encoding ASCII
    Write-Host ('  Noted. It comes off on ' + $now.AddDays($WaitDays).ToLocalTime().ToString('dddd d MMMM, HH:mm') + ', by itself.')
    Write-Host '  You can cancel the request any time before then (choice 4).'
}

function Cancel-Unlock {
    if (Test-Path $Req) {
        Remove-Item -Path $Req -Force
        Write-Host '  Request cancelled. The lock stays on.'
    } else {
        Write-Host '  There is no unlock request.'
    }
}

if (-not (Test-Admin)) {
    Write-Host ''
    Write-Host '  Asking Windows for administrator rights. Click Yes in the box that appears;'
    Write-Host '  the menu then opens in a new window.'
    try {
        Start-Process -FilePath $env:ComSpec -ArgumentList @('/c', ('""' + $env:BL_SELF + '""')) -Verb RunAs
    } catch {
        Write-Host '  That was refused, so nothing was changed.'
        [void](Read-Host '  Press Enter to close')
    }
    return
}

while ($true) {
    Write-Host ''
    Write-Host '  ================ BackLife PC lock ================'
    Write-Host ('   The lock is ' + $(if (Test-Path $Flag) { 'ON' } else { 'OFF' }) + ' on this computer.')
    Write-Host ''
    Write-Host '   1  Turn the lock on (or repair it)'
    Write-Host '   2  Show status'
    Write-Host ('   3  Ask to unlock (takes ' + $WaitDays + ' days)')
    Write-Host '   4  Cancel the unlock request'
    Write-Host '   0  Close'
    Write-Host ''
    $c = Read-Host '  Type a number and press Enter'
    switch ("$c".Trim()) {
        '1' { Turn-On }
        '2' { Show-Status }
        '3' { Ask-Unlock }
        '4' { Cancel-Unlock }
        '0' { return }
        default { Write-Host '  Type 1, 2, 3, 4 or 0.' }
    }
}
