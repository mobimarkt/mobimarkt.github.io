package com.mobimarkt.backend

import com.mobimarkt.contracts.MarketPrices
import com.mobimarkt.contracts.marketCurrency
import java.awt.Color
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConsoleFeaturesTest {
    @Test fun catalogCoversModernLegacyAndRawStoreSlots(){
        val slots=mediaCatalog.arr("slots")
        assertEquals(31,slots.size)
        assertEquals(slots.size,slots.map{it.text("id")}.distinct().size)
        assertTrue(slots.any{it.text("id")=="APPLE_MAC"&&slotAccepts(it,2880,1800)})
        assertTrue(slots.any{it.text("id")=="APPLE_IPHONE_DUO_INNER"&&slotAccepts(it,2007,2853)})
        assertTrue(slots.any{it.text("id")=="PLAY_WEAR"&&it.flag("rawOnly")&&slotAccepts(it,384,384)})
        assertTrue(slots.any{it.text("id")=="PLAY_XR"&&!slotAccepts(it,1080,1920)})
        assertTrue(slots.any{it.text("id")=="PLAY_AUTOMOTIVE_PORTRAIT"&&!slotAccepts(it,1024,768)})
        assertTrue(mediaCatalog.arr("providers").first{it.text("id")=="claude"}.flag("text"))
        assertFalse(mediaCatalog.arr("providers").first{it.text("id")=="claude"}.flag("image"))
    }

    @Test fun screenshotOutputContainsOriginalPixelsAndNoTransparency(){
        val capture=BufferedImage(30,40,BufferedImage.TYPE_INT_RGB)
        capture.createGraphics().also{it.color=Color(33,180,72);it.fillRect(0,0,30,40);it.dispose()}
        val background=BufferedImage(20,20,BufferedImage.TYPE_INT_RGB)
        background.createGraphics().also{it.color=Color(24,35,88);it.fillRect(0,0,20,20);it.dispose()}
        val result=decodeScreen(composeScreen(240,400,capture,background))
        assertEquals(240,result.width)
        assertEquals(400,result.height)
        assertFalse(result.colorModel.hasAlpha())
        assertEquals(Color(33,180,72).rgb,result.getRGB(120,200))
        assertEquals(Color(24,35,88).rgb,result.getRGB(0,0))
    }

    @Test fun billingHmacChecksBodyAndExpires(){
        val at=1_800_000_000L
        val secret="whsec_fixture"
        val body="""{"id":"evt_demo","livemode":false}""".toByteArray()
        val mac=Mac.getInstance("HmacSHA256").apply{init(SecretKeySpec(secret.toByteArray(),"HmacSHA256"));update("$at.".toByteArray())}
        val signature="t=$at,v1="+mac.doFinal(body).hex()
        assertTrue(stripeSignature(body,signature,secret,at))
        assertFalse(stripeSignature(body+10.toByte(),signature,secret,at))
        assertFalse(stripeSignature(body,signature,secret,at+301))
        assertFalse(stripeSignature(body,signature,"wrong",at))
    }

    @Test fun regionalPricesArePositiveAndAnnualLessThanTwelveMonthly(){
        assertEquals("TRY",marketCurrency("TR"))
        assertEquals("EUR",marketCurrency("DE"))
        assertEquals("USD",marketCurrency("RU"))
        assertEquals(900,MarketPrices.first().amount("solo","month"))
        for(rate in MarketPrices){
            assertTrue(rate.soloYear<12*rate.soloMonth)
            assertTrue(rate.teamYear<12*rate.teamMonth)
            assertTrue(rate.teamMonth>rate.soloMonth)
        }
    }

    @Test fun nativeLauncherDoesNotEmbedWebContent(){
        val android=Files.readString(Path.of("../androidApp/src/main/kotlin/com/mobimarkt/android/MainActivity.kt"))
        val ios=Files.readString(Path.of("../mobile/src/iosMain/kotlin/com/mobimarkt/mobile/MainViewController.kt"))
        val shared=Files.readString(Path.of("../mobile/src/commonMain/kotlin/com/mobimarkt/mobile/App.kt"))
        assertTrue("setContent" in android)
        assertTrue("ComposeUIViewController" in ios)
        assertTrue("MaterialTheme" in shared)
        for(source in listOf(android,ios,shared)){
            assertFalse(Regex("WebView|WKWebView|loadUrl").containsMatchIn(source))
        }
    }
}
