package com.backlife.feed.filters

import com.backlife.feed.Network
import com.backlife.feed.Network.FACEBOOK
import com.backlife.feed.Network.INSTAGRAM
import com.backlife.feed.Network.YOUTUBE

/**
 * The filter catalog. Selectors target the *mobile web* versions of each site
 * (instagram.com, m.youtube.com, m.facebook.com) as loaded with a phone user-agent.
 *
 * Sites change their markup often. Prefer stable hooks: hrefs, aria-labels, custom element
 * names (YouTube) and visible label text, never obfuscated class names.
 */
object Filters {

    private val SPONSORED = listOf(
        "Sponsored", "Patrocinado", "Publicidad", "Publicité", "Sponsorisé", "Gesponsert",
        "Sponsorizzato", "Реклама", "Ивээн тэтгэсэн", "Sponsorlu", "Sponsorowane", "Gesponsord",
        "Patrocinada", "広告", "광고", "赞助内容", "贊助",
    )

    // ------------------------------------------------------------------ Instagram
    private val instagram = listOf(
        Filter(
            id = "ig_nag", network = INSTAGRAM,
            title = "Hide 'Use the app' banners", summary = "Instagram's prompts to install the official app.",
            defaultOn = true, alwaysOn = true,
            hide = listOf(
                "a[href*=\"play.google.com\"]", "a[href^=\"intent://\"]",
                "div:has(> a[href*=\"play.google.com/store/apps/details?id=com.instagram\"])",
            ),
            texts = listOf("Use the app", "Open app", "Open the app", "Get the app", "Install app", "Open Instagram", "Get Instagram"),
        ),
        Filter(
            id = "ig_dms_only", network = INSTAGRAM,
            title = "Messages only", summary = "Instagram is a messaging app: every page except Direct bounces back to your inbox. No feed, no explore, no profiles.",
            defaultOn = true, alwaysOn = true,
            hide = listOf(
                "a[href=\"/\"]", "a[href=\"/explore/\"]", "a[href=\"/explore/search/\"]", "a[href^=\"/reels\"]",
                "a:has(> svg[aria-label=\"Home\"])", "a:has(> svg[aria-label=\"Search\"])", "a:has(> svg[aria-label=\"Explore\"])",
                "a:has(> svg[aria-label=\"Reels\"])", "a:has(> svg[aria-label=\"New post\"])",
                "div[role=\"button\"]:has(> svg[aria-label=\"New post\"])", "div[role=\"button\"]:has(> svg[aria-label=\"Home\"])",
                "svg[aria-label=\"New post\"]", "svg[aria-label=\"Home\"]",
            ),
            kicks = listOf(Kick("^/(?!direct/|accounts/|challenge|two_factor|auth_platform|api/|login|oauth|session/|logout|privacy|terms|legal)", "/direct/inbox/")),
        ),
        Filter(
            id = "ig_reels_tab", network = INSTAGRAM,
            title = "Hide Reels tab", summary = "The Reels button and the Reels page are gone.",
            defaultOn = true, alwaysOn = true,
            hide = listOf(
                "a[href=\"/reels/\"]", "a[href^=\"/reels/\"]", "a[href=\"/reels\"]",
                "a:has(> svg[aria-label=\"Reels\"])", "div[role=\"button\"]:has(> svg[aria-label=\"Reels\"])",
            ),
            kicks = listOf(Kick("^/reels(/|$)", "/")),
        ),
        Filter(
            id = "ig_reels_feed", network = INSTAGRAM,
            title = "Hide Reels in the feed", summary = "Reels posted by people you follow and suggested Reels disappear from the home feed.",
            defaultOn = true,
            hide = listOf(
                "article:has(a[href^=\"/reel/\"])",
                "article:has(svg[aria-label=\"Clip\"])",
                "article:has(svg[aria-label=\"Reel\"])",
                "a[href^=\"/reel/\"]",
                "div:has(> div > a[href^=\"/reel/\"])",
            ),
            cards = listOf("a[href^=\"/reel/\"]", "svg[aria-label=\"Clip\"]", "svg[aria-label=\"Reel\"]"),
            texts = listOf("Suggested reels", "Reels"),
            kicks = listOf(Kick("^/reel/", "/")),
            // Reels in the home feed are tall portrait videos (9:16). Normal video posts are
            // square or 4:5. Only applied on the feed itself, never on a single post page.
            js = """
                if (location.pathname !== '/') return;
                document.querySelectorAll('video').forEach(function (v) {
                  if (v.closest('[data-blf="1"]')) return;
                  var r = v.getBoundingClientRect();
                  var ratio = r.width > 0 ? r.height / r.width : (v.videoWidth > 0 ? v.videoHeight / v.videoWidth : 0);
                  if (ratio > 1.45) B.hide(B.cardOf(v));
                });
            """.trimIndent(),
        ),
        Filter(
            id = "ig_ai_posts", network = INSTAGRAM,
            title = "Hide AI posts", summary = "Posts labelled as made with AI.",
            hide = listOf(
                "article:has(svg[aria-label=\"AI info\"])",
                "article:has(a[href*=\"ai_info\"])",
                "article:has(a[href*=\"ai-info\"])",
            ),
            texts = listOf("Made with AI", "AI info", "AI-generated", "Imagined with AI"),
        ),
        Filter(
            id = "ig_stories", network = INSTAGRAM,
            title = "Hide Stories", summary = "The stories tray at the top of the feed and story pages.",
            hide = listOf("a[href^=\"/stories/\"]", "div[role=\"presentation\"]:has(> div > a[href^=\"/stories/\"])"),
            js = """
                document.querySelectorAll('a[href^="/stories/"]').forEach(function (a) {
                  if (a.closest('[data-blf="1"]')) return;
                  var c = a.closest('ul') || a.closest('[role="menu"]') || a.closest('[role="list"]');
                  if (c && c.offsetHeight < window.innerHeight * 0.6) B.hide(c);
                });
            """.trimIndent(),
            kicks = listOf(Kick("^/stories/", "/")),
        ),
        Filter(
            id = "ig_likes_comments", network = INSTAGRAM,
            title = "Hide likes and comments", summary = "No like counts, like/comment buttons or comment threads.",
            hide = listOf(
                "a[href*=\"/liked_by/\"]", "span:has(> a[href*=\"/liked_by/\"])",
                "section:has(> div > span > a[href*=\"/liked_by/\"])",
                "a[href*=\"/comments/\"]", "a[href\$=\"/comments/\"]",
                "svg[aria-label=\"Like\"]", "svg[aria-label=\"Unlike\"]", "svg[aria-label=\"Comment\"]",
                "div[role=\"button\"]:has(> svg[aria-label=\"Like\"])",
                "div[role=\"button\"]:has(> svg[aria-label=\"Unlike\"])",
                "div[role=\"button\"]:has(> svg[aria-label=\"Comment\"])",
                "button:has(svg[aria-label=\"Like\"])", "button:has(svg[aria-label=\"Comment\"])",
                "article form:has(textarea)", "article section:has(> form textarea)",
                "ul:has(> li > div[role=\"button\"] svg[aria-label=\"Like\"])",
            ),
            kicks = listOf(Kick("^/p/([^/]+)/comments/?", "/p/$1/")),
        ),
        Filter(
            id = "ig_notifications", network = INSTAGRAM,
            title = "Hide notifications", summary = "The heart/notifications button and the activity page.",
            hide = listOf(
                "a[href=\"/accounts/activity/\"]", "a[href^=\"/accounts/activity\"]",
                "a:has(> svg[aria-label=\"Notifications\"])", "div[role=\"button\"]:has(> svg[aria-label=\"Notifications\"])",
                "svg[aria-label=\"Notifications\"]",
            ),
            kicks = listOf(Kick("^/accounts/activity", "/")),
        ),
        Filter(
            id = "ig_explore", network = INSTAGRAM,
            title = "Hide Explore", summary = "The Explore grid. Search still works through the search page.",
            hide = listOf("a[href=\"/explore/\"]", "a[href=\"/explore\"]", "a:has(> svg[aria-label=\"Explore\"])"),
            kicks = listOf(Kick("^/explore/?(\\?.*)?$", "/explore/search/")),
        ),
        Filter(
            id = "ig_ads", network = INSTAGRAM,
            title = "Hide ads", summary = "Sponsored posts are removed from the feed.",
            defaultOn = true,
            texts = SPONSORED,
            cards = listOf("article a[href*=\"/ads/about\"]"),
        ),
        Filter(
            id = "ig_suggestions", network = INSTAGRAM,
            title = "Hide suggestions and stop infinite scroll", summary = "No 'Suggested for you' accounts, and the feed ends where posts from people you follow end.",
            defaultOn = true,
            hide = listOf("a[href^=\"/explore/people\"]", "div:has(> a[href^=\"/explore/people/\"])"),
            cards = listOf("a[href^=\"/explore/people\"]"),
            texts = listOf(
                "Suggested for you", "Suggested threads", "Accounts you might like", "Suggested accounts",
                "Sugerencias para ti", "Suggestions pour vous", "Vorschläge für dich",
            ),
            endTexts = listOf("Suggested posts", "Publicaciones sugeridas", "Publications suggérées", "Vorgeschlagene Beiträge", "You're all caught up", "Estás al día"),
        ),
        Filter(
            id = "ig_autoplay", network = INSTAGRAM,
            title = "Autoplay off", summary = "Videos only play when you tap them.",
            noAutoplay = true,
        ),
    )

