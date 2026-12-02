// BackLife on Facebook: friends, notifications, messages, search and profiles. No Home
// feed, no Reels, no Video, no Marketplace, no stories. A reel opened from a message may
// be watched.
(function () {
  'use strict';
  var BL = window.BL;
  var SAFE = '/notifications/';
  if (BL.nightGuard('Facebook')) return;

  function sentReel(id) { try { return sessionStorage.getItem('backlife-reel') === id; } catch (e) { return false; } }
  function allowReel(id) { try { sessionStorage.setItem('backlife-reel', id); } catch (e) {} }

  function refuse(u, cameFrom) {
    var p = u.pathname;
    if (p === '/' || p === '/home.php') return 'Home is off';
    var m = /^\/reel\/([^/]+)/.exec(p);
    if (m) {
      var fromChat = /^\/messages(\/|$)/.test(cameFrom || '');
      if (!fromChat) {
        try {
          var r = new URL(document.referrer);
          fromChat = /(^|\.)messenger\.com$/.test(r.hostname) || /^\/messages(\/|$)/.test(r.pathname);
        } catch (e) {}
      }
      if (fromChat) allowReel(m[1]);
      return sentReel(m[1]) ? null : 'Reels are off';
    }
    if (/^\/(reel|reels|watch|marketplace|stories|gaming)(\/|$)/.test(p)) return 'That part is off';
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
