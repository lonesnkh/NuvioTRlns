# NuvioTRlns proje durumu

Güncelleme 2 Aralık 2026. PR #4 aile altyazısını, PR #5 izinli video motorunu ve PR #6 zamanlanmış kataloğu ekledi. PR #7 (Android TV) ve PR #8 (dinamik sağlayıcı ve aile kataloğu) `main` dalına birleştirildi. Bu dağıtımın `main` tabanı `29a39f4`. Kullanıcı önceki aile eklentisiyle Android telefonda *Big Buck Bunny* oynatmayı, otomatik altyazıyı ve sarmayı doğruladı.

## Bağımsız Android TV istemcisi

- `android-tv/prepare.mjs` NuvioTV 1.1.1’in `4cb3e3492a1e17a911702e74926bedecd593edea` sürümünü doğrular ve yerel GPL-3.0 yamasını uygular. Upstream oynatıcı, televizyon arayüzü, yerel sağlayıcı depoları ve Stremio yönetimi kullanılır. Paket kimliği `org.nuviotrlns.tv`. Kurulum ve kaynak kodu bilgileri [Android TV README](android-tv/README.md) dosyasında.
- Aile girişi mevcut Worker’ın oturum ve kişisel eklenti uç noktalarını kullanır. Parola ve oturum tokeni saklanmaz. Kişisel eklenti bağlantısı cihaza özel kalır ve upstream eklenti eşitlemesine dahil edilmez. Genel eklenti ayarlarıyla aile hesabı eşitlemesi henüz sunucuya bağlanmadı.
- AutoSync varsayılan olarak açık. Türkçe arayüz, ses ve altyazı tercihleri ile orijinal ses seçimi var. Aile Worker’ına ses tercihi iletilir. TMDB yapılandırıldığında ayrıntılar Türkçe özet ve orijinal başlığı tercih eder. Katalog araması kurulu sağlayıcılara bağlı. Kataloglar arasında Türkçe/orijinal ad eşleştirmesi henüz geliştirilmedi.
- P2P kaynakları listelenmez, torrent motoru ve upstream uygulama güncelleyicisi devre dışıdır. Bu aşamada Android kodu ve imzası değiştirilmedi.
- Geçici aile hesabıyla canlı Worker oturumu, kişisel eklenti manifesti, altyazı kaynağının ilanı ve orijinal ses seçeneğiyle doğrudan kaynak yanıtı doğrulandı. Geçici hesap silindi.
- JDK 17 ve Android SDK 36 ile `:app:assembleFullDebug` başarılı. İmzalı evrensel APK’nın paket adı ve Android TV başlatıcısı doğrulandı. APK yerelde `outputs/NuvioTRlns-Android-TV-0.1.0.apk` konumunda. SHA-256 `D4623E39C6ABE47544B9A07500B01C9FF17F104FB3935BD2FE8E84208488795C`. Derleme çıktısı ve imza anahtarı Git’e eklenmedi.
- 33 sunucu testi, üç Android birim testi ve GitHub CI geçti. Kullanıcı fiziksel TV’de kurulumu, açılışı, kumandayı, Türkçe arayüzü, aile girişini, otomatik eklenti kurulumunu, Türkçe altyazı seçimini, AutoSync’i, sarmayı, yeniden açılışta oturumun korunmasını, üçüncü taraf eklenti kurulumunu ve bilgisayar kapalıyken çalışmayı doğruladı.
- Big Buck Bunny canlı aile katalog API’sinde bulunuyor. Kullanıcı son fiziksel TV testinde aramada hâlâ görünmediğini bildirdi. Cinemeta olası bir etken ve neden doğrulanmadı. İnceleme katalog ve arama aşamasına ertelendi.
- Kalıcı geliştirme öncelikleri [yol haritasında](ROADMAP.md).

## Dinamik sağlayıcı ve native depo

- Aileye özel Stremio kataloğu, onaylı kaynakları IMDb kimliğiyle birleştiriyor. Dizilerde kaynak bulunan bölüm kimlikleri meta yanıtında listeleniyor. `catalogTitle`, `catalogAliases` ve `catalogDescription` alanları özgün başlık, Türkçe adla arama ve açıklama sağlıyor.
- İzinli JSON ve Stremio adaptörleri talep anında paralel sorgulanıyor. Kimlik ve bölüm TMDB’den doğrulanıyor. Dinamik sonuçlar mevcut sıralama ve AutoSync davranış ipuçlarını kullanıyor. Açık lisanslı örnek sağlayıcı yapılandırması `config/video-providers-public-sample.json`. Aile kapsamı ve açık sağlayıcı kapsamı ayrı.
- `feat/native-provider-install` dalında Worker `/native/v1/manifest.json` yolunda kullanılabilir Nuvio uzantı deposu sunuyor. Sürümlü CommonJS dosyası Worker’a paketleniyor ve SHA-256 özeti doğrulanıyor. Canlı manifestten indirilen JavaScript, TMDB 10378 için iki doğrudan video kaynağı döndürdü. 39 otomatik test geçti. Kurulum [dinamik sağlayıcı kılavuzunda](docs/dynamic-providers.md).
- Sağlayıcı sağlık geçmişi `feat/provider-health` dalında geliştirildi. Son yedi UTC gününde başarılı, boş ve hatalı yanıtlar ile ortalama süre ayrı aile ve açık erişim sayaçlarında tutuluyor. Yetkili üyeler `/family/video-status` üzerinden okuyabiliyor. 42 otomatik test, panel derlemesi ve Worker dağıtım provası geçti. Sağlık değişikliği canlıya henüz yayımlanmadı.
- `feat/tmdb-family-discovery` dalı aileye özel, varsayılan olarak kapalı TMDB keşif kataloğunu ekliyor. Film/dizi popüler ve haftalık trend sayfaları, Türkçe/orijinal adla arama ve ayrıntılar hazır. Dinamik motorda yayıncının açıkça sunduğu HTML veri bloğu destekleniyor. 46 otomatik test, panel derlemesi ve iki canlı TMDB arama sorgusu geçti. Yeni katalog ve HTML adaptörü üretime yayımlanmadı.
- Türkiye platform filtreleri ve daha uzun dizilerde ek sezonlar, oynatma sırasında konumu koruyan failover, aile eşitlemesi ve kalıcı imzalama açık.

