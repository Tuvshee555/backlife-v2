package com.backlife.feed.blocker

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime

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

    @Test fun nightHours() {
        assertEquals(true, NightBlock.isNight(LocalTime.of(22, 0)))
        assertEquals(true, NightBlock.isNight(LocalTime.of(23, 59)))
        assertEquals(true, NightBlock.isNight(LocalTime.of(0, 0)))
        assertEquals(true, NightBlock.isNight(LocalTime.of(5, 59)))
        assertEquals(false, NightBlock.isNight(LocalTime.of(6, 0)))
        assertEquals(false, NightBlock.isNight(LocalTime.of(21, 59)))
        assertEquals(false, NightBlock.isNight(LocalTime.of(12, 0)))
    }
}
