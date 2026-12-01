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
#   5. Shorts, Reels and TikTok: blocked by browser policy when typed or opened as a link,
#      and a small watcher in your own session ("BackLife Watch") closes the tab when one
#      is reached by clicking around inside YouTube, Instagram or Facebook. The watcher also
#      closes YouTube tabs about the banned topics (manhwa, gaming other than chess).
#   6. Chrome and Brave are made to install the "North" blocker extension and keep it:
#      it cannot be removed or switched off, and incognito and guest windows, where
#      extensions do not run, are switched off.
#   7. Turning it off: ask here, wait 7 days (counted by internet time), and the guard
#      removes everything itself.
#
# Limits, stated plainly: this version leaves the Windows account an administrator, so
# someone who knows Windows well can still take it apart. It stops the easy ways.

$ErrorActionPreference = 'Continue'
$Dir   = Join-Path $env:ProgramData 'BackLife'
$Guard = Join-Path $Dir 'guard.ps1'
$Watch = Join-Path $Dir 'watch.ps1'
$WatchTask = 'BackLife Watch'
$WatchLog = Join-Path (Join-Path $env:LOCALAPPDATA 'BackLife') 'watch.log'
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
$WatchFile = Join-Path $Dir 'watch.ps1'
$WatchStamp = Join-Path $Dir 'watch-task.txt'
$Task  = 'BackLife Guard'
$WatchTask = 'BackLife Watch'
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
    'xhamster.desi', 'xvideos2.com', 'daftsex.com', 'sxyprn.com', 'thumbzilla.com', 'pornhubpremium.com',
    # Short-video sites with nothing else on them.
    'tiktok.com', 'm.tiktok.com', 'vm.tiktok.com', 'vt.tiktok.com'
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
    @('ProxySettings', '{"ProxyMode":"system"}', 'String'),
    # Incognito windows and guest mode run without extensions, so the blocker extension
    # below would simply not be there. Both are switched off.
    @('IncognitoModeAvailability', 1, 'DWord'),
    @('BrowserGuestModeEnabled', 0, 'DWord')
)
$ExtraValues = @(
    @('HKLM:\SOFTWARE\Policies\Microsoft\Edge', 'ForceBingSafeSearch', 2, 'DWord'),
    @('HKLM:\SOFTWARE\Policies\Microsoft\Edge', 'InPrivateModeAvailability', 1, 'DWord'),
    @('HKLM:\SOFTWARE\Policies\Mozilla\Firefox', 'DisablePrivateBrowsing', 1, 'DWord'),
    @('HKLM:\SOFTWARE\Policies\BraveSoftware\Brave', 'TorDisabled', 1, 'DWord'),
    @('HKLM:\SOFTWARE\Policies\BraveSoftware\Brave', 'BraveVPNDisabled', 1, 'DWord'),
    @('HKLM:\SOFTWARE\Policies\Mozilla\Firefox\DNSOverHTTPS', 'Enabled', 0, 'DWord'),
    @('HKLM:\SOFTWARE\Policies\Mozilla\Firefox\DNSOverHTTPS', 'Locked', 1, 'DWord'),
    @('HKLM:\SOFTWARE\Policies\Mozilla\Firefox\Proxy', 'Mode', 'system', 'String'),
    @('HKLM:\SOFTWARE\Policies\Mozilla\Firefox\Proxy', 'Locked', 1, 'DWord')
)

# Shorts and Reels by address. Browser policy stops these when typed, opened as a link or
# reloaded; the watcher handles the ones reached by clicking around inside the sites.
$ChromiumBlock = @(
    'youtube.com/shorts', 'youtube.com/feed/shorts', 'youtube.com/hashtag/shorts',
    'instagram.com/reels', 'instagram.com/reel', 'facebook.com/reel', 'facebook.com/reels', 'facebook.com/watch',
    'fb.watch', 'tiktok.com'
)
# Extensions the browser must have and will not let anyone remove or switch off: "North.
# Focus & Distraction Blocker" from the Chrome Web Store, chosen by the owner of this
# computer. A browser on a home PC accepts this only for extensions from its own store,
# which this one is for Chrome and Brave. Its settings are still its own: use its lockdown.
$ForcedExtensions = @('bbfpkfifjmcebiobbmfhdgpnclegaedo;https://clients2.google.com/service/update2/crx')