## Canlı sistem

- Cloudflare Workers Free üzerinde aile eklentisi 0.5.0 çalışıyor. Aile giriş sayfası `/family`. Canlı Worker dağıtım sürümü `967540b8-0305-4d0d-b0e0-bcf5f26f4715`. Aile üyeleri kendi kişisel bağlantılarını kullanır. Supabase şeması, RLS ve mevcut üye hesapları korundu.
- Mevcut aile hesapları, Supabase Auth davetleri ve PostgreSQL RLS ile korunuyor. Genel kayıt ve anonim giriş kapalı. Şema `supabase/migrations/20261202015803_family.sql`. İzleme verileri için altyapı var. Nuvio istemcileri bu verileri henüz eşitlemiyor.
- Worker `worker/index.js`, `worker/subtitles.js` ve `server/subtitles/` aracılığıyla OpenSubtitles, SubDL, SubSource ve TMDB kullanıyor. Türkçe altyazı sıralaması, otomatik WebVTT, yedek seçim ve AutoSync ipuçları mevcut. Altyazı önbelleği ve limitleri `FamilyState` içinde. Video byte’ları doğrudan kaynak sunucudan gelir. Worker yalnızca bağlantı/JSON verir ve medya sağlığı için HEAD kullanır.
- `worker/video-library.js` ayrı SQLite Durable Object içinde izinli kayıtları IMDb/TMDB, sezon ve bölümle indeksler. `worker/video-feeds.js` kaynakları doğrular. Beş dakikalık Cron beslemeleri sırayla kontrol eder. Sağlıklı kaynak 12 saat sonra yeniden doğrulanır. Hatalı güncellemede son başarılı liste korunur. Eski 4,8 KB ve yedi günlük katalog sınırı canlı veri için kalktı. Güncel sınırlar en çok 16 dış feed, feed başına 20 kayıt ve 48 KiB. Bilgisayarın açık kalması gerekmez.
- Canlı katalog `config/approved-video-sample.json` içindeki açık lisanslı Big Buck Bunny ile sınırlı. Geçici hesapla giriş ve kişisel manifest, Big Buck Bunny araması ve meta yanıtı, doğrudan aile video kaynakları ve gerçek bir bölüm için otomatik Türkçe WebVTT ile manuel altyazı seçenekleri canlı doğrulandı. Bağlantısız aile kataloğu 404 döndü. Geçici hesap kaldırıldı. Ücretli hizmet etkinleştirilmedi.
- Yerel panel `npm.cmd run build` ve `npm.cmd start` ile çalışır. Yönetim paneli ve yerel video önizlemesi ayrı akışlardır. Bulut dağıtımı `npm.cmd run cloud:deploy` ile yapılır. Gelecekte dağıtırken otomatik katalog kodunu içeren sürümü kullanın. `VIDEO_CATALOG_ENABLED` ve izinli feed ayarları README’de. Gizli değerler yerel `.env` ve Worker Secrets içinde kalır.

## Eklenti incelemeleri

| Proje | Korunacak bulgu |
| --- | --- |
| NuvioTR | JSON depo dizini keşif ve envanter sağlıyor. Ayrı kod lisansı doğrulanamadı. |
| Turkish Nuvio | Hermes/CommonJS sağlayıcıları, ortak TMDB/HLS yardımcıları ve kaynak CI kontrolleri. Kod GPL-3.0. |
| Manitux | Sağlayıcılar, alan adı haritası ve katalog/meta ayrımı. İncelenen eklenti depolarında kod lisansı doğrulanmadı. |
| İzleLAN | Sürümlü yayın ve altyazı sağlayıcıları ile ayrı katalog manifesti. İç sıralama, sağlık algoritması ve kod lisansı doğrulanmadı. |

Birincil bağlantılar, statik ölçüm yöntemi ve izinli kaynak önerileri [video kaynak incelemesinde](docs/video-kaynak-incelemesi.md). Ölçümler manifest/dizin indirmesine ait. Dört projeden kod veya yayın adresi alınmadı.

## Sonraki aşama

1. Bağımsız Android telefon uygulaması ve güvenli APK güncelleme akışını öne al. Mevcut TV test APK’sının imzası doğrulandı. Üretim imzalama anahtarı, sertifika uyumu ve güvenli sürüm kanalı sonraki geliştirmede ele alınacak.
2. Kataloglara Türkiye platform filtreleri ve ortak ad eşleştirmesi ekle. Aile kataloğunun aramaya katılımını ve Cinemeta sonuçlarının birleştirilmesini otomatik testlerle incele.
3. Aileye ait eklenti ayarları, izleme ilerlemesi, geçmiş, favoriler ve oynatma tercihlerinin eşitlemesini ele al.
