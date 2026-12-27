> Historical reference for the previous release. Use the repository README for supported Flutter and Dart features and commands.

# Mobimarkt uygulama listesi

[GitHub Pages](https://mobimarkt.github.io/) üzerinde **Paneli keşfet** seçeneği örnek veriler ve tarayıcıdaki planlar için kullanılabilir. Gerçek uygulama kayıtları için [hesap konsolunu](accounts.md) kurun. Bu sayfadaki örneklerde kullanılan adlar ve kimlikler kurgusaldır.

## Bir mağazadaki uygulamaları içe aktarma

1. **Bağlantılar** ekranında mağaza için bir hesap etiketi kaydedin. Aynı çalışma alanında her mağazanın bir etiketi ve bir güncel listesi bulunur. Etiketi değiştirirseniz önceki liste temizlenir. Projeler kalır.
2. **Uygulama listesi aktar** bölümüne aşağıdaki biçimde JSON yapıştırın. Mağaza konsolundan dışa aktardığınız veriyi önce bu biçime dönüştürün. Kimlik bilgilerini, mağaza anahtarlarını veya imzalama dosyalarını eklemeyin.
3. **Listeyi kaydet** ile o mağazanın listesini değiştirin. **Projeler** ekranında arama ve birden fazla mağaza filtresi birlikte çalışır. **Projeye aktar**, paket adı veya Bundle ID ile eşleşen tek bir projeye bağlantı ekler. Eşleşme yoksa yeni proje oluşturur. Var olan mağaza metinleri korunur.
4. **Mağaza girişi** bölümünde dili seçin. Ortak metni kaydedip yalnızca ilgili mağazaya özel alanları değiştirin. **Sürümler** ekranında kanal seçin ve imzalı paketi kullanarak bir taslak hazırlayın. Mağazaya gönderim için resmi konsolu kullanın.

Örnek Google Play kaydı

```json
{
  "apps": [
    {
      "id": "org.example.notes",
      "name": "Studio Notes",
      "identifier": "org.example.notes",
      "state": "UNPUBLISHED",
      "channels": { "closed": "42", "production": "" }
    }
  ]
}
```

- `id` sağlayıcının uygulama kimliğidir. Google Play paket adıyla aynı olmalıdır. Apple ve Samsung sayısal kimliklerini tırnak içinde tutun.
- `identifier` Android paket adı veya iOS Bundle ID’dir. Samsung listesinden paket adı alınamazsa projeye aktarırken girin.
- `state` için `LIVE`, `REVIEW`, `UNPUBLISHED`, `REMOVED`, `DRAFT` ve `UNKNOWN` geçerlidir. Durum belirtilmemişse bilinmiyor olarak gösterilir.
- `channels` isteğe bağlıdır. Bir kanalı atlamak bilginin eksik olduğunu, boş bir değer o kanalda paket görülmediğini ifade eder. Google Play için `internal`, `closed`, `open`, `production`, Apple için `internal`, `external`, `production`, diğer mağazalarda `beta` ve `production` kullanılır.
- Liste başına en fazla 5.000 kayıt kabul edilir. Elle yapılan içe aktarma isteği 96 KiB ile sınırlıdır. Parça parça kaydedilen listeler birbirinin üzerine yazılır.

## Salt okunur mağaza bağlantıları

Yalnızca çalışma alanı sahibi ve yöneticileri listeyi yenileyebilir. Yetkili bir sunucu işlemi kısa süreli erişim değerlerini Dart sunucusundaki `MOBIMARKT_STORE_TOKEN_DIR/<çalışma alanı UUID>/` dizinine yerleştirir ve süresi dolmadan yeniler. UUID için oturum açmış kullanıcının `/api/console/session` yanıtındaki ilgili çalışma alanının `id` alanını kullanın. Dizin Git deposu ve web kökü dışında bulunmalı, yalnızca ilgili süreçler tarafından okunabilmelidir. Docker kullanıyorsanız dizini konsol kapsayıcısına salt okunur bağlayın ve değişkeni kapsayıcı içindeki yola ayarlayın.

| Sunucudaki dosya | Yetkili veri kaynağı |
| --- | --- |
| `GOOGLE_PLAY.token` | [Play Developer Reporting apps.search](https://developers.google.com/play/developer/reporting/reference/rest/v1beta1/apps/search) için `playdeveloperreporting` kapsamlı OAuth erişim belirteci. Bu liste paket adlarını ve başlıkları verir. |
| `GOOGLE_PLAY_PUBLISHER.token` | İsteğe bağlı [kanal sürümlerini okuma](https://developers.google.com/android-publisher/api-ref/rest/v3/applications.tracks.releases/list) için `androidpublisher` kapsamlı OAuth erişim belirteci. Bağlı projede **Play kanallarını getir** seçeneğini kullanın. Dahili test, açık test ve üretim kanalları okunur. Kapalı test için [kanal kimliğini](https://developers.google.com/android-publisher/tracks) girin. Üretimdeki sürüm durumu, ülke bazında erişilebilirliği garanti etmez. |
| `APPLE_APP_STORE.token` | [App Store Connect uygulama listesi](https://developer.apple.com/documentation/appstoreconnectapi/get-v1-apps) için sunucuda oluşturulan kısa süreli JWT. Listede gelen iOS sürümlerine göre durum gösterilir. |
| `SAMSUNG_GALAXY.token` ve `SAMSUNG_SERVICE_ACCOUNT.token` | [Galaxy Store Seller Portal listesi](https://developer.samsung.com/galaxy-store/galaxy-store-developer-api/content-publish-api/view-sellers-app-list.html) için sırasıyla erişim belirteci ve ilgili hizmet hesabı kimliği. |

Dosyalar yalnızca ham değer içerir. Bu sürüm belirteç üretmez. Yalnızca gerekli okuma izinlerini tanımlayın. Konsol, projeler açıldığında eksik veya 15 dakikadan eski API listelerini yenilemeyi dener. Elle aktarılan listeyi otomatik olarak değiştirmez. Eksik bir durum, uygulamanın kaldırıldığı anlamına gelmez. Bağlantıyı iptal ederken sağlayıcı iznini geri alın ve sunucudaki erişim dosyalarını kaldırın.

Huawei, Xiaomi, OPPO, vivo ve HONOR için bu sürümde elle içe aktarma kullanılabilir. [Sekiz mağazanın erişim rehberine](store-access.md) bakın. Bu bağlantılar mağazaya veri yazmaz.
