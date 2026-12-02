// BackLife on YouTube: only search and You, as on the phone.
(function () {
  'use strict';
  var BL = window.BL;
  var YOU = '/feed/you';
  if (BL.nightGuard('YouTube')) return; // nothing else matters until morning; the page reloads then anyway

  // Where an address must not be opened, the reason. Otherwise null.
  function refuse(u) {
    var p = u.pathname;
    if (p === '/' || p === '/index') return 'Home is off';
    if (/^\/(shorts|hashtag\/shorts|feed\/shorts)(\/|$)/.test(p)) return 'Shorts are off';
    if (/^\/(feed\/(subscriptions|trending|explore|storefront|news_destination|sports)|gaming)(\/|$)/.test(p)) return 'That feed is off';
    if (u.searchParams.get('list') === 'LL') return 'Liked videos is off';
    if (p === '/results') {
      var topic = BL.banned(u.searchParams.get('search_query') || '');
      if (topic) return topic + ' is off';
    }
    return null;
  }

  var judged = '';   // the video id the topic check has already passed
  var current = '';  // the video id in the address now
  function videoId(u) { return u.pathname === '/watch' ? (u.searchParams.get('v') || '') : ''; }

  BL.onUrl(function (u) {
    if (BL.isNight()) return;
    var why = refuse(u);
    if (why) { BL.go(YOU, 'BackLife: ' + why); return; }
    BL.unblock(); // a new page: whatever was covered is gone
    current = videoId(u);
    judged = '';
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
    if (!v || !current || v.id !== current || judged === v.id || BL.blocked()) return;
    var text = [v.title, v.author, (v.keywords || []).join(' | ')].join(' | ');
    var topic = BL.banned(text);
    // YouTube's own "Gaming" category counts too, unless it is chess, which is filed there.
    if (!topic && v.category === 'Gaming' && !BL.isChess(text)) topic = 'gaming';
    if (topic) ban(topic); else judged = v.id;
  });

  // The same, by what is written on the page, in case the player says nothing.
  var autoplayTries = 0;
  setInterval(function () {
    if (BL.isNight() || !current) return;
    if (!BL.blocked()) {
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
      var text = (card.textContent || '').replace(/\s+/g, ' ').slice(0, 400);
      if (seen.get(card) === text) continue;
      seen.set(card, text);
      if (BL.banned(text)) card.style.setProperty('display', 'none', 'important');
      else if (card.style.display === 'none') card.style.removeProperty('display');
    }
  }
  var due = 0;
  function soon() { if (!due) due = setTimeout(function () { due = 0; sweep(); }, 350); }
  function start() {
    if (!document.body) return setTimeout(start, 50);
    new MutationObserver(soon).observe(document.body, { childList: true, subtree: true });
    sweep();
  }
  start();
})();