    // ------------------------------------------------------------------ YouTube
    private val youtube = listOf(
        Filter(
            id = "yt_nag", network = YOUTUBE,
            title = "Hide 'Open app' prompts", summary = "YouTube's prompts to open the official app.",
            defaultOn = true, alwaysOn = true,
            hide = listOf(
                "ytm-mealbar-promo-renderer", "ytm-app-upsell-renderer", "a[href^=\"intent://\"]",
                "a[href*=\"play.google.com\"]", "ytm-mobile-topbar-renderer a[href*=\"youtube.com/app\"]",
                "button[aria-label=\"Open App\"]", "button[aria-label=\"Open app\"]",
            ),
            texts = listOf("Open App", "Open app", "Get the YouTube app", "Use the app"),
        ),
        Filter(
            id = "yt_shorts", network = YOUTUBE,
            title = "Hide Shorts", summary = "Shorts shelves, the Shorts tab and Shorts in search are gone. A Shorts link opens as a normal video.",
            defaultOn = true, alwaysOn = true,
            hide = listOf(
                "ytm-reel-shelf-renderer", "ytm-rich-section-renderer:has(ytm-reel-shelf-renderer)",
                "ytm-shorts-lockup-view-model", "ytm-shorts-lockup-view-model-v2", "ytm-reel-item-renderer",
                "a[href^=\"/shorts/\"]", "a[href^=\"/shorts\"]",
                "ytm-pivot-bar-item-renderer:has(.pivot-shorts)", "ytm-pivot-bar-item-renderer:has([aria-label=\"Shorts\"])",
                "ytm-rich-item-renderer:has(a[href^=\"/shorts/\"])",
                "ytm-video-with-context-renderer:has(a[href^=\"/shorts/\"])",
                "ytm-compact-video-renderer:has(a[href^=\"/shorts/\"])",
                "ytm-item-section-renderer:has(> lazy-list > ytm-reel-shelf-renderer)",
                "ytm-chip-cloud-chip-renderer:has([aria-label=\"Shorts\"])",
                "yt-tab-shape[tab-title=\"Shorts\"]", "tp-yt-paper-tab:has([tab-title=\"Shorts\"])",
                "grid-shelf-view-model:has(a[href^=\"/shorts/\"])", "ytm-shorts-shelf",
                "ytm-rich-grid-slim-media:has(a[href^=\"/shorts/\"])",
            ),
            kicks = listOf(Kick("^/shorts/([A-Za-z0-9_-]+)", "/watch?v=$1"), Kick("^/shorts/?$", "/feed/you")),
        ),
        Filter(
            id = "yt_you_only", network = YOUTUBE,
            title = "Search and You only", summary = "No Home, no Subscriptions, no Trending. You get the You page (history, playlists, saved), search, and the videos you open.",
            defaultOn = true, alwaysOn = true,
            hide = listOf(
                // Bottom bar: everything except "You".
                "ytm-pivot-bar-item-renderer:has(.pivot-home)", "ytm-pivot-bar-item-renderer:has([aria-label=\"Home\"])",
                "ytm-pivot-bar-item-renderer:has(.pivot-subs)", "ytm-pivot-bar-item-renderer:has([aria-label=\"Subscriptions\"])",
                "ytm-pivot-bar-item-renderer:has(.pivot-shorts)", "ytm-pivot-bar-item-renderer:has([aria-label=\"Shorts\"])",
                "ytm-pivot-bar-item-renderer:has(.pivot-w2w)", "ytm-pivot-bar-item-renderer:has([aria-label=\"Create\"])",
                "ytm-pivot-bar-item-renderer:has(a[href=\"/\"])", "ytm-pivot-bar-item-renderer:has(a[href=\"/feed/subscriptions\"])",
                "a[href=\"/\"]", "a[href=\"/feed/subscriptions\"]", "a[href=\"/feed/trending\"]", "a[href=\"/feed/explore\"]",
                "ytm-item-section-renderer[section-identifier=\"related-items\"]",
                "ytm-item-section-renderer[section-identifier=\"related-items-chips\"]",
                ".ytp-endscreen-content", ".ytp-ce-element", ".ytp-suggestion-set", "ytm-watch-next-feed",
            ),
            kicks = listOf(
                Kick("^/(playlist|watch)\\?(.*&)?list=LL(&|$)", "/feed/you"), // Liked videos
                Kick(
                    "^/(?!feed/you|feed/library|feed/history|feed/playlists|feed/downloads|feed/channels|feed/storefront|playlist|watch|results|channel/|c/|user/|@|signin|logout|account|select_site|oops|premium|paid_memberships|sw\\.js|youtubei|api/|embed|redirect|post/|hashtag|source|upload|create|live_chat|supported_browsers|t/|howyoutubeworks|error)",
                    "/feed/you",
                ),
            ),
            js = """
                var t = document.querySelector('ytm-autonav-toggle-button-renderer button[aria-pressed="true"], .ytm-autonav-toggle-button-container[aria-pressed="true"], .ytp-autonav-toggle-button[aria-checked="true"]');
                if (t) { try { t.click(); } catch (e) {} }
                // Bottom bar, independent of YouTube's element names: find every item in the
                // bottom 25% of the screen labelled Home / Subscriptions / Shorts / Create and
                // hide that item. "You" is the only one left.
                var kill = { home: 1, subscriptions: 1, shorts: 1, create: 1, library: 1, explore: 1, trending: 1 };
                document.querySelectorAll('a, button, div[role="tab"], div[role="button"], ytm-pivot-bar-item-renderer').forEach(function (el) {
                  if (el.closest('[data-blf="1"]')) return;
                  var t = (el.textContent || '').trim().toLowerCase();
                  if (!kill[t]) return;
                  var r = el.getBoundingClientRect();
                  if (r.height === 0 || r.top < window.innerHeight * 0.72 || r.height > 120) return; // not in a bottom bar
                  // Climb to the bar (full width, short), remember the child of it that holds this label.
                  var item = el, p = el.parentElement, i;
                  for (i = 0; p && i < 8; i++) {
                    var pr = p.getBoundingClientRect();
                    if (pr.width > window.innerWidth * 0.9 && pr.height < 140 && p.children.length >= 2) { B.hide(item); return; }
                    item = p; p = p.parentElement;
                  }
                  B.hide(el);
                });
            """.trimIndent(),
        ),
        Filter(
            id = "yt_comments", network = YOUTUBE,
            title = "Hide comments", summary = "No comment section under videos.",
            hide = listOf(
                "ytm-comment-section-renderer", "ytm-comments-entry-point-header-renderer",
                "ytm-item-section-renderer[section-identifier=\"comments-entry-point\"]",
                "ytm-item-section-renderer[section-identifier=\"comment-item-section\"]",
                "ytm-engagement-panel[engagement-panel-id*=\"comments\"]",
                "ytm-engagement-panel-section-list-renderer[target-id*=\"comments\"]",
                "#comments", "ytm-comments-simplebox-renderer", "ytm-comment-replies-renderer",
            ),
        ),
        Filter(
            id = "yt_ads", network = YOUTUBE,
            title = "Hide ads", summary = "Promoted videos are hidden and video ads are skipped.",
            defaultOn = true,
            hide = listOf(
                "ytm-promoted-video-renderer", "ytm-promoted-sparkles-web-renderer",
                "ytm-promoted-sparkles-text-search-renderer", "ytm-promoted-sparkles-text-landscape-renderer",
                "ytm-companion-ad-renderer", "ytm-ad-slot-renderer", "ytm-rich-item-renderer:has(ytm-ad-slot-renderer)",
                "ytm-item-section-renderer:has(> lazy-list > ytm-ad-slot-renderer)",
                ".ytp-ad-overlay-container", ".ytp-ad-text-overlay", "ytm-masthead-ad", "ytm-mealbar-promo-renderer",
                "ytm-statement-banner-renderer", "ytm-brand-video-singleton-renderer", "ytm-brand-video-shelf-renderer",
                "ytm-in-feed-ad-layout-renderer", "ytm-banner-promo-renderer", "ytm-rich-item-renderer:has(ad-slot-renderer)",
                "ad-slot-renderer", "ytm-rich-item-renderer:has(ytm-promoted-video-renderer)",
            ),
            js = """
                var sk = document.querySelector('.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-ad-skip-button-container button, button[class*="skip-ad"]');
                if (sk) { try { sk.click(); } catch (e) {} }
                var p = document.querySelector('.html5-video-player.ad-showing, .html5-video-player.ad-interrupting');
                if (p) { var v = p.querySelector('video'); if (v && isFinite(v.duration) && v.duration > 0) { try { v.currentTime = v.duration; } catch (e) {} } }
            """.trimIndent(),
        ),
        Filter(
            id = "yt_home", network = YOUTUBE,
            title = "Hide home feed", summary = "The recommended-videos home page is replaced by Subscriptions (or Library if that is hidden too).",
            hide = listOf("ytm-pivot-bar-item-renderer:has(.pivot-home)", "ytm-pivot-bar-item-renderer:has([aria-label=\"Home\"])"),
            // The kick target is filled in by FilterScript depending on yt_subscriptions.
        ),
        Filter(
            id = "yt_subscriptions", network = YOUTUBE,
            title = "Hide subscriptions feed", summary = "The Subscriptions tab and page are gone; you watch what you search for.",
            hide = listOf("ytm-pivot-bar-item-renderer:has(.pivot-subs)", "ytm-pivot-bar-item-renderer:has([aria-label=\"Subscriptions\"])"),
        ),
        Filter(
            id = "yt_related", network = YOUTUBE,
            title = "Hide recommendations under videos", summary = "No 'up next' list or end-screen suggestions while watching.",
            hide = listOf(
                "ytm-item-section-renderer[section-identifier=\"related-items\"]",
                "ytm-item-section-renderer[section-identifier=\"related-items-chips\"]",
                ".ytp-endscreen-content", ".ytp-ce-element", ".ytp-suggestion-set", "ytm-watch-next-feed",
            ),
        ),
        Filter(
            id = "yt_autonext", network = YOUTUBE,
            title = "Stop autoplay of the next video", summary = "Keeps the 'autoplay next' switch off.",
            js = """
                var t = document.querySelector('ytm-autonav-toggle-button-renderer button[aria-pressed="true"], .ytm-autonav-toggle-button-container[aria-pressed="true"], .ytp-autonav-toggle-button[aria-checked="true"]');
                if (t) { try { t.click(); } catch (e) {} }
            """.trimIndent(),
        ),
    )

