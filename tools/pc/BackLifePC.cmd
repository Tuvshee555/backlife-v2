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
#      closes YouTube tabs about the banned topics (football, basketball, gaming but not chess).
#      In any browser it also closes a search for adult terms, and the pictures and videos
#      tabs of search engines, which show thumbnails even when the sites are filtered.
#   6. The BackLife browser extension (tools/pc/ext, carried inside this file) gives
#      YouTube, Instagram and Facebook the phone app's rules: no Home feed, no Shorts or
#      Reels, no suggestions, no Liked videos, banned topics, closed at night. It is written
#      to C:\ProgramData\BackLife\ext and has to be added to each browser by hand once.
#      It marks the title of every page it runs on; the watcher closes a page of those
#      sites that has no mark, so a browser without the extension cannot open them at all.
#      Incognito and guest windows, where extensions do not run, are switched off.
#   7. Turning it off: ask here, wait 7 days (counted by internet time), and the guard
#      removes everything itself.
#
# Limits, stated plainly: this version leaves the Windows account an administrator, so
# someone who knows Windows well can still take it apart. It stops the easy ways.

$ErrorActionPreference = 'Continue'
$Dir   = Join-Path $env:ProgramData 'BackLife'
$Guard = Join-Path $Dir 'guard.ps1'
$Watch = Join-Path $Dir 'watch.ps1'
$ExtDir = Join-Path $Dir 'ext'
# The Chrome Web Store item id (32 letters, a to p) of the BackLife extension, once it is
# published. With it, Chrome and Brave install the extension into every profile by
# themselves and cannot remove it. Leave it empty until then. It is written to
# store-id.txt, which is what the guard reads.
$StoreItemId = ''
$StoreIdFile = Join-Path $Dir 'store-id.txt'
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
# An earlier version made Chrome and Brave keep the "North" extension from the Chrome Web
# Store. BackLife's own extension does that job now, so the entry is taken out again and
# North goes back to being an ordinary extension its owner can keep or remove.
$RetiredExtensions = @('bbfpkfifjmcebiobbmfhdgpnclegaedo;https://clients2.google.com/service/update2/crx')

# The Chrome Web Store item of the BackLife extension, when there is one (store-id.txt,
# written by the menu from $StoreItemId). Forced in the browsers that use that store; Edge
# has its own store and keeps the manual route.
$StoreExtension = @()
try {
    $storeId = "$(Get-Content -Path (Join-Path $Dir 'store-id.txt') -ErrorAction Stop | Select-Object -First 1)".Trim()
    if ($storeId -match '^[a-p]{32}$') { $StoreExtension = @($storeId + ';https://clients2.google.com/service/update2/crx') }
} catch { }
# Sites let past the DNS filter, by the owner's own choice. Only these names, and what is
# under them, are asked of another resolver (Google's); everything else, the ads and
# pop-ups such a site loads from other addresses included, still goes through the filter.
$AllowSites = @('hdtoday.at')
$AllowResolvers = @('8.8.8.8', '8.8.4.4')
$AllowComment = 'BackLife exception'

$ForceKeys = @(
    'HKLM:\SOFTWARE\Policies\Google\Chrome',
    'HKLM:\SOFTWARE\Policies\BraveSoftware\Brave',
    'HKLM:\SOFTWARE\Policies\Chromium',
    'HKLM:\SOFTWARE\Policies\Vivaldi'
)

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

