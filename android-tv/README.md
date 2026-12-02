# NuvioTRlns Android TV

Bu Android TV uygulaması **NuvioTV 1.1.1** temel alınarak geliştirildi. NuvioTV ekibinin kaynak geçmişi ve atıfları korunur. Derleme, upstream deponun `4cb3e3492a1e17a911702e74926bedecd593edea` commit’ini ve bu dizindeki `nuviotrlns.patch` dosyasını kullanır. Değişiklikler GPL-3.0 altında dağıtılır. [Upstream sürüm](https://github.com/NuvioMedia/NuvioTV/releases/tag/1.1.1) · [Lisans](LICENSE)

NuvioTRlns paket kimliği `org.nuviotrlns.tv`. Bu sürüm Android TV'nin uygulama başlatıcısını, upstream oynatıcıyı, standart Nuvio sağlayıcı depolarını ve Stremio eklentilerini kullanıyor. İlk açılışta Nuvio karşılama ekranı görünürse **Hesapsız devam et** seçeneğini kullanın. Aile girişi, Ayarlar → Entegrasyonlar → **NuvioTRlns aile hesabı** altında. Davetle parolanızı oluşturduktan sonra giriş yapın. Bir aile sunucusu derlemeye eklenmediyse sunucu adresini burada girin. Girişle cihaza özel eklenti kuruluyor. Bu bağlantıyı diğer eklenti yapılandırmalarıyla eşitleme kapsamına almayın. Sunucu tarafında bir kişisel bağlantının süresi dolduğunda tekrar giriş yapın. Çıkış yalnızca cihazdaki bağlantıyı kaldırır.

AutoSync upstream’de varsayılan olarak açık. Yeni profillerin ses ve altyazı dili Türkçe. Oynatma ayarlarından **Orijinal ses** seçilebilir. Aile eklentisine Türkçe veya orijinal ses tercihi kaynak sıralaması için iletilir. TMDB ayrıntıları kullanılabiliyorsa orijinal başlık ve Türkçe özet tercih edilir. Genel katalog sonuçları ve Türkçe/orijinal adlarla arama, kurulu katalogların dil ve arama davranışına bağlıdır. Uygulama, torrent ve istemci tarafı eş çözümleme kaynaklarını liste dışı bırakır. Bu projede yeni video proxy bulunmaz.

## Derleme

JDK 17 ve Android SDK 36 ile, repo kökünden:

```powershell
node android-tv/prepare.mjs
Set-Location .android-build/NuvioTV
.\gradlew.bat :app:testFullDebugUnitTest --tests com.nuvio.tv.core.family.FamilyEndpointTest :app:assembleFullDebug
```

NuvioTV bu varyantı imzalamak için dört `NUVIO_RELEASE_*` ortam değişkenini kullanır. Kendi test keystore’unuzu oluşturun ve sırasıyla `NUVIO_RELEASE_STORE_FILE`, `NUVIO_RELEASE_STORE_PASSWORD`, `NUVIO_RELEASE_KEY_ALIAS` ve `NUVIO_RELEASE_KEY_PASSWORD` değerlerini yerel olarak ayarlayın. Anahtarları veya `.env` dosyasını repoya eklemeyin. İsteğe bağlı `NUVIOTRLNS_FAMILY_ORIGIN` yalnızca aile Worker’ının herkese açık HTTPS kökenini derlemeye yazar. APK `app/build/outputs/apk/full/debug/app-full-universal-debug.apk` konumundadır.

Upstream ve bu yamalar APK’nın karşılık gelen kaynaklarını ve derleme tanımını sağlar. Aile hesabı üzerinden genel eklenti ayarlarını ve izleme durumunu sunucuya eşitlemek ayrı bir uygulama aşamasıdır.

Güvenli TV güncelleyicisi için ortak açık anahtar ve TV kanal adresi derleme sırasında verilir. `-PtvVersionCode` mevcut sürümden büyük olmalı ve sürüm APK’sı mevcut televizyon uygulamasıyla aynı imzayı taşımalıdır. [Android sürüm kanalı](../android-release/README.md)

Bu dağıtıma mevcut sunucunun TMDB anahtarı gömülmez. Türkçe TMDB açıklamaları için TMDB uyumlu bir katalog ya da upstream’in `local.properties` içindeki istemci yapılandırması gerekir. Eklenti aramalarının hangi isimleri eşleştirdiğini katalog sağlayıcısı belirler.
