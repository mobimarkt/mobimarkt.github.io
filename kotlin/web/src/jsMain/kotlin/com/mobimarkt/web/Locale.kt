package com.mobimarkt.web

import androidx.compose.runtime.compositionLocalOf

internal val Languages = linkedMapOf("en" to "English","tr" to "Türkçe","de" to "Deutsch","es" to "Español","zh" to "简体中文","ru" to "Русский")
internal val Locale = compositionLocalOf { "en" }
private val translations = """
Dashboard|Kontrol paneli|Dashboard|Panel|控制面板|Панель управления
Publishing dashboard|Yayın paneli|Veröffentlichungen|Panel de publicación|发布面板|Панель публикации
Publishing overview|Yayına genel bakış|Veröffentlichungsübersicht|Resumen de publicación|发布概览|Обзор публикации
Create release|Sürüm oluştur|Release erstellen|Crear versión|创建版本|Создать выпуск
App setup|Uygulama kurulumu|App einrichten|Configurar app|应用设置|Настройка приложения
Test and release|Test et ve yayınla|Testen und veröffentlichen|Probar y publicar|测试和发布|Тестирование и выпуск
App settings|Uygulama ayarları|App-Einstellungen|Ajustes de la app|应用设置|Настройки приложения
Add app|Uygulama ekle|App hinzufügen|Añadir app|添加应用|Добавить приложение
Help|Yardım|Hilfe|Ayuda|帮助|Помощь
Cancel|İptal|Abbrechen|Cancelar|取消|Отмена
Close|Kapat|Schließen|Cerrar|关闭|Закрыть
Mark complete|Tamamlandı olarak işaretle|Als erledigt markieren|Marcar como completada|标记为已完成|Отметить как выполненное
Set up app record|Uygulama kaydını hazırla|App-Eintrag einrichten|Configurar ficha de la app|设置应用记录|Настроить запись приложения
Official console|Resmi konsol|Offizielle Konsole|Consola oficial|官方控制台|Официальная консоль
Provider app ID|Mağaza uygulama kimliği|App-ID des Anbieters|ID de la app en la tienda|商店应用 ID|ID приложения в магазине
Create the app in the official developer console, then map its ID.|Uygulama kaydını resmi geliştirici konsolunda oluştur ve kimliğini mağazayla eşle.|Erstelle die App in der offiziellen Entwicklerkonsole und ordne anschließend ihre ID zu.|Crea la app en la consola oficial y vincula su ID.|在官方开发者控制台创建应用，然后关联其 ID。|Создайте приложение в официальной консоли разработчика и привяжите его ID.
Select Create app in Play Console and enter the Android package shown here.|Play Console’da Create app seçeneğini aç ve burada gösterilen Android paket adını gir.|Wähle in der Play Console „App erstellen“ und gib den hier angezeigten Android-Paketnamen ein.|Selecciona Crear aplicación en Play Console e introduce el paquete de Android que aparece aquí.|在 Play 管理中心选择创建应用，然后输入此处显示的 Android 包名。|Выберите «Создать приложение» в Play Console и введите указанный здесь пакет Android.
Complete the Play Console declarations and save the app record.|Play Console beyanlarını tamamla ve uygulama kaydını kaydet.|Fülle die Erklärungen in der Play Console aus und speichere den App-Eintrag.|Completa las declaraciones de Play Console y guarda la ficha de la app.|完成 Play 管理中心的声明并保存应用记录。|Заполните декларации в Play Console и сохраните запись приложения.
Enter the registered package name as the provider app ID.|Mağaza uygulama kimliği alanına kayıtlı paket adını gir.|Gib den registrierten Paketnamen als App-ID des Anbieters ein.|Introduce el nombre de paquete registrado como ID de la app en la tienda.|将已注册的包名填写为商店应用 ID。|Укажите зарегистрированное имя пакета как ID приложения в магазине.
Select New App in App Store Connect and choose the registered iOS bundle ID shown here.|App Store Connect’te New App’i aç ve burada gösterilen kayıtlı iOS bundle ID’yi seç.|Wähle „Neue App“ in App Store Connect und dann die hier angezeigte registrierte iOS-Bundle-ID.|Selecciona Nueva app en App Store Connect y elige el ID de paquete de iOS registrado que aparece aquí.|在 App Store Connect 中选择新建应用，然后选择此处显示的已注册 iOS 软件包 ID。|Выберите «Новое приложение» в App Store Connect, затем указанный здесь зарегистрированный iOS Bundle ID.
Create the app record and enter its numeric Apple ID as the provider app ID.|Uygulama kaydını oluştur ve sayısal Apple ID’yi mağaza uygulama kimliği alanına gir.|Erstelle den App-Eintrag und gib seine numerische Apple-ID als App-ID des Anbieters ein.|Crea la ficha de la app e introduce su Apple ID numérico como ID de la app en la tienda.|创建应用记录，然后将数字 Apple ID 填写为商店应用 ID。|Создайте запись приложения и укажите её числовой Apple ID как ID приложения в магазине.
Workflow|İş akışı|Ablauf|Flujo de trabajo|工作流程|Процесс
App stores|Uygulama mağazaları|App-Stores|Tiendas de apps|应用商店|Магазины приложений
Pricing|Fiyatlar|Preise|Precios|定价|Цены
Mobile|Mobil|Mobil|Móvil|移动端|Мобильное приложение
Documentation|Belgeler|Dokumentation|Documentación|文档|Документация
Sign in|Giriş yap|Anmelden|Iniciar sesión|登录|Войти
Sign out|Çıkış yap|Abmelden|Cerrar sesión|退出登录|Выйти
Open demo|Demoyu aç|Demo öffnen|Abrir demo|打开演示|Открыть демо
Open workspace|Çalışma alanını aç|Arbeitsbereich öffnen|Abrir espacio de trabajo|打开工作区|Открыть рабочую область
Mobile releases|Mobil sürümler|Mobile Releases|Lanzamientos móviles|移动应用发布|Мобильные релизы
Ship once.|Bir kez hazırla.|Einmal vorbereiten.|Prepara una vez.|准备一次。|Подготовьте один раз.
Go everywhere.|Her mağazaya ulaş.|Überall veröffentlichen.|Llega a todas las tiendas.|发布到各大商店。|Публикуйте в разных магазинах.
Manage signed builds, localized listings and review status across eight app stores from one workspace.|Sekiz mağazada imzalı paketleri, yerelleştirilmiş listelemeleri ve inceleme durumunu tek çalışma alanından yönet.|Verwalte signierte Builds, lokalisierte Einträge und Prüfstatus für acht Stores an einem Ort.|Gestiona compilaciones firmadas, fichas localizadas y revisiones de ocho tiendas en un solo espacio.|在一个工作区管理八大商店的签名构建包、本地化商店信息和审核状态。|Управляйте подписанными сборками, локализованными карточками и проверками в восьми магазинах из одного места.
Explore the demo|Demoyu keşfet|Demo ansehen|Explorar la demo|体验演示|Попробовать демо
Read the docs|Belgeleri oku|Dokumentation lesen|Leer la documentación|查看文档|Читать документацию
One release plan. Every target in view.|Tek sürüm planı. Bütün hedefler görünür.|Ein Releaseplan für alle Ziele.|Un plan para todos los destinos.|一份发布计划，覆盖所有目标。|Один план для всех целей.
Prepare builds and listings|Paketleri ve listelemeleri hazırla|Builds und Einträge vorbereiten|Preparar compilaciones y fichas|准备构建包和商店信息|Подготовьте сборки и карточки
Preflight and approve|Ön kontrolden geçir ve onayla|Prüfen und freigeben|Validar y aprobar|预检和审批|Проверьте и утвердите
Track store outcomes|Mağaza sonuçlarını izle|Store-Status verfolgen|Seguir los resultados|跟踪商店状态|Отслеживайте результаты
Plans for every release team|Her yayın ekibine uygun planlar|Tarife für jedes Release-Team|Planes para cada equipo|适合各类发布团队的方案|Тарифы для каждой команды
Choose a billing period and currency.|Fatura dönemini ve para birimini seç.|Abrechnungszeitraum und Währung auswählen.|Elige un período y una moneda.|选择账单周期和币种。|Выберите период оплаты и валюту.
Monthly|Aylık|Monatlich|Mensual|按月|Ежемесячно
Yearly|Yıllık|Jährlich|Anual|按年|Ежегодно
Currency|Para birimi|Währung|Moneda|币种|Валюта
Free|Ücretsiz|Kostenlos|Gratis|免费|Бесплатно
per month|aylık|pro Monat|al mes|每月|в месяц
per year|yıllık|pro Jahr|al año|每年|в год
Try the workspace|Çalışma alanını dene|Arbeitsbereich testen|Probar el espacio|试用工作区|Попробовать рабочую область
Choose plan|Planı seç|Tarif auswählen|Elegir plan|选择方案|Выбрать тариф
Provider API usage is billed by your AI provider.|Yapay zekâ API kullanımını sağlayıcın faturalandırır.|Die API-Nutzung wird vom KI-Anbieter abgerechnet.|Tu proveedor de IA factura el uso de la API.|AI 服务商会单独收取 API 使用费。|Использование API оплачивается провайдеру ИИ.
Checkout is not yet available for this currency.|Bu para biriminde ödeme henüz açık değil.|Zahlungen in dieser Währung sind noch nicht verfügbar.|Aún no hay pagos en esta moneda.|该币种尚未开放支付。|Оплата в этой валюте пока недоступна.
Start free|Ücretsiz başla|Kostenlos starten|Empezar gratis|免费开始|Начать бесплатно
Release workspace|Sürüm çalışma alanı|Release-Arbeitsbereich|Espacio de lanzamientos|发布工作区|Рабочая область релизов
Store readiness|Mağaza hazırlığı|Store-Bereitschaft|Estado de las tiendas|商店连接状态|Готовность магазинов
Screenshot studio|Ekran görüntüsü stüdyosu|Screenshot-Studio|Estudio de capturas|截图工作室|Студия скриншотов
AI provider keys|Yapay zekâ sağlayıcı anahtarları|KI-Anbieterschlüssel|Claves de proveedores de IA|AI 服务商密钥|Ключи поставщиков ИИ
Billing|Faturalandırma|Abrechnung|Facturación|账单|Оплата
Projects|Projeler|Projekte|Proyectos|项目|Проекты
Releases|Sürümler|Releases|Lanzamientos|发布|Релизы
Connections|Bağlantılar|Verbindungen|Conexiones|连接|Подключения
Overview|Genel bakış|Übersicht|Resumen|概览|Обзор
Listing|Mağaza listelemesi|Store-Eintrag|Ficha de tienda|商店信息|Карточка
Builds and media|Paketler ve görseller|Builds und Medien|Compilaciones y medios|构建包和素材|Сборки и медиа
Store mapping|Mağaza eşleme|Store-Zuordnung|Vínculos de tiendas|商店映射|Связи с магазинами
New project|Yeni proje|Neues Projekt|Nuevo proyecto|新建项目|Новый проект
Project name|Proje adı|Projektname|Nombre del proyecto|项目名称|Имя проекта
Default listing locale|Varsayılan listeleme dili|Standardsprache|Idioma predeterminado|默认商店语言|Язык карточки
Android package|Android paket adı|Android-Paketname|Paquete Android|Android 包名|Пакет Android
iOS bundle ID|iOS paket kimliği|iOS-Bundle-ID|ID del paquete iOS|iOS 软件包 ID|Идентификатор iOS
Save|Kaydet|Speichern|Guardar|保存|Сохранить
Create|Oluştur|Erstellen|Crear|创建|Создать
Create workspace|Çalışma alanı oluştur|Arbeitsbereich erstellen|Crear espacio de trabajo|创建工作区|Создать рабочую область
Choose a workspace|Çalışma alanı seç|Arbeitsbereich auswählen|Elige un espacio|选择工作区|Выберите рабочую область
Workspace name|Çalışma alanı adı|Name des Arbeitsbereichs|Nombre del espacio|工作区名称|Имя рабочей области
Loading|Yükleniyor|Lädt|Cargando|正在加载|Загрузка
No projects yet|Henüz proje oluşturulmadı|Noch keine Projekte|Aún no hay proyectos|暂无项目|Проектов пока нет
No releases yet|Henüz sürüm yok|Noch keine Releases|Aún no hay lanzamientos|暂无发布|Релизов пока нет
Version|Sürüm|Version|Versión|版本|Версия
Release notes|Sürüm notları|Versionshinweise|Notas de versión|版本说明|Примечания к релизу
App title|Uygulama başlığı|App-Titel|Título de la app|应用名称|Название приложения
Short description|Kısa açıklama|Kurzbeschreibung|Descripción breve|简短说明|Краткое описание
Full description|Tam açıklama|Vollständige Beschreibung|Descripción completa|详细说明|Полное описание
Upload file|Dosya yükle|Datei hochladen|Subir archivo|上传文件|Загрузить файл
Upload capture|Ekran görüntüsü yükle|Aufnahme hochladen|Subir captura|上传原始截图|Загрузить снимок
Choose devices|Cihazları seç|Geräte auswählen|Seleccionar dispositivos|选择设备|Выбрать устройства
Store|Mağaza|Store|Tienda|商店|Магазин
Device slot|Cihaz yuvası|Geräteformat|Formato del dispositivo|设备规格|Формат устройства
Size|Boyut|Größe|Tamaño|尺寸|Размер
Capture|Ekran görüntüsü|Aufnahme|Captura|原始截图|Снимок
Provider|Sağlayıcı|Anbieter|Proveedor|服务商|Провайдер
Art direction prompt|Görsel tasarım komutu|Prompt für die Gestaltung|Prompt de dirección artística|视觉设计提示词|Промпт оформления
Refine with Claude|Claude ile düzenle|Mit Claude verfeinern|Mejorar con Claude|用 Claude 优化|Уточнить с Claude
Generate draft|Taslak üret|Entwurf erzeugen|Generar borrador|生成草稿|Создать черновик
Review screenshot|Ekran görüntüsünü incele|Screenshot prüfen|Revisar captura|审核截图|Проверить скриншот
Assign to slot|Cihaz yuvasına ekle|Gerät zuordnen|Asignar al formato|分配到设备规格|Назначить формату
Existing image|Mevcut görsel|Vorhandenes Bild|Imagen existente|现有图片|Существующее изображение
Download|İndir|Herunterladen|Descargar|下载|Скачать
Original app capture only|Yalnızca orijinal uygulama görüntüsü|Nur Originalaufnahme der App|Solo captura original de la app|仅限应用原始截图|Только исходный снимок приложения
I confirm this shows the app in use.|Bu görüntünün uygulamayı kullanım sırasında gösterdiğini onaylıyorum.|Ich bestätige, dass die App in Benutzung zu sehen ist.|Confirmo que muestra la app en uso.|我确认此图展示了应用的实际使用。|Подтверждаю, что здесь показана работа приложения.
API key|API anahtarı|API-Schlüssel|Clave API|API 密钥|Ключ API
Save key|Anahtarı kaydet|Schlüssel speichern|Guardar clave|保存密钥|Сохранить ключ
Revoke|İptal et|Widerrufen|Revocar|撤销|Отозвать
Connected|Bağlı|Verbunden|Conectado|已连接|Подключено
Image generation|Görsel üretimi|Bilderzeugung|Generación de imágenes|图像生成|Создание изображений
Prompt refinement|Komut iyileştirme|Prompt-Optimierung|Mejora de prompts|提示词优化|Уточнение промпта
New release|Yeni sürüm|Neues Release|Nuevo lanzamiento|新建发布|Новый релиз
Save draft|Taslağı kaydet|Entwurf speichern|Guardar borrador|保存草稿|Сохранить черновик
Run preflight|Ön kontrolü çalıştır|Vorprüfung starten|Ejecutar validación|运行预检|Запустить проверку
Approve plan|Planı onayla|Plan freigeben|Aprobar plan|批准计划|Утвердить план
Queue approved targets|Onaylı hedefleri sıraya al|Freigegebene Ziele einreihen|Poner destinos aprobados en cola|将已批准的目标排队|Поставить утверждённые цели в очередь
Refresh|Yenile|Aktualisieren|Actualizar|刷新|Обновить
Retry target|Hedefi yeniden dene|Ziel erneut versuchen|Reintentar destino|重试目标|Повторить попытку
Export report|Raporu indir|Bericht exportieren|Exportar informe|导出报告|Экспортировать отчёт
Manage subscription|Aboneliği yönet|Abo verwalten|Gestionar suscripción|管理订阅|Управлять подпиской
Connect your phone|Telefonunu bağla|Telefon verbinden|Conectar el teléfono|连接手机|Подключить телефон
Device code|Cihaz kodu|Gerätecode|Código del dispositivo|设备代码|Код устройства
Approve device|Cihazı onayla|Gerät freigeben|Aprobar dispositivo|批准设备|Подтвердить устройство
Kotlin Multiplatform|Kotlin Multiplatform|Kotlin Multiplatform|Kotlin Multiplatform|Kotlin Multiplatform|Kotlin Multiplatform
""".trim().lineSequence().associate { row->row.split('|').let{it.first() to it.drop(1)} }

internal fun label(key:String,lang:String):String {
    val index=Languages.keys.indexOf(lang)-1
    return if(index<0)key else translations[key]?.getOrNull(index)?:key
}
