package com.backlife.feed.blocker

import org.junit.Assert.assertEquals
import org.junit.Test

class AdultWordsTest {
    @Test fun explicit() = listOf(
        "pornhub.com", "google.com/search?q=sex+videos", "erome.com", "www.erome.com/a/x", "freesexcam.com", "anime 18+",
        "google.com/search?q=anime+18%2B", "r-18 manga", "xvideos.com", "naked girls",
        "sex.com", "https://sex.com/", "google.com/search?q=naked+girls&hl=en", "missav.ws/x", "порно", "секс видео", "нүцгэн охин",
        "google.com/search?q=%D0%BF%D0%BE%D1%80%D0%BD%D0%BE", "google.com/search?q=anime+18%2b&hl=mn", "example.com/xxx/1",
    ).forEach { assertEquals(it, true, AdultLock.isExplicit(it)) }

    @Test fun ordinary() = listOf(
        "google.com/search?q=iphone+18+pro", "google.com/search?q=chapter-18+summary", "jerome.gov", "sussexcampus.edu",
        "essexcamping.co.uk", "wire stripper tool", "chapter 18", "google.com/search?q=2018+macbook", "or-180 filter",
        "essex county weather", "google.com/search?q=top+18", "class of 2018+",
        "en.wikipedia.org/wiki/Sex_education", "who.int/health-topics/sexual-health", "mayoclinic.org/x/anal-fissure/y",
        "space.com/naked-eye-comet", "asos.com/harem-pants", "google.com/search?q=iphone+18+үнэ", "google.com/search?q=18+хоногийн+цаг",
        "секстант", "Эссекс", "100% wool", "example.com/?q=50%",
    ).forEach { assertEquals(it, false, AdultLock.isExplicit(it)) }
}
