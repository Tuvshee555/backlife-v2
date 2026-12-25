package com.backlife.feed.filters

import com.backlife.feed.Network
import com.backlife.feed.blocker.Topics
import com.backlife.feed.prefs.Prefs
import org.json.JSONArray
import org.json.JSONObject

/** Builds the JavaScript that is injected into a network's WebView. */
object FilterScript {

    fun build(network: Network): String {
        // The Messenger tab is facebook.com too, so it gets Facebook's filters.
        val source = if (network == Network.MESSENGER) Network.FACEBOOK else network
        val enabled = Filters.forNetwork(source).filter { Prefs.isFilterOn(it) }
        val ids = enabled.map { it.id }.toSet()

        val css = StringBuilder()
        val cards = JSONArray()
        val texts = JSONArray()
        val endTexts = JSONArray()
        val kicks = JSONArray()
        val js = JSONArray()
        var noAutoplay = false

        for (f in enabled) {
            for (sel in f.hide) css.append(sel).append("{display:none !important;}\n")
            if (f.css.isNotBlank()) css.append(f.css).append('\n')
            f.cards.forEach { cards.put(it) }
            f.texts.forEach { texts.put(it) }
            f.endTexts.forEach { endTexts.put(it) }
            f.kicks.forEach { kicks.put(JSONObject().put("pattern", it.pattern).put("to", it.to)) }
            if (f.js.isNotBlank()) js.put(f.js)
            if (f.noAutoplay) noAutoplay = true
        }

        // YouTube home/subscriptions redirects depend on each other.
        if (network == Network.YOUTUBE) {
            val homeHidden = "yt_home" in ids
            val subsHidden = "yt_subscriptions" in ids
            if (homeHidden) {
                val to = if (subsHidden) "/feed/library" else "/feed/subscriptions"
                kicks.put(JSONObject().put("pattern", "^/(\\?.*)?$").put("to", to))
            }
            if (subsHidden) {
                val to = if (homeHidden) "/feed/library" else "/"
                kicks.put(JSONObject().put("pattern", "^/feed/subscriptions").put("to", to))
            }
            js.put(topicsScript())
        }

        val cfg = JSONObject()
            .put("network", network.id)
            .put("css", css.toString())
            .put("cards", cards)
            .put("texts", texts)
            .put("endTexts", endTexts)
            .put("kicks", kicks)
            .put("js", js)
            .put("noAutoplay", noAutoplay)

        return CORE.replace("__CFG__", cfg.toString())
    }

    /**
     * Banned topics (Topics.kt) in this tab too: a search for one, or a video whose title says
     * so, leads back to You. The title lags behind the address for a moment after moving on,
     * so it must stand still for two looks.
     */
    internal fun topicsScript(): String {
        fun rx(r: Regex) = "new RegExp(" + JSONObject.quote(r.pattern) + ")"
        return """
            if (!/(^|\.)youtube\.com$/.test(location.hostname)) return;
            var u = new URL(location.href), search = u.pathname === '/results';
            var t = search ? u.searchParams.get('search_query') || '' : u.pathname === '/watch' ? document.title : '';
            var key = u.href + ' ' + t, now = Date.now();
            if (B.topicKey !== key) { B.topicKey = key; B.topicAt = now; }
            if (!t || (!search && now - B.topicAt < 1500)) return;
            t = t.normalize('NFKD').replace(/[\u0300-\u036f]/g, '').replace(/[\u2018\u2019]/g, "'").toLowerCase();
            var chess = ${rx(Topics.CHESS)}.test(t);
            if (${rx(Topics.SPORTS)}.test(chess ? t.replace(/\bworld cup\b/g, ' ') : t) || (!chess && ${rx(Topics.GAMING)}.test(t))) location.replace('/feed/you');
        """.trimIndent()
    }

