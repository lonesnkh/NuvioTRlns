# NuvioTRlns proje durumu

Güncelleme 2 Aralık 2026. PR #4 aile altyazısını, PR #5 izinli video motorunu, PR #6 zamanlanmış kataloğu ekledi. Android TV çalışması `feat/android-tv-mvp` dalında, `main` üzerindeki `c1fd0da` temelinden ayrıldı. Kullanıcı, mevcut aile eklentisiyle Android telefonda *Big Buck Bunny* oynatmayı, otomatik altyazıyı ve sarmayı doğruladı. Dinamik açık katalog çalışması durduruldu ve Android dalına alınmadı.

## Bağımsız Android TV istemcisi

- `android-tv/prepare.mjs` NuvioTV 1.1.1’in `4cb3e3492a1e17a911702e74926bedecd593edea` sürümünü doğrular ve yerel GPL-3.0 yamasını uygular. Upstream oynatıcı, televizyon arayüzü, yerel sağlayıcı depoları ve Stremio yönetimi kullanılır. Paket kimliği `org.nuviotrlns.tv`. Kurulum ve kaynak kodu bilgileri [Android TV README](android-tv/README.md) dosyasında.
- Aile girişi mevcut Worker’ın oturum ve kişisel eklenti uç noktalarını kullanır. Parola ve oturum tokeni saklanmaz. Kişisel eklenti bağlantısı cihaza özel kalır ve upstream eklenti eşitlemesine dahil edilmez. Genel eklenti ayarlarıyla aile hesabı eşitlemesi henüz sunucuya bağlanmadı.
- AutoSync varsayılan olarak açık. Türkçe arayüz, ses ve altyazı tercihleri ile orijinal ses seçimi var. Aile Worker’ına ses tercihi iletilir. TMDB ayrıntıları Türkçe özet ve orijinal başlığı kullanır. Katalog araması, çeviri kapsaması, cihazda aile girişi ve oynatma ayrıca doğrulanmalı.
- P2P kaynakları listelenmez ve torrent başlatma devre dışıdır. Cloudflare ve Supabase üretim yapılandırmaları değiştirilmedi.

## Canlı sistem

- Cloudflare Workers Free üzerinde aile eklentisi 0.4.1 çalışıyor. Aile giriş sayfası `/family`. Aile üyeleri kendi kişisel Nuvio bağlantılarını kullanır. Bu dosyaya kişisel bağlantı veya kimlik bilgisi eklemeyin.
- Mevcut aile hesapları, Supabase Auth davetleri ve PostgreSQL RLS ile korunuyor. Genel kayıt ve anonim giriş kapalı. Şema `supabase/migrations/20261202015803_family.sql`. İzleme verileri için altyapı var. Nuvio istemcileri bu verileri henüz eşitlemiyor.
- Worker `worker/index.js`, `worker/subtitles.js` ve `server/subtitles/` aracılığıyla OpenSubtitles, SubDL, SubSource ve TMDB kullanıyor. Türkçe altyazı sıralaması, otomatik WebVTT, yedek seçim ve AutoSync ipuçları mevcut. Altyazı önbelleği ve limitleri `FamilyState` içinde. Video byte’ları doğrudan kaynak sunucudan gelir. Worker yalnızca bağlantı/JSON verir ve medya sağlığı için HEAD kullanır.
- `worker/video-library.js` ayrı SQLite Durable Object içinde izinli kayıtları IMDb/TMDB, sezon ve bölümle indeksler. `worker/video-feeds.js` kaynakları doğrular. Beş dakikalık Cron beslemeleri sırayla kontrol eder. Sağlıklı kaynak 12 saat sonra yeniden doğrulanır. Hatalı güncellemede son başarılı liste korunur. Eski 4,8 KB ve yedi günlük katalog sınırı canlı veri için kalktı. Güncel sınırlar en çok 16 dış feed, feed başına 20 kayıt ve 48 KiB. Bilgisayarın açık kalması gerekmez.
- Canlı katalog yalnızca `config/approved-video-sample.json` içindeki açık lisanslı Big Buck Bunny örneklerini içeriyor. HLS ve DASH canlı aile bağlantısı üzerinden FFmpeg ile açıldı. Geçici aile hesabıyla giriş, otomatik Türkçe WebVTT ve 1/1 zamanlanmış katalog yazımı doğrulandı. Geçici hesaplar kaldırıldı. Bu sürümde 33 otomatik test ve panel derlemesi geçti. Ücretli hizmet etkinleştirilmedi.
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

1. Mevcut kişisel bağlantıyla Android ve Android TV’de Big Buck Bunny oynatma, AutoSync ve oynatma sırasında yedek kaynağa geçişi doğrula.
2. Hak sahibinin onayladığı doğrudan HTTPS film ve dizi feed’lerini ekle. TMDB/IMDb bölüm eşleşmesini ve gerçek Türkçe dublajı doğrula. Yapımcı lisanslarını ve atıfları belgeleyip video trafiğini kaynağında tut.
3. İhtiyaç olduğunda katalog izleme ve kaynak hatası bildirimlerini genişlet. Daha büyük lisanslı katalog geldikten sonra parça sınırlarını gerçek verilerle ölç.
4. Android TV’de aile girişini, eklenti kurulumunu, oynatmayı, AutoSync’i ve kaynak geçişini test et. Ardından aileye ait eklenti ayarları, izleme ilerlemesi, geçmiş, favoriler ve oynatma tercihleri eşitlemesini ele al.