# The same for adapters that are not there at the moment of unlocking (a dock that is
# unplugged, Wi-Fi switched off): their setting is in the registry, and with the lock gone
# nothing would ever take the filter's addresses out of it.
function Reset-AbsentDns {
    foreach ($f in @(@('Tcpip', 'V4'), @('Tcpip6', 'V6'))) {
        foreach ($k in @(Get-ChildItem -Path ('HKLM:\SYSTEM\CurrentControlSet\Services\' + $f[0] + '\Parameters\Interfaces') -ErrorAction SilentlyContinue)) {
            try {
                $cur = @("$($k.GetValue('NameServer'))" -split '[,\s]+' | Where-Object { $_ })
                if ($cur.Count -eq 0) { continue }
                $ours = $false
                foreach ($p in $Providers) { if (Same $cur $p[$f[1]]) { $ours = $true } }
                if (-not $ours) { continue }
                $back = @()
                if ($f[1] -eq 'V4') { $back = @(Get-Before ([pscustomobject]@{ InterfaceGuid = $k.PSChildName })) }
                Set-ItemProperty -Path $k.PSPath -Name NameServer -Value ($back -join ',')
            } catch { }
        }
    }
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
        try { $current = (Test-Path $WatchStamp) -and ("$(Get-Content -Path $WatchStamp | Select-Object -First 1)" -eq ($arg + '|2')) } catch { }
        if ($current) {
            if ("$($t.State)" -eq 'Disabled') { try { Enable-ScheduledTask -TaskName $WatchTask -ErrorAction Stop | Out-Null; Log 'watcher task switched back on' } catch { } }
            return
        }
    }
    try {
        $action = New-ScheduledTaskAction -Execute 'conhost.exe' -Argument $arg
        $logon = New-ScheduledTaskTrigger -AtLogOn
        # From a day long gone, so that putting the clock back does not leave the start still to come.
        $every = New-ScheduledTaskTrigger -Once -At ([DateTime]'2020-01-01') -RepetitionInterval (New-TimeSpan -Minutes 3)
        $settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable -MultipleInstances IgnoreNew -ExecutionTimeLimit ([TimeSpan]::Zero)
        # S-1-5-32-545 is the Users group under any Windows language.
        $who = New-ScheduledTaskPrincipal -GroupId 'S-1-5-32-545' -RunLevel Limited
        Register-ScheduledTask -TaskName $WatchTask -Action $action -Trigger @($logon, $every) -Settings $settings -Principal $who -Force -ErrorAction Stop | Out-Null
        Set-Content -Path $WatchStamp -Value ($arg + '|2') -Encoding ASCII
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

# Does this name resolve to a real address through the computer's own resolver (the filter
# and the exception rule)? The hosts file is left out of the question.
function Test-Opens([string]$name) {
    try {
        $r = Resolve-DnsName -Name $name -Type A -DnsOnly -NoHostsFile -ErrorAction Stop
        $ips = @($r | Where-Object { $_.IPAddress } | ForEach-Object { $_.IPAddress })
        return (($ips.Count -gt 0) -and ($ips -notcontains '0.0.0.0'))
    } catch { return $false }
}

# The exception itself: a name-resolution rule that sends the allowed names, and anything
# under them, to Google's resolver. One rule per name, all marked with $AllowComment. What
# was set is noted in allow-rule.txt so that the rules are not rewritten every two minutes.
function Set-AllowRule([bool]$on) {
    try {
        $names = @()
        foreach ($site in $AllowSites) { $names += $site; $names += ('.' + $site) }
        $want = (($names | Sort-Object) -join ',') + '|' + ($AllowResolvers -join ',')
        $stampFile = Join-Path $Dir 'allow-rule.txt'
        $have = @(Get-DnsClientNrptRule -ErrorAction Stop | Where-Object { $_.Comment -eq $AllowComment })
        if ($on) {
            $stamp = ''
            if (Test-Path $stampFile) { $stamp = "$(Get-Content -Path $stampFile | Select-Object -First 1)" }
            if (($stamp -eq $want) -and ($have.Count -eq $names.Count)) { return }
        }
        foreach ($r in $have) { Remove-DnsClientNrptRule -Name $r.Name -Force -ErrorAction SilentlyContinue }
        Remove-Item -Path $stampFile -Force -ErrorAction SilentlyContinue
        if ($on) {
            foreach ($nm in $names) { Add-DnsClientNrptRule -Namespace $nm -NameServers $AllowResolvers -Comment $AllowComment -ErrorAction Stop | Out-Null }
            Set-Content -Path $stampFile -Value $want -Encoding ASCII
            Clear-DnsClientCache
            Log ('exception rule set for ' + ($AllowSites -join ', '))
        } elseif ($have.Count -gt 0) {
            Clear-DnsClientCache
            Log 'exception rule removed'
        }
    } catch {
        Log ('exception rule could not be set: ' + $_.Exception.Message)
        if (-not $on) {
            # Best effort at unlock: take the rules out of the registry by hand.
            try {
                $key = 'HKLM:\SYSTEM\CurrentControlSet\Services\Dnscache\Parameters\DnsPolicyConfig'
                foreach ($k in @(Get-ChildItem -Path $key -ErrorAction SilentlyContinue)) {
                    if ("$((Get-ItemProperty -Path $k.PSPath -ErrorAction SilentlyContinue).Comment)" -eq $AllowComment) { Remove-Item -Path $k.PSPath -Recurse -Force -ErrorAction SilentlyContinue }
                }
                Clear-DnsClientCache
            } catch { }
        }
    }
}

# Addresses that can be a real site's: not private, loopback or link-local ones (a Wi-Fi login
# page can answer a lookup with its own address).
function Test-PublicIp([string]$ip) {
    if ($ip -notmatch '^\d{1,3}(\.\d{1,3}){3}$') { return $false }
    if (($ip -match '^(0|10|127)\.') -or ($ip -match '^192\.168\.') -or ($ip -match '^169\.254\.') -or ($ip -match '^172\.(1[6-9]|2\d|3[01])\.')) { return $false }
    return $true
}

# The allowed names (and www.) are also written into the hosts file, with the addresses
# Google's resolver gives now, in their own block. That works in every browser whatever it
# does about the rule above, and covers the site itself; the rule covers what is under it.
# The addresses are looked up on every run. Ones already in the file are kept while the
# answer still has them, so a network that hands out another pair each time does not make
# the file change every two minutes. Returns whether the block is in place.
function Set-AllowHosts([bool]$on) {
    try {
        $file = Get-HostsPath
        $enc = [Text.Encoding]::Default
        $old = @()
        if (Test-Path $file) { $old = @([IO.File]::ReadAllLines($file, $enc)) }
        $rest = New-Object System.Collections.Generic.List[string]
        $mineOld = New-Object System.Collections.Generic.List[string]
        $inside = $false
        foreach ($line in $old) {
            if ($line -eq '# BackLife allow start') { $inside = $true; continue }
            if ($line -eq '# BackLife allow end') { $inside = $false; continue }
            if ($inside) { $mineOld.Add($line) } else { $rest.Add($line) }
        }
        $block = New-Object System.Collections.Generic.List[string]
        if ($on) {
            foreach ($site in $AllowSites) {
                $answer = @()
                foreach ($server in $AllowResolvers) {
                    try {
                        $r = Resolve-DnsName -Name $site -Type A -Server $server -DnsOnly -NoHostsFile -QuickTimeout -ErrorAction Stop
                        $answer = @($r | Where-Object { $_.IPAddress -and (Test-PublicIp $_.IPAddress) } | ForEach-Object { $_.IPAddress } | Sort-Object -Unique)
                    } catch { }
                    if ($answer.Count -gt 0) { break }
                }
                $pattern = '^(\S+) ' + [regex]::Escape($site) + '$'
                $kept = @($mineOld | Where-Object { $_ -match $pattern } | ForEach-Object { ($_ -split ' ')[0] } | Where-Object { $answer -contains $_ } | Select-Object -First 2)
                $use = @($(if ($kept.Count -gt 0) { $kept } else { $answer | Select-Object -First 2 }))
                foreach ($ip in $use) { $block.Add($ip + ' ' + $site); $block.Add($ip + ' www.' + $site) }
            }
            if ($block.Count -gt 0) { $block.Insert(0, '# BackLife allow start'); $block.Add('# BackLife allow end') }
        }
        # Always just before the porn block when there is one, so the two never swap places
        # (each is rewritten by its own function) and the file is not rewritten for it.
        if ($block.Count -gt 0) {
            $at = $rest.IndexOf('# BackLife start')
            if ($at -ge 0) { $rest.InsertRange($at, $block) } else { $rest.AddRange($block) }
        }
        if (-not (Same $old $rest)) { [IO.File]::WriteAllLines($file, $rest.ToArray(), $enc) }
        return ((-not $on) -or ($block.Count -gt 0))
    } catch {
        Log ('exception: the hosts file could not be changed: ' + $_.Exception.Message)
        return $false
    }
}

function Set-Allowed([bool]$on) {
    $stateFile = Join-Path $Dir 'allow-state.txt'
    if (-not $on) {
        Set-AllowRule $false
        [void](Set-AllowHosts $false)
        Remove-Item -Path $stateFile, (Join-Path $Dir 'allow-rule.txt') -Force -ErrorAction SilentlyContinue
        return
    }
    Set-AllowRule $true
    # No answer at all from Google's resolver: there is no network, which says nothing about
    # the exception. Leave everything as it is until there is.
    $net = $false
    try { Resolve-DnsName -Name 'example.com' -Type A -Server $AllowResolvers[0] -DnsOnly -NoHostsFile -QuickTimeout -ErrorAction Stop | Out-Null; $net = $true } catch { }
    if (-not $net) { return }
    # Does the rule take? A moment after it is added it may not yet, so a few looks. This is
    # for the log and the menu; the hosts lines below do not depend on it.
    $ruleWorks = $false
    for ($try = 1; ($try -le 3) -and (-not $ruleWorks); $try++) {
        if ($try -gt 1) { Start-Sleep -Seconds 2 }
        $ruleWorks = $true
        foreach ($site in $AllowSites) { if (-not (Test-Opens $site)) { $ruleWorks = $false } }
    }
    $hostsOk = Set-AllowHosts $true
    $now = $(if ($ruleWorks) { 'rule' } else { 'norule' }) + '+' + $(if ($hostsOk) { 'hosts' } else { 'nohosts' })
    $was = ''
    if (Test-Path $stateFile) { $was = "$(Get-Content -Path $stateFile | Select-Object -First 1)".Split('|')[0] }
    if ($was -ne $now) {
        Set-Content -Path $stateFile -Value ($now + '|' + ($AllowSites -join ', ')) -Encoding ASCII
        Log ('exception for ' + ($AllowSites -join ', ') + ': ' + $now)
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

# The night hours go by the computer's own time, and any user may change the time zone. A new
# zone is accepted by day (someone travelling); between 21:00 and 07:00 in the old zone the
# old one is put back.
$ZoneFile = Join-Path $Dir 'zone.txt'
function Keep-Zone([DateTime]$utc) {
    try {
        $id = [TimeZoneInfo]::Local.Id
        $was = ''
        if (Test-Path $ZoneFile) { $was = "$(Get-Content -Path $ZoneFile | Select-Object -First 1)".Trim() }
        if ($was -eq $id) { return }
        if ($was) {
            $hour = [TimeZoneInfo]::ConvertTimeBySystemTimeZoneId($utc, $was).Hour
            if (($hour -ge 21) -or ($hour -lt 7)) {
                Set-TimeZone -Id $was -ErrorAction Stop
                Log ('time zone was changed to ' + $id + ' in the evening: set back to ' + $was)
                return
            }
        }
        Set-Content -Path $ZoneFile -Value $id -Encoding ASCII
    } catch { }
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
    Reset-AbsentDns
    Set-HostsBlock $false
    Set-Allowed $false
    foreach ($k in $ChromiumKeys) { foreach ($v in $ChromiumValues) { Remove-Reg $k $v[0] } }
    foreach ($v in $ExtraValues) { Remove-Reg $v[0] $v[1] }
    foreach ($k in $ChromiumKeys) { Set-ListPolicy ($k + '\URLBlocklist') $ChromiumBlock $false }
    foreach ($k in $ChromiumKeys) { Set-ListPolicy ($k + '\ExtensionInstallForcelist') $RetiredExtensions $false }
    foreach ($k in $ForceKeys) { Set-ListPolicy ($k + '\ExtensionInstallForcelist') $StoreExtension $false }
    Set-ListPolicy $FirefoxBlockKey $FirefoxBlock $false
    try { Unregister-ScheduledTask -TaskName $WatchTask -Confirm:$false -ErrorAction Stop } catch { schtasks.exe /Delete /TN $WatchTask /F | Out-Null }
    # The watcher sees the flag gone and stops by itself within half a minute.
    Remove-Item -Path $Flag, $Req, $Mode, $Orig, $HostsFail, $WatchStamp, $ZoneFile, (Join-Path $Dir 'store-id.txt'), (Join-Path $Dir 'watch-failed.txt') -Force -ErrorAction SilentlyContinue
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
    # Also when an adapter that still has the filter's addresses turns up later (a dock).
    $left = @(Get-Adapters | Where-Object { Is-Ours @((Get-DnsClientServerAddress -InterfaceIndex $_.ifIndex -AddressFamily IPv4).ServerAddresses) })
    if (($was -ne 'network') -or ($left.Count -gt 0)) {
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
foreach ($k in $ChromiumKeys) { Set-ListPolicy ($k + '\ExtensionInstallForcelist') $RetiredExtensions $false }
foreach ($k in $ForceKeys) { Set-ListPolicy ($k + '\ExtensionInstallForcelist') $StoreExtension $true }
Set-ListPolicy $FirefoxBlockKey $FirefoxBlock $true
Set-HostsBlock $true
Set-Allowed $true
Keep-Zone ([DateTime]::UtcNow)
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

$Browsers = @('chrome', 'msedge', 'brave', 'vivaldi', 'opera', 'opera_gx', 'firefox', 'chromium', 'librewolf', 'waterfox', 'zen', 'thorium', 'arc', 'yandex', 'browser',
    'duckduckgo', 'floorp', 'mullvadbrowser', 'whale', 'iron', 'maxthon', 'seamonkey', 'palemoon', 'slimjet', 'comet', 'dia', 'iexplore', 'aloha', 'puffin', 'ucbrowser')
# And whatever else Windows lists as an installed browser.
foreach ($r in 'HKLM:\SOFTWARE', 'HKLM:\SOFTWARE\WOW6432Node', 'HKCU:\SOFTWARE') {
    foreach ($k in @(Get-ChildItem -Path "$r\Clients\StartMenuInternet" -ErrorAction SilentlyContinue)) {
        $cmd = "$((Get-ItemProperty -Path "$($k.PSPath)\shell\open\command" -ErrorAction SilentlyContinue).'(default)')"
        if (($cmd -match '([^\\"]+)\.exe') -and ($matches[1] -ne 'launcher')) { $Browsers += $matches[1].ToLowerInvariant() }
    }
}

# The same word lists as the phone app and the extension, written by tools/topics.py.
# >>> lists (written by tools/topics.py; do not edit here)
$Sports = '\b(football|footballers?|soccer|futbol|premier league|champions league|europa league|la ?liga|serie a|bundesliga|ligue 1|uefa|fifa|world cup|euro 20[0-9][0-9]|copa america|ballon d''?or|el clasico|match highlights|full game highlights|all goals(?! (you|i|we|for|in life))|goals and highlights|transfer news|messi|ronaldo|cristiano|neymar|mbappe|haaland|bellingham(?!,? (washington|wa))|vinicius(?! de moraes)|lamine yamal|mo salah|de bruyne|harry kane|lewandowski|modric|benzema|zidane|maradona|guardiola|mourinho|klopp|ancelotti|real madrid|fc barcelona|barca|manchester united|man united|man utd|manchester city|man city|liverpool fc|arsenal fc|chelsea fc|tottenham|bayern(?! reise)|psg|juventus|inter milan|ac milan|atletico madrid|dortmund(?! christmas)|nfl|super bowl|(?<!starship )(?<!rover )touchdowns?(?! on (mars|the moon))|quarterbacks?|basketball|nba|wnba|euroleague|fiba|march madness|slam dunk|(?<!nike )(?<!sb )dunks?(?! (low|high|cleaning))|lebron|steph(en)? curry|kobe bryant|michael jordan|giannis|jokic|doncic|kevin durant|wembanyama|lakers|celtics|knicks|golden state warriors|chicago bulls)\b|\u0445\u04e9\u043b ?\u0431\u04e9\u043c\u0431\u04e9\u0433|\u0441\u0430\u0433\u0441\u0430\u043d ?\u0431\u04e9\u043c\u0431\u04e9\u0433|\u043c\u0435\u0441\u0441\u0438|\u0440\u043e\u043d\u0430\u043b\u0434\u043e'
$Chess = '\b(chess|lichess|gothamchess|chessbrah|carlsen|hikaru|levy rozman|gukesh|praggnanandhaa|pragg|nepomniachtchi|firouzja|caruana|kasparov|bobby fischer|stockfish|sicilian defen[cs]e|queen''?s gambit|king''?s indian|caro[- ]kann|london system|en passant|agadmator|naroditsky|anna cramling|botez|eric rosen)\b'
$Gaming = '\b(gameplay|gaming|gamers?|esports|e-sports|speedruns?|(?<!paper )streamers?(?! api)|twitch (clips?|streams?|streamers?)|video games?|pc games?|mobile games?|battle royale|playstation|ps[45]( ?pro)?|xbox|nintendo|cs ?go|cs:go|cs2(?! (lecture|exam|homework|midterm))|cs 1\.6|counter[- ]?strike|standoff 2|faceit|hltv|esea|(?<!stable )(?<!indian )matchmaking(?! algorithm)|awp|awper|wallbang|no[- ]?scope|frag ?movie|crosshair(?! cursor)|global elite|(?<!coachella )(?<!festival )lineups|eco round|pistol round|1v[2-5]|s1mple|zywoo|m0nesy|monesy|ropz|dev1ce|b1t|aleksib|karrigan|twistzz|elige(?! (bien|tu|un|una|el|la|lo|que))|stewie2k|coldzera|kennys|olofmeister|sh1ro|ax1le|xantares|woxic|hooxi|dupreeh|xyp9x|gla1ve|mezii|flamez|spinx|torzsi|xertion|siuhy|jimpphat|brollan|w0nderful|zont1x|magixx|donk|techno4k|senzu|mzinho|natus vincere|navi(?! mumbai)|faze clan|g2 esports|team vitality|astralis|mousesports|mouz|(?<!build )(?<!building )(?<!the )team spirit(?! (at|in|building|activities|activity|games))|virtus\.?pro|team liquid|fnatic|ninjas in pyjamas|eternal fire|mongolz|(?<!aws )cloud9(?! (ide|tutorial))|furia esports|esl pro league|esl one|iem (katowice|cologne|rio|dallas|chengdu|sydney)|intel extreme masters|blast premier|pgl|valorant|vct|tenz|aspas|demon1|derke|zekken|f0rsaken|sinatraa|kyedae|shahzam|paper rex|100 thieves|evil geniuses|karmine corp|team heretics|fortnite|minecraft|roblox|gta ?([3-6]|v|vi|iv)|gta(?! (housing|real estate|condo))|pubg|(?<!smoke[- ])free fire(?! pit)|mobile legends|mlbb|dota ?2?|league of legends|lol esports|wild rift|honor of kings|call of duty|warzone 2|cod mobile|codm|apex legends|overwatch|rainbow six|rocket league|genshin|honkai|wuthering waves|zenless|elden ring|dark souls|sekiro|bloodborne|god of war|the last of us|red dead|rdr2|cyberpunk 2077|witcher 3|skyrim|zelda(?! fitzgerald)|pokemon|tekken|street fighter|mortal kombat|smash bros|world of warcraft|hearthstone|(?<!lamborghini )diablo|starcraft|age of empires|cities skylines|sims 4|tarkov|dayz|battlefield(?! (medicine|tactics|surgery|surgeon|history|tour))|destiny 2|path of exile|baldur''?s gate|hogwarts legacy|palworld|lethal company|helldivers|marvel rivals|deadlock(?! (in|and|or|prevention|avoidance|detection|problem|handling|recovery))|terraria|stardew|hollow knight|silksong|black myth|fall guys|ea ?fc|ea sports fc|fc ?2[4-9]|fifa ?2[0-9]|ultimate team|efootball|nba ?2k ?[0-9]*|clash royale|clash of clans|brawl stars)\b|\u043a\u0438\u0431\u0435\u0440 ?\u0441\u043f\u043e\u0440\u0442|\u043f\u0430\u0431\u0433|\u0432\u0438\u0434\u0435\u043e \u0442\u043e\u0433\u043b\u043e\u043e\u043c'
# <<< lists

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
    $t = "$text"
    try { $t = $t.Normalize([Text.NormalizationForm]::FormKD) -replace '\p{Mn}', '' } catch { } # accents off
    $t = ($t -replace '[\u2018\u2019]', "'").ToLowerInvariant()
    $isChess = ($t -match $Chess)
    if ($(if ($isChess) { $t -replace '\bworld cup\b', ' ' } else { $t }) -match $Sports) { return 'sports' }
    if (($t -match $Gaming) -and -not $isChess) { return 'gaming' }
    return $null
}

# ---- adult searches and picture search, in any browser
# The DNS filter keeps adult sites from loading, but a search still lists them, and the
# pictures tab of a search engine shows thumbnails. The phone app closes both (AdultLock.kt,
# Sites.kt); this is the same for the computer. The word lists are the phone's.
$AdultParts = @(
    'porn', 'xvideos', 'xnxx', 'xhamster', 'redtube', 'youporn', 'spankbang', 'eporner', 'tube8.', 'youjizz', 'brazzers', 'onlyfans',
    'fansly', 'chaturbate', 'stripchat', 'bongacams', 'cam4.', 'myfreecams', 'livejasmin', 'rule34', 'nhentai', 'hanime.', 'hentai', 'e621.',
    'motherless.', 'tnaflix', 'beeg.com', 'thumbzilla', 'fapello', 'coomer.', 'nsfw', 'blowjob', 'handjob', 'cumshot', 'creampie',
    'gangbang', 'deepthroat', 'camgirl', 'masturbat', 'sexvid', 'sextube', 'doujin', 'ahegao', 'futanari', 'oppai', 'gelbooru',
    'danbooru', 'sankaku', 'literotica', 'camwhores', 'bukkake', 'titjob', 'upskirt', 'cameltoe', 'stepmom', 'stepsis', 'stepsister', 'stepdaughter',
    'uncensored', 'softcore', 'striptease', 'playboy', 'missav', 'jable.tv', 'redgifs', 'simpcity.'
)
$AdultWords = @(
    'sex', 'sexy', 'sexo', 'xxx', 'nude', 'nudes', 'nudity', 'naked', 'boobs', 'tits', 'pussy', 'milf',
    'anal', 'fuck', 'fucking', 'fap', 'orgasm', 'erotic', 'erotica', 'fetish', 'bdsm', 'slut', 'whore', 'horny',
    'ecchi', 'lewd', 'topless', 'threesome', 'jav', 'r18', 'smut', 'incest', 'loli', 'shota', 'harem', 'succubus',
    'escort', 'escorts', 'busty', 'booty', 'thicc', 'onlyfan', 'xxxx', 'sexual'
)
$SearchKeys = @('q', 'query', 'search_query', 'p', 'text', 'k', 'wd', 'search', 'keyword', 'keywords', 's')

# An address that names an adult site or term, or a search for one. The site's name and the
# words searched for are checked word by word; the rest of the address only for the parts
# that are unmistakable inside a longer word ("porn", "hentai"...), so that a shop's
# "nude-heels" or an article on "sex-education" is not closed for its page name.
function Test-Explicit([string]$site, [string]$path, [string]$query) {
    $all = ($site + $path + '?' + $query)
    try { $all = [Uri]::UnescapeDataString($all.Replace('+', ' ')) } catch { }
    foreach ($part in $AdultParts) { if ($all.Contains($part)) { return $true } }
    # "chapter-18", "jerome.gov" and "sussexcampus" have these inside; they do not count.
    if ($all -match '(^|[^a-z])(r-18([^0-9]|$)|erome\.)|(?<!sus|es|middle)sexcam(?!p)') { return $true }
    if (($path + '?' + $query) -match '(^|[^0-9a-z])18%2b') { return $true } # "18+", as it stands in an address
    # Russian and Mongolian, from the start of a word (this file holds plain letters only)
    if ($all.ToLowerInvariant() -match '(?<![\u0430-\u044f\u0451\u04e9\u04af])(\u043f\u043e\u0440\u043d|\u0441\u0435\u043a\u0441(?!\u0442[\u0435\u0430])|\u0441\u044d\u043a\u0441|\u0445\u0435\u043d\u0442\u0430\u0439|\u044d\u0440\u043e\u0442\u0438\u043a|\u043d\u04af\u0446\u0433\u044d\u043d|\u044f\u043d\u0445\u0430\u043d)') { return $true }
    $words = @($site -split '[^a-z0-9]+')
    foreach ($pair in ($query -split '&')) {
        $eq = $pair.IndexOf('=')
        if ($eq -lt 1) { continue }
        if ($SearchKeys -notcontains $pair.Substring(0, $eq)) { continue }
        $value = $pair.Substring($eq + 1)
        try { $value = [Uri]::UnescapeDataString($value.Replace('+', ' ')) } catch { }
        $words += @($value -split '[^a-z0-9]+')
    }
    foreach ($w in $words) { if ($w -and ($AdultWords -contains $w)) { return $true } }
    return $false
}

# The pictures or videos tab of a search engine, or a page fetched through a translator or proxy.
function Test-MediaSearch([string]$address) {
    foreach ($rx in @(
        '(^|\.)google\.[a-z.]+/.*[?&](tbm=(isch|vid)|udm=(2|7|39))(&|#|$)',
        '(^|\.)google\.[a-z.]+/(imghp|videohp)',
        '(^|\.)bing\.com/(images|videos)',
        '(^|\.)duckduckgo\.com/.*[?&]iax?=(images|videos)',
        '(^|\.)yandex\.[a-z.]+/(images|video)',
        '(^|\.)(images|video)\.search\.yahoo\.com',
        '(^|\.)search\.brave\.com/(images|videos)',
        '(^|\.)(ecosia\.org|ya\.ru)/(images|video)',
        '(^|\.)(startpage|qwant)\.com/.*[?&](cat|t)=(images|videos?)',
        # somebody else's copy of a page, which the DNS filter never gets to see
        '^[^/?]*\.translate\.goog([/:?]|$)', '^([^/?]*\.)?croxyproxy\.', '[?&]__cpo='
    )) { if ($address -match $rx) { return $true } }
    return $false
}

# The BackLife extension ends the title of every page it runs on with " ~" (common.js).
# The browser then adds its own name after it: "... - YouTube ~ - Google Chrome".
# Edge puts the number of other tabs in between: "... - YouTube ~ and 2 more pages - Personal
# - Microsoft Edge". A search for "cats ~" is not the mark: there the site's name follows it.
function Test-Marked([string]$title) {
    return (("$title" -match ' ~( [-\u2014] |$| \D{1,20}\d+ )') -and ("$title" -notmatch ' ~ - YouTube(?! ~)'))
}

# The page's own title: without the browser's name, profile and tab count behind it.
function Get-PageTitle([string]$title) {
    $t = "$title" -replace '( - (Personal|Work|Guest|Profile \d+))? [-\u2014] [^-\u2014]*(Chrome|Edge|Brave|Vivaldi|Firefox|Opera|Chromium|LibreWolf|Waterfox)[^-\u2014]*$', ''
    return ($t -replace ' and \d+ more pages?$', '').Trim()
}

# A real page title, as opposed to the bare address a tab shows while it is still loading.
function Test-Rendered([string]$title) {
    $t = "$title".Trim()
    if (-not $t) { return $false }
    if ($t -match '^(https?://)?[a-z0-9.-]+\.[a-z]{2,}(/\S*)?( |$)') { return $false }
    if ($t -match '^(untitled|new tab|loading)') { return $false }
    return $true
}

# What is wrong with this tab, or nothing. $url is the address bar's text (with or without
# https://, possibly empty when it could not be read); $title is the window's title.
#
# On YouTube, Instagram and Facebook the extension enforces the rules inside the page, and
# does it better than closing tabs can. So a page that carries its mark is left to it. A
# page of those sites without the mark gets the old address rules and is then closed
# anyway: the extension is not running there.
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

    if ($site) {
        if (Test-Explicit $site $path $query) { return 'adult' }
        if (Test-MediaSearch $u) { return 'media-search' }
    } elseif ($u) {
        # Firefox can show the words that were searched for in place of the address.
        if (Test-Explicit '' '' ('q=' + [Uri]::EscapeDataString($u))) { return 'adult' }
    }
    $marked = Test-Marked $title
    if (On 'tiktok.com') { return 'tiktok' }
    if (On 'youtube.com') {
        if ($marked) { return $null }
        if ($path -match '^/(shorts|feed/shorts|hashtag/shorts)(/|$)') { return 'shorts' }
        $text = "$title"
        if ($path -like '/results*') {
            foreach ($pair in ($query -split '&')) {
                if ($pair -like 'search_query=*') {
                    try { $text += ' ' + [Uri]::UnescapeDataString($pair.Substring(13).Replace('+', ' ')) } catch { }
                }
            }
        }
        $topic = Get-Topic $text
        if ($topic) { return $topic }
        if (Test-Rendered $title) { return 'no-extension' }
        return $null
    }
    if (On 'instagram.com') {
        if ($marked) { return $null }
        if ($path -match '^/(reels?|[^/]+/reels?)(/|$)') { return 'reels' }
        if (Test-Rendered $title) { return 'no-extension' }
        return $null
    }
    if (On 'fb.watch') { return 'reels' }
    if (On 'facebook.com') {
        if ($marked) { return $null }
        if ($path -match '^/(reel|reels|watch)(/|$)') { return 'reels' }
        if (Test-Rendered $title) { return 'no-extension' }
        return $null
    }
    # The address could not be read: a YouTube tab still names itself in the title.
    if ((-not $site) -and ("$title".ToLowerInvariant() -match ' - youtube\b') -and (-not $marked)) {
        $topic = Get-Topic $title
        if ($topic) { return $topic }
        return 'no-extension'
    }
    # Nor could it be read in a site installed as an app, or while the address bar is in use.
    if ((-not $site) -and (-not $marked) -and ((Get-PageTitle $title) -match '(^|[|\u2022-] |\) )(instagram|facebook)( photos and videos)?$')) { return 'no-extension' }
    return $null
}

if ($env:BL_WATCH_TEST -and -not (Test-Path $Flag)) { return } # only the functions above: for checking them without Windows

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

# Types the extensions page into the address bar of the window in front and presses Enter.
# Chromium browsers only (they all answer to chrome://extensions). Twice per window at
# most; if it does not take, the caller closes the tab as before.
$awayTries = @{}
function Send-ToExtensions($s) {
    if (@('chrome', 'msedge', 'brave', 'vivaldi', 'chromium', 'thorium') -notcontains $s.Proc) { return $false }
    $key = $s.Handle.ToInt64()
    $tries = 0
    if ($awayTries.ContainsKey($key)) { $tries = [int]$awayTries[$key] }
    if ($tries -ge 2) { return $false }
    if ($awayTries.Count -gt 100) { $awayTries.Clear() }
    $awayTries[$key] = $tries + 1
    try {
        $bar = $bars[$key]
        if (-not $bar) { return $false }
        $p = $null
        if (-not $bar.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$p)) { return $false }
        $p.SetValue('chrome://extensions/')
        $bar.SetFocus()
        Start-Sleep -Milliseconds 150
        if ([BL.Win]::GetForegroundWindow() -ne $s.Handle) { return $false }
        [System.Windows.Forms.SendKeys]::SendWait('{ENTER}')
        return $true
    } catch {
        return $false
    }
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
        Write-Host ('  BackLife mark    : ' + $(if (Test-Marked $s.Title) { 'yes (the extension is running on this page)' } else { 'no' }))
        Write-Host ('  Would close it   : ' + $(if ($s.Verdict) { 'YES (' + $s.Verdict + ')' } else { 'no' }))
    }
    return
}

Log 'watcher started'
$lastClose = [DateTime]::MinValue
$lastNotice = [DateTime]::MinValue
$ExtDir = Join-Path (Join-Path $env:ProgramData 'BackLife') 'ext'
$tick = 0
$seenBefore = ''
$box = $null
$boxWait = $null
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
        if ($s -and $s.Browser -and $s.Verdict) { $seenNow = "$($s.Handle)|$($s.Verdict)" }
        # Flicking through Shorts changes the address and title every time: there the finding is enough.
        if ($seenNow -and (@('shorts', 'reels', 'tiktok', 'adult', 'media-search') -notcontains $s.Verdict)) { $seenNow += "|$($s.Url)|$($s.Title)" }
        $twice = ($seenNow -ne '') -and ($seenNow -eq $seenBefore)
        $seenBefore = $seenNow
        if ($s -and $s.Browser -and (-not $s.Verdict)) { $awayTries.Remove($s.Handle.ToInt64()) } # all is well in that window
        if ($twice -and (((Get-Date) - $lastClose).TotalMilliseconds -gt 1500)) {
            $seenBefore = ''
            # Only if that same window is still the one in front: the keys go to whatever is.
            if ([BL.Win]::GetForegroundWindow() -eq $s.Handle) {
                # A browser profile that only lacks the extension is sent to its extensions
                # page, where it can be added, instead of having its tab closed: closing the
                # only tab closes the whole window, which looks like the browser crashing.
                $sent = $false
                if ($s.Verdict -eq 'no-extension') { $sent = Send-ToExtensions $s }
                if (-not $sent) { [System.Windows.Forms.SendKeys]::SendWait('^w') }
                $lastClose = Get-Date
                $where = "$($s.Url)"
                if ($s.Verdict -eq 'adult') { $where = ($where -replace '^[a-z]+://', '') -replace '[/?#].*$', '' } # the site only, not what was searched
                if ($where.Length -gt 70) { $where = $where.Substring(0, 70) }
                Log ($(if ($sent) { 'sent a tab to the extensions page (' } else { 'closed a tab (' }) + $s.Verdict + ') ' + $s.Proc + ' ' + $where)
                # Say why, or a tab that keeps closing looks like a broken browser. Not often.
                if (($s.Verdict -eq 'no-extension') -and (((Get-Date) - $lastNotice).TotalMinutes -gt 10) -and ((-not $boxWait) -or $boxWait.IsCompleted)) {
                    $lastNotice = Get-Date
                    try {
                        # In a thread of its own: this one must go on watching while the box is open.
                        $text = "YouTube, Instagram and Facebook only open where the BackLife extension is added. Each Chrome profile needs it added once.`n`nOn the extensions page (chrome://extensions): switch on Developer mode, click Load unpacked and choose`n`n" + $ExtDir + "`n`nThen open the site again."
                        if ($box) { $box.Dispose() }
                        $box = [PowerShell]::Create()
                        [void]$box.AddScript({ param($t) Add-Type -AssemblyName System.Windows.Forms; [void][System.Windows.Forms.MessageBox]::Show($t, 'BackLife', [System.Windows.Forms.MessageBoxButtons]::OK, [System.Windows.Forms.MessageBoxIcon]::Information, [System.Windows.Forms.MessageBoxDefaultButton]::Button1, [System.Windows.Forms.MessageBoxOptions]::DefaultDesktopOnly) }).AddArgument($text)
                        $boxWait = $box.BeginInvoke()
                    } catch { }
                    $seenBefore = ''
                }
            }
        }
    } catch {
        if (-not $said.ContainsKey('err')) { $said['err'] = 1; Log ('error: ' + $_.Exception.Message) }
    }
}
try { $mutex.ReleaseMutex() } catch { }
'@

# ------------------------------------------------------------------ the browser extension
# >>> extension files (written by tools/pc/embed.py from tools/pc/ext; do not edit here)
$ExtFiles = [ordered]@{}
$ExtPictures = [ordered]@{}
$ExtFiles['common.js'] = @'
// BackLife: shared by every page this extension runs on.
//
// It has no settings and stores nothing. The rules are the phone app's rules
// (app/src/main/java/com/backlife/feed/blocker): no feeds, no Shorts or Reels, banned
// topics, closed at night.
(function () {
  'use strict';
  if (window.BL) return; // listed in several manifest entries; run once
  var BL = (window.BL = {});

  // ---- the mark in the tab's title
  // The watcher on the computer (tools/pc/BackLifePC.cmd) reads window titles. A page of
  // these sites whose title lacks this mark is a page this extension is not running on
  // (removed, switched off, another browser), and the watcher closes it. Keep the two alike.
  // Long titles (a whole Instagram caption) are cut: the watcher reads only so many letters.
  var MARK = ' ~';
  function mark() {
    var t = document.title;
    if (t && t.slice(-MARK.length) !== MARK) document.title = t.slice(0, 300) + MARK;
  }
  // Only <head> is watched, where <title> lives: the page itself changes constantly.
  function watchHead() {
    mark();
    var head = document.head;
    if (!head) return setTimeout(watchHead, 30);
    try {
      new MutationObserver(mark).observe(head, { childList: true, subtree: true, characterData: true });
    } catch (e) {}
    setInterval(mark, 700); // in case the title is replaced in a way the observer misses
  }
  watchHead();

  // ---- topics: the same word lists as Topics.kt on the phone, written by tools/topics.py
  // >>> lists (written by tools/topics.py; do not edit here)
  var SPORTS = /\b(football|footballers?|soccer|futbol|premier league|champions league|europa league|la ?liga|serie a|bundesliga|ligue 1|uefa|fifa|world cup|euro 20[0-9][0-9]|copa america|ballon d'?or|el clasico|match highlights|full game highlights|all goals(?! (you|i|we|for|in life))|goals and highlights|transfer news|messi|ronaldo|cristiano|neymar|mbappe|haaland|bellingham(?!,? (washington|wa))|vinicius(?! de moraes)|lamine yamal|mo salah|de bruyne|harry kane|lewandowski|modric|benzema|zidane|maradona|guardiola|mourinho|klopp|ancelotti|real madrid|fc barcelona|barca|manchester united|man united|man utd|manchester city|man city|liverpool fc|arsenal fc|chelsea fc|tottenham|bayern(?! reise)|psg|juventus|inter milan|ac milan|atletico madrid|dortmund(?! christmas)|nfl|super bowl|(?<!starship )(?<!rover )touchdowns?(?! on (mars|the moon))|quarterbacks?|basketball|nba|wnba|euroleague|fiba|march madness|slam dunk|(?<!nike )(?<!sb )dunks?(?! (low|high|cleaning))|lebron|steph(en)? curry|kobe bryant|michael jordan|giannis|jokic|doncic|kevin durant|wembanyama|lakers|celtics|knicks|golden state warriors|chicago bulls)\b|\u0445\u04e9\u043b ?\u0431\u04e9\u043c\u0431\u04e9\u0433|\u0441\u0430\u0433\u0441\u0430\u043d ?\u0431\u04e9\u043c\u0431\u04e9\u0433|\u043c\u0435\u0441\u0441\u0438|\u0440\u043e\u043d\u0430\u043b\u0434\u043e/;
  var CHESS = /\b(chess|lichess|gothamchess|chessbrah|carlsen|hikaru|levy rozman|gukesh|praggnanandhaa|pragg|nepomniachtchi|firouzja|caruana|kasparov|bobby fischer|stockfish|sicilian defen[cs]e|queen'?s gambit|king'?s indian|caro[- ]kann|london system|en passant|agadmator|naroditsky|anna cramling|botez|eric rosen)\b/;
  var GAMING = /\b(gameplay|gaming|gamers?|esports|e-sports|speedruns?|(?<!paper )streamers?(?! api)|twitch (clips?|streams?|streamers?)|video games?|pc games?|mobile games?|battle royale|playstation|ps[45]( ?pro)?|xbox|nintendo|cs ?go|cs:go|cs2(?! (lecture|exam|homework|midterm))|cs 1\.6|counter[- ]?strike|standoff 2|faceit|hltv|esea|(?<!stable )(?<!indian )matchmaking(?! algorithm)|awp|awper|wallbang|no[- ]?scope|frag ?movie|crosshair(?! cursor)|global elite|(?<!coachella )(?<!festival )lineups|eco round|pistol round|1v[2-5]|s1mple|zywoo|m0nesy|monesy|ropz|dev1ce|b1t|aleksib|karrigan|twistzz|elige(?! (bien|tu|un|una|el|la|lo|que))|stewie2k|coldzera|kennys|olofmeister|sh1ro|ax1le|xantares|woxic|hooxi|dupreeh|xyp9x|gla1ve|mezii|flamez|spinx|torzsi|xertion|siuhy|jimpphat|brollan|w0nderful|zont1x|magixx|donk|techno4k|senzu|mzinho|natus vincere|navi(?! mumbai)|faze clan|g2 esports|team vitality|astralis|mousesports|mouz|(?<!build )(?<!building )(?<!the )team spirit(?! (at|in|building|activities|activity|games))|virtus\.?pro|team liquid|fnatic|ninjas in pyjamas|eternal fire|mongolz|(?<!aws )cloud9(?! (ide|tutorial))|furia esports|esl pro league|esl one|iem (katowice|cologne|rio|dallas|chengdu|sydney)|intel extreme masters|blast premier|pgl|valorant|vct|tenz|aspas|demon1|derke|zekken|f0rsaken|sinatraa|kyedae|shahzam|paper rex|100 thieves|evil geniuses|karmine corp|team heretics|fortnite|minecraft|roblox|gta ?([3-6]|v|vi|iv)|gta(?! (housing|real estate|condo))|pubg|(?<!smoke[- ])free fire(?! pit)|mobile legends|mlbb|dota ?2?|league of legends|lol esports|wild rift|honor of kings|call of duty|warzone 2|cod mobile|codm|apex legends|overwatch|rainbow six|rocket league|genshin|honkai|wuthering waves|zenless|elden ring|dark souls|sekiro|bloodborne|god of war|the last of us|red dead|rdr2|cyberpunk 2077|witcher 3|skyrim|zelda(?! fitzgerald)|pokemon|tekken|street fighter|mortal kombat|smash bros|world of warcraft|hearthstone|(?<!lamborghini )diablo|starcraft|age of empires|cities skylines|sims 4|tarkov|dayz|battlefield(?! (medicine|tactics|surgery|surgeon|history|tour))|destiny 2|path of exile|baldur'?s gate|hogwarts legacy|palworld|lethal company|helldivers|marvel rivals|deadlock(?! (in|and|or|prevention|avoidance|detection|problem|handling|recovery))|terraria|stardew|hollow knight|silksong|black myth|fall guys|ea ?fc|ea sports fc|fc ?2[4-9]|fifa ?2[0-9]|ultimate team|efootball|nba ?2k ?[0-9]*|clash royale|clash of clans|brawl stars)\b|\u043a\u0438\u0431\u0435\u0440 ?\u0441\u043f\u043e\u0440\u0442|\u043f\u0430\u0431\u0433|\u0432\u0438\u0434\u0435\u043e \u0442\u043e\u0433\u043b\u043e\u043e\u043c/;
  // <<< lists
  // Chess is allowed, and excuses a video from the gaming list.
  // Accents and curly quotes are taken off first: "Doncic" and "Don\u010di\u0107" are one word.
  function plain(text) {
    return String(text || '').normalize('NFKD').replace(/[\u0300-\u036f]/g, '').replace(/[\u2018\u2019]/g, "'").toLowerCase();
  }
  BL.isChess = function (text) { return CHESS.test(plain(text)); };
  // "sports", "gaming" or null
  BL.banned = function (text) {
    var t = plain(text);
    var chess = CHESS.test(t);
    if (SPORTS.test(chess ? t.replace(/\bworld cup\b/g, ' ') : t)) return 'sports'; // chess has a World Cup too
    if (GAMING.test(t) && !chess) return 'gaming';
    return null;
  };

  // ---- night, as on the phone (NightBlock.kt): 22:00 to 06:00, but from 01:00 on Friday,
  // Saturday and Sunday nights. A night belongs to the evening it starts on.
  BL.isNight = function (at) {
    var d = at || new Date();
    var m = d.getHours() * 60 + d.getMinutes();
    if (m >= 6 * 60 && m < 22 * 60) return false; // daytime
    var evening = m >= 22 * 60 ? d.getDay() : (d.getDay() + 6) % 7; // 0 Sunday ... 5 Friday, 6 Saturday
    var late = evening === 5 || evening === 6 || evening === 0;
    return late ? (m >= 60 && m < 6 * 60) : true;
  };

  // ---- a full-page cover, for a page that must not be seen
  var cover = null;
  var pauser = 0;
  function el(tag, css, text) {
    var e = document.createElement(tag);
    e.style.cssText = css;
    if (text) e.textContent = text;
    return e;
  }
  BL.block = function (title, line, href, linkText) {
    BL.unblock();
    // A video in full screen would stay on top of the cover.
    try { if (document.fullscreenElement) document.exitFullscreen().catch(function () {}); } catch (e) {}
    cover = el('div', 'position:fixed;inset:0;z-index:2147483647;background:#0f0f0f;color:#f1f1f1;display:flex;' +
      'flex-direction:column;align-items:center;justify-content:center;text-align:center;padding:24px;' +
      'font:16px/1.5 system-ui,"Segoe UI",Roboto,Arial,sans-serif');
    cover.id = 'backlife-cover';
    cover.appendChild(el('div', 'font-size:22px;font-weight:600;margin-bottom:8px', title));
    if (line) cover.appendChild(el('div', 'color:#aaa;max-width:420px', line));
    if (href) {
      var a = el('a', 'margin-top:22px;color:#f1f1f1;background:#272727;border-radius:18px;padding:9px 20px;text-decoration:none', linkText || 'Back');
      a.href = href;
      cover.appendChild(a);
    }
    document.documentElement.appendChild(cover);
    // Whatever is playing underneath stops, and stays stopped.
    var stop = function () {
      var m = document.querySelectorAll('video, audio');
      for (var i = 0; i < m.length; i++) { try { if (!m[i].paused) m[i].pause(); } catch (e) {} }
    };
    stop();
    pauser = setInterval(stop, 300);
  };
  BL.unblock = function () {
    if (pauser) { clearInterval(pauser); pauser = 0; }
    if (cover) { try { cover.remove(); } catch (e) {} cover = null; }
  };
  BL.blocked = function () { return !!cover && cover.isConnected; };

  // ---- a short line at the bottom, to say why the page changed
  BL.toast = function (text) {
    var show = function () {
      if (!document.documentElement) return setTimeout(show, 50);
      var t = el('div', 'position:fixed;left:50%;bottom:28px;transform:translateX(-50%);z-index:2147483646;' +
        'background:#272727;color:#f1f1f1;border-radius:18px;padding:9px 18px;font:14px/1.4 system-ui,"Segoe UI",Arial,sans-serif;' +
        'box-shadow:0 4px 16px rgba(0,0,0,.4);pointer-events:none', text);
      document.documentElement.appendChild(t);
      setTimeout(function () { try { t.remove(); } catch (e) {} }, 3500);
    };
    show();
  };
  // Leave this page for another one, and say why once it has loaded.
  BL.go = function (path, why) {
    try { if (why) sessionStorage.setItem('backlife-why', why); } catch (e) {}
    // Hide what is on screen until the new page takes over.
    try { document.documentElement.style.setProperty('visibility', 'hidden', 'important'); } catch (e) {}
    location.replace(path);
  };
  try {
    var why = sessionStorage.getItem('backlife-why');
    if (why) { sessionStorage.removeItem('backlife-why'); BL.toast(why); }
  } catch (e) {}

  // ---- the address changes without a page load on all of these sites: keep looking
  // The path as the site understands it, however it was typed ("//shorts/x").
  BL.path = function (u) { return u.pathname.replace(/\/{2,}/g, '/'); };
  BL.onUrl = function (fn) {
    var last = null;
    var prev = '';
    var look = function () {
      var now = location.href;
      if (now === last) return;
      var before = last === null ? '' : prev;
      prev = location.pathname;
      last = now;
      try { fn(new URL(now), before); } catch (e) {}
    };
    look();
    setInterval(look, 200);
    window.addEventListener('popstate', function () { setTimeout(look, 0); });
    return look;
  };

  // ---- closed at night: call once per site
  BL.nightGuard = function (siteName) {
    var on = false;
    var check = function () {
      var night = BL.isNight();
      if (night && !on) { on = true; BL.block(siteName + ' is closed until 06:00', 'Same as on your phone: nothing here at night.'); }
      if (night && on && !BL.blocked()) BL.block(siteName + ' is closed until 06:00', 'Same as on your phone: nothing here at night.');
      // The site's own script stopped at the cover, so there are no rules on this page yet.
      if (!night && on) { on = false; location.reload(); }
      return night;
    };
    setInterval(check, 5000);
    return check();
  };
})();
'@
$ExtFiles['fb.css'] = @'
/* BackLife on Facebook: the doors to Home, Video, Reels, Marketplace and Gaming come off
   the top bar and the side list. Friends, Notifications, Messages, search and profiles stay. */
[role="navigation"] a[aria-label="Home"],
[role="navigation"] a[aria-label="Video"],
[role="navigation"] a[aria-label="Watch"],
[role="navigation"] a[aria-label="Reels"],
[role="navigation"] a[aria-label="Marketplace"],
[role="navigation"] a[aria-label="Gaming"],
[role="banner"] a[aria-label="Home"],
[role="banner"] a[aria-label="Video"],
[role="banner"] a[aria-label="Watch"],
[role="banner"] a[aria-label="Reels"],
[role="banner"] a[aria-label="Marketplace"],
[role="banner"] a[aria-label="Gaming"],
a[href="/watch/"],
a[href="/reel/"],
a[href="/marketplace/"],
a[href^="/gaming/"],
/* while a refused page is being left */
html[data-backlife-leaving] body {
  display: none !important;
}
'@
$ExtFiles['fb.js'] = @'
// BackLife on Facebook: friends, notifications, messages, search and profiles. No Home
// feed, no Reels, no Video, no Marketplace, no stories. A reel opened from a message may
// be watched.
(function () {
  'use strict';
  var BL = window.BL;
  var SAFE = '/notifications/';
  // Facebook itself under all its names (mbasic, touch, mn-mn...), not its business pages.
  if (!/^((www|web|m|mbasic|touch|free|d|x|iphone|[a-z]{2,3}-[a-z]{2,4})\.)?facebook\.com$/.test(location.hostname)) return;
  if (BL.nightGuard('Facebook')) return;

  function sentReel(id) { try { return sessionStorage.getItem('backlife-reel') === id; } catch (e) { return false; } }
  function allowReel(id) { try { sessionStorage.setItem('backlife-reel', id); } catch (e) {} }

  function refuse(u, cameFrom) {
    var p = BL.path(u);
    if (p === '/' || p === '/home.php') return 'Home is off';
    var m = /^\/reel\/([^/]+)/i.exec(p);
    if (m) {
      var fromChat = /^\/messages(\/|$)/.test(cameFrom || '');
      if (!fromChat && !cameFrom) { // see ig.js
        try {
          var r = new URL(document.referrer);
          fromChat = /(^|\.)messenger\.com$/.test(r.hostname) || /^\/messages(\/|$)/.test(r.pathname);
        } catch (e) {}
      }
      if (fromChat) allowReel(m[1]);
      return sentReel(m[1]) ? null : 'Reels are off';
    }
    if (/^\/(reel|reels|watch|marketplace|stories|gaming)(\/|$)/i.test(p)) return 'That part is off';
    if (/^\/groups\/feed(\/|$)/.test(p)) return 'That feed is off';
    return null;
  }

  BL.onUrl(function (u, cameFrom) {
    if (BL.isNight()) return;
    var why = refuse(u, cameFrom);
    if (!why) return;
    document.documentElement.setAttribute('data-backlife-leaving', '1');
    BL.go(SAFE, 'BackLife: ' + why);
  });
})();
'@
$ExtPictures['icon128.png'] = 'iVBORw0KGgoAAAANSUhEUgAAAIAAAACACAYAAADDPmHLAAAL6klEQVR4nOyde3BU1R3Hv+cuNAkhEthsNoSECY+KrUmgNCLYKmoCRaxIUNQZZQAD1gfln0YSqVZta6tVRqC0tYBBOu0AWjFiFQERZgjhIZQUHJgq0JEkkN3sBkjIC7J7es5txxF2k9yb3L337ub3mdns3bu/u7uZ3/eex++c3zkKiD6NAqJPQwLo45AA+jj9YAJOZ/oNjv7KPQAbCc7TxCm3OHaDyWM2AH0a3gLO6sSzR7yoA2PimZ9GkG32eqtPIcIwRIj/O/0h8RWzxcvvgtAN57xK/H2bceXtSInBcAGkpmYUik99QSg5F4RhcOBQMIiX/N7qchiIYQJIScuYLD7sdQb2PRARQxUCD5b6PbU7YQC9FoDLNWwcHEw6/nYQ5sHxSTDQUerznTuMXuBAL3C5M58VEtrIGBsBwlwYRopqdmHiwEEdLc2Ne9BDelgCZCSkurFG/ICHQVgP53/zerAQqGmFTnQLICUlZSjrF/8h1fX2goMf4R1td/tEnaDnOl0CGJI6bJKDKX9nDOkgbAfnOItg8O76+toqrdfoiARmxTsY+yM5376ovnGwMukrrddoFoArLfAX0dgbB8LWyKrZ5Q68pdVeUy/A5c4oFc5fDCIqECVB9oDE69pF76CiW9vuDJzOod9R+jmOCQH0qstImIsIIweCHYEcv//cia7suq0ClP6O18n50Yf0mfRdd3ZdCsCZmjlT1Ck/AhGVSN+5XBnTurLpSgDfcih8BYiohjnYMnTh506LdtHwe1oUI/eBiHZcCYlJF1qam/aHezNsIzApKT0lfoByWgggCUTUIwJEjW0tgVFNTWd9174XtmiIj1fyyPmxg+gWXheXqGSHey983aCgy4YDEX2wYHifhhcAIwHEHApmhj99DXIun+g+jAERU0ifSt9eez5EAEo/ZSaImCScb8NMC6cBn9gl1LehAmA8OYKzxTWTNSILeePHI32YNaPPLS3N8Hp98Hq88NbXo148mpqaENWovr2aUAFwpFnp/7Fjc/Hcsz/HuHFjYTfOnj2Hysp94lGJir2VaGhoQDTBOEIEEOLqVHdmnTjrhgXk5eVh44a/Ilo4fvwE1r5Zhi1bPkB0wL/y1tVkffNMqADSMtvEUxxMJj4+Dju2b8PQoWmINqqq/oUXf/krHDv2OWxOu7eu+qrZQuHiAKY7X5KdnROVzpfI6mrzu+9g2bJXkZZmSeGplRDf2iY7+Prrv41oRoTOce+Me/Dx1o8w4aabEC3YRgApKU7EAgMHJmL9+jLcNS06plHQ+gARoH///li5cjkWLJgPu0MCiBCySigtKcH8+fNgZ0gAEeaZ0iW49Yc/gF0hAUQYRVGwatVKZGVlwY6YskSM0Rw4eBAHDhxEJImLi4Pb5cIQZwpysm/E4CGD0VMSExNR9uZqFN43GxcvXISdiE4BCOevXLkKZpKTk438/HwUPTofCQmaM6++Zvjw4VhaWoKS0qWwE1QFaERG+ZYvX4H8gqnYvn0HekJh4UyMGJEFO0EC0InX68WTT/0UPytegvbLl3VdK9sDpSVLYCdIAD3k/fe3YPbsB+ERw8V6yM+/E+PH22dpBRJAL5CjgXPnzkdzc7Ou6+bMeQR2gQTQS06eOoVFixYjGAxqvub2ybep1YEdIAEYwJ6Kvdi46W3N9klJSbhl0kTYARKAQaxY8Xu0t7drti+YUgA7QAIwCL/fj48+3KrZfkoBCSDm2Lptm2ZbtzsVKU7rh8BJAAayZ08F2traNNvbYQ4ECcBArly5omteoFOMM1hNVI4F2BmP16PZ1ukcAqshARiMp057ZNCZQiVAzMF1BIQcDuszsEgABpPi0n5X19f7YTVRKYCbb56AxYsXwUxaWlvgq/eh3uuDv8GvHvv8oQ7U07CTn2E10SmACRPUh9W0tLZiX+U+7Nq1Gzs/3aUmkGZna98eyecjAUQ1AxIS1OFd+fi1eF1X58HgwdqnjsmsY6shARiInrQwmWl8/vx5WA0JwCJ2794NO0ACsIidu3bBDpAALODy5cuo3LsPdoAEYAEVFXvVcQM7QAKwgC++/BJ2gUYDLeCxhQtsky9IArAAO+ULUm6gJhjGjx+npncNTk5WJ3X2lq/zBWfNxsWL1uULUhugE65KDs3JFhG+ZBiNFNSqVSswZ848WAWNBVjMpIkT1UUk1q17C1ZAbQAb8PjjC9VxBSsgAdgA5xAnioqsWU+IBGATiooexaDkQTAbEkAEuHTpku46feDAgbh3xgyYDQnAYGpqajHj3ll46Tcv45VXXtV17dSp5mcLkQAMorW1Dav+8CdMn/5jnDlzRj23Zu2bOFKleSd33JSXp5YEZkIC6CWcc5S/V64uHSOXkJHTxL7JiuUrNX+Ww+HAFJNLARJALzh8+J+iuC9E8ZJSdemYcMh9BfRELc1OGqVIoA7knL/9Bw7goHDofhGOPvPVGU3XvfPuu+pMZi2Mzc2FmdBYQCcYuWXM3opKzbYya9hMaJ1AE5DiOX3qNEaOGqnJXu6bcO5cHcyA2gAm8eXJk5pt09LM2ziD2gAmcbGxUbMtCSAGadSxRjAJIBZh2jOBFcW8rGESgEnoyxo2L2eQBGASLpc9s4ZJACaRm5Oj2ZZKgBgjNzdb10TSep95WcMkABO47dZbNdv6Gxpw4cIFmAUJIMLIHIAHH3xAs/3OnZ/CTEgAEeaB2feL0O5QzfZysUkzIQFEELmB5FNPPaHZXs4tIAHEECVLinXd/UeOVKnzCc2EBBAhpk6dgnnz5uq6pqLC3LtfQgKIADeMuR7LXtM3IVTOKdywUfumE0YRMhwsqiF77WwYZUyefBs2bdqge2/BNWvXqvMGIkk434bOB2DcnJkIMcjCBUVYs/oNNfNXD3I+4erVaxFxwvg2XBUgjcaA0Mzo0aPx4ou/6HHC6u9efU3XPgO9QIMAOKuD9WsY2x55l8uJngUF+Wpfv6ds27Yd5eVbYArSt9cQpgSQxYS9FWDFWsEJ8QnqKqDJyYPUrt2NN2pfErYz/v3FFyh+2sydRLVUAYxX2V4AMbA+gIz3FxU9prb+TUP17dWENAKDV9gOLkNSRMSQm0z+5PEnUVdnXntb+pR3tIfsahUiAL+/plY8HQURMZ577nk1q8hMRJl+0Ofznbv2fPhAEMfH4oqxIAxF7jH8xJOLUFlpwSqhTPg0DGHzAgKMl4MwFJk2XjjrfmucL+jgXLsAGjy1+82OCNph94xIIVPZZBLp6dP/gRVIX0qfhnuvi8wg/jJM5PiJE4g1ZDLp0qXP4pFH5qJRR2KI8XTuy676e3Gp7syvhIX2XRB6gZw588GWcowRAynRjnS2DO2ue2u9rg2lIwLnXq+nZrg4CvtDusoNbAcPvgCTkF2jktJnEM09UOnssrJ1uOPOKXjjz6utd76E8+fRifMl3UV8FFEKnBRWI2ASkyZNxPLXl8Fpg42Vu6OtrR1Hjx7FZ4cO49Chz0TX7ghaWlpgGzg+93qqZW+u080Muw35pbgzH1IYNsBEkpOT1XBveno6kpLMXTOnM7RuG2cnAkEU+r3VXfboNMV8Xe7MMsZgzUqGRI8QFen6+rrqed3ZaQ369xNVwUfCegoI+8PxiSj67xJHHd2Zal0goiMYaL1PNCgoRGx3OD8mfDULGpwv0bxCiIgjNwU6MJ2D14CwJaIHVRsMsGnSV1qv0bVEjBwo4h1tE4QIjoCwF5zvR7A9z+erPqvnsh4O/GckpLqxBow9DMJyROhkU72neo441L0VmQM9orGjublx84DEQaKe4XcwxmgSmQWIIj8gSuNin6emGF309buihwL4Hy3NjXsGJCT+gzFlpChLtK2BRhiDaOnzQOAhX/3ZzegFht25TvewfIUpL4sPzAMRMUT//lCQB0v9ntqdMADDi24ZORQVQrH44O+DMAxR1H/Ggvit11vzHgwkYnW305kxTOmHaeIbpoOzAiGK60BoRtzp58WfHWDBrSx4ZatXjOkhApjWeEtNTb+FK44x4p8aJV6OEt88Wj6LHzAYfRjV0cApcXBKfRaPAILHO5vAYTTUeu/j0FrBfRwSQB+HBNDH+S8AAAD//6YQzmYAAAAGSURBVAMAMfvxevoTIEUAAAAASUVORK5CYII='
$ExtPictures['icon16.png'] = 'iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAYAAAAf8/9hAAABlElEQVR4nJxTTS8DURQ9781s6KKiZUTUR3yEqAUhFiTiOyz4C0Sixkd/AFuJnyIkCJbYlVBdWNFEo0mnETVNOitNSueZN5GpMY0YJ3mLe94795777nsivlBTU98LgQ4RwI9fwIAs+yDX2awS4zExxVJgmxBswQUYw46aUTaJ3x/opyJu8Q+wIkZECPowQC0yGOzG2NiorVQqncZl5AqqqtoTUL1PpIRUfSfllRCmp6cc1QqFApZDMiKRS4vjWvrzIBUEnJ1foK2901ztHV1YWFyCpmmQ5ZAjsSOBo0+jBV715PgUjYFGx75YTjQ5MY7EY9yK3/J5vBst5HKaewcclRUV8Hq9aG5uQk9P0H2ClKLgJho1L3J2Zsa2V7YFfomyvObg9/d2IdVJ7h1weDwe037mJWN3oDOmGfO0ka0tLQiH163YV+0z3sYEKKU4ODyyeK4Vic5iEEri5FPSnEJ4o5SATyF+/wB5dQOJRMLiudYsXSsFjo1vNQc3YDh5zSjzlnef1DBICQb+8p1R1O9U9TnC408AAAD//3ivOgQAAAAGSURBVAMA0TKJbk8u6zEAAAAASUVORK5CYII='
$ExtPictures['icon48.png'] = 'iVBORw0KGgoAAAANSUhEUgAAADAAAAAwCAYAAABXAvmHAAAE+klEQVR4nNyabUxbVRjH/+dSXltwdLSQUKBCRoDFjQ3d/LAPLi5xMoZLNnRjOKMO56Jm6oBhlkziwhfdpl+MziVG2WIyX3AxMVmCM4svCRohHYECkxBWhmkLjqWjpbzd4zkFul4G7b3dhXb+kqY95zzn5HnO63OeUwEPOBp5YqZEvZEWayAUQ6DpWE5E4piGaLnlJBbg5ngocRKs0JhhqqPAywQkH5GAopMSfDpsH/x4KZFFDUhLy8wXYkgTCNmMaIDSP8QZemBkZOj6wqKYBWmB9XotEYSLTHkzogVCTEQg1VpdyqR7zNUKPjbzRYFyRqMxFySug1XQIhqh1A06uc7pdPbPZwkBxWyqx52PWuU5TDdK4psQ0PH+KWRIN9UTQl5ElEMIspO0KV6P2/UbT/tHgHX/m3hACNTVZ4DBYMhgucu7v6sJ03UVg//0HWQ0Jr6AKGwjLS0NeXm5suXdbje6u3swMzMDNRDitQXA7VafAYJICyDIN6H+WB0OHnwJSpmamkJXlxXXOjrw5RdNsA0OIlw0FMXsq3V2DQgkQ3ZFjQb79j2HcIiNjUVx8Xq8cOB5XL78Iw69Ug1BEBAWczorrp2UlASt9v532ri4ONTWHsX3zd9itX41wkWmMxectr/aMC0Gn9vJumQUFhawbVA6VdeuLUJj43t49fBrCAdVDKg+dBgulyukHB+5sh2lOH78Hd9IzrNt25PYtascly79AKWEOQHDg+9EF7/+Bk+Xlt2zgBvePYH0dCOUsqIGzDM09A9qao4x18bvk0Gn02Hnzh1QSkQM4LS3t6Ol5SdJXmamCUqJmAEci+WaJJ1lyoJSVFnE4eIcGZakExLjoRRVDDh39pOQ2yiHz3mbbdDnUvATeeOGDZLy3p5eKEUVA0oeLZEt+/jmpW+pVmaYUiI6hRbS1dkJpUSVAfEJCVCKKgac/ewcJiYmgsoks32+sKgQ+WvWQK/XLypz+oP3UVb+DLze4G0FoooB3KtUA/PDZubg1eDkyUbZdSJ6DoyO3saVKz9L8rirvWnTY3KbiJwBV6/+gqe2l+L1N46gr69PUlZZuVd2OyvmTo/dGUOXtRudbKexWq2w2x3+sgsXvkJDwwl/2qTgRF5Rd3opeq9LI4Y52dmQS0TXwDw2m02STk1dJfuqGRXngNlslqT5XUEURTlVo8OAoqIiSdrK/CS5RNwAHqmo2l8pybOyxS6XiBtw9O23kJNzd9GOj3vxXXOz7PqzBojUriSwpQYpKSmor69DxZ7dkvzTZz6Ew+EM3QDXGXMGTBNY7mcoSko2wuPxhJRjQVnksnDk+nWPYOvWJ+7xiTo6OtHUdB5y4DrPtunDlGhIxxiL2YTcu3jPtbf9CbXhzmDFs3tlzX92MRKHHRoWXRvwzinMXgMJ/oYM1ArOBsJ7vrSsXP7i9ek64OU/774PiPQjOXV5bKdLwTYXjMnJSZw6dQa791TgxsAN2fUCdZWsXENG1q8sY0uoBniIsKpqPzuAcqAE/52Y9TT3i3q6u+EZD/kUvKAN/D7sGPTruOCRLyuPEmpha0GHaGSRRz7JM6vb7RpN0iWPMwO2Ixqh9IjTaW8JzPrfPXT78Hju/MtG4/PEpIf4lrOFRcRjEBm8zKerH3berGY6jSwmIOP4NSXqM6ZzBSrkErAPQSqWEbZIRynEfpGI/bfsmv5Qf/hYWf9hGfgPAAD//w4Ou48AAAAGSURBVAMAXVOskv1MLXUAAAAASUVORK5CYII='
$ExtFiles['ig.css'] = @'
/* BackLife on Instagram: the doors to Home, Explore and Reels are taken off the side bar.
   Search, Messages, Notifications, Create and Profile stay. */
a[href="/"],
a[href^="/explore/"],
a[href^="/reels/"],
/* while a refused page is being left */
html[data-backlife-leaving] body {
  display: none !important;
}
'@
$ExtFiles['ig.js'] = @'
// BackLife on Instagram: messages, search, notifications and profiles. No Home feed, no
// Explore, no Reels, no stories, no Saved. A reel a friend sent in a chat may be opened.
(function () {
  'use strict';
  var BL = window.BL;
  var INBOX = '/direct/inbox/';
  if (BL.nightGuard('Instagram')) return;

  function sentReel(id) { try { return sessionStorage.getItem('backlife-reel') === id; } catch (e) { return false; } }
  function allowReel(id) { try { sessionStorage.setItem('backlife-reel', id); } catch (e) {} }

  function refuse(u, cameFrom) {
    var p = BL.path(u);
    if (p === '/') return 'Home is off';
    if (/^\/explore(\/|$)/i.test(p)) return 'Explore is off';
    if (/^\/stories\//i.test(p)) return 'Stories are off';
    if (/^\/[^/]+\/saved(\/|$)/i.test(p)) return 'Saved is off';
    if (/^\/[^/]+\/reels(\/|$)/i.test(p)) return 'Reels are off';
    var m = /^\/(?:[^/]+\/)?reels?\/([^/]+)/i.exec(p);
    if (m) {
      // One opened straight from a chat is one a friend sent: that reel, and only it.
      var fromChat = /^\/direct(\/|$)/.test(cameFrom || '');
      // The page that led here counts for the first address only: it stays the same for as
      // long as the tab moves around inside Instagram.
      if (!fromChat && !cameFrom) { try { fromChat = /\/direct\//.test(new URL(document.referrer).pathname); } catch (e) {} }
      if (fromChat && !/\/reels\//i.test(p)) allowReel(m[1]);
      if (sentReel(m[1]) && !/\/reels\//i.test(p)) return null;
      return 'Reels are off';
    }
    if (/^\/reels(\/|$)/i.test(p)) return 'Reels are off';
    return null;
  }

  BL.onUrl(function (u, cameFrom) {
    if (BL.isNight()) return;
    var why = refuse(u, cameFrom);
    if (!why) return;
    document.documentElement.setAttribute('data-backlife-leaving', '1');
    BL.go(INBOX, 'BackLife: ' + why);
  });
})();
'@
$ExtFiles['manifest.json'] = @'
{
  "manifest_version": 3,
  "name": "BackLife",
  "version": "1.6.0",
  "description": "No feeds, no Shorts, no Reels, no suggestions on YouTube, Instagram and Facebook. Fixed rules, no settings, nothing collected.",
  "icons": {
    "16": "icon16.png",
    "48": "icon48.png",
    "128": "icon128.png"
  },
  "content_scripts": [
    {
      "matches": [
        "*://*.youtube.com/*",
        "*://*.instagram.com/*",
        "*://*.facebook.com/*",
        "*://*.tiktok.com/*",
        "*://*.youtube-nocookie.com/*"
      ],
      "js": [
        "common.js"
      ],
      "run_at": "document_start"
    },
    {
      "matches": [
        "*://www.youtube.com/*",
        "*://m.youtube.com/*"
      ],
      "js": [
        "common.js",
        "yt.js"
      ],
      "css": [
        "yt.css"
      ],
      "run_at": "document_start"
    },
    {
      "matches": [
        "*://www.youtube.com/*",
        "*://m.youtube.com/*"
      ],
      "js": [
        "yt-main.js"
      ],
      "run_at": "document_start",
      "world": "MAIN"
    },
    {
      "matches": [
        "*://www.instagram.com/*",
        "*://instagram.com/*"
      ],
      "js": [
        "common.js",
        "ig.js"
      ],
      "css": [
        "ig.css"
      ],
      "run_at": "document_start"
    },
    {
      "matches": [
        "*://*.facebook.com/*"
      ],
      "exclude_matches": [
        "*://business.facebook.com/*",
        "*://adsmanager.facebook.com/*",
        "*://developers.facebook.com/*",
        "*://l.facebook.com/*",
        "*://lm.facebook.com/*",
        "*://upload.facebook.com/*"
      ],
      "js": [
        "common.js",
        "fb.js"
      ],
      "css": [
        "fb.css"
      ],
      "run_at": "document_start"
    },
    {
      "matches": [
        "*://*.tiktok.com/*"
      ],
      "js": [
        "common.js",
        "tt.js"
      ],
      "run_at": "document_start"
    },
    {
      "matches": [
        "*://*.youtube-nocookie.com/*"
      ],
      "js": [
        "common.js",
        "off.js"
      ],
      "run_at": "document_start"
    }
  ]
}
'@
$ExtFiles['off.js'] = @'
// BackLife: the bare player YouTube offers to other sites, opened as a page of its own.
// None of the rules could look inside it.
(function () {
  'use strict';
  var show = function () { window.BL.block('This player is off', 'Open the video on YouTube itself.', 'https://www.youtube.com/feed/you', 'Go to YouTube'); };
  show();
  setInterval(function () { if (!window.BL.blocked()) show(); }, 1000);
})();
'@
$ExtFiles['tt.js'] = @'
// BackLife: TikTok is off altogether.
(function () {
  'use strict';
  window.BL.block('TikTok is off', 'Same as on your phone.');
  setInterval(function () { if (!window.BL.blocked()) window.BL.block('TikTok is off', 'Same as on your phone.'); }, 1000);
})();
'@
$ExtFiles['yt-main.js'] = @'
// BackLife on YouTube, the part that runs as the page itself.
//
// A video's tags and its category ("Gaming", "Education"...) are known to the player but
// are not written anywhere on the page. This hands them to yt.js, which decides. A video
// about a banned topic often does not say so in its title; its tags usually do.
(function () {
  'use strict';
  function send() {
    try {
      var p = document.getElementById('movie_player');
      var r = p && p.getPlayerResponse && p.getPlayerResponse();
      var vd = r && r.videoDetails;
      if (!vd || !vd.videoId) return;
      var mf = r.microformat && r.microformat.playerMicroformatRenderer;
      document.dispatchEvent(new CustomEvent('backlife-video', {
        detail: JSON.stringify({
          id: vd.videoId,
          playing: !!(p.getPlayerState && p.getPlayerState() === 1),
          title: vd.title || '',
          author: vd.author || '',
          keywords: (vd.keywords || []).slice(0, 60),
          category: (mf && mf.category) || ''
        })
      }));
    } catch (e) {}
  }
  setInterval(send, 600);
  document.addEventListener('yt-navigate-finish', function () { setTimeout(send, 250); });
})();
'@
$ExtFiles['yt.css'] = @'
/* BackLife on YouTube. Loaded before the page draws, so none of this flashes up first. */

/* Shorts, wherever they are offered */
ytd-rich-shelf-renderer[is-shorts],
ytd-reel-shelf-renderer,
ytd-rich-section-renderer:has(ytd-rich-shelf-renderer[is-shorts]),
grid-shelf-view-model:has(ytm-shorts-lockup-view-model),
ytm-shorts-lockup-view-model,
ytm-shorts-lockup-view-model-v2,
ytd-rich-item-renderer:has(a[href^="/shorts"]),
ytd-video-renderer:has(a[href^="/shorts"]),
ytd-compact-video-renderer:has(a[href^="/shorts"]),
yt-lockup-view-model:has(a[href^="/shorts"]),
ytd-guide-entry-renderer:has(a#endpoint[title="Shorts"]),
ytd-mini-guide-entry-renderer:has(a[title="Shorts"]),
ytd-mini-guide-entry-renderer[aria-label="Shorts"],
yt-chip-cloud-chip-renderer:has(yt-formatted-string[title="Shorts"]),
yt-tab-shape[tab-title="Shorts"],

/* The Home feed (the page is also left at once; this covers the moment before) */
ytd-browse[page-subtype="home"] ytd-rich-grid-renderer,
ytd-browse[page-subtype="home"] ytd-feed-filter-chip-bar-renderer,
ytd-browse[page-subtype="subscriptions"] ytd-rich-grid-renderer,
ytd-browse[page-subtype="subscriptions"] ytd-section-list-renderer,

/* Next to and after a video: suggestions, the end screen, the grid in full screen */
ytd-watch-flexy #secondary ytd-watch-next-secondary-results-renderer,
ytd-watch-flexy #related,
ytd-watch-next-secondary-results-renderer,
.html5-endscreen,
.ytp-endscreen-content,
.ytp-ce-element,
.ytp-fullscreen-grid,
.ytp-autonav-endscreen-countdown-overlay,
.ytp-pause-overlay,
.ytp-suggestion-set,
ytd-watch-flexy:not([playlist]) .ytp-next-button,

/* The left rail: Home, Subscriptions and the browse-by-topic entries */
ytd-guide-entry-renderer:has(a#endpoint[href="/"]),
ytd-mini-guide-entry-renderer:has(a[href="/"]),
ytd-guide-entry-renderer:has(a#endpoint[href="/feed/subscriptions"]),
ytd-mini-guide-entry-renderer:has(a[href="/feed/subscriptions"]),
ytd-guide-entry-renderer:has(a#endpoint[href^="/gaming"]),
ytd-guide-entry-renderer:has(a#endpoint[href^="/feed/trending"]),
ytd-guide-entry-renderer:has(a#endpoint[href^="/feed/storefront"]),
ytd-guide-entry-renderer:has(a#endpoint[href^="/channel/UC-9-kyTW8ZkZNDHQJ6FgpwQ"]),
ytd-guide-entry-renderer:has(a#endpoint[href^="/channel/UC4R8DWoMoI7CAwX8_LjQHig"]),
ytd-guide-entry-renderer:has(a#endpoint[href^="/feed/news_destination"]),
ytd-guide-entry-renderer:has(a#endpoint[href^="/feed/sports"]),

/* Liked videos: the list, and every door to it */
ytd-guide-entry-renderer:has(a#endpoint[href*="list=LL"]),
yt-lockup-view-model:has(a[href*="list=LL"]),
ytd-rich-item-renderer:has(a[href*="list=LL"]),
ytd-playlist-renderer:has(a[href*="list=LL"]),
ytd-compact-playlist-renderer:has(a[href*="list=LL"]),
ytd-grid-playlist-renderer:has(a[href*="list=LL"]) {
  display: none !important;
}
'@
$ExtFiles['yt.js'] = @'
// BackLife on YouTube: only search and You, as on the phone.
(function () {
  'use strict';
  var BL = window.BL;
  var YOU = '/feed/you';
  if (BL.nightGuard('YouTube')) return; // nothing else matters until morning; the page reloads then anyway

  // Where an address must not be opened, the reason. Otherwise null.
  function refuse(u) {
    var p = BL.path(u);
    if (p === '/' || p === '/index') return 'Home is off';
    if (/^\/(shorts|hashtag\/shorts|feed\/shorts)(\/|$)/i.test(p)) return 'Shorts are off';
    // Of the /feed/ pages only one's own are open. The two channels are YouTube's own Music
    // and Live pages, which are feeds.
    if (/^\/(feed\/(?!(you|history|playlists|library|channels|downloads|notifications|clips|my_videos)(\/|$))|(gaming|playables|podcasts)(\/|$)|channel\/(UC-9-kyTW8ZkZNDHQJ6FgpwQ|UC4R8DWoMoI7CAwX8_LjQHig)(\/|$))/i.test(p)) return 'That feed is off';
    if (u.searchParams.get('list') === 'LL') return 'Liked videos is off';
    if (p === '/results') {
      var topic = BL.banned(u.searchParams.get('search_query') || '');
      if (topic) return topic + ' is off';
    }
    return null;
  }

  var judged = '';   // the video id the topic check has already passed
  var current = '';  // the video id in the address now
  var mini = false;  // covered because of the small player, not the page
  var since = 0;     // when that page was opened
  function videoId(u) {
    var p = BL.path(u);
    if (p === '/watch') return u.searchParams.get('v') || '';
    var m = /^\/(?:live|embed|v)\/([^/]+)/.exec(p);
    return m ? m[1] : '';
  }

  BL.onUrl(function (u) {
    if (BL.isNight()) return;
    var why = refuse(u);
    if (why) { BL.go(YOU, 'BackLife: ' + why); return; }
    BL.unblock(); // a new page: whatever was covered is gone
    current = videoId(u);
    judged = '';
    mini = false;
    since = Date.now();
    autoplayTries = 0;
  });
  document.addEventListener('yt-navigate-start', function () {
    try { var why = refuse(new URL(location.href)); if (why) BL.go(YOU, 'BackLife: ' + why); } catch (e) {}
  });

  function ban(topic) {
    BL.block(topic.charAt(0).toUpperCase() + topic.slice(1) + ' videos are off', 'Same list as on your phone. Chess is fine.', YOU, 'Back to You');
  }

  // The video being played, by what the player knows about it (see yt-main.js).
  document.addEventListener('backlife-video', function (ev) {
    var v;
    try { v = JSON.parse(ev.detail); } catch (e) { return; }
    if (!v || BL.isNight() || judged === v.id) return;
    // On a video's page: that video. Elsewhere: one that plays on in the small player.
    if (current ? v.id !== current : !v.playing) {
      if (!current && mini) { mini = false; BL.unblock(); } // stopped: the page itself was fine
      return;
    }
    var text = [v.title, v.author, (v.keywords || []).join(' | ')].join(' | ');
    var topic = BL.banned(text);
    // YouTube's own "Gaming" category counts too, unless it is chess, which is filed there.
    if (!topic && v.category === 'Gaming' && !BL.isChess(text)) topic = 'gaming';
    if (topic) { if (!BL.blocked()) { ban(topic); mini = !current; } }
    else { judged = v.id; BL.unblock(); }
  });

  // The same, by what is written on the page, in case the player says nothing. Not at once:
  // for a moment after moving to another video the page still shows the last one's title.
  var autoplayTries = 0;
  setInterval(function () {
    if (BL.isNight() || !current) return;
    if (!BL.blocked() && judged !== current && Date.now() - since > 5000) {
      var h = document.querySelector('ytd-watch-metadata h1');
      var c = document.querySelector('ytd-watch-metadata ytd-channel-name');
      var topic = BL.banned((h ? h.textContent : '') + ' | ' + (c ? c.textContent : ''));
      if (topic) ban(topic);
    }
    // "Autoplay next" is kept off: it is the switch in the player's own bar.
    var b = document.querySelector('.ytp-autonav-toggle-button[aria-checked="true"]');
    if (b && autoplayTries < 3) { autoplayTries++; try { b.click(); } catch (e) {} }
  }, 1200);

  // Videos about a banned topic are taken out of every list: search results, a channel's
  // page, playlists. YouTube reuses these boxes for other videos, so each is looked at
  // again whenever its text changes.
  var CARDS = 'ytd-rich-item-renderer, ytd-video-renderer, ytd-compact-video-renderer, ytd-grid-video-renderer, ' +
    'ytd-playlist-renderer, ytd-radio-renderer, ytd-playlist-video-renderer, yt-lockup-view-model, ytd-channel-renderer';
  var seen = new WeakMap();
  function sweep() {
    var cards = document.querySelectorAll(CARDS);
    for (var i = 0; i < cards.length; i++) {
      var card = cards[i];
      // Title and channel only. A description may mention a game in passing.
      var parts = card.querySelectorAll('#video-title, h3, ytd-channel-name, .yt-content-metadata-view-model__metadata-text');
      var text = '';
      for (var j = 0; j < parts.length && j < 8; j++) text += parts[j].textContent + ' | ';
      text = (text || card.textContent || '').replace(/\s+/g, ' ').slice(0, 400);
      if (seen.get(card) === text) continue;
      seen.set(card, text);
      if (BL.banned(text)) card.style.setProperty('display', 'none', 'important');
      else if (card.style.display === 'none') card.style.removeProperty('display');
    }
  }
  // Shift+N plays the video YouTube picked. In a playlist it is the owner's own next one.
  window.addEventListener('keydown', function (e) {
    if (e.shiftKey && (e.key === 'N' || e.key === 'n') && !/[?&]list=/.test(location.search) &&
        !/^(INPUT|TEXTAREA)$/.test((e.target && e.target.tagName) || '') && !(e.target && e.target.isContentEditable)) {
      e.stopImmediatePropagation();
      e.preventDefault();
    }
  }, true);

  var due = 0;
  function soon() { if (!due) due = setTimeout(function () { due = 0; sweep(); }, 350); }
  function start() {
    if (!document.body) return setTimeout(start, 50);
    new MutationObserver(soon).observe(document.body, { childList: true, subtree: true });
    sweep();
  }
  start();
})();
'@
# <<< extension files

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

function Show-ExtensionSteps {
    if ($StoreItemId -match '^[a-p]{32}$') {
        Write-Host ''
        Write-Host '  ---- The BackLife extension ----'
        Write-Host '  Chrome and Brave install it into every profile by themselves, a few minutes'
        Write-Host '  after they are opened, and will not let it be removed. To check, open'
        Write-Host '  chrome://extensions in a profile: BackLife should be there, "installed by'
        Write-Host '  your administrator". (If it is not there after 10 minutes, use the steps below.)'
        Write-Host '  Edge and others still need the steps below.'
    }
    Write-Host ''
    Write-Host '  ---- One more step, in each browser you use (and each Chrome profile) ----'
    Write-Host '   1. Open a new tab and go to:  chrome://extensions'
    Write-Host '      (Brave: brave://extensions    Edge: edge://extensions)'
    Write-Host '   2. Switch on "Developer mode" (top right corner).'
    Write-Host '   3. Click "Load unpacked" and choose this folder:'
    Write-Host ('        ' + $ExtDir)
    Write-Host '      If BackLife is already in the list, click its round reload arrow instead.'
    Write-Host '   4. Open YouTube. You should land on the "You" page, not on Home.'
    Write-Host ''
    Write-Host '  Until this is done in a browser, YouTube, Instagram and Facebook close'
    Write-Host '  themselves there. When Chrome asks at startup about "developer mode'
    Write-Host '  extensions", close that box with the X; do not click Disable.'
    try { Set-Clipboard -Value $ExtDir; Write-Host '  (The folder path is copied: paste it into the folder box with Ctrl+V.)' } catch { }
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
            $every = New-ScheduledTaskTrigger -Once -At ([DateTime]'2020-01-01') -RepetitionInterval (New-TimeSpan -Minutes 2) -ErrorAction Stop
        } catch {
            $every = New-ScheduledTaskTrigger -Once -At ([DateTime]'2020-01-01') -RepetitionInterval (New-TimeSpan -Minutes 2) -RepetitionDuration (New-TimeSpan -Days 9000)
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
    $allowFile = Join-Path $Dir 'allow-state.txt'
    if (Test-Path $allowFile) {
        $parts = "$(Get-Content -Path $allowFile | Select-Object -First 1)".Split('|')
        $how = switch ($parts[0]) {
            'rule+hosts' { 'working: name-resolution rule and hosts file' }
            'norule+hosts' { 'working through the hosts file only' }
            'rule+nohosts' { 'the name-resolution rule only, no address found for the hosts file' }
            default { 'NOT working yet' }
        }
        Write-Host ('  Exception past the filter: ' + $parts[1] + ' (' + $how + ')')
    }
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

# Windows lets every program add files to a folder under ProgramData. The unlock request is a
# file in there with a date in it, so any program could have written one dated last month and
# been rid of the lock two minutes later. Only administrators and the system may write now.
function Protect-Dir {
    icacls.exe $Dir /setowner '*S-1-5-32-544' /T /C /Q | Out-Null
    icacls.exe $Dir /inheritance:r /grant:r '*S-1-5-18:(OI)(CI)F' '*S-1-5-32-544:(OI)(CI)F' '*S-1-5-32-545:(OI)(CI)RX' | Out-Null
    if ($LASTEXITCODE -eq 0) { icacls.exe "$Dir\*" /reset /T /C /Q | Out-Null }
    else { Write-Host '  (could not protect the BackLife folder. Send Claude a photo of this window.)' }
}

function Turn-On {
    $repair = Test-Path $Flag
    if (-not $repair) {
        Write-Host ''
        Write-Host '  This blocks adult sites on this whole computer, for every browser and every'
        Write-Host '  Windows user. It also closes YouTube Shorts, Instagram and Facebook Reels,'
        Write-Host '  TikTok, and YouTube videos about football, basketball or gaming (chess is fine).'
        Write-Host '  YouTube, Instagram and Facebook get the phone rules through the BackLife browser'
        Write-Host '  extension, which you add to your browser once (shown after this). Incognito goes.'
        Write-Host '  It puts itself back if changed. To turn it off you have to ask here and then'
        Write-Host ('  wait ' + $WaitDays + ' days.')
        Write-Host ''
        $a = Read-Host '  Type YES to turn it on'
        if ($a -ne 'YES') { Write-Host '  Nothing was changed.'; return }
    }
    try {
        if (-not (Test-Path $Dir)) { New-Item -ItemType Directory -Path $Dir -Force | Out-Null }
        if (-not $repair) { Remove-Item -Path $Req -Force -ErrorAction SilentlyContinue }
        Protect-Dir
        Set-Content -Path $Guard -Value $GuardText -Encoding ASCII -ErrorAction Stop
        Set-Content -Path $Watch -Value $WatchText -Encoding ASCII -ErrorAction Stop
        if ($StoreItemId -match '^[a-p]{32}$') { Set-Content -Path $StoreIdFile -Value $StoreItemId -Encoding ASCII -ErrorAction Stop }
        else { Remove-Item -Path $StoreIdFile -Force -ErrorAction SilentlyContinue }
        if (-not (Test-Path $ExtDir)) { New-Item -ItemType Directory -Path $ExtDir -Force | Out-Null }
        foreach ($name in $ExtFiles.Keys) { Set-Content -Path (Join-Path $ExtDir $name) -Value $ExtFiles[$name] -Encoding ASCII -ErrorAction Stop }
        foreach ($name in $ExtPictures.Keys) { [IO.File]::WriteAllBytes((Join-Path $ExtDir $name), [Convert]::FromBase64String($ExtPictures[$name])) }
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
    Write-Host '  that is this lock. Incognito windows are switched off.'
    Show-ExtensionSteps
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
    Write-Host '  (The browser extension stays until you remove it yourself on the extensions page.)'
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
    Write-Host '   6  How to add the BackLife extension to a browser'
    Write-Host '   0  Close'
    Write-Host ''
    $c = Read-Host '  Type a number and press Enter'
    switch ("$c".Trim()) {
        '1' { Turn-On }
        '2' { Show-Status }
        '3' { Ask-Unlock }
        '4' { Cancel-Unlock }
        '5' { Probe-Watch }
        '6' { if (Test-Path $ExtDir) { Show-ExtensionSteps } else { Write-Host '  Turn the lock on first (choice 1).' } }
        '0' { return }
        default { Write-Host '  Type 1, 2, 3, 4, 5, 6 or 0.' }
    }
}