$FirefoxBlockKey = 'HKLM:\SOFTWARE\Policies\Mozilla\Firefox\WebsiteFilter\Block'
$FirefoxBlock = @(
    '*://*.youtube.com/shorts/*', '*://*.youtube.com/feed/shorts*', '*://*.instagram.com/reels/*',
    '*://*.instagram.com/reel/*', '*://*.facebook.com/reel/*', '*://*.facebook.com/reels/*',
    '*://*.facebook.com/watch*', '*://*.youtube.com/hashtag/shorts*', '*://fb.watch/*', '*://*.tiktok.com/*'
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

# A browser "list" policy is a registry key holding values named 1, 2, 3... with no gaps.
# Entries that are not ours are kept in front; ours are added ($on) or taken out.
function Set-ListPolicy([string]$key, $mine, [bool]$on) {
    try {
        $have = @()
        $names = @()
        if (Test-Path $key) {
            $props = Get-ItemProperty -Path $key
            if ($props) {
                # Every value with a number for a name, in order, whether or not there are gaps.
                $names = @($props.PSObject.Properties | Where-Object { $_.Name -match '^\d+$' } | Sort-Object { [int]$_.Name } | ForEach-Object { $_.Name })
                foreach ($n in $names) { $have += "$($props.$n)" }
            }
        }
        $want = @($have | Where-Object { $mine -notcontains $_ })
        if ($on) { $want += @($mine) }
        $tidy = $true
        for ($i = 0; $i -lt $names.Count; $i++) { if ($names[$i] -ne "$($i + 1)") { $tidy = $false } }
        if ($tidy -and (Same $have $want)) { return }
        foreach ($n in $names) { Remove-ItemProperty -Path $key -Name $n -ErrorAction SilentlyContinue }
        if ($want.Count -gt 0) {
            if (-not (Test-Path $key)) { New-Item -Path $key -Force | Out-Null }
            $i = 1
            foreach ($w in $want) {
                New-ItemProperty -Path $key -Name "$i" -Value $w -PropertyType String -Force | Out-Null
                $i++
            }
        }
        $check = (Get-ItemProperty -Path $key -ErrorAction SilentlyContinue)."$($want.Count)"
        if (($want.Count -eq 0) -or ("$check" -eq "$($want[$want.Count - 1])")) { Log ('address list ' + $(if ($on) { 'set' } else { 'removed' }) + ' under ' + $key) }
    } catch { }
}

# The watcher has to run as the signed-in user, in their session, to see their windows:
# a task for the Users group, started at sign-in and looked at again every 3 minutes
# (a second copy is refused while one is running, so that only restarts it if it was stopped).
function Ensure-Watch {
    if (-not (Test-Path $WatchFile)) { return }
    # conhost --headless: no console window flashes up at sign-in.
    $arg = '--headless powershell.exe -Sta -NoProfile -NonInteractive -ExecutionPolicy Bypass -File "' + $WatchFile + '"'
    $t = $null
    try { $t = Get-ScheduledTask -TaskName $WatchTask -ErrorAction Stop } catch { }
    if ($t) {
        # There already: leave it, unless it was switched off or is an older version's. What
        # this version registers is noted in a file; Windows may hand the task's own text
        # back in a different spelling, and a mismatch must not mean re-adding it every time.
        $current = $false
        try { $current = (Test-Path $WatchStamp) -and ("$(Get-Content -Path $WatchStamp | Select-Object -First 1)" -eq $arg) } catch { }
        if ($current) {
            if ("$($t.State)" -eq 'Disabled') { try { Enable-ScheduledTask -TaskName $WatchTask -ErrorAction Stop | Out-Null; Log 'watcher task switched back on' } catch { } }
            return
        }
    }
    try {
        $action = New-ScheduledTaskAction -Execute 'conhost.exe' -Argument $arg
        $logon = New-ScheduledTaskTrigger -AtLogOn
        $every = New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(1) -RepetitionInterval (New-TimeSpan -Minutes 3)
        $settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable -MultipleInstances IgnoreNew -ExecutionTimeLimit ([TimeSpan]::Zero)
        # S-1-5-32-545 is the Users group under any Windows language.
        $who = New-ScheduledTaskPrincipal -GroupId 'S-1-5-32-545' -RunLevel Limited
        Register-ScheduledTask -TaskName $WatchTask -Action $action -Trigger @($logon, $every) -Settings $settings -Principal $who -Force -ErrorAction Stop | Out-Null
        Set-Content -Path $WatchStamp -Value $arg -Encoding ASCII
        Log 'watcher task added'
    } catch {
        if (-not (Test-Path (Join-Path $Dir 'watch-failed.txt'))) {
            Log ('watcher task could not be added: ' + $_.Exception.Message)
            Set-Content -Path (Join-Path $Dir 'watch-failed.txt') -Value 'x' -Encoding ASCII
        }
    }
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
    foreach ($k in $ChromiumKeys) { Set-ListPolicy ($k + '\URLBlocklist') $ChromiumBlock $false }
    foreach ($k in $ChromiumKeys) { Set-ListPolicy ($k + '\ExtensionInstallForcelist') $ForcedExtensions $false }
    Set-ListPolicy $FirefoxBlockKey $FirefoxBlock $false
    try { Unregister-ScheduledTask -TaskName $WatchTask -Confirm:$false -ErrorAction Stop } catch { schtasks.exe /Delete /TN $WatchTask /F | Out-Null }
    # The watcher sees the flag gone and stops by itself within half a minute.
    Remove-Item -Path $Flag, $Req, $Mode, $Orig, $HostsFail, $WatchStamp, (Join-Path $Dir 'watch-failed.txt') -Force -ErrorAction SilentlyContinue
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
foreach ($k in $ChromiumKeys) { Set-ListPolicy ($k + '\URLBlocklist') $ChromiumBlock $true }
foreach ($k in $ChromiumKeys) { Set-ListPolicy ($k + '\ExtensionInstallForcelist') $ForcedExtensions $true }
Set-ListPolicy $FirefoxBlockKey $FirefoxBlock $true
Set-HostsBlock $true
Ensure-Watch
'@

# ------------------------------------------------------------------ the watcher
# Written to C:\ProgramData\BackLife\watch.ps1 and run in the signed-in user's session.
$WatchText = @'
# BackLife PC watcher. Do not edit: it is rewritten by BackLifePC.cmd.
#
# Runs in the signed-in user's session (the guard runs as SYSTEM and cannot see windows).
# Once a second it looks at the browser window in front: its title, and the address in its
# address bar, read the way a screen reader would. Shorts, Reels, TikTok and the banned
# YouTube topics get their tab closed (Ctrl+W). Browser policy already blocks these
# addresses when typed or opened as links; this catches the ones reached by clicking around
# inside YouTube, Instagram and Facebook, which change the address without loading a page.
param([switch]$Probe)
$ErrorActionPreference = 'SilentlyContinue'
$Flag = Join-Path (Join-Path $env:ProgramData 'BackLife') 'on.flag'
$LogDir = Join-Path $env:LOCALAPPDATA 'BackLife'
$Log = Join-Path $LogDir 'watch.log'

$Browsers = @('chrome', 'msedge', 'brave', 'vivaldi', 'opera', 'opera_gx', 'firefox', 'chromium', 'librewolf', 'waterfox', 'zen', 'thorium', 'arc', 'yandex', 'browser')

# The same word lists as the phone app (app/.../blocker/Topics.kt). Keep the two alike.
$Manhwa = '\b(manhwa|manhwas|manhua|manhuas|manga|mangas|webtoon|webtoons|donghua|isekai|murim|webnovel|regressor|web novel|light novel|reincarnated|max[- ]level|(?<![''\u2019])(sss|ss|s|f)[- ]rank(ed|er)?|(anime|comic|comics) recap|recap (anime|comic|comics))\b'
$Gaming = '\b(cs ?go|cs:go|cs2|counter[- ]?strike|valorant|fortnite|minecraft|roblox|gta|pubg|free fire|mobile legends|mlbb|dota|league of legends|call of duty|apex legends|overwatch|genshin|honkai|elden ring|ea fc|efootball|clash royale|clash of clans|brawl stars|gameplay|gaming|gamer|gamers|speedrun|speedruns|esports|e-sports|faceit|playstation|ps5|xbox|nintendo|video games?|pc games?|mobile games?)\b'
$Chess = '\b(chess|lichess|checkmate|grandmaster|gothamchess|magnus|hikaru)\b'

function Log([string]$m) {
    try {
        if (-not (Test-Path $LogDir)) { New-Item -ItemType Directory -Path $LogDir -Force | Out-Null }
        if ((Test-Path $Log) -and ((Get-Item $Log).Length -gt 100kb)) {
            $keep = @(Get-Content -Path $Log -Tail 200)
            Set-Content -Path $Log -Value $keep -Encoding UTF8
        }
        Add-Content -Path $Log -Value ((Get-Date).ToString('yyyy-MM-dd HH:mm:ss') + '  ' + $m) -Encoding UTF8
    } catch { }
}

function Get-Topic([string]$text) {
    $t = "$text".ToLowerInvariant()
    if ($t -match $Manhwa) { return 'manhwa' }
    if (($t -match $Gaming) -and ($t -notmatch $Chess)) { return 'gaming' }
    return $null
}

# What is wrong with this tab, or nothing. $url is the address bar's text (with or without
# https://, possibly empty when it could not be read); $title is the window's title.
function Get-Verdict([string]$url, [string]$title) {
    $u = "$url".Trim().ToLowerInvariant()
    $site = ''
    $path = ''
    $query = ''
    if ($u -and ($u -notmatch '\s')) {
        $u = $u -replace '^[a-z][a-z0-9+.-]*://', ''
        $m = [regex]::Match($u, '^([^/?#:]*)(?::\d+)?([^?#]*)(?:\?([^#]*))?')
        $site = $m.Groups[1].Value.TrimEnd('.')
        $path = $m.Groups[2].Value
        $query = $m.Groups[3].Value
    }
    function On([string]$d) { return (($site -eq $d) -or $site.EndsWith('.' + $d)) }

    if (On 'tiktok.com') { return 'tiktok' }
    if (On 'youtube.com') {
        if ($path -match '^/(shorts|feed/shorts|hashtag/shorts)(/|$)') { return 'shorts' }
        $text = "$title"
        if ($path -like '/results*') {
            foreach ($pair in ($query -split '&')) {
                if ($pair -like 'search_query=*') {
                    try { $text += ' ' + [Uri]::UnescapeDataString($pair.Substring(13).Replace('+', ' ')) } catch { }
                }
            }
        }
        return (Get-Topic $text)
    }
    if (On 'instagram.com') {
        if ($path -match '^/(reels?|[^/]+/reels?)(/|$)') { return 'reels' }
        return $null
    }
    if (On 'fb.watch') { return 'reels' }
    if (On 'facebook.com') {
        if ($path -match '^/(reel|reels|watch)(/|$)') { return 'reels' }
        return $null
    }
    # The address could not be read: a YouTube tab still names itself in the title.
    if ((-not $site) -and ("$title".ToLowerInvariant() -match ' - youtube\b')) { return (Get-Topic $title) }
    return $null
}

if ($env:BL_WATCH_TEST) { return } # only the functions above: for checking them without Windows

if (-not (Test-Path $Flag)) { return }
$mutex = New-Object System.Threading.Mutex($false, 'Local\BackLifeWatch')
if (-not $Probe) {
    $mine = $false
    try { $mine = $mutex.WaitOne(0) } catch [System.Threading.AbandonedMutexException] { $mine = $true }
    if (-not $mine) { return } # one is already running for this user
}

try {
    Add-Type -AssemblyName UIAutomationClient -ErrorAction Stop
    Add-Type -AssemblyName UIAutomationTypes -ErrorAction Stop
    Add-Type -AssemblyName System.Windows.Forms -ErrorAction Stop
    Add-Type -Namespace BL -Name Win -ErrorAction Stop -MemberDefinition '[DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow(); [DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern int GetWindowText(IntPtr h, System.Text.StringBuilder s, int n); [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr h, out uint p);'
} catch {
    Log ('could not start: ' + $_.Exception.Message)
    return
}

$Walker = [System.Windows.Automation.TreeWalker]::ControlViewWalker
$TypeEdit = [System.Windows.Automation.ControlType]::Edit
$TypeCombo = [System.Windows.Automation.ControlType]::ComboBox
$TypeDoc = [System.Windows.Automation.ControlType]::Document

# The address bar of a browser window. Walks the browser's own controls level by level and
# never steps into the page itself (a Document), which is large and belongs to the website.
function Find-Bar($window) {
    $queue = New-Object System.Collections.Queue
    $queue.Enqueue($window)
    $seen = 0
    $firstEdit = $null
    while (($queue.Count -gt 0) -and ($seen -lt 2500)) {
        $e = $queue.Dequeue()
        $seen++
        $type = $null
        try { $type = $e.Current.ControlType } catch { continue }
        if ($type -eq $TypeDoc) { continue }
        if (($type -eq $TypeEdit) -or ($type -eq $TypeCombo)) {
            $id = "$($e.Current.AutomationId)"
            $name = "$($e.Current.Name)"
            if (($id -eq 'urlbar-input') -or ($name -match 'address|enter address|URL')) { return $e }
            if (($type -eq $TypeEdit) -and (-not $firstEdit)) { $firstEdit = $e }
        }
        $c = $null
        try { $c = $Walker.GetFirstChild($e) } catch { }
        while ($c) {
            $queue.Enqueue($c)
            try { $c = $Walker.GetNextSibling($c) } catch { $c = $null }
        }
    }
    return $firstEdit
}

function Read-Bar($bar) {
    $p = $null
    if ($bar.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$p)) { return "$($p.Current.Value)" }
    return $null
}

$procNames = @{}
function Get-ProcName([uint32]$id) {
    if ($procNames.ContainsKey($id)) { return $procNames[$id] }
    $n = ''
    try { $n = [System.Diagnostics.Process]::GetProcessById([int]$id).ProcessName.ToLowerInvariant() } catch { }
    if ($procNames.Count -gt 200) { $procNames.Clear() }
    $procNames[$id] = $n
    return $n
}

$bars = @{}     # window handle -> its address bar
$lastRead = @{} # window handle -> the last address read while it was not being typed in
$retryAt = @{}  # window handle -> when to look for the bar again after not finding one
$said = @{}     # things logged once

# One look at the window in front. Returns what it saw, for -Probe.
function Step {
    $h = [BL.Win]::GetForegroundWindow()
    if ($h -eq [IntPtr]::Zero) { return $null }
    $procId = [uint32]0
    [void][BL.Win]::GetWindowThreadProcessId($h, [ref]$procId)
    $proc = Get-ProcName $procId
    if ($Browsers -notcontains $proc) { return @{ Proc = $proc; Browser = $false } }
    $sb = New-Object System.Text.StringBuilder 600
    [void][BL.Win]::GetWindowText($h, $sb, 600)
    $title = $sb.ToString()
    $key = $h.ToInt64()
    $url = $null
    $typing = $false
    $barName = ''
    $now = Get-Date
    $bar = $bars[$key]
    if ((-not $bar) -and ((-not $retryAt.ContainsKey($key)) -or ($now -ge $retryAt[$key]))) {
        try { $bar = Find-Bar ([System.Windows.Automation.AutomationElement]::FromHandle($h)) } catch { $bar = $null }
        if ($bar) {
            if ($bars.Count -gt 50) { $bars.Clear() }
            $bars[$key] = $bar
            if (-not $said.ContainsKey("bar:$proc")) { $said["bar:$proc"] = 1; Log ("$proc" + ': address bar found ("' + $bar.Current.Name + '")') }
        } else {
            if ($retryAt.Count -gt 200) { $retryAt.Clear() }
            $retryAt[$key] = $now.AddSeconds(60)
            if (-not $said.ContainsKey("nobar:$proc")) { $said["nobar:$proc"] = 1; Log ("$proc" + ': address bar NOT found; going by window titles only') }
        }
    }
    if ($bar) {
        try {
            $barName = "$($bar.Current.Name)"
            $typing = [bool]$bar.Current.HasKeyboardFocus
            $url = Read-Bar $bar
        } catch {
            $bars.Remove($key) # the window changed under us; look again next time
            $url = $null
        }
    }
    # While the address is being typed it is half a word, not where the tab is. The tab is
    # still where it was, as long as its title has not changed: go by the address last read.
    if ($typing) {
        $was = $lastRead[$key]
        $url = $(if ($was -and ($was.Title -eq $title)) { $was.Url } else { '' })
    } elseif ($url) {
        if ($lastRead.Count -gt 50) { $lastRead.Clear() }
        $lastRead[$key] = @{ Url = $url; Title = $title }
    }
    $verdict = Get-Verdict $url $title
    return @{ Proc = $proc; Browser = $true; Title = $title; Url = $url; Typing = $typing; Bar = $barName; Verdict = $verdict; Handle = $h }
}

if ($Probe) {
    Write-Host '  Click on your browser window now. Reading it in 6 seconds...'
    Start-Sleep -Seconds 6
    $s = Step
    if (-not $s) { Write-Host '  No window is in front.'; return }
    Write-Host ('  Program in front : ' + $s.Proc + $(if ($s.Browser) { '' } else { '  (not a browser this knows)' }))
    if ($s.Browser) {
        Write-Host ('  Window title     : ' + $s.Title)
        Write-Host ('  Address bar      : ' + $(if ($s.Bar) { 'found ("' + $s.Bar + '")' } else { 'NOT FOUND' }))
        Write-Host ('  Address read     : ' + $s.Url)
        Write-Host ('  Would close it   : ' + $(if ($s.Verdict) { 'YES (' + $s.Verdict + ')' } else { 'no' }))
    }
    return
}

Log 'watcher started'
$lastClose = [DateTime]::MinValue
$tick = 0
$seenBefore = ''
while ($true) {
    Start-Sleep -Milliseconds 1000
    $tick++
    if (($tick % 20) -eq 0) { if (-not (Test-Path $Flag)) { Log 'lock is off: watcher stops'; break } }
    if (($tick % 60) -eq 0) { $procNames.Clear() } # process numbers get reused by other programs
    try {
        $s = Step
        # The same finding twice in a row, a second apart. Once is not enough: for a moment
        # after an address is entered, the bar shows the new page and the title the old one.
        $seenNow = ''
        if ($s -and $s.Browser -and $s.Verdict) { $seenNow = "$($s.Handle)|$($s.Verdict)|$($s.Url)|$($s.Title)" }
        $twice = ($seenNow -ne '') -and ($seenNow -eq $seenBefore)
        $seenBefore = $seenNow
        if ($twice -and (((Get-Date) - $lastClose).TotalMilliseconds -gt 1500)) {
            $seenBefore = ''
            # Only if that same window is still the one in front: the keys go to whatever is.
            if ([BL.Win]::GetForegroundWindow() -eq $s.Handle) {
                [System.Windows.Forms.SendKeys]::SendWait('^w')
                $lastClose = Get-Date
                $where = "$($s.Url)"
                if ($where.Length -gt 70) { $where = $where.Substring(0, 70) }
                Log ('closed a tab (' + $s.Verdict + ') ' + $s.Proc + ' ' + $where)
            }
        }
    } catch {
        if (-not $said.ContainsKey('err')) { $said['err'] = 1; Log ('error: ' + $_.Exception.Message) }
    }
}
try { $mutex.ReleaseMutex() } catch { }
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

function Get-Watchers {
    try {
        return @(Get-CimInstance -ClassName Win32_Process -Filter "Name = 'powershell.exe'" -ErrorAction Stop | Where-Object { "$($_.CommandLine)" -like '*BackLife\watch.ps1*' })
    } catch { return @() }
}

function Stop-Watchers {
    foreach ($w in Get-Watchers) { try { Stop-Process -Id $w.ProcessId -Force -ErrorAction SilentlyContinue } catch { } }
}

function Probe-Watch {
    if (-not (Test-Path $Watch)) { Write-Host '  Turn the lock on first (choice 1).'; return }
    & powershell.exe -Sta -NoProfile -ExecutionPolicy Bypass -File $Watch -Probe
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
    $wt = $null
    try { $wt = Get-ScheduledTask -TaskName $WatchTask -ErrorAction Stop } catch { }
    $running = @(Get-Watchers).Count
    Write-Host ('  Shorts/Reels watcher: ' + $(if (-not $wt) { 'task MISSING (choose 1 to repair)' } elseif ($running -gt 0) { 'running' } else { 'NOT running yet (starts at sign-in, or within 3 minutes)' }))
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
        if ($o -and ((Test-Path (Join-Path $o 'launcher.exe')) -or (Test-Path (Join-Path $o 'opera.exe')))) {
            Write-Host '  Note: Opera is installed. Its built-in VPN goes around this filter. Uninstall Opera.'
            break
        }
    }
    if (Test-Path $Log) {
        Write-Host '  Last lines of the guard log:'
        Get-Content -Path $Log -Tail 6 | ForEach-Object { Write-Host ('    ' + $_) }
    }
    if (Test-Path $WatchLog) {
        Write-Host '  Last lines of the watcher log:'
        Get-Content -Path $WatchLog -Tail 6 | ForEach-Object { Write-Host ('    ' + $_) }
    }
}