    // ------------------------------------------------------------------ Facebook
    private val facebook = listOf(
        Filter(
            id = "fb_nag", network = FACEBOOK,
            title = "Hide 'Get Facebook' banners", summary = "Facebook's prompts to install the official apps.",
            defaultOn = true, alwaysOn = true,
            hide = listOf(
                "a[href*=\"play.google.com\"]", "a[href^=\"intent://\"]", "a[href^=\"fb://\"]",
                "div:has(> a[href*=\"play.google.com/store/apps/details?id=com.facebook\"])",
            ),
            texts = listOf(
                "Get Facebook for Android and browse faster.", "Get Facebook for Android", "Open Facebook",
                "Use the app", "Open app", "Get Messenger", "Open Messenger", "Install app",
            ),
        ),
        Filter(
            id = "fb_search_only", network = FACEBOOK,
            title = "Search only", summary = "The home feed is covered by a wall and can't scroll. Watch, Reels, Stories, Marketplace, the groups feed and memories bounce away. Search works, and so do the pages, groups and profiles you search for.",
            defaultOn = true, alwaysOn = true,
            hide = listOf("a[aria-label=\"Home\"]", "div[role=\"button\"][aria-label=\"Home\"]", "a[href=\"/\"]", "a[href^=\"/?ref=\"]", "a[href=\"/home.php\"]"),
            kicks = listOf(
                Kick("^/(watch|reels?|stories|marketplace|gaming|videos|memories|dating|groups/feed|groups/discover|groups/joins|groups/?(\\?.*)?$|friends/?(\\?.*)?$|friends/suggestions|events/?(\\?.*)?$|events/discovery|saved/?(\\?.*)?$)", "/search/"),
            ),
            js = """
                var home = /^\/(home\.php)?$/.test(location.pathname);
                var wall = document.getElementById('__blf_wall');
                if (!home) {
                  if (wall) { wall.remove(); document.documentElement.style.removeProperty('overflow'); if (document.body) document.body.style.removeProperty('overflow'); }
                  return;
                }
                document.documentElement.style.setProperty('overflow', 'hidden', 'important');
                if (document.body) document.body.style.setProperty('overflow', 'hidden', 'important');
                if (wall || !document.body) return;
                var dark = window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches;
                wall = document.createElement('div');
                wall.id = '__blf_wall';
                wall.setAttribute('style', 'position:fixed;left:0;right:0;top:0;bottom:0;z-index:2147483647;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:14px;padding:32px;box-sizing:border-box;text-align:center;font-family:system-ui,sans-serif;background:' + (dark ? '#0f1114' : '#f5f6f7') + ';color:' + (dark ? '#e7e9ec' : '#1c1e21'));
                function btn(label, href) {
                  var a = document.createElement('a'); a.textContent = label; a.href = href;
                  a.setAttribute('style', 'display:block;width:100%;max-width:320px;padding:14px;border-radius:12px;text-decoration:none;font-size:17px;font-weight:600;background:#1e8e5a;color:#fff');
                  return a;
                }
                var h = document.createElement('div'); h.textContent = 'No feed here.'; h.setAttribute('style', 'font-size:26px;font-weight:700;margin-bottom:4px');
                var p = document.createElement('div'); p.textContent = 'Search for what you came for.'; p.setAttribute('style', 'font-size:15px;opacity:.7;margin-bottom:12px');
                wall.appendChild(h); wall.appendChild(p);
                wall.appendChild(btn('Search', '/search/'));
                wall.appendChild(btn('Menu', '/bookmarks/'));
                wall.appendChild(btn('My profile', '/me/'));
                document.body.appendChild(wall);
            """.trimIndent(),
        ),
        Filter(
            id = "fb_watch", network = FACEBOOK,
            title = "Hide Watch", summary = "The Video/Watch tab and page.",
            defaultOn = true,
            hide = listOf(
                "a[href^=\"/watch\"]", "a[aria-label=\"Video\"]", "a[aria-label=\"Watch\"]",
                "div[role=\"button\"][aria-label=\"Video\"]", "div[aria-label=\"Video\"][role=\"tab\"]",
            ),
            kicks = listOf(Kick("^/watch", "/")),
        ),
        Filter(
            id = "fb_reels", network = FACEBOOK,
            title = "Hide Reels in the feed", summary = "Reels, Reels shelves and the Reels tab are removed.",
            defaultOn = true,
            hide = listOf(
                "a[href^=\"/reel/\"]", "a[href^=\"/reels/\"]", "a[aria-label=\"Reels\"]",
                "div[role=\"button\"][aria-label=\"Reels\"]", "div[aria-label=\"Reels\"][role=\"tab\"]",
            ),
            cards = listOf("a[href^=\"/reel/\"]", "a[href^=\"/reels/\"]", "a[href*=\"/reels/\"]"),
            texts = listOf("Reels and short videos", "Suggested Reels", "Reels"),
            kicks = listOf(Kick("^/reels?(/|$)", "/")),
        ),
        Filter(
            id = "fb_stories", network = FACEBOOK,
            title = "Hide Stories", summary = "The stories row and story pages.",
            hide = listOf("a[href^=\"/stories/\"]", "[aria-label=\"Stories\"]", "[aria-label=\"Stories tray\"]", "div[data-pagelet=\"Stories\"]"),
            texts = listOf("Create story", "Create Story", "Your story"),
            js = """
                document.querySelectorAll('a[href^="/stories/"]').forEach(function (a) {
                  if (a.closest('[data-blf="1"]')) return;
                  var c = a.closest('ul') || a.closest('[role="list"]');
                  if (c && c.offsetHeight < window.innerHeight * 0.6) B.hide(c);
                });
            """.trimIndent(),
            kicks = listOf(Kick("^/stories", "/")),
        ),
        Filter(
            id = "fb_suggestions", network = FACEBOOK,
            title = "Hide suggestions", summary = "'People you may know', suggested groups/pages and 'Suggested for you' posts.",
            defaultOn = true,
            texts = listOf(
                "Suggested for you", "People you may know", "People You May Know", "Suggested groups", "Suggested Groups",
                "Suggested pages", "Suggested Pages", "Groups you may like", "Pages you may like", "Recommended for you",
                "Suggested Reels", "Reels and short videos", "Friend suggestions", "Suggested videos",
            ),
        ),
        Filter(
            id = "fb_ads", network = FACEBOOK,
            title = "Hide ads", summary = "Sponsored posts are removed from the feed.",
            defaultOn = true,
            texts = SPONSORED,
            cards = listOf("a[href*=\"/ads/about\"]", "[aria-label=\"Sponsored\"]", "a[href*=\"ad_id=\"]"),
        ),
        Filter(
            id = "fb_marketplace", network = FACEBOOK,
            title = "Hide Marketplace", summary = "The Marketplace tab and page.",
            defaultOn = true,
            hide = listOf("a[href^=\"/marketplace\"]", "a[aria-label=\"Marketplace\"]", "div[role=\"button\"][aria-label=\"Marketplace\"]"),
            kicks = listOf(Kick("^/marketplace", "/")),
        ),
        Filter(
            id = "fb_notifications", network = FACEBOOK,
            title = "Hide notifications", summary = "The notifications bell and page.",
            hide = listOf("a[href^=\"/notifications\"]", "a[aria-label=\"Notifications\"]", "div[role=\"button\"][aria-label=\"Notifications\"]"),
            kicks = listOf(Kick("^/notifications", "/")),
        ),
        Filter(
            id = "fb_autoplay", network = FACEBOOK,
            title = "Autoplay off", summary = "Videos only play when you tap them.",
            noAutoplay = true,
        ),
    )

    val all: List<Filter> = instagram + youtube + facebook

    fun forNetwork(network: Network): List<Filter> = all.filter { it.network == network }

    fun byId(id: String): Filter? = all.firstOrNull { it.id == id }
}
