# BackLife Feed

A personal Android app that opens Instagram, YouTube, Facebook and Messenger inside the app
and strips out the parts designed to hook you: Reels, Shorts, Stories, ads, suggestions,
infinite scroll, notifications. Everything is free and on-device; there is no account and no
server.

## Install

1. Open the **Actions** tab on GitHub (or the `latest` release) and download `BackLifeFeed.apk`.
2. Open it on your phone and allow installing from this source.
3. Log in to each network **with your username and password** (not "Continue with Google";
   Google blocks that inside embedded browsers).

Updates install over the old version; your logins and settings stay.

## What you get

No-scroll mode is built in and locked:

| Tab | What you get |
| --- | --- |
| Instagram | **Messages only.** Opens in your inbox; home, explore, profiles and shared posts bounce back to it. |
| YouTube | **Search + You only.** Opens on the You page (history, playlists, saved). Home, Subscriptions, Shorts and Trending redirect to You. No "up next", no end screens, no autoplay-next. |
| Facebook | **Search only.** The home feed is walled off and can't scroll. Watch, Reels, Stories, Marketplace, groups feed, memories redirect away. Pages, groups and profiles you search for still open. |
| Messages | Your Messenger inbox (messenger.com, desktop mode) |

Optional filters on top: Instagram (Reels in feed, AI posts, Stories, likes & comments,
notifications, Explore, ads, suggestions, autoplay off), YouTube (comments, ads, recommendations,
autoplay-next), Facebook (Watch, Reels, Stories, suggestions, ads, Marketplace, notifications,
autoplay off).

Plus: daily time limit per tab (blocked until midnight), passcode for settings, strict
schedule (a time block during which nothing can be loosened), hardcore mode (settings frozen;
turning it off takes 24 h), usage stats and a streak, dark mode.

## Real-app blocker

The Blocker tab turns on an accessibility service that works inside the real Instagram and
YouTube apps, so you keep notifications and the full apps:

- **Instagram:** no Home page and no Reels: both buttons are covered. The app opens on Home,
  which stays covered and is left at once for Messages; reaching it by Back from another tab
  presses Back once more, which leaves the app. A heart where the Home button was goes
  through Home to notifications. Search keeps the search bar but the Explore grid is
  covered. The Saved page is closed. Search results, profiles, follow and messages work. The
  reel player and stories close wherever they open, including reels sent in a chat.
- **YouTube:** Home, Shorts and Subscriptions jump to You. The Shorts player closes. The
  Liked videos list, and a video playing from it, are closed.
- **Facebook:** no Home page, handled as on Instagram: it is left for Notifications. Reels,
  Video, Marketplace and Home tabs are covered. Friends, notifications and profiles work. Detection goes by the tab labels
  ("Home, tab 1 of 6"), so it needs Facebook in English.

**Auto-repair.** Phones (Xiaomi especially) kill background services. A check runs every 15
minutes and after each app start; it can switch the blocker back on only if the app was given
this permission once from a computer:

    adb shell pm grant com.backlife.feed android.permission.WRITE_SECURE_SETTINGS

To stop that, revoke it (`pm revoke`) or uninstall the app.

The buttons that lead to feeds are covered by small overlay windows in the bar colour, so they
look gone and cannot be tapped. Setup:
Accessibility settings -> BackLife Feed -> on. A sideloaded app may first need App info -> menu
-> "Allow restricted settings". On Xiaomi/Redmi also enable Autostart and remove battery
restrictions.

The detection rules live in `blocker/BlockerService.kt` and depend on view ids inside those
apps, which change between app versions. The Blocker tab can capture a screen and share a
report (layout and decisions, on-screen text masked) for fixing them.

## Night block and small windows

- **22:00 to 06:00, and 01:00 to 06:00 on Friday, Saturday and Sunday nights** (fixed in
  `blocker/NightBlock.kt` and, for the computer, in the extension's `common.js`; a night
  belongs to the evening it starts on, so 00:30 on a Saturday is still Friday night): Instagram, YouTube and Facebook are
  sent to the home screen when opened and this app's own tabs show "Closed for the night".
  While the adult lock is on, the date/time settings screen is guarded, since the hours go by
  the phone's clock.
- **Browsers and search apps at night:** every app that shows the web (the known browsers,
  the Google app and other search apps, and anything installed that offers to open a web
  link) is sent to the home screen from 22:00 to 06:00. Added after the filter was got
  around at night by searching for titles by name: a filtered search still finds something.