function Turn-On {
    $repair = Test-Path $Flag
    if (-not $repair) {
        Write-Host ''
        Write-Host '  This blocks adult sites on this whole computer, for every browser and every'
        Write-Host '  Windows user. It also closes YouTube Shorts, Instagram and Facebook Reels,'
        Write-Host '  TikTok, and YouTube videos about manhwa or gaming (chess is allowed).'
        Write-Host '  Chrome and Brave get the North extension, fixed in place, and lose incognito.'
        Write-Host '  It puts itself back if changed. To turn it off you have to ask here and then'
        Write-Host ('  wait ' + $WaitDays + ' days.')
        Write-Host ''
        $a = Read-Host '  Type YES to turn it on'
        if ($a -ne 'YES') { Write-Host '  Nothing was changed.'; return }
    }
    try {
        if (-not (Test-Path $Dir)) { New-Item -ItemType Directory -Path $Dir -Force | Out-Null }
        Set-Content -Path $Guard -Value $GuardText -Encoding ASCII -ErrorAction Stop
        Set-Content -Path $Watch -Value $WatchText -Encoding ASCII -ErrorAction Stop
        if (-not $repair) { Set-Content -Path $Flag -Value ((Get-Date).ToString('o')) -Encoding ASCII -ErrorAction Stop }
    } catch {
        Write-Host ('  Could not write to ' + $Dir + ': ' + $_.Exception.Message)
        Write-Host '  Nothing else was changed.'
        return
    }
    if (Register-Guard) { Write-Host '  Guard task added.' } else { Write-Host '  The guard task could NOT be added. Send Claude a photo of this window.' }
    Write-Host '  Applying the filter (takes a few seconds)...'
    # A watcher from an older version of this file is stopped so the new one takes over.
    try { Stop-ScheduledTask -TaskName $WatchTask -ErrorAction SilentlyContinue } catch { }
    Stop-Watchers
    Run-Guard
    try { Start-ScheduledTask -TaskName $WatchTask -ErrorAction Stop } catch { Write-Host '  (the watcher will start at your next sign-in)' }
    Start-Sleep -Seconds 4
    Show-Status
    Write-Host ''
    Write-Host '  Close and reopen your browsers. They will say "managed by your organization";'
    Write-Host '  that is this lock. Chrome and Brave now install the North extension by themselves'
    Write-Host '  and will not let it be removed; incognito windows are switched off.'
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
    Write-Host '   5  Test: show what the watcher reads from your browser'
    Write-Host '   0  Close'
    Write-Host ''
    $c = Read-Host '  Type a number and press Enter'
    switch ("$c".Trim()) {
        '1' { Turn-On }
        '2' { Show-Status }
        '3' { Ask-Unlock }
        '4' { Cancel-Unlock }
        '5' { Probe-Watch }
        '0' { return }
        default { Write-Host '  Type 1, 2, 3, 4, 5 or 0.' }
    }
}
