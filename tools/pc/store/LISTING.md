# Publishing the BackLife extension on the Chrome Web Store

Once it is in the store, Chrome and Brave can be told by policy to install it in every
profile and not let it be removed. Until then it has to be loaded by hand, per profile.

The file to upload is `BackLife-extension.zip` (built from `tools/pc/ext` by the GitHub
workflow and attached to the `latest` release).

## One-time account setup

1. Open https://chrome.google.com/webstore/devconsole and sign in with a Google account.
2. Accept the agreement and pay the one-time US$5 registration fee.
3. In **Account**, fill in a publisher name and verify the contact email.

## Upload

1. **New item** -> upload `BackLife-extension.zip`.
2. Fill in the fields below, section by section, then **Submit for review**.

### Store listing

- **Description** (paste):

  BackLife takes the endless parts out of YouTube, Instagram and Facebook and leaves the
  parts you came for.

  YouTube: the Home feed, Subscriptions feed, Shorts and Liked videos lead to your library
  page instead. Next to a video there are no suggestions, after it no end screen, and
  autoplay stays off. Search works as usual.

  Instagram: Home, Explore, Reels and stories lead to your messages. Search, notifications,
  profiles and messages work as usual.

  Facebook: Home, Reels, Video and Marketplace lead to your notifications. Friends,
  notifications, messages and profiles work as usual.

  TikTok is covered completely.

  It also closes videos on a fixed list of topics (video games, football and basketball), and all
  three sites are closed between 22:00 and 06:00.

  There are no settings, on purpose: the rules are fixed, so there is nothing to switch
  off in a weak moment. It adds a small "~" to the end of the tab title on the pages it
  runs on, which a companion program on the same computer uses to tell that it is active.

  It has no account, sends nothing anywhere and stores nothing.

- **Category:** Well-being (under Lifestyle). If that is not offered, Productivity -> Tools.
- **Language:** English.
- **Store icon:** `tools/pc/ext/icon128.png`.
- **Screenshot:** `tools/pc/store/screenshot-1280x800.png`.

### Privacy

- **Single purpose** (paste): Hides feeds, short videos and suggestions on YouTube,
  Instagram, Facebook and TikTok, and closes videos on a fixed list of topics.
- **Permission justification, host permissions** (paste): The extension has no permissions
  of its own. Its content scripts run only on youtube.com, instagram.com, facebook.com and
  tiktok.com, to hide page elements with CSS and to leave pages such as the Home feed and
  Shorts. One script runs in the page's own context on youtube.com to read the tags and
  category of the video being played from the player, so that videos on the fixed topic
  list can be closed. Nothing is sent off the device.
- **Remote code:** No, I am not using remote code.
- **Data usage:** tick nothing (no data is collected). Tick the three certifications at the
  bottom.
- **Privacy policy URL:** leave empty (none is required when no data is collected). If the
  form insists, use the address of this file on GitHub.

### Distribution

- **Visibility: Unlisted.** Only people with the link can find it.
- **Regions:** all.
- Free.

## After it is approved

Review usually takes from a few hours to a few days. When the item's status is
"Published", open it in the developer console and copy its **Item ID** (32 letters). That
ID goes into `tools/pc/BackLifePC.cmd`, which then makes Chrome and Brave install the
extension by policy. The unpacked copy and the developer-mode step are no longer needed.

To publish a change later (for example new words on the topic list): raise `"version"` in
`tools/pc/ext/manifest.json`, upload the new zip under **Package -> Upload new package**,
and submit again.