- **No pull-down panel over these apps.** Pulling the notification shade or the control
  centre down makes it the window in use, while the app stays on screen beneath it. Every
  rule here looks at the window in use, so the app beneath went unchecked. Over Instagram,
  YouTube and Facebook:
  - an invisible strip over the status bar swallows the touch that starts the pull, while
    the app is in front and upright (on the owner's phone the pull still got through);
  - on the first event from the panel the whole screen is covered at once, before anything
    is read (the opening pause's window, "The pull-down panel is off in this app");
  - the system's own "dismiss notification shade" is asked once, and a fraction of a second
    later **Home is pressed**, repeatedly if need be: it folds every panel and leaves the
    app, so there is nothing left to look at. The cover is dropped as soon as the home
    screen is in front. Brightness and notifications are reached from the home screen.
  The owner's recording of the earlier attempts (letting the panel stay, with covers under
  or around it; folding it and staying in the app) showed the whole blocker stopping for
  about twenty seconds after the panel was pulled: Instagram's Home and Reels tab and
  YouTube's Shorts stayed uncovered, played and scrolled. The owner said leaving the app is
  fine ("I just close the app, then use it easily"), so that is what happens now.
- **The opening pause.** For 5 seconds after one of the apps comes to the front (having
  been away more than a moment), and from the instant its icon is tapped, the whole screen
  is covered ("Opening in 5"). Everything the service does comes a moment after the app
  draws; that moment was enough to pull the shade or start a scroll. The usual work goes on
  beneath, so when the pause lifts the app is already where it is allowed to be.
  An app that was left for the app switcher, the home screen or another app gets the full
  pause again however soon it is back, and a pause that was cut short starts over. (Being
  back within 2.5 seconds used to skip it, and each trip to the app switcher gave a few
  reels.) Before it lifts, the screen is checked once more; if something still had to be
  done, it stays a little longer (9 seconds at most). For 15 seconds after an app is left, a cheap look every 150 ms asks if it is back.
- **Small windows:** a watched app in a floating window or split screen reports its contents
  at full size and merely shifted, so covers land in the wrong place. No covers are drawn
  there; any screen that would need one (a tab bar, a video page) is sent Back until the app
  closes. At night a floating window gets Back rather than Home, which would leave it playing.
- **A floating window that is not being touched** is not the window in use, so it cannot be
  read or closed. It is found in the list of windows on screen, covered, and whatever is
  playing is asked to pause. The cover lets touches through; touching the window puts it in
  use and the rule above closes it.

## Other apps for the same sites

Facebook Lite, Instagram Lite, YouTube Go, the unofficial YouTube players (ReVanced, NewPipe,
LibreTube, SkyTube...) and the TikTok apps are sent to the home screen when opened: the same
feeds, with none of the rules above. The list is `OTHER_CLIENTS` in `BlockerService.kt`.

## Websites in browsers

`blocker/Sites.kt`: youtube.com, instagram.com, facebook.com and tiktok.com are closed in browsers at any
hour (Back, then Home), since there they are the whole feed with nothing covering it. Sign-in
pages and the link forwarders (`l.facebook.com`, `accounts.youtube.com`...) are let through.
A sign-in window that shows only the bare host ("Continue with Facebook" on another site) is
closed too; use another way to sign in there.

## Sent reels

A reel is allowed in one case: it was opened straight from a chat (Instagram), or Facebook
was opened directly onto it from a link (it came from outside, typically Messenger). It then
plays under a see-through cover that swallows every touch, so it cannot be swiped on to the
endless reels behind it; Back, which is the system's, still works. Any other reel is closed.
On Facebook the permission ends with the cover's own Back button, or once an ordinary
Facebook page has been in front for 3 seconds.

## Banned topics

YouTube videos and searches about football (both kinds) and basketball, and about gaming of
any kind except chess, are closed. The word lists are in `tools/topics.py`, which writes them
into the phone app (`blocker/Topics.kt`), the browser extension and the computer's watcher;
the example titles in `tools/topics_cases.json` are run against all three.

- **sports:** football and basketball: the words, leagues, clubs, players. Ordinary words
  that are also a club or a player ("arsenal", "chelsea", "curry") are left out or tied to
  another word.
- **gaming:** the word itself, game titles, and for Counter-Strike and Valorant the
  players, teams and tournaments, since those videos rarely name the game.
- **chess is allowed.** Its words close nothing; they excuse a video from the gaming list,
  where titles ("chess gameplay") and YouTube's own category often file it.

Titles are compared without accents and curly quotes ("Dončić" is "doncic"), and the lists
hold the Mongolian for football, basketball, e-sport and video game. "World Cup" does not
count when the title is about chess.

(Chess was banned for a while, and manhwa before that; both were taken off again at the
owner's request.)

On the phone it goes by the video's title and channel name (the first two entries of the
list under the player) and the search box. A video that names none of the words gets
through. On the computer the extension can also read the video's own tags and category.

## YouTube extras

- **The small player.** A video backed out of keeps playing in a corner of the app. It is
  closed whenever it shows on a page with the bottom bar (found by the player's own
  "Pause video" / "Play video" button; its "Close" button is the one on the same row), or
  paused if no close button is found. A video closed for its topic used to live on there.
- **Picture-in-picture** over the home screen is treated like any other small window:
  covered, and paused for as long as it keeps starting again.

- A finished video fills the player with more videos. When the player's middle button reads
  "Replay", the player is covered; the cover has its own Replay button.
- Sideways full screen has screens that have not been seen on a device yet (the row that
  swiping up brings in). A few of them are written to the log so rules can be made.

## Adult content lock

Turned on from the Blocker tab (needs the same `WRITE_SECURE_SETTINGS` grant as auto-repair):

- **Whole phone:** Private DNS is set to a family filter (`family.adguard-dns.com`, with
  Cloudflare and CleanBrowsing family filters as fallbacks if the network stops working
  for a few minutes; the first is used again once it answers).
  Adult sites don't resolve in any browser or app; Google and Bing run with safe search.
  The setting is written back the moment it is changed.
- **Browsers:** the address bar is read, and pages or searches with explicit terms are closed.
  Image and video search (Google, Bing, DuckDuckGo, Yandex, Yahoo, Brave) are closed too:
  those tabs fill with thumbnails even when the sites themselves are filtered. So are pages
  fetched through Google's translated copies (`translate.goog`) or CroxyProxy, which the DNS
  filter never sees, and Chrome's own page for choosing a DNS provider. Everyday words that
  page names use ("Sex_education", "naked-eye") count only in a site's name or a search.
- **Lock:** while on, the screens that could remove it (this app's info page, its uninstall
  dialog, the Private DNS setting, its accessibility switch, its storage page, the second space) are
  closed when opened. They are recognised in English, so with the phone in another language
  every settings or installer screen that names this app is closed, updates included. It comes
  off only after asking in the Blocker tab and waiting 7 days, checked against internet time.

- **Ways around:** Tor, browsers that fetch pages through their own servers or a built-in
  VPN (Opera, Opera Mini, UC, Puffin...) and any installed app that is a VPN are sent to the
  home screen when opened. Android keeps Private DNS in force over an ordinary VPN, so this
  is a second line, not the only one.

Not covered: adult content inside apps on ordinary domains (X, Reddit, Telegram), and removal
over adb from a computer. Screen detection goes by English wording.
The exact wording of HyperOS's storage and second-space pages and of Chrome's DNS page has
not been seen on the phone yet.

## Windows computer

`tools/pc/BackLifePC.cmd` (also published with each release) is the same idea for a Windows
10/11 PC: run it, allow administrator rights, choose 1.

- DNS on every network adapter is set to a family filter (AdGuard Family, then Cloudflare
  Family, then CleanBrowsing Family). If none answers on a network, DNS is handed back to
  that network so the internet keeps working, and the filter is tried again every 2 minutes.
- Chrome, Edge, Brave, Vivaldi and Firefox are told by policy not to use their own private
  DNS or an extension's proxy. They then say "managed by your organization".
- The best-known sites are also blocked in the hosts file.
- **Adult searches, in any browser.** The watcher (below) also closes a tab whose address
  is a search for adult terms or names an adult site, and the pictures and videos tabs of
  search engines: the DNS filter keeps the sites from loading, but a search still lists
  them and shows thumbnails. Same word lists as the phone (`AdultLock.kt`); the searched
  words and the site's name are matched word by word, the rest of an address only for
  parts that are unmistakable ("porn", "hentai"), so a shop's "nude-heels" stays open.
- `C:\ProgramData\BackLife`, where the scripts live, can be written to by administrators only.
- The time zone is kept: a change made in the evening is put back, since the night hours go
  by the computer's clock.
- A scheduled task, "BackLife Guard", runs as SYSTEM every 2 minutes and at startup and puts
  all of it back. Its log is `C:\ProgramData\BackLife\guard.log`.
- **Shorts, Reels, TikTok.** TikTok is blocked outright. The Shorts and Reels addresses are
  blocked by browser policy (`URLBlocklist`, Firefox `WebsiteFilter`), which stops them when
  typed, opened as a link or reloaded. Policy cannot see an address that changes without a
  page load, which is how clicking a Short inside YouTube works, so a second task, "BackLife
  Watch", runs in the signed-in user's session: once a second it reads the title and address
  bar of the browser window in front (through UI Automation, as a screen reader would) and
  closes the tab with Ctrl+W when it is Shorts, Reels or TikTok. When the address cannot be
  read, it goes by the title. Its notices do not hold it up: it keeps looking while one is
  on screen.
- **The BackLife browser extension** (`tools/pc/ext`, Manifest V3, no settings, no
  permissions beyond the four sites) gives the computer the phone's rules, inside the page:
  - YouTube: Home, Subscriptions, Shorts, Trending and Liked videos lead to the You page;
    suggestions beside a video, the end screen and the full-screen grid are hidden;
    autoplay and the player's Next button are off (playlists keep theirs); videos about a banned topic are covered and paused, and taken out
    of search results and lists. Topics are judged by the title, the channel, and the
    video's own tags and category (read from the player), which catches the recap videos
    whose titles say nothing.
  - Instagram: Home, Explore, Reels, stories and Saved lead to Messages. Search,
    notifications, profiles and messages stay. A reel opened from a chat may be watched.
  - Facebook: Home, Reels, Video, Marketplace and stories lead to Notifications.
    On both, "sent from a chat" is good for that one reel, not for the rest of the tab.
  - TikTok is covered, and so is YouTube's bare player (`youtube-nocookie.com`). All of it is
    closed at night, at the hours above; in the morning the page reloads, so its rules are on.
  The extension travels inside `BackLifePC.cmd` (`python3 tools/pc/embed.py` copies it in),
  is written to `C:\ProgramData\BackLife\ext`, and is added to each browser by hand once:
  extensions page, Developer mode, Load unpacked. A browser on a home PC will only *force*
  an extension that comes from its store, so this one can be removed. What makes that
  pointless: the extension ends the title of every page it runs on with ` ~`, and the watcher
  closes any YouTube, Instagram or Facebook page without that mark. Incognito and guest
  windows, where extensions do not run, are switched off.
  **From the Chrome Web Store.** `tools/pc/store/LISTING.md` is the guide for publishing it
  (unlisted). Once it is published, its item id goes into `$StoreItemId` at the top of
  `BackLifePC.cmd`; the script then makes Chrome, Brave, Chromium and Vivaldi install it into
  every profile by policy (`ExtensionInstallForcelist`, with the Web Store update address),
  and a policy-installed extension cannot be removed. Edge has its own store and keeps the
  manual route. The entry comes out again with the 7-day unlock.
  It was tested here in Chromium against the live sites (signed out) and by simulating
  videos with different tags; it was modelled on how the "North" extension works.
- **Banned topics.** On a page without the extension's mark, the watcher still closes
  YouTube tabs whose title or search is about football, basketball or gaming. Its log is
  `%LOCALAPPDATA%\BackLife\watch.log`; menu choice 5 shows what it reads from a browser.
- To turn it off: choose 3, wait 7 days by internet time; the guard then removes everything.

- **One site let past the filter, by the owner's choice:** `hdtoday.at`, a movie site that
  Cloudflare Family blocks (it is among the lists AdGuard Family, the phone's filter, lets
  through; the computer had fallen back to Cloudflare Family because AdGuard did not answer
  there). `$AllowSites` in the guard lists it. Its names, and only its names, are sent to
  Google's resolver by a name-resolution rule (`Add-DnsClientNrptRule`, one rule for the name
  and one for everything under it); the ads and pop-ups it loads from other addresses still
  go through the filter. The site's current addresses (and `www.`) are also written into the
  hosts file, so it works in every browser whatever it does about the rule; they are looked
  up again on every run and kept while Google's answer still has them, so the file does not
  change every two minutes. `Show-Status` says which of the two works; the 7-day unlock
  removes both with the rest.
