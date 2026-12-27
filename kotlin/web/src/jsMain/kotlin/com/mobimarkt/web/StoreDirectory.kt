package com.mobimarkt.web

import androidx.compose.runtime.*
import com.mobimarkt.contracts.*
import org.jetbrains.compose.web.attributes.*
import org.jetbrains.compose.web.dom.*

private val feeSources = mapOf(
    "GOOGLE_PLAY" to "https://support.google.com/googleplay/android-developer/answer/6112435",
    "APPLE_APP_STORE" to "https://developer.apple.com/help/account/membership/program-enrollment",
    "SAMSUNG_GALAXY" to "https://developer.samsung.com/galaxy-store/faq.html",
    "HUAWEI_APPGALLERY" to "https://developer.huawei.com/consumer/en/doc/help/identityverfication-0000001053292680/"
)

private val StoreInfo.feeGroup get() = when (id) {
    "GOOGLE_PLAY", "APPLE_APP_STORE" -> "paid"
    "SAMSUNG_GALAXY", "HUAWEI_APPGALLERY" -> "free"
    else -> "regional"
}

@Composable internal fun FeeTag(store: StoreInfo) {
    Span({ classes("fee-tag", "fee-" + store.feeGroup) }) {
        Text(when (store.id) {
            "GOOGLE_PLAY" -> local("US$25 once", "Tek seferlik 25 USD")
            "APPLE_APP_STORE" -> local("US$99 / year", "Yıllık 99 USD")
            else -> if (store.feeGroup == "free") local("Free signup", "Ücretsiz kayıt")
                else local("Check region", "Bölgeye göre")
        })
    }
}

@Composable internal fun StoreDirectory() {
    var group by remember { mutableStateOf("all") }
    val filters = listOf("all" to local("All", "Tümü"), "free" to local("Free", "Ücretsiz"),
        "paid" to local("Paid", "Ücretli"), "regional" to local("Check eligibility", "Koşullu"))
    Section({ classes("store-directory") }) {
        H2 { Text(local("Developer account fees", "Geliştirici hesabı ücretleri")) }
        P { Text(local("Already on Google Play? Two more stores offer free signup.",
            "Google Play’de misiniz? İki mağazada daha ücretsiz hesap açabilirsiniz.")) }
        Div({ classes("filter-pills") }) {
            filters.forEach { (key, label) ->
                Button({ attr("aria-pressed", (group == key).toString()); onClick { group = key } }) {
                    Text(label)
                    Small { Text(StoreCatalog.count { key == "all" || it.feeGroup == key }.toString()) }
                }
            }
        }
        Div({ classes("fee-list") }) {
            StoreCatalog.sortedBy { it.feeGroup }.filter { group == "all" || group == it.feeGroup }.forEach { store ->
                A(href = feeSources[store.id] ?: store.console, attrs = {
                    attr("target", "_blank"); attr("rel", "noopener noreferrer"); classes("fee-row")
                }) {
                    StoreMark(store)
                    Span { Text(store.name) }
                    Small { Text(store.platform) }
                    FeeTag(store)
                    Icon("external")
                }
            }
        }
        Small({ classes("fee-foot") }) {
            Text(local("Registration only. Check each store for seller approval, local pricing, commissions and distribution rules.",
                "Ücretler yalnızca kayıt içindir. Satıcı onayı, yerel fiyatlar, komisyon ve dağıtım koşulları için mağazayı açın."))
        }
    }
}

@Composable internal fun StoreSuggestions(format: String, known: Set<String>, pick: (StoreInfo) -> Unit) {
    val eligible = StoreCatalog.filter { format in it.formats() && it.id !in known }
        .sortedBy { it.feeGroup }
    if (eligible.isEmpty()) return
    Section({ classes("suggest") }) {
        H3 { Text(local("Where else could this $format go?", "$format için başka hangi mağazalar uygun?")) }
        P { Text(local("Check signing, device services and regional access before adding a destination.",
            "Hedef seçmeden önce imzayı, cihaz servislerini ve bölge erişimini kontrol edin.")) }
        if (format == "APK" && eligible.any { it.id == "GOOGLE_PLAY" })
            Small { Text(local("New Google Play apps normally require an AAB.", "Yeni Google Play uygulamaları genellikle AAB gerektirir.")) }
        eligible.forEach { store ->
            Button({ classes("fee-row"); onClick { pick(store) } }) {
                StoreMark(store)
                Span { Text(store.name) }
                FeeTag(store)
                Icon("plus")
            }
        }
    }
}

@Composable internal fun FormatPreview(known: Set<String>, pick: (StoreInfo) -> Unit) {
    var format by remember { mutableStateOf("") }
    Div({ classes("format-preview") }) {
        Label(attrs = { classes("format-picker") }) {
            Icon("document")
            Span { Text(local("Find stores for a package", "Paket için mağaza bul")) }
            Input(InputType.File, attrs = {
                classes("package-input")
                accept(".apk,.aab,.ipa")
                onChange { format = it.target.files?.item(0)?.name?.substringAfterLast('.', "?")?.uppercase().orEmpty() }
            })
        }
        Small { Text(local("APK, AAB or IPA · Only the extension is checked. The file stays on this device.",
            "APK, AAB veya IPA · Yalnızca uzantı kontrol edilir. Dosya bu cihazda kalır.")) }
        if (format.isNotEmpty()) {
            if (StoreCatalog.none { format in it.formats() }) Message(local("Unsupported format.", "Desteklenmeyen biçim."), true)
            else if (StoreCatalog.none { format in it.formats() && it.id !in known })
                Message(local("All matching stores are in your plan.", "Uygun mağazaların tümü planınızda."))
            else StoreSuggestions(format, known, pick)
        }
    }
}
