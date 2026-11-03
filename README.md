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

| Tab | Filters |
| --- | --- |
| Instagram | Reels tab (always), Reels in feed, AI posts, Stories, likes & comments, notifications, Explore, ads, suggestions + no infinite scroll, DMs only, autoplay off |
| YouTube | Shorts (always; a Shorts link opens as a normal video), comments, ads (promoted + skipped), home feed, subscriptions, recommendations under videos, autoplay-next |
| Facebook | Watch, Reels in feed, Stories, suggestions, ads, Marketplace, notifications, autoplay off |
| Messages | Your Messenger inbox (facebook.com/messages) with the Facebook filters applied |

Plus: daily time limit per tab (blocked until midnight), passcode for settings, strict
schedule (a time block during which nothing can be loosened), hardcore mode (settings frozen;
turning it off takes 24 h), usage stats and a streak, dark mode.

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
