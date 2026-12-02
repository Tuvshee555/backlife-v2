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
  var MARK = ' ~';
  function mark() {
    var t = document.title;
    if (t && t.slice(-MARK.length) !== MARK) document.title = t + MARK;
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

  // ---- topics: the same word lists as Topics.kt on the phone. Keep them alike.
  var MANHWA = /\b(manhwa|manhwas|manhua|manhuas|manga|mangas|webtoon|webtoons|donghua|isekai|murim|webnovel|regressor|web novel|light novel|reincarnated|max[- ]level|(?<!['\u2019])(sss|ss|s|f)[- ]rank(ed|er)?|(anime|comic|comics) recap|recap (anime|comic|comics))\b/;
  var GAMING = /\b(cs ?go|cs:go|cs2|counter[- ]?strike|valorant|fortnite|minecraft|roblox|gta|pubg|free fire|mobile legends|mlbb|dota|league of legends|call of duty|apex legends|overwatch|genshin|honkai|elden ring|ea fc|efootball|clash royale|clash of clans|brawl stars|gameplay|gaming|gamer|gamers|speedrun|speedruns|esports|e-sports|faceit|playstation|ps5|xbox|nintendo|video games?|pc games?|mobile games?)\b/;
  var CHESS = /\b(chess|lichess|checkmate|grandmaster|gothamchess|magnus|hikaru)\b/;
  BL.isChess = function (text) { return CHESS.test(String(text || '').toLowerCase()); };
  // "manhwa", "gaming" or null
  BL.banned = function (text) {
    var t = String(text || '').toLowerCase();
    if (MANHWA.test(t)) return 'manhwa';
    if (GAMING.test(t) && !CHESS.test(t)) return 'gaming';
    return null;
  };

  // ---- night: 22:00 to 06:00, as on the phone (NightBlock.kt)
  BL.isNight = function () {
    var h = new Date().getHours();
    return h >= 22 || h < 6;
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
  BL.blocked = function () { return !!cover; };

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
      if (night && !on) { on = true; BL.block(siteName + ' is closed until 06:00', 'Same as on your phone: nothing here from 22:00 to 06:00.'); }
      if (night && on && !BL.blocked()) BL.block(siteName + ' is closed until 06:00', 'Same as on your phone: nothing here from 22:00 to 06:00.');
      if (!night && on) { on = false; BL.unblock(); }
      return night;
    };
    setInterval(check, 5000);
    return check();
  };
})();
