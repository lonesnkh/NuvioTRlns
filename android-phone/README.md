# NuvioTRlns Android telefon

Android 8 ve üstü için bağımsız telefon istemcisi. Paket kimliği `org.nuviotrlns.phone`. Aile hesabı, keşif ve izinli katalog, kaynak sıralaması ve altyazılar Android TV ile aynı Worker protokolünü kullanır. Telefonda doğrudan HTTPS MP4, MKV, HLS ve DASH akışları için AndroidX Media3 kullanılır. Kişisel manifest bağlantısı Android Keystore ile korunur. Parola ve giriş belirteci kalıcı saklanmaz.

Katalogda Türkçe ve orijinal adla arama, film ve dizi sekmeleri, trend, sayfalama ve bölüm seçimi bulunur. Aile manifestinde varsa Oynatılabilir katalog önce açılır. Filmde **Oynat** veya dizide bölüm seçildiğinde Worker, merkezi kaynakları sorgular ve ilk uygun yayın otomatik başlar. Türkçe veya orijinal ses tercihi Worker’a iletilir. Uygun Türkçe WebVTT kullanılır ve yayın hata verirse sıradaki kaynak mevcut konumdan denenir. İsteğe bağlı **Kaynak seç** listesi oynatıcıdadır.

Telefon kaynak kodu [GPL-3.0](../android-tv/LICENSE) altında. NuvioMobile 1.0.1 değerlendirildi. Bu istemci ortak Worker sözleşmesini koruyan küçük bir Android/Media3 projesidir. TMDB logosu, NuvioTV 1.1.1’in TMDB atıf ekranında kullandığı varlıktan alınmıştır. [NuvioMobile 1.0.1](https://github.com/NuvioMedia/NuvioMobile/releases/tag/1.0.1) · [TMDB atıf koşulları](https://developer.themoviedb.org/docs/faq)

Birinci taraf native sağlayıcı `getStreams(tmdbId, type, season, episode)` CommonJS sözleşmesini, Promise ve izinli HTTPS GET isteklerini kullanır. Android istemci [Rhino 1.8.1 kaynak kodu](https://github.com/mozilla/rhino/tree/Rhino1_8_1_Release) sürümünü [MPL-2.0](https://www.mozilla.org/MPL/2.0/) altında ayrı bağımlılık olarak kullanır. Üçüncü taraf Nuvio sağlayıcı dosyaları APK’ya gömülmez. Telefonun mevcut Stremio aile akışı ilk tercih olarak kalır.

## Derleme ve otomatik test

Kullanıcı depolarının izole çalışma zamanı [QuickJS-kt 1.0.15 (Apache-2.0)](https://github.com/dokar3/quickjs-kt/tree/v1.0.15) kullanır. JavaScript tarayıcı uyumluluk katmanı [NuvioTV 1.1.1 PluginRuntime (GPL-3.0)](https://github.com/NuvioMedia/NuvioTV/blob/4cb3e3492a1e17a911702e74926bedecd593edea/app/src/full/java/com/nuvio/tv/core/plugin/PluginRuntime.kt) kaynağından alınmıştır. [jsoup](https://github.com/jhy/jsoup/tree/jsoup-1.21.2) ve [CryptoJS](https://github.com/brix/crypto-js/tree/4.2.0) MIT lisanslı ayrı bağımlılıklardır. Paketteki Cheerio uyarlaması bu jsoup köprüsünü kullanır.

JDK 17, Gradle 8.13 ve Android SDK 36 ile depo kökünden:

`sh
gradle -p android-phone :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
`

`NUVIOTRLNS_FAMILY_ORIGIN` aile sürümünün derlenebilmesi için gerekli, herkese açık Worker HTTPS kökenidir. Ayar verildiğinde giriş ekranı yalnızca e-posta ve parola ister. Farklı bir Worker ile yapılan debug denemelerinde bu ayar boş bırakılabilir ve ekranda sunucu adresi alanı açılır. Derlemeye kişisel aile bağlantısı veya API anahtarı girilmez. Debug APK `android-phone/app/build/outputs/apk/debug/app-debug.apk` altında oluşur. Debug imzası geliştirme içindir. İlk kararlı telefon sürümü kalıcı sürüm imzasıyla yayımlanmalıdır.

## İmzalı güncelleme kanalı

Üretim imzası çevre değişkenlerinden okunur. `NUVIOTRLNS_PHONE_SIGNING_STORE_FILE`, `NUVIOTRLNS_PHONE_SIGNING_STORE_PASSWORD`, `NUVIOTRLNS_PHONE_SIGNING_KEY_ALIAS` ve `NUVIOTRLNS_PHONE_SIGNING_KEY_PASSWORD` kullanın. Anahtar dosyaları ve parolalar Git dışında kalır. `:app:assembleRelease` komutu bunlar olmadan durur. Sürüm numarasını gerektiğinde `-PphoneVersionCode=<artan sayı>` ile verin.

Uygulama `NUVIOTRLNS_UPDATE_CHANNEL` ve `NUVIOTRLNS_UPDATE_PUBLIC_KEY` derleme ayarlarıyla güncellemeyi düzenli olarak açılışta kontrol eder. Anahtar, P-256 manifest imza anahtarının Base64 DER SPKI açık bölümüdür. APK imzalama anahtarı ve manifest imza anahtarı ayrı tutulur. Bildirim imzası, süre, paket, sürüm, aynı HTTPS kökeni ve boyut sınırı denetlenir. İndirilen APK için SHA-256, gerçek paket/sürüm ve kurulu uygulama imzası eşleşirse uygulama Android’in kurulum onayını açar. Kanal ayarları boşsa kontroller kapalıdır.

Sürüm APK’sını ve bildirim dosyasını aynı güvenilir HTTPS kökeninde yönlendirmesiz sunun. APK sertifika özetini `NUVIOTRLNS_PHONE_CERT_SHA256` olarak verin. Android SDK içindeki `apksigner.jar` ve `aapt2` yollarını `NUVIOTRLNS_APKSIGNER_JAR` ve `NUVIOTRLNS_AAPT2` ile ayarlayın. Manifestin gizli anahtar dosyasını `NUVIOTRLNS_UPDATE_SIGNING_KEY_FILE` ile, şifreliyse parolasını `NUVIOTRLNS_UPDATE_SIGNING_KEY_PASSWORD` ile verin. Özel anahtarı yayımlamayın.

`sh
node android-phone/sign-update.mjs phone.apk https://release.example.org/phone.apk https://release.example.org/phone.json phone.json
`

Telefon ve TV GitHub sürüm dosyalarını aynı araçla hazırlamak ve Windows’ta mevcut APK imzasını korumak için [ortak Android sürüm kanalına](../android-release/README.md) bakın. Android sistem yükleyicisinin tam akışı önemli bir sürümün kabul doğrulamasında ele alınır.
