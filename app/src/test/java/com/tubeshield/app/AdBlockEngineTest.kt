package com.tubeshield.app

import com.tubeshield.app.adblock.AdBlockEngine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockEngineTest {

    @Test
    fun blocksKnownAdDomainsAndSubdomains() {
        assertTrue(AdBlockEngine.evaluateUrl("https://googleads.g.doubleclick.net/pagead/ads").blocked)
        assertTrue(AdBlockEngine.evaluateUrl("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js").blocked)
        assertTrue(AdBlockEngine.evaluateUrl("https://adservice.google.co.in/adsid/integrator.js").blocked)
        assertTrue(AdBlockEngine.evaluateUrl("https://ads.youtube.com/get_video_info").blocked)
        assertTrue(AdBlockEngine.evaluateUrl("https://www.google-analytics.com/collect").blocked)
        assertTrue(AdBlockEngine.evaluateUrl("https://imasdk.googleapis.com/js/sdkloader/ima3.js").blocked)
    }

    @Test
    fun blocksYouTubeFirstPartyAdEndpoints() {
        assertTrue(AdBlockEngine.evaluateUrl("https://m.youtube.com/api/stats/ads?ns=yt").blocked)
        assertTrue(AdBlockEngine.evaluateUrl("https://www.youtube.com/pagead/adview").blocked)
        val adBreak = AdBlockEngine.evaluateUrl("https://www.youtube.com/youtubei/v1/player/ad_break")
        assertTrue(adBreak.blocked)
        assertTrue(adBreak.isJsonResponse)
        val midroll = AdBlockEngine.evaluateUrl("https://m.youtube.com/get_midroll_info?v=abc")
        assertTrue(midroll.blocked)
        assertTrue(midroll.isJsonResponse)
        assertTrue(AdBlockEngine.evaluateUrl("https://m.youtube.com/ptracking?ei=123").blocked)
        assertTrue(AdBlockEngine.evaluateUrl("https://m.youtube.com/generate_204?ad_type=video").blocked)
    }

    @Test
    fun blocksOnlyAdTaggedGoogleVideoStreams() {
        val adStream = AdBlockEngine.evaluateUrl("https://rr1---sn.googlevideo.com/videoplayback?expire=123&adformat=15_2_1")
        assertTrue(adStream.blocked)
        org.junit.Assert.assertEquals(404, adStream.failFastStatus)
        assertFalse(
            AdBlockEngine.evaluateUrl("https://rr1---sn.googlevideo.com/videoplayback?expire=123&itag=22&mime=video/mp4").blocked
        )
    }

    @Test
    fun allowsCoreYouTubeAndGooglePlaybackUrls() {
        assertFalse(AdBlockEngine.evaluateUrl("https://m.youtube.com/watch?v=dQw4w9WgXcQ").blocked)
        assertFalse(AdBlockEngine.evaluateUrl("https://www.youtube.com/youtubei/v1/player?key=test").blocked)
        assertFalse(AdBlockEngine.evaluateUrl("https://www.youtube.com/youtubei/v1/next").blocked)
        assertFalse(AdBlockEngine.evaluateUrl("https://m.youtube.com/api/stats/atr?ns=yt&ver=2").blocked)
        assertFalse(AdBlockEngine.evaluateUrl("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg").blocked)
        assertFalse(AdBlockEngine.evaluateUrl("https://accounts.google.com/ServiceLogin").blocked)
        assertFalse(AdBlockEngine.evaluateUrl("https://sponsor.ajay.app/api/skipSegments/abcd").blocked)
    }

    @Test
    fun handlesInvalidAndNonHttpUrlsSafely() {
        assertFalse(AdBlockEngine.evaluateUrl(null).blocked)
        assertFalse(AdBlockEngine.evaluateUrl("").blocked)
        assertFalse(AdBlockEngine.evaluateUrl("data:image/png;base64,abc").blocked)
        assertFalse(AdBlockEngine.evaluateUrl("javascript:void(0)").blocked)
        assertFalse(AdBlockEngine.evaluateUrl("not a valid url").blocked)
    }

    @Test
    fun blocksFragmentBypassAndRejectsSpoofedAuthorities() {
        assertTrue(AdBlockEngine.evaluateUrl("https://ads.doubleclick.net#x.googlevideo.com").blocked)
        assertTrue(
            AdBlockEngine.evaluateUrl("https://rr1---sn.googlevideo.com/videoplayback?expire=123&adformat%3d15_2_1").blocked
        )
        assertFalse(AdBlockEngine.evaluateUrl("https://www.google.evil.com/ads/banner.js").blocked)
        assertTrue(AdBlockEngine.evaluateUrl("https://www.google.co.in/pagead/viewthroughconversion").blocked)
        assertFalse(AdBlockEngine.isYouTubeOrRelatedUrl("https://evil.com@m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(AdBlockEngine.isYouTubeOrRelatedUrl("https://m.youtube.com:8443/watch?v=dQw4w9WgXcQ"))
        assertTrue(AdBlockEngine.isYouTubeOrRelatedUrl("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun returnsAdStatusStubAndCredentialSafeCorsHeaders() {
        val statusJs = AdBlockEngine.evaluateUrl("https://static.doubleclick.net/instream/ad_status.js")
        assertTrue(statusJs.blocked)
        org.junit.Assert.assertEquals("window.google_ad_status = 1;", statusJs.jsBody)

        val ytCors = AdBlockEngine.buildCorsHeaders("https://m.youtube.com")
        org.junit.Assert.assertEquals("https://m.youtube.com", ytCors["Access-Control-Allow-Origin"])
        org.junit.Assert.assertEquals("true", ytCors["Access-Control-Allow-Credentials"])

        val evilCors = AdBlockEngine.buildCorsHeaders("https://evil.example.com")
        org.junit.Assert.assertEquals("*", evilCors["Access-Control-Allow-Origin"])
        org.junit.Assert.assertNull(evilCors["Access-Control-Allow-Credentials"])
    }
}
