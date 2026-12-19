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

  // ---- topics: the same word lists as Topics.kt on the phone, written by tools/topics.py
  // >>> lists (written by tools/topics.py; do not edit here)
  var SPORTS = /\b(football|footballers?|soccer|futbol|premier league|champions league|europa league|la liga|serie a|bundesliga|ligue 1|uefa|fifa|world cup|euro 20[0-9][0-9]|copa america|ballon d'?or|el clasico|match highlights|all goals|goals and highlights|transfer news|messi|ronaldo|cristiano|neymar|mbappe|haaland|bellingham|vinicius|lamine yamal|mo salah|de bruyne|harry kane|lewandowski|modric|benzema|zidane|maradona|guardiola|mourinho|klopp|ancelotti|real madrid|fc barcelona|barca|manchester united|man united|man utd|manchester city|man city|liverpool fc|arsenal fc|chelsea fc|tottenham|bayern|psg|juventus|inter milan|ac milan|atletico madrid|dortmund|nfl|super bowl|touchdowns?|quarterbacks?|basketball|nba|wnba|euroleague|fiba|march madness|slam dunk|dunks?|lebron|steph(en)? curry|kobe bryant|michael jordan|giannis|jokic|doncic|kevin durant|wembanyama|lakers|celtics|knicks|golden state warriors|chicago bulls)\b/;
  var CHESS = /\b(chess|lichess|gothamchess|chessbrah|checkmate|grandmasters?|carlsen|hikaru|levy rozman|gukesh|praggnanandhaa|pragg|nepomniachtchi|firouzja|caruana|kasparov|bobby fischer|stockfish|sicilian defen[cs]e|queen'?s gambit|king'?s indian|caro[- ]kann|london system|en passant|agadmator|naroditsky|anna cramling|botez|eric rosen)\b/;
  var GAMING = /\b(gameplay|gaming|gamers?|esports|e-sports|speedruns?|streamers?|twitch (clips?|streams?|streamers?)|video games?|pc games?|mobile games?|battle royale|playstation|ps[45]|xbox|nintendo|cs ?go|cs:go|cs2|cs 1\.6|counter[- ]?strike|standoff 2|faceit|hltv|esea|matchmaking|awp|awper|wallbang|no[- ]?scope|frag ?movie|crosshair|global elite|lineups|eco round|pistol round|1v[2-5]|s1mple|zywoo|m0nesy|monesy|ropz|dev1ce|b1t|aleksib|karrigan|twistzz|elige|stewie2k|coldzera|kennys|olofmeister|sh1ro|ax1le|xantares|woxic|hooxi|dupreeh|xyp9x|gla1ve|mezii|flamez|spinx|torzsi|xertion|siuhy|jimpphat|brollan|w0nderful|zont1x|magixx|donk|techno4k|senzu|mzinho|natus vincere|navi|faze clan|g2 esports|team vitality|astralis|mousesports|mouz|team spirit|virtus\.?pro|team liquid|fnatic|ninjas in pyjamas|eternal fire|mongolz|cloud9|furia esports|esl pro league|esl one|iem (katowice|cologne|rio|dallas|chengdu|sydney)|intel extreme masters|blast premier|pgl|valorant|vct|tenz|aspas|demon1|derke|zekken|f0rsaken|sinatraa|kyedae|shahzam|paper rex|100 thieves|evil geniuses|karmine corp|team heretics|fortnite|minecraft|roblox|gta|pubg|free fire|mobile legends|mlbb|dota|league of legends|lol esports|wild rift|honor of kings|call of duty|warzone 2|cod mobile|codm|apex legends|overwatch|rainbow six|rocket league|genshin|honkai|wuthering waves|zenless|elden ring|dark souls|sekiro|bloodborne|god of war|the last of us|red dead|rdr2|cyberpunk 2077|witcher 3|skyrim|zelda|pokemon|tekken|street fighter|mortal kombat|smash bros|world of warcraft|hearthstone|diablo|starcraft|age of empires|cities skylines|sims 4|tarkov|dayz|battlefield|destiny 2|path of exile|baldur'?s gate|hogwarts legacy|palworld|lethal company|helldivers|marvel rivals|deadlock|terraria|stardew|hollow knight|fall guys|ea fc|ea sports fc|fc 2[4-9]|fifa 2[0-9]|ultimate team|efootball|nba 2k[0-9]*|clash royale|clash of clans|brawl stars)\b/;
  // <<< lists
  // Chess is allowed, and excuses a video from the gaming list.
  BL.isChess = function (text) { return CHESS.test(String(text || '').toLowerCase()); };
  // "sports", "gaming" or null
  BL.banned = function (text) {
    var t = String(text || '').toLowerCase();
    if (SPORTS.test(t)) return 'sports';
    if (GAMING.test(t) && !CHESS.test(t)) return 'gaming';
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
      if (night && !on) { on = true; BL.block(siteName + ' is closed until 06:00', 'Same as on your phone: nothing here at night.'); }
      if (night && on && !BL.blocked()) BL.block(siteName + ' is closed until 06:00', 'Same as on your phone: nothing here at night.');
      if (!night && on) { on = false; BL.unblock(); }
      return night;
    };
    setInterval(check, 5000);
    return check();
  };
})();
