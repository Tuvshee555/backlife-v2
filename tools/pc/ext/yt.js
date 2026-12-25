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