    /**
     * The engine. Installed once per page (survives SPA navigation); later injections just
     * call setConfig() so toggling a filter in settings applies without a reload.
     */
    private val CORE = """
(function () {
  var CFG = __CFG__;
  if (window.__blf) { window.__blf.setConfig(CFG); return; }
  var B = { cfg: CFG, hidden: 0 };
  window.__blf = B;

  var customFns = [];
  function compileCustom() {
    customFns = [];
    (B.cfg.js || []).forEach(function (src) {
      try { customFns.push(new Function('B', src)); } catch (e) {}
    });
  }

  function applyCss() {
    var st = document.getElementById('__blf_css');
    if (!st) {
      st = document.createElement('style');
      st.id = '__blf_css';
      (document.head || document.documentElement).appendChild(st);
    } else if (document.head && st.parentNode !== document.head) {
      document.head.appendChild(st);
    }
    if (st.textContent !== B.cfg.css) st.textContent = B.cfg.css;
  }

  function hide(el) {
    if (!el || el === document.body || el === document.documentElement) return;
    if (el.tagName === 'MAIN' || el.tagName === 'HTML' || el.tagName === 'BODY') return;
    if (el.getAttribute('data-blf') === '1') return;
    el.setAttribute('data-blf', '1');
    el.style.setProperty('display', 'none', 'important');
    B.hidden++;
  }
  B.hide = hide;

  /** Walk up from an element to the feed card (post / list item) that contains it. */
  function cardOf(el) {
    var n = el, prev = el, i;
    var tooTall = window.innerHeight * 1.6;
    for (i = 0; i < 25 && n; i++) {
      var p = n.parentElement;
      if (!p || p === document.body || p === document.documentElement) {
        // Reached the page root. Never hide a root that fills the screen (that is the whole app).
        return (n !== el && n.offsetHeight >= window.innerHeight * 0.9) ? prev : n;
      }
      if (n !== el && n.offsetHeight > tooTall) return prev;
      if (n.tagName === 'ARTICLE') return n;
      var role = p.getAttribute('role');
      if (role === 'feed' || role === 'main' || p.tagName === 'MAIN' ||
          p.getAttribute('data-type') === 'vscroller' || p.id === 'contents' || p.id === 'items') return n;
      if (p.children.length >= 4 && n.offsetHeight > 40) return n;
      prev = n; n = p;
    }
    return el;
  }
  B.cardOf = cardOf;

  function hideCards() {
    (B.cfg.cards || []).forEach(function (sel) {
      var els; try { els = document.querySelectorAll(sel); } catch (e) { return; }
      els.forEach(function (el) {
        if (el.closest('[data-blf="1"]')) return;
        hide(cardOf(el));
      });
    });
  }

  function normalize(s) { return s.replace(/\s+/g, ' ').trim().toLowerCase(); }
  var textWords = [], endWords = [], wordsSrc = null, endSrc = null;
  function hideTexts() {
    var words = B.cfg.texts || [], ends = B.cfg.endTexts || [];
    if (!words.length && !ends.length) return;
    if (wordsSrc !== words) { textWords = words.map(normalize); wordsSrc = words; }
    if (endSrc !== ends) { endWords = ends.map(normalize); endSrc = ends; }
    var els = document.querySelectorAll('span, h1, h2, h3, h4, h5, strong, b, a, div[dir="auto"]');
    for (var i = 0; i < els.length; i++) {
      var el = els[i];
      var raw = el.textContent || '';
      if (raw.length > 48 || raw.length < 2) continue;
      if (el.closest('[data-blf="1"]')) continue;
      var t = normalize(raw);
      var isWord = textWords.indexOf(t) >= 0, isEnd = endWords.indexOf(t) >= 0;
      if (!isWord && !isEnd && raw.length > 3) {
        // Sites sometimes pad labels with hidden letters; innerText ignores invisible ones.
        var it = normalize(el.innerText || '');
        if (it !== t && it.length > 1) { isWord = textWords.indexOf(it) >= 0; isEnd = endWords.indexOf(it) >= 0; }
      }
      if (isWord || isEnd) {
        var card = cardOf(el);
        if (isEnd) card.setAttribute('data-blf-end', '1');
        hide(card);
      }
    }
  }

  /** Everything after an "end of feed" marker is hidden: no infinite scroll. */
  function cutAfterEnd() {
    document.querySelectorAll('[data-blf-end="1"]').forEach(function (m) {
      var s = m.nextElementSibling;
      while (s) { hide(s); s = s.nextElementSibling; }
    });
  }

  function resolveKick(path) {
    // Signing in passes through Google's own pages, which are not the site's.
    if (/^(accounts|consent)\.(google|youtube)\./.test(location.hostname)) return null;
    var ks = B.cfg.kicks || [];
    for (var i = 0; i < ks.length; i++) {
      var re; try { re = new RegExp(ks[i].pattern, 'i'); } catch (e) { continue; }
      var m = path.match(re);
      if (m) {
        var to = ks[i].to.replace(/\$(\d)/g, function (_, d) { return m[+d] || ''; });
        if (to && to !== path) return to;
      }
    }
    return null;
  }
  var lastKick = 0;
  function checkUrl() {
    var path = location.pathname + location.search;
    var to = resolveKick(path);
    if (to) {
      var now = Date.now();
      if (now - lastKick < 1500) return true; // avoid redirect storms
      lastKick = now;
      location.replace(to);
      return true;
    }
    return false;
  }
  B.checkUrl = checkUrl;

  ['pushState', 'replaceState'].forEach(function (k) {
    var orig = history[k];
    if (!orig) return;
    history[k] = function () {
      var r = orig.apply(this, arguments);
      setTimeout(checkUrl, 0); setTimeout(tick, 60);
      return r;
    };
  });
  window.addEventListener('popstate', function () { setTimeout(checkUrl, 0); setTimeout(tick, 60); });

  // Catch taps on blocked links before the site's own router handles them.
  document.addEventListener('click', function (e) {
    var t = e.target;
    var a = t && t.closest ? t.closest('a[href]') : null;
    if (!a) return;
    var href = a.getAttribute('href'); if (!href) return;
    var u; try { u = new URL(href, location.href); } catch (err) { return; }
    if (u.origin !== location.origin) return;
    var to = resolveKick(u.pathname + u.search);
    if (to) { e.preventDefault(); e.stopPropagation(); location.href = to; }
  }, true);

  // Autoplay off: a video may only start within ~1.2s of a tap.
  var lastTap = 0;
  document.addEventListener('pointerdown', function () { lastTap = Date.now(); }, true);
  document.addEventListener('touchstart', function () { lastTap = Date.now(); }, true);
  document.addEventListener('play', function (e) {
    if (!B.cfg.noAutoplay) return;
    var v = e.target;
    if (!v || v.tagName !== 'VIDEO') return;
    if (Date.now() - lastTap < 1200) return;
    try { v.pause(); } catch (err) {}
  }, true);

  var pending = false;
  function tick() {
    pending = false;
    try {
      applyCss();
      hideCards();
      hideTexts();
      cutAfterEnd();
      for (var i = 0; i < customFns.length; i++) { try { customFns[i](B); } catch (e) {} }
    } catch (e) {}
  }
  B.tick = tick;
  function schedule() { if (pending) return; pending = true; setTimeout(tick, 200); }

  B.setConfig = function (c) { B.cfg = c; compileCustom(); applyCss(); checkUrl(); tick(); };

  try {
    new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
  } catch (e) {}
  setInterval(tick, 2000);
  setInterval(checkUrl, 500);
  document.addEventListener('DOMContentLoaded', tick);

  compileCustom(); applyCss(); checkUrl(); tick();
})();
""".trimIndent()
}
