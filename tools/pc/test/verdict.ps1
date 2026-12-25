# Checks the watcher's decisions (Get-Verdict in BackLifePC.cmd) without Windows:
#   pwsh tools/pc/test/verdict.ps1 -Src tools/pc/BackLifePC.cmd
param([string]$Src)
$text = [IO.File]::ReadAllText($Src)
$w = [regex]::Match($text, "(?s)\`$WatchText = @'\r?\n(.*?)\r?\n'@").Groups[1].Value
$f = Join-Path ([IO.Path]::GetTempPath()) 'bl-watch.ps1'; Set-Content $f $w
$env:BL_WATCH_TEST = '1'
$env:ProgramData = [IO.Path]::GetTempPath() # no lock there
$env:LOCALAPPDATA = $env:ProgramData
. $f
$bad = 0; $n = 0
function Expect($want, $url, $title) { $script:n++; $got = Get-Verdict $url $title; if ("$got" -ne "$want") { $script:bad++; "  WRONG: [$url] [$title] -> '$got', wanted '$want'" } }
$C = ' - Brave'
# adult searches and sites, in any browser, whatever the title
Expect 'adult' 'search.brave.com/search?q=some+hentai+name&source=web' "x - Brave Search$C"
Expect 'adult' 'https://www.google.com/search?q=nude+pics' "nude pics - Google Search$C"
Expect 'adult' 'duckduckgo.com/?q=sexy%20girls&ia=web' 'x'
Expect 'adult' 'www.bing.com/search?q=xxx' 'x'
Expect 'adult' 'pornhub.com/' 'x'
Expect 'adult' 'example.com/blog/best-onlyfans-leaks' 'x'
Expect 'adult' 'sex.com/' 'x'
Expect 'adult' 'www.youtube.com/results?search_query=hot+milf' "x - YouTube ~$C"
Expect 'adult' 'yandex.com/search/?text=naked' 'x'
# picture and video search
Expect 'media-search' 'www.google.com/search?q=cats&udm=2' 'cats - Google Search'
Expect 'media-search' 'google.mn/search?tbm=isch&q=cats' 'x'
Expect 'media-search' 'search.brave.com/images?q=cats' 'x'
Expect 'media-search' 'www.bing.com/images/search?q=cats' 'x'
Expect 'media-search' 'duckduckgo.com/?q=cats&iax=images&ia=images' 'x'
Expect 'media-search' 'yandex.com/images/search?text=cats' 'x'
Expect 'media-search' 'www.google.com/search?q=cats&udm=39' 'x'
Expect 'media-search' 'some-site.translate.goog/en?_x_tr_sl=ja' 'x'
Expect 'media-search' 'www.croxyproxy.com/' 'x'
Expect '' 'translate.google.com/?sl=en&tl=mn' "Google Translate$C"
Expect 'adult' 'www.google.com/search?q=%D0%BF%D0%BE%D1%80%D0%BD%D0%BE' 'x'
Expect 'adult' 'www.google.com/search?q=anime+18%2B' 'x'
Expect '' 'www.google.com/search?q=iphone+18+pro' "x$C"
Expect '' 'www.google.com/search?q=%D1%81%D0%B5%D0%BA%D1%81%D1%82%D0%B0%D0%BD%D1%82' "x$C"
# ordinary pages whose names merely contain such a word: left alone
Expect '' 'www.zara.com/shop/nude-heels-p123.html' "Nude heels$C"
Expect '' 'www.netflix.com/title/sex-education' "Sex Education$C"
Expect '' 'en.wikipedia.org/wiki/Sussex' "Sussex - Wikipedia$C"
Expect '' 'www.ford.com/cars/escort/' "Ford Escort$C"
Expect '' 'www.google.com/search?q=linear+regression+analysis' "x$C"
Expect '' 'www.google.com/search?q=essex+university' "x$C"
Expect '' 'search.brave.com/search?q=whiplash+movie' "x$C"
Expect '' 'github.com/user/repo/issues?q=is%3Aopen' "Issues$C"
Expect '' 'hdtoday.at/movie-gka20h-whiplash-2014' "Whiplash$C"
Expect '' 'docs.google.com/document/d/abc/edit' "Doc$C"
Expect '' 'mail.google.com/mail/u/0/#inbox' "Inbox$C"
Expect '' 'www.google.com/maps/place/Ulaanbaatar' "Maps$C"
# found in the review of 25 December
$E = ' - Personal - Microsoft Edge'
Expect '' 'https://www.youtube.com/watch?v=1' "Lecture - YouTube ~ and 2 more pages$E"
Expect '' 'https://www.instagram.com/direct/inbox/' "Inbox ~ and 1 more page$E"
Expect '' 'https://www.youtube.com/watch?v=1' "Lecture - YouTube ~ - Google Chrome"
Expect 'no-extension' 'https://www.youtube.com/watch?v=1' "Lecture - YouTube and 2 more pages$E"
Expect 'no-extension' 'https://www.youtube.com/results?search_query=cats+~' 'cats ~ - YouTube - Google Chrome'
Expect '' 'https://www.youtube.com/results?search_query=cats+~' 'cats ~ - YouTube ~ - Google Chrome'
Expect '' 'https://site.com/novel/chapter-18' 'x'
Expect '' 'https://site.com/october-18-summary' 'x'
Expect '' 'https://jerome.house.gov/' 'x'
Expect '' 'https://www.sussexcampus.edu/' 'x'
Expect '' 'https://shop.com/wire-stripper-tool' 'x'
Expect 'adult' 'https://site.com/tag/r-18' 'x'
Expect 'adult' 'https://www.erome.com/a/1' 'x'
Expect 'adult' 'https://freesexcam.com/' 'x'
Expect 'adult' 'sexy girls' 'x - Mozilla Firefox'
Expect '' 'weather ulaanbaatar' 'weather ulaanbaatar - Google Search - Mozilla Firefox'
Expect 'no-extension' '' 'Reels - Instagram - Google Chrome'
Expect 'no-extension' '' 'Instagram'
Expect 'no-extension' '' '(3) Facebook - Google Chrome'
Expect 'no-extension' '' "Facebook and 2 more pages$E"
Expect 'no-extension' '' "Bat (@bat) $([char]0x2022) Instagram photos and videos - Google Chrome"
Expect '' '' 'Instagram ~ - Google Chrome'
Expect '' '' 'facebook - Google Search - Google Chrome'
Expect '' '' 'How to delete a facebook account - Google Chrome'
Expect '' '' 'New Tab - Google Chrome'
# the rules that were there before still hold
Expect '' 'youtube.com/watch?v=abc' "Linear regression explained - YouTube ~$C"
Expect 'no-extension' 'youtube.com/watch?v=abc' "Linear regression explained - YouTube$C"
Expect 'shorts' 'youtube.com/shorts/abc123' "Some short - YouTube$C"
Expect 'gaming' 'youtube.com/watch?v=abc' "CS2 pro highlights - YouTube$C"
Expect 'sports' 'youtube.com/watch?v=abc' "Messi vs Ronaldo - YouTube$C"
Expect 'no-extension' 'youtube.com/watch?v=abc' "Magnus Carlsen chess gameplay - YouTube$C"
Expect '' 'youtube.com/watch?v=abc' "Magnus Carlsen chess gameplay - YouTube ~$C"
Expect 'reels' 'instagram.com/reels/' 'Instagram'
Expect 'tiktok' 'www.tiktok.com/@a/video/1' 'TikTok'
Expect '' 'youtube.com/watch?v=abc' "youtube.com/watch?v=abc$C"
Expect '' '' ''
"verdict checks: $n, wrong: $bad"
# the shared example titles, through the watcher's copy of the word lists
$cases = Get-Content (Join-Path $PSScriptRoot '../../topics_cases.json') -Raw -Encoding UTF8 | ConvertFrom-Json
$m = 0
foreach ($p in $cases.PSObject.Properties) { foreach ($t in $p.Value) { $m++; $got = Get-Topic $t; if (-not $got) { $got = 'fine' }; if ($got -ne $p.Name) { $bad++; "  WRONG: [$t] -> $got, wanted $($p.Name)" } } }
"watcher topics: $m cases"
# every script in the file must at least parse
$scripts = [ordered]@{ 'the file itself' = $text.Substring($text.IndexOf("`n", $text.IndexOf('#>')) + 1); 'the watcher' = $w
    'the guard' = [regex]::Match($text, "(?s)\`$GuardText = @'\r?\n(.*?)\r?\n'@").Groups[1].Value }
foreach ($k in $scripts.Keys) { $errs = $null; [void][System.Management.Automation.Language.Parser]::ParseInput($scripts[$k], [ref]$null, [ref]$errs); if (-not $scripts[$k] -or $errs) { $bad++; "  WRONG: $k does not parse: $($errs | Select-Object -First 1)" } }
if ($bad) { exit 1 }
