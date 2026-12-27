package com.mobimarkt.web

import com.mobimarkt.contracts.*

internal data class Step(
    val id: String,
    val title: String,
    val help: String,
    val fields: List<String> = emptyList(),
    val tool: String = "",
    val choices: List<Pair<String, String>> = emptyList()
)

internal data class Stage(
    val id: String,
    val title: String,
    val icon: String,
    val steps: List<Step>,
    val requiresSetup: Boolean = true
)

// Keep stable step IDs across translations. Each provider owns its own attestations.
internal class StoreWorkflow(val store: StoreInfo, private val tr: Boolean) {
    private fun s(en: String, turkish: String) = if (tr) turkish else en
    private val play = store.id == "GOOGLE_PLAY"
    private val apple = store.id == "APPLE_APP_STORE"
    private val regional = !play && !apple
    private val packageLabel = if (apple) "Bundle ID" else s("Android package", "Android paket adı")
    private val regions = s("Countries and regions", "Ülke ve bölgeler")
    private val name = s("App name", "Uygulama adı")
    private val category = s("Category", "Kategori")
    private val yesNo = listOf("yes" to s("Yes", "Evet"), "no" to s("No", "Hayır"))
    private val rating = Step("rating", s("Content rating", "İçerik derecelendirme"),
        s("Complete the age rating questionnaire for the app, including user-generated content.",
            "Kullanıcıların oluşturduğu içerikler dahil yaş derecelendirmesi anketini doldurun."),
        listOf(s("Age rating", "Yaş derecesi")))
    private val privacy = Step("privacy", s("Privacy policy", "Gizlilik politikası"),
        s("Check that the public policy covers the app and its SDKs. Add its URL in the store.",
            "Herkese açık politikanın uygulamayı ve SDK’ları kapsadığını kontrol edip bağlantıyı mağazaya ekleyin."),
        listOf(s("Privacy policy URL", "Gizlilik politikası URL’si")), "listing")
    private val data = Step("data", if (play) s("Data safety", "Veri güvenliği") else s("App privacy", "Uygulama gizliliği"),
        s("Review data collection, sharing, tracking, security and deletion for your app and every SDK. Submit the disclosures in the console.",
            "Uygulamanın ve tüm SDK’ların veri toplama, paylaşma, izleme, güvenlik ve silme uygulamalarını inceleyip mağazaya bildirin."),
        listOf(s("Data types and purposes", "Veri türleri ve kullanım amaçları")))
    private val access = Step("access", if (apple) s("App Review information", "İnceleme bilgileri") else s("App access", "Oturum açma bilgileri"),
        s("Check restricted features and reviewer access. Enter contact details, demo credentials and instructions only in the official console.",
            "Kısıtlı özellikleri ve inceleme erişimini kontrol edin. İletişim, test hesabı ve giriş bilgilerini yalnızca resmî konsola girin."),
        listOf(s("Is sign-in required for any feature?", "Herhangi bir özellik için giriş gerekiyor mu?")), choices = yesNo)
    private val ads = Step("ads", s("Ads", "Reklam"),
        s("Declare ads and check advertising identifiers, tracking permissions and SDK behavior.",
            "Reklam kullanımını beyan edin. Reklam kimliklerini, izleme izinlerini ve SDK davranışını kontrol edin."),
        listOf(s("Does this app show ads?", "Uygulamada reklam gösteriliyor mu?")), choices = yesNo)
    private val audience = Step("audience", s("Target audience", "Hedef kitle"),
        s("Select the intended age groups and check requirements for children.",
            "Hedef yaş gruplarını seçin ve çocuklara yönelik koşulları kontrol edin."), listOf(s("Age groups", "Yaş grupları")))
    private val trader = Step("trader", s("Trader status", "Tüccar durumu"),
        s("Check which markets require trader verification and confirm the declaration in the developer account.",
            "Hedef pazarlardaki tüccar doğrulamasını kontrol edip beyanı geliştirici hesabında onaylayın."),
        listOf(s("Account declaration", "Hesap beyanı")), choices = listOf("trader" to s("Trader", "Tüccar"),
            "non-trader" to s("Non-trader", "Tüccar değil"), "na" to s("Not applicable in selected regions", "Seçilen bölgelerde gerekmiyor")))
    private val compliance = Step("compliance", s("Export compliance", "İhracat uygunluğu"),
        s("Answer the encryption questions and provide documentation if required for this build.",
            "Şifreleme sorularını yanıtlayın ve bu derleme için gerekli belgeleri sağlayın."),
        listOf(s("Does the store require documentation?", "Mağaza belge istiyor mu?")), choices = yesNo)
    private val rights = Step("rights", s("Content rights and permissions", "İçerik hakları ve izinler"),
        s("Check third-party licenses, sensitive permission declarations and region-specific certificates.",
            "Üçüncü taraf lisanslarını, hassas izin beyanlarını ve bölgesel sertifikaları kontrol edin."))
    private val record = Step("record", s("Developer account and app record", "Geliştirici hesabı ve uygulama kaydı"),
        when (store.id) {
            "APPLE_APP_STORE" -> s("Accept agreements. Register the bundle ID, then create the App Store Connect record with its platform, language and SKU.",
                "Sözleşmeleri kabul edin. Bundle ID’yi kaydedip App Store Connect kaydını platform, dil ve SKU ile oluşturun.")
            "SAMSUNG_GALAXY" -> s("Verify seller status in Seller Portal and register the content ID and supported Galaxy devices.",
                "Seller Portal’da satıcı durumunu doğrulayın, içerik kimliğini ve desteklenen Galaxy cihazlarını kaydedin.")
            "HUAWEI_APPGALLERY" -> s("Confirm the distribution region and create the project and app in AppGallery Connect. Check HMS dependencies.",
                "Dağıtım bölgesini doğrulayın ve AppGallery Connect’te proje ve uygulama oluşturun. HMS bağımlılıklarını kontrol edin.")
            "XIAOMI_GETAPPS" -> s("Confirm Global GetApps or mainland China distribution and register the correct package and variants.",
                "Global GetApps veya Çin dağıtımını doğrulayıp doğru paketi ve varyantlarını kaydedin.")
            "OPPO_APP_MARKET" -> s("Check regional partner eligibility, account verification and package ownership with OPPO.",
                "OPPO’da bölgesel iş ortağı uygunluğunu, hesap doğrulamasını ve paket sahipliğini kontrol edin.")
            "VIVO_APP_STORE" -> s("Check regional developer approval and register the APK and any required expansion files in the vivo portal.",
                "Bölgesel geliştirici onayını kontrol edin. APK ve gerekli genişletme dosyalarını vivo portalına kaydedin.")
            "HONOR_APP_MARKET" -> s("Verify the HONOR account, regional availability and first-release or update requirements.",
                "HONOR hesabını, bölgesel erişimi ve ilk yayın veya güncelleme koşullarını doğrulayın.")
            else -> s("Create the app in Play Console. Confirm the default language, pricing, app type, agreements and package name.",
                "Play Console’da uygulamayı oluşturun. Varsayılan dili, fiyatı, türü, sözleşmeleri ve paket adını doğrulayın.")
        }, listOf(packageLabel) + if (apple) listOf("SKU", "Apple ID") else emptyList(), "stores")
    private val listing = listOf(
        Step("category", s("App category and contact details", "Uygulama kategorisi ve iletişim bilgileri"),
            s("Select the category and tags. Confirm public support contacts and website.",
                "Kategori ve etiketleri seçin. Herkese açık destek iletişimini ve web sitesini doğrulayın."),
            listOf(category, s("Support contact", "Destek iletişimi")), "listing"),
        Step("listing", s("Store listing", "Mağaza girişi"),
            s("Prepare localized text, icon, screenshots and previews. Check language, sizes and required promotional graphics in the store.",
                "Yerelleştirilmiş metinleri, simgeyi, ekran görüntülerini ve önizlemeleri hazırlayın. Dil, boyut ve gerekli tanıtım görsellerini kontrol edin."),
            listOf(name, if (apple) s("Subtitle", "Alt başlık") else s("Short description", "Kısa açıklama"),
                s("Description", "Açıklama")) + if (apple) listOf(s("Keywords", "Anahtar kelimeler")) else emptyList(), "listing")
    )
    private val price = Step("pricing", s("Pricing and availability", "Fiyatlandırma ve erişilebilirlik"),
        s("Confirm prices, territories, tax and banking agreements and any in-app purchases and subscriptions.",
            "Fiyatları, bölgeleri, vergi ve banka sözleşmelerini, uygulama içi satın alımları ve abonelikleri doğrulayın."),
        listOf(regions, s("Price", "Fiyat")))
    private fun declaration(id: String, title: String, detail: String) = Step(id, title, detail +
        s(" Record the applicable answer in Play Console.", " Uygun yanıtı Play Console’a kaydedin."),
        listOf(when (id) {
            "government" -> s("Does the app represent a government entity?", "Uygulama bir kamu kurumunu temsil ediyor mu?")
            "finance" -> s("Does it offer financial features?", "Finansla ilgili özellik sunuyor mu?")
            else -> s("Does it offer health features?", "Sağlıkla ilgili özellik sunuyor mu?")
        }), choices = yesNo)
    private val content = when {
        play -> listOf(privacy, access, ads, rating, audience, data,
            declaration("government", s("Government apps", "Resmî kurum uygulamaları"),
                s("Check whether the app represents a government entity.", "Uygulamanın bir kamu kurumunu temsil edip etmediğini kontrol edin.")),
            declaration("finance", s("Financial features", "Finans ile ilgili özellikler"),
                s("Identify financial services and any required licenses.", "Finansal hizmetleri ve gereken lisansları belirleyin.")),
            declaration("health", s("Health apps", "Sağlık"),
                s("Identify health features, data access and any medical claims.", "Sağlık özelliklerini, veri erişimini ve tıbbi iddiaları belirleyin.")), trader)
        apple -> listOf(record, privacy, data, rating, rights, compliance, access, trader)
        else -> listOf(record, privacy, data, access, ads, audience, rating, rights,
            Step("regional", s("Regional declarations", "Bölgesel beyanlar"),
                s("Check government, financial and health services, trader status, local registrations and required disclosures with this store.",
                    "Kamu, finans ve sağlık hizmetlerini, tüccar durumunu, yerel kayıtları ve gerekli beyanları bu mağazada kontrol edin.")))
    }
    val setup = listOf(Stage("content", s("App content", "Uygulama içeriği"), "document", content, false),
        Stage("listing", s("Store presence", "Mağaza görünümü"), "store", if (play) listing else listing + price, false))
    val setupSteps = setup.flatMap { it.steps }
    // Play app creation precedes the twelve dashboard tasks. Other stores include it in setup.
    val registration = if (play) record else null

