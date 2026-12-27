# GitHub Actions ile yayın ve Render kurulumu

Kod, dağıtım tanımı ve testler bu GitHub deposunda tutulur. [Pages](https://docs.github.com/en/pages/getting-started-with-github-pages/github-pages-limits) statik siteyi yayımlar. Kimlik doğrulama ve çalışma alanları HTTPS konsolunda çalışır. GitHub Actions işleri [süreli çalışır](https://docs.github.com/en/actions/reference/limits). Uygulama sunucusu olarak kullanılmaz.

## Kaynakları oluşturmadan önce

[render.yaml](../render.yaml) Frankfurt bölgesinde ücretli bir web servisi, iki özel servis, iki ayrı yönetilen PostgreSQL ve 10 GB kalıcı disk tanımlar. Kurulumu uygulamak ücret başlatabilir. Render’daki fiyat özetini, bölgeyi ve tüm kaynak adlarını inceleyin. Aynı isimli mevcut kaynakları devralmayın. Projeye ayrılmış güvenilir bir çalışma alanı kullanın. Aynı bölge ve çalışma alanındaki servisler [özel ağı](https://render.com/docs/private-network) paylaşabilir.

| Bileşen | İşi |
| --- | --- |
| mobimarkt.github.io | Herkese açık bilgi ve konsol bağlantıları. Form gönderimi ve API istekleri kapalı. |
| mobimarkt-gateway | Render HTTPS adresi. Caddy yalnızca uygulamayı, Mobimarkt kimlik alanını ve gerekli statik kaynakları sunar. Yönetim ve ölçümler dışarıya kapalı. |
| mobimarkt-api | Özel Ktor servisi, web uygulaması, mobil API, yayın işçisi ve özel medya diski. |
| mobimarkt-identity | Özel Keycloak servisi, e-posta doğrulaması, parola ve TOTP. |
| mobimarkt-workspaces ve mobimarkt-accounts | Ayrı erişim bilgilerine sahip veritabanları. Dış IP erişimi kapalı. |

## İlk kurulum

1. İncelenen değişiklikler ana dala alındığında [Render GitHub bağlantısına](https://render.com/docs/github) yalnızca bu depo için erişim verin. GitHub'da ana dalı koruyun. Altyapı, iş akışı ve kimlik ayarı değişikliklerini incelemeden yayımlamayın.
2. Doğru Render çalışma alanında `render blueprints validate render.yaml` komutuyla [Blueprint](https://render.com/docs/blueprint-spec) tanımını doğrulayın. [Kurulum ekranında](https://dashboard.render.com/blueprint/new?repo=https://github.com/mobimarkt/mobimarkt.github.io) ana dalı seçin. Otomatik Blueprint eşitlemesini kapalı tutun ve altyapı değişikliklerini ayrı inceleyin.
3. Yalnızca Render'ın gizli ayarlarında MOBIMARKT_SMTP_HOST, MOBIMARKT_SMTP_FROM, MOBIMARKT_SMTP_USER ve MOBIMARKT_SMTP_PASSWORD değerlerini girin. Göndericisi doğrulanmış STARTTLS destekli bir sağlayıcı kullanın. Varsayılan port 587. Veritabanı bilgileri ve rastgele oluşturulan OIDC istemci sırrı servisler arasında otomatik bağlanır. Depoya veya Actions çıktısına aktarmayın.
4. Maliyet ve kurulum onayı verildiğinde değişiklikleri uygulayın. Render tarafından verilen HTTPS adresi Ktor ve Keycloak'a aktarılır. Kimlik alanı ilk başlatmada içe alınır. Mevcut kimlik alanında SMTP, istemci sırrı ve yönlendirme adresi değişikliklerini ayrıca yetkili yönetim kanalından uygulayın. Mevcut kimlik alanında Configure OTP ve Verify Email adımlarını zorunlu varsayılan işlemler olarak etkinleştirin. Yönetim ekranını internete açmayın.
5. Gateway adresinde /readyz, /api/console/session ve /realms/mobimarkt/.well-known/openid-configuration yanıtlarını doğrulayın. Oturum yanıtında demoAvailable false, oidcAvailable true, loginOrigin konsolun HTTPS adresi ve workspaces boş olmalı. Kimlik sağlayıcısının issuer adresi aynı sunucunun /realms/mobimarkt yolu olmalı. Doğrulayıcı kurulurken kaydı iptal edin. Eski bağlantının bir hesap açmadığını doğrulayın. Yeni bir kayıtla e-posta, hatalı ve doğru TOTP, çıkış ve farklı hesaplarla yalıtımı kontrol edin.
6. GitHub deposunda Settings → Secrets and variables → Actions → Variables altında MOBIMARKT_CONSOLE_ORIGIN değerine yalnızca gateway HTTPS adresini girin. Settings → Pages bölümünde GitHub Actions'ı seçin. Actions → Kotlin platform checks → Run workflow ekranında main dalını çalıştırın. Web, API ve sunucu testleri başarılı olduğunda site mobimarkt.github.io adresinde güncellenir. Bağlantı tanımlanmamışsa Actions uyarı verir ve hesap düğmeleri gösterilmez. Bağlantı tanımlandığında iş akışı giriş ve kayıt sayfalarını kontrol eder, bir deneme kaydı başlatır ve kullanıcı oluşturmadan iptal eder.

## Sonraki yayınlar

Render, ana daldaki yeni commit için [kontrollerin geçmesini](https://render.com/docs/deploys#integrating-with-ci) bekler. GitHub Pages ve Render bağımsız dağıtımlardır. Aynı commit üzerinde Actions işini yeniden çalıştırmak Pages yayınını tekrarlar. Render'da aynı sürümü yeniden başlatmak için ilgili servisi seçin. Bu işlemler mağazalara uygulama göndermez.

Bu başlangıç düzeni tek bölge ve tek örneklidir. [Kalıcı disk](https://render.com/docs/disks) kullanan API güncellenirken kısa bir kesinti olabilir. Canlı kullanımdan önce yedekleri geri yükleyerek sınayın, giriş ve yükleme hız sınırlarını gözlemleyin, disk ve hata alarmları kurun. Her güncellemede sabitlenmiş imaj özetlerini ve güvenlik duyurularını kontrol edin. Mağaza yazma yetkileri kapalıdır. [Yayın denetimleri](publishing.md) tamamlanana kadar kapalı tutun.

deploy/host/compose.yaml ve test-stack.sh yalnızca GitHub'daki geçici test ortamınındır. Test veritabanı ve e-posta ayarları canlı hesaplara bağlanmaz.
