package com.backlife.feed.blocker

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class SitesTest {
    private fun blocked(vararg a: String) = a.forEach { assertEquals(it, true, Sites.blocked(it)) }
    private fun allowed(vararg a: String) = a.forEach { assertEquals(it, false, Sites.blocked(it)) }

    @Test fun feedsAreBlocked() = blocked(
        "youtube.com", "m.youtube.com", "https://www.youtube.com/", "m.youtube.com/watch?v=abc", "youtube.com/shorts/xyz",
        "youtu.be/abc", "music.youtube.com", "instagram.com", "www.instagram.com/reels/", "instagram.com/someone/",
        "facebook.com", "m.facebook.com", "https://m.facebook.com/watch/", "fb.watch/abc", "web.facebook.com/reel/1",
        "M.YouTube.com/Watch", "youtube.com:443/feed",
    )

    @Test fun signInAndForwardersPass() = allowed(
        "accounts.youtube.com/accounts/SetSID", "l.facebook.com/l.php?u=x", "lm.facebook.com/l.php", "l.instagram.com/?u=x",
        "facebook.com/login.php?next=x", "m.facebook.com/login/?next", "www.facebook.com/v19.0/dialog/oauth?client_id=1",
        "instagram.com/accounts/login/", "youtube.com/redirect?q=x", "youtube.com/signin?next=/", "facebook.com/checkpoint/1",
        "facebook.com/l.php?u=x",
    )

    @Test fun otherSitesAndSearchesPass() = allowed(
        "", "google.com", "google.com/search?q=youtube.com", "notyoutube.com", "youtube.com.evil.example", "how to use youtube",
        "youtube", "web.archive.org/web/2020/https://youtube.com/", "example.com/auth?next=https://www.facebook.com/x",
        "accounts.google.com/signin", "myfacebook.com",
    )

    @Test fun passWordsDoNotOpenTheFeed() = blocked(
        "m.youtube.com/?x=://", "youtube.com/watch?v=1&next=/login", "instagram.com/helpfulhannah", "instagram.com/loginov",
        "facebook.com/reel/1?x=/dialog/", "instagram.com/someone/login", "facebook.com/a/b/login",
    )

    @Test fun pictureAndVideoSearch() {
        listOf(
            "google.com/search?q=cats&tbm=isch", "https://www.google.com/search?q=cats&udm=2", "google.mn/search?udm=7&q=x",
            "www.google.com/imghp", "bing.com/images/search?q=x", "www.bing.com/videos/search?q=x",
            "duckduckgo.com/?q=x&iax=images&ia=images", "yandex.com/images/search?text=x", "yandex.ru/video/search?text=x",
            "images.search.yahoo.com/search/images?p=x", "search.brave.com/images?q=x",
        ).forEach { assertEquals(it, true, Sites.mediaSearch(it)) }
        listOf(
            "", "google.com/search?q=cats", "google.com/search?q=udm=2+what+is+it", "www.google.com/search?q=x&udm=14",
            "bing.com/search?q=images", "duckduckgo.com/?q=images", "en.wikipedia.org/wiki/Image", "google images",
            "maps.google.com/?q=x", "yandex.com/search/?text=x",
        ).forEach { assertEquals(it, false, Sites.mediaSearch(it)) }
    }

    @Test fun morePictureSearchAndRelays() {
        listOf("google.com/search?q=a b&udm=39", "ecosia.org/images?q=x", "ya.ru/images/search?text=x", "startpage.com/sp/search?query=x&cat=images", "qwant.com/?q=x&t=videos")
            .forEach { assertEquals(it, true, Sites.mediaSearch(it)) }
        listOf("https://missav-ws.translate.goog/en?_x_tr_sl=ja", "a.translate.goog", "www.croxyproxy.com/", "example.com/?__cpo=1").forEach { assertEquals(it, true, Sites.relayed(it)) }
        listOf("translate.google.com/?sl=en", "google.com/search?q=translate.goog", "", "example.com").forEach { assertEquals(it, false, Sites.relayed(it)) }
        assertEquals(true, Sites.blocked("youtube.com/results?search_query=a b"))
        assertEquals(false, Sites.blocked("what is youtube.com?"))
    }

    @Test fun nightHours() {
        // 2026-12-14 is a Monday, 2026-12-18 a Friday.
        fun at(day: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, day, h, m)
        // weeknights: 22:00 to 06:00
        assertEquals(true, NightBlock.isNight(at(14, 22, 0)))   // Monday 22:00
        assertEquals(true, NightBlock.isNight(at(15, 0, 30)))   // Tuesday 00:30 (Monday night)
        assertEquals(true, NightBlock.isNight(at(15, 5, 59)))
        assertEquals(false, NightBlock.isNight(at(15, 6, 0)))
        assertEquals(false, NightBlock.isNight(at(15, 21, 59)))
        assertEquals(false, NightBlock.isNight(at(15, 12, 0)))
        assertEquals(true, NightBlock.isNight(at(17, 23, 0)))   // Thursday 23:00
        assertEquals(true, NightBlock.isNight(at(18, 0, 30)))   // Friday 00:30 is still Thursday night
        // Friday, Saturday and Sunday nights: 01:00 to 06:00
        assertEquals(false, NightBlock.isNight(at(18, 22, 0)))  // Friday 22:00
        assertEquals(false, NightBlock.isNight(at(18, 23, 59)))
        assertEquals(false, NightBlock.isNight(at(19, 0, 59)))  // Saturday 00:59 (Friday night)
        assertEquals(true, NightBlock.isNight(at(19, 1, 0)))    // Saturday 01:00
        assertEquals(true, NightBlock.isNight(at(19, 5, 59)))
        assertEquals(false, NightBlock.isNight(at(19, 6, 0)))
        assertEquals(false, NightBlock.isNight(at(19, 23, 0)))  // Saturday 23:00
        assertEquals(true, NightBlock.isNight(at(20, 2, 0)))    // Sunday 02:00 (Saturday night)
        assertEquals(false, NightBlock.isNight(at(20, 22, 30))) // Sunday 22:30
        assertEquals(false, NightBlock.isNight(at(21, 0, 30)))  // Monday 00:30 (Sunday night)
        assertEquals(true, NightBlock.isNight(at(21, 1, 0)))    // Monday 01:00
        assertEquals(true, NightBlock.isNight(at(21, 22, 0)))   // Monday 22:00 again
        assertEquals("01:00", NightBlock.startsTonight(at(18, 20, 0)))
        assertEquals("22:00", NightBlock.startsTonight(at(21, 20, 0)))
    }
}