    private val countries = Step("regions", s("Select countries and regions", "Ülke ve bölge seçin"),
        s("Check availability and exclusions for this channel.", "Bu kanala ait erişimi ve hariç tutulan bölgeleri kontrol edin."), listOf(regions))
    private val testers = Step("testers", s("Choose testers", "Test kullanıcılarını seçin"),
        s("Set up a tester group and a feedback channel. Keep personal invitations in the provider console.",
            "Test grubu ve geri bildirim kanalı oluşturun. Kişisel davetleri mağaza konsolunda tutun."), listOf(s("Group name", "Grup adı")))
    private val build = Step("build", if (apple) s("Upload and select a build", "Derlemeyi yükleyip seçin") else s("Create a release", "Yeni sürüm oluşturun"),
        when {
            apple -> s("Upload a signed build with Xcode or Transporter. Wait for processing and check the version, bundle ID and export compliance.",
                "İmzalı derlemeyi Xcode veya Transporter ile yükleyin. İşlenmesini bekleyin, sürümü, Bundle ID’yi ve ihracat uygunluğunu doğrulayın.")
            play -> s("Verify Play App Signing, package ID, permissions and version code. Upload the signed bundle and add localized release notes.",
                "Play Uygulama İmzalama’yı, paket adını, izinleri ve sürüm kodunu doğrulayın. İmzalı paketi yükleyip yerel sürüm notlarını girin.")
            else -> s("Check the region, accepted package format, signing identity and version. Upload the approved package and notes in the store.",
                "Bölgeyi, kabul edilen paket biçimini, imzayı ve sürümü kontrol edin. Onaylı paketi ve notları mağazaya yükleyin.")
        }, listOf(s("Build number", "Derleme numarası")) + if (regional)
            listOf(s("Package format confirmed by the store", "Mağazanın doğruladığı paket biçimi")) else emptyList(), "media")
    private val preview = Step("preview", s("Preview and confirm the release", "Sürümü önizleyin ve onaylayın"),
        s("Check the selected build, release notes, prices, policy alerts, reviewer access and rollout settings before confirming.",
            "Onaylamadan önce derlemeyi, sürüm notlarını, fiyatı, politika uyarılarını, inceleme erişimini ve dağıtım ayarlarını kontrol edin."),
        listOf(s("Rollout plan", "Dağıtım planı")), tool = "releases")
    private val submit = Step("submit", when {
        play -> s("Send for Google review", "İncelenmek üzere Google’a gönderin")
        apple -> s("Submit for App Review", "App Review’a gönderin")
        else -> s("Submit for store review", "Mağaza incelemesine gönderin")
    }, s("Submit in the store and verify receipt. Resolve any rejections before recording approval.",
        "Mağazada gönderimi yapıp alındığını doğrulayın. Onayı kaydetmeden önce ret nedenlerini giderin."))
    private val publish = Step("live", s("Verify publication", "Yayını doğrulayın"),
        s("After approval, release according to your rollout settings. Check the public listing and availability in the target regions.",
            "Onayın ardından dağıtım planınıza göre yayınlayın. Mağaza sayfasını ve hedef bölgelerdeki erişimi kontrol edin."),
        listOf(s("Store URL", "Mağaza URL’si")))
    private val eligibility = Step("eligible", s("Check channel availability", "Kanalın kullanılabilirliğini kontrol edin"),
        s("Optional. Confirm support and eligibility for this region and account before preparing the channel.",
            "İsteğe bağlıdır. Kanalı hazırlamadan önce bölge ve hesap için desteği ve uygunluğu doğrulayın."))
    private val launchTest = Step("invite", s("Distribute to testers", "Test grubuna dağıtın"),
        s("Confirm any required beta review and verify tester access and feedback links.",
            "Gereken beta incelemesinin tamamlandığını ve test erişimi ile geri bildirim bağlantılarını doğrulayın."))
    val tracks = buildList {
        if (play || apple) add(Stage("internal", if (apple) s("TestFlight · Internal", "TestFlight · Dahili") else s("Internal testing", "Dahili test"),
            "flask", listOf(testers, build, preview, launchTest), false))
        if (play) {
            add(Stage("closed", s("Closed testing", "Kapalı test"), "group", listOf(countries, testers, build, preview, submit)))
            add(Stage("open", s("Open testing", "Açık test"), "globe", listOf(countries, build, preview, submit)))
        } else if (apple) {
            add(Stage("external", s("TestFlight · External", "TestFlight · Harici"), "group",
                listOf(testers, build, Step("beta", s("Submit for TestFlight App Review", "TestFlight incelemesine gönderin"),
                    s("Supply beta feedback details and test instructions. Check the review status for external testing.",
                        "Beta geri bildirim bilgilerini ve test talimatlarını girin. Harici test için inceleme durumunu kontrol edin.")), launchTest)))
        } else add(Stage("beta", s("Beta testing", "Beta testi"), "flask",
            listOf(eligibility.copy(fields = listOf(s("Available test channel", "Kullanılabilir test kanalı"))),
                countries, testers, build, preview, launchTest)))
        add(Stage("early", if (apple) s("Pre-order", "Ön sipariş") else s("Pre-registration", "Ön kayıt"), "calendar",
            listOf(eligibility, countries, Step("schedule", s("Set the launch date", "Yayın tarihini belirleyin"),
                s("Check the deadline, availability and promotional materials.", "Son tarihi, erişimi ve tanıtım materyallerini kontrol edin."),
                listOf(s("Launch date", "Yayın tarihi"))), Step("activate", s("Confirm the campaign", "Kampanyayı doğrulayın"),
                s("Complete any required review and verify the offer in the store.", "Gerekli incelemeyi tamamlayıp mağazadaki teklifi doğrulayın.")))))
        add(Stage("production", if (apple) "App Store" else s("Production", "Üretim"), "rocket",
            listOf(if (play) countries.copy(help = s("Confirm production access and required testing, country availability, pricing and in-app products.",
                "Üretim erişimini, zorunlu testleri, ülkeleri, fiyatları ve uygulama içi ürünleri doğrulayın.")) else countries, build, preview, submit, publish)))
    }
    val optionalChannels = regional
}

internal fun StoreAnswers.changed(store: String, id: String, answer: TaskAnswer): StoreAnswers =
    this + (store to (get(store).orEmpty() + (id to answer)))