- DNS typed in by hand on an adapter is noted before the first change and given back on
  unlock. A VPN adapter gets the filter too, so names that only exist inside a work VPN
  stop resolving while the lock is on.

This version leaves the Windows account an administrator, so it stops the easy ways, not
someone who knows Windows well. Opera's built-in VPN and Tor go around it.

## Tests

Every push runs these before anything is published (`.github/workflows/build.yml`):

- `python3 tools/topics.py && git diff --exit-code`: the generated copies match their source;
- `node tools/pc/test/topics.js`: the example titles through the extension;
- `pwsh tools/pc/test/verdict.ps1 -Src tools/pc/BackLifePC.cmd`: what the watcher closes and
  leaves alone, the example titles again, and that every script inside the file parses;
- `./gradlew testReleaseUnitTest`: the same titles, the website matcher, adult words and night
  hours on the phone.

## Known limits

- No push notifications: the websites don't deliver them inside an embedded browser.
- The networks change their pages often. When something leaks through, update the selectors in
  `app/src/main/java/com/backlife/feed/filters/Filters.kt` and push; the APK rebuilds itself.

## How it works

`NetworkFragment` hosts one WebView per tab. `FilterScript` turns the enabled filters into a
small JavaScript engine that is injected on every navigation: it adds CSS rules, hides feed
cards by selector or by label text, redirects blocked URLs (`/reels/`, `/shorts/…`,
`/marketplace`…) and keeps running through a MutationObserver as the page changes.

## Build locally

```
./gradlew assembleRelease
```

Needs JDK 17+ and the Android SDK (`local.properties` → `sdk.dir`). The release build is
signed with `keystore/backlife.jks` (a throwaway key for this personal app) so every build
installs as an update over the previous one.
