package com.mobimarkt.contracts

import kotlinx.serialization.Serializable

@Serializable
data class StoreInfo(val id: String, val name: String, val platform: String, val stage: String, val console: String)
val StoreCatalog = listOf(
    StoreInfo("GOOGLE_PLAY", "Google Play", "Android", "Internal track candidate", "https://play.google.com/console"),
    StoreInfo("APPLE_APP_STORE", "Apple App Store", "iOS", "Official API documented", "https://appstoreconnect.apple.com/"),
    StoreInfo("SAMSUNG_GALAXY", "Samsung Galaxy Store", "Android", "Official API documented", "https://seller.samsungapps.com/"),
    StoreInfo("HUAWEI_APPGALLERY", "Huawei AppGallery", "Android", "Official API documented", "https://developer.huawei.com/consumer/en/agconnect/"),
    StoreInfo("XIAOMI_GETAPPS", "Xiaomi GetApps", "Android", "Account access pending", "https://global.developer.mi.com/"),
    StoreInfo("OPPO_APP_MARKET", "OPPO App Market", "Android", "Account access pending", "https://open.oppomobile.com/"),
    StoreInfo("VIVO_APP_STORE", "Vivo App Store", "Android", "Official API documented", "https://developer.vivo.com/"),
    StoreInfo("HONOR_APP_MARKET", "HONOR App Market", "Android", "Account access pending", "https://developer.honor.com/")
)
@Serializable
data class MarketPrice(val currency: String, val symbol: String, val soloMonth: Int, val soloYear: Int, val teamMonth: Int, val teamYear: Int) {
    fun amount(plan: String, term: String) = when (plan to term) {
        "solo" to "month" -> soloMonth
        "solo" to "year" -> soloYear
        "team" to "month" -> teamMonth
        "team" to "year" -> teamYear
        else -> null
    }
}
val MarketPrices = listOf(
    MarketPrice("USD", "$", 900, 9000, 2400, 24000),
    MarketPrice("EUR", "€", 800, 8000, 2200, 22000),
    MarketPrice("GBP", "£", 700, 7000, 1900, 19000),
    MarketPrice("TRY", "₺", 27900, 279000, 74900, 749000),
    MarketPrice("CNY", "¥", 5900, 59000, 15900, 159000),
    MarketPrice("CAD", "C$", 1200, 12000, 3200, 32000),
    MarketPrice("AUD", "A$", 1400, 14000, 3600, 36000),
    MarketPrice("BRL", "R$", 3900, 39000, 10900, 109000)
)
fun marketCurrency(country: String?) = when (country?.uppercase()) {
    "TR" -> "TRY"
    "CN" -> "CNY"
    "GB" -> "GBP"
    "CA" -> "CAD"
    "AU" -> "AUD"
    "BR" -> "BRL"
    in setOf("AT","BE","BG","CY","DE","EE","ES","FI","FR","GR","HR","IE","IT","LT","LU","LV","MT","NL","PT","SI","SK") -> "EUR"
    else -> "USD"
}
