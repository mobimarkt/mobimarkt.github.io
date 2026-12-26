package com.shiponce.web

import androidx.compose.runtime.Composable
import com.shiponce.contracts.StoreInfo
import org.jetbrains.compose.web.dom.*

/** Public instructions only. Provider credentials never enter the planner or its storage. */
@Composable
internal fun ConnectionGuide(store: StoreInfo) {
    val (details,url) = when(store.id) {
        "GOOGLE_PLAY" -> local(
            "Use Google Play Developer API with OAuth or a service account invited in Play Console. Limit access to the package and required actions.",
            "Google Play Developer API için OAuth veya Play Console’a davet edilen hizmet hesabı kullanın. Yetkiyi ilgili paket ve işlemlerle sınırlayın."
        ) to "https://developers.google.com/android-publisher/getting_started"
        "APPLE_APP_STORE" -> local(
            "Use the App Store Connect API with a role-limited key, Key ID and app ID. Team keys also need Issuer ID and span the team’s apps.",
            "App Store Connect API için sınırlı yetkili anahtar, Key ID ve uygulama kimliği gerekir. Ekip anahtarları Issuer ID gerektirir ve ekibin tüm uygulamalarını kapsar."
        ) to "https://developer.apple.com/help/app-store-connect/get-started/app-store-connect-api/"
        "SAMSUNG_GALAXY" -> local(
            "In Seller Portal, request a service account with Content Publish API access. Map each app by contentId.",
            "Seller Portal’da Content Publish API yetkili bir hizmet hesabı açın. Her uygulamayı contentId ile eşleyin."
        ) to "https://developer.samsung.com/galaxy-store/galaxy-store-developer-api/create-an-access-token.html"
        "HUAWEI_APPGALLERY" -> local(
            "Use AppGallery Connect Publishing API with an authorized OAuth client or service account. Identify the app by App ID.",
            "AppGallery Connect Publishing API için onaylı OAuth istemcisi veya hizmet hesabı kullanın. Uygulamayı App ID ile eşleyin."
        ) to "https://developer.huawei.com/consumer/en/doc/appgallery-connect-guides/agcapi-getstarted-0000001111845114/"
        "XIAOMI_GETAPPS" -> local(
            "Confirm your region and package. The China automatic publishing API uses a developer email and API keys. Confirm GetApps eligibility separately.",
            "Bölgeyi ve paket adını doğrulayın. Çin otomatik yayın API’si geliştirici e-postası ve API anahtarları kullanır. GetApps uygunluğunu ayrıca teyit edin."
        ) to "https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1134"
        "OPPO_APP_MARKET" -> local(
            "Confirm region, package and publisher approval. Request the publishing API contract for your account from OPPO before connecting.",
            "Bölge, paket ve yayıncı onayını doğrulayın. Bağlantıdan önce OPPO’dan hesabınız için yayın API’sinin koşullarını isteyin."
        ) to "https://open.oppomobile.com/product/page?page_name=appstore"
        "VIVO_APP_STORE" -> local(
            "Request Publishing API access through vivo. Use the platform’s Access Key and Access Secret on the server, with your app identifier.",
            "vivo’dan Publishing API erişimi isteyin. Sunucuda uygulama kimliğiyle birlikte platformun Access Key ve Access Secret bilgileri kullanılır."
        ) to "https://exbps-vivofs-asia.vivoglobal.com/ZDDi1WlyKt3GqD2d/developer/common/2024/10/22/1033333530047807488.pdf"
        "HONOR_APP_MARKET" -> local(
            "Check the region and app record. Ask HONOR which publishing credentials and permissions are enabled for your developer account.",
            "Bölgeyi ve uygulama kaydını kontrol edin. Hesabınızda hangi yayın anahtarlarının ve izinlerin açık olduğunu HONOR’dan teyit edin."
        ) to "https://developer.honor.com/cn/doc/guides/101360"
        else -> return
    }
    P { Text(details) }
    External(url, local("Provider documentation", "Mağaza belgeleri"))
}

@Composable
internal fun AccountNotice() {
    P { Text(local(
        "Account labels are for reference only. No store sync is active. Keep passwords, codes and private keys out of these fields.",
        "Hesap etiketleri yalnızca kayıt amaçlıdır. Mağaza eşitlemesi etkin değil. Bu alanlara parola, doğrulama kodu veya gizli anahtar girmeyin."
    )) }
}
