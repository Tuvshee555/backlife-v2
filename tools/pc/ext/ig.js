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
