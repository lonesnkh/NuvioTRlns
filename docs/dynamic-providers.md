# Dinamik sağlayıcılar ve aile kataloğu

Aile eklentisinin Stremio manifesti, video beslemeleri etkinse **NuvioTRlns · Oynatılabilir** film ve dizi kataloglarını ilan eder. Arama, mevcut onaylı beslemelerdeki başlığı ve varsa `catalogAliases` alanındaki adları eşleştirir. Katalog girdilerinde `catalogTitle` ve Türkçe `catalogDescription` verilebilir. Dizilerde indekslenmiş bölümler gösterilir. Arama sonuçlarının varlığı kaynak sunucusunun anlık erişilebilirliğini garanti etmez. Oynatma isteğinde mevcut sağlık kontrolü, sıralama ve tekrar eleme devreye girer. Geniş TMDB metadata keşfi ileride ayrı katalog olarak eklenecek.

## Talep anında sorgu

Worker dağıtımında `VIDEO_QUERY_CONFIG_FILE=data/video-queries.json` kullanılabilir. Aşağıdaki adresler biçim örneğidir. Sağlayıcının ve medyanın HTTPS kökenlerini, entegrasyon ve erişim izni doğrulandıktan sonra belirtin.

`json
{
  "schema": 1,
  "providers": [
    {
      "id": "hak-sahibi",
      "name": "Hak sahibi",
      "adapter": "json",
      "url": "https://owner.example.org/api/videos",
      "origins": ["https://owner.example.org"],
      "rightsConfirmed": true,
      "public": false
    }
  ]
}
`

JSON adaptörü alanları sorgu parametreleri olarak gönderir. Film ve dizilerde `type`, `tmdbId` ve `imdbId` zorunludur. Dizide `type=tv`, `season` ve `episode` gönderilir. Yanıt `{"schema":1,"rightsConfirmed":true,"items":[...]}` biçimindedir. Her kayıt tam kimliği, başlığı ve doğrudan medya adresini içerir. `audio`, `originalAudio`, `subtitles` ve `quality` eklenebilir. İzin geri çekilirse `{"schema":1,"rightsConfirmed":false,"items":[]}` dönülebilir. Önbellek sürelerinden bağımsız olarak erişimi kaldırmak için sağlayıcıyı dağıtım ayarından çıkarın. Tüm dinamik sağlayıcıları kaldırmak için boş `providers` dizisi kullanın.

`stremio` adaptöründe `url` alanı standart `/manifest.json` ile bitmelidir. Worker, IMDb kimliği ve bölümle standart stream yolunu çağırır. Yalnızca izin verilen kökenlerden doğrudan HTTPS MP4, MKV, HLS ve DASH sonuçları kabul edilir. Torrent, harici oynatıcı yönlendirmesi, proxy başlığı ve HTTP yönlendirmeleri kabul edilmez. Stremio sonuçlarından doğrulanmamış ses dili çıkarılmaz.

`html-json` adaptörü, entegrasyon izni bulunan yayıncının HTML yanıtına kendi eklediği tek bir veri bloğunu okur. JSON adaptörüyle aynı parametre, kimlik ve izin sözleşmesini kullanır. Yanıt `text/html` olmalı ve `<script type="application/json" id="nuviotrlns-streams">…</script>` içermeli. Yayıncı blok içindeki `<` karakterlerini `\u003c` olarak kodlamalı. Worker yalnızca bu veri bloğunu işler. Sayfa betikleri çalıştırılmaz ve HTTP yönlendirmeleri izlenmez.

En çok dört adaptör etkinleştirilir. Sorgular paralel ve zaman sınırlıdır. Boş veya kısmi sonuçlar kısa süre önbelleklendiğinden sağlayıcı hatası diğer sonuçları engellemez. Oynatma URL’si doğrudan kaynak sunucusuna gider. Worker, metadata JSON’u ve medya için HEAD isteği kullanır. `VIDEO_CATALOG_ENABLED=false` video erişimini sonraki yayında kapatır.

## Sağlayıcı sağlığı

Yetkili üyeler, mevcut `POST /family/video-status` yanıtındaki `providerHealth` alanında son yedi UTC gününün sayaçlarını görebilir. Bir sağlayıcı için `success` geçerli kaynak dönen sorgu, `empty` kaynaksız sorgu ve `errors` başarısız sorgudur. `averageMs` gerçek sağlayıcı sorgularının ortalama süresidir. Önbellek isabetleri ölçüme girmez. Aile ve açık erişim grupları ayrı tutulur. İçerik kimliği, medya adresi ve kullanıcı kimliği saklanmaz. Sağlık verisi geçici olarak erişilemezse alan `null` olur ve katalog durumu dönmeye devam eder.

## Türkçe TMDB keşfi

`TMDB_CATALOG_ENABLED=true` ve mevcut `TMDB_READ_TOKEN` ile aile manifesti film ve dizi için **NuvioTRlns · TMDB Keşif** kataloglarını ilan eder. Varsayılan olarak kapalıdır. Keşif kataloğu popüler içerik, haftalık trend ve sayfalı arama sunar. Türkçe adlar, orijinal adlar ve TMDB’deki alternatif adlar aynı arama alanından sorgulanır. Başlıkta orijinal ad, varsa Türkçe açıklama kullanılır. Uzun dizilerde ayrıntı yanıtı ilk dört normal sezondan en fazla 120 doğrulanmış bölüm içerir. Ayrı oynatılabilir katalog ve kaynak sorguları mevcut kurallarla çalışmaya devam eder.

İstekler aile bağlantısı doğrulandıktan sonra yapılır. Önbellek, ortak kota ve üye başına sınır kullanılır. API erişim anahtarı Worker’da kalır. Yayımlayan istemci TMDB’nin onaylı logo ve atıf koşullarını korumalıdır. [TMDB arama sözleşmesi](https://developer.themoviedb.org/docs/finding-data) · [TMDB atıf koşulları](https://developer.themoviedb.org/docs/faq)

Film ve dizi keşfi popüler, trend, son 90 günde çıkanlar, anime, tür ve Türkiye platform filtreleri sağlar. Platform sorguları `watch_region=TR` kullanır. Netflix, Disney+, Prime Video, HBO Max, Apple TV, MUBI ve tabii abonelik filtreleri sunulur. Apple TV Store filmler için ayrı kiralama ve satın alma kategorisidir. Bölge verisi boşsa kategori boş görünür. Bu listeler JustWatch platform verisi içerir ve oynatma erişimi aile kaynakları tarafından belirlenir. [TMDB bölgesel platform verisi](https://developer.themoviedb.org/reference/watch-providers-movie-list)

## Native Nuvio deposu

`plugins/v1/manifest.json` native TV depo biçimini, `dynamic.js` Promise zinciriyle çalışan CommonJS sağlayıcı sözleşmesini kullanır. Kodu değiştirmeden Worker yapılandırmasına sağlayıcı eklenebilir. Genel erişim için ayrıca yayınlama hakkı olmalı, sağlayıcı açıkça `public: true` olarak işaretlenmeli ve `runtime.json` dosyasında yalnızca Worker’ın herkese açık HTTPS kökeni olmalı. Repo varsayılanı boş olduğu için native sağlayıcı bu aşamada herkese açık kaynak döndürmez. Aile bağlantıları ve kimlik bilgileri runtime dosyasına yazılmaz.

Manifesti sabit bir GitHub commit’inden kurarak JavaScript sürümünü sabitleyin. `release.json` sürüm ve SHA-256 özetini tutar. GitHub CI özetle dosyayı karşılaştırır. Native uygulamanın kendi üçüncü taraf eklenti yükleyicisinde zorunlu imza doğrulaması ayrıca geliştirilecek. Kamuya açık erişim için aileden ayrı istek ve kaynak kontrol limitleri uygulanır.

Genel yayın izniyle etkinleştirilmiş bir sağlayıcı varsa Worker ayrıca `/native/v1/manifest.json` üzerinden hazır bir TV depo bağlantısı sunar. Uygulamada **Ayarlar → İçerik keşfi → Uzantılar → Depo ekle** yolunu kullanın. **Uzantı sağlayıcılarını etkinleştir** açıksa **NuvioTRlns Dinamik** sağlayıcısı yayın keşfine katılır.

Worker, sürümle birlikte paketlenen native JavaScript’i `release.json` özetiyle doğrular. Ardından yalnızca çalışma ayarı URL’sini aynı Worker’a yönlendirir. Yeni sağlayıcı sürümünde özeti güncelleyip `node scripts/sync-native-provider.js` çalıştırın. CI, paketlenen kopyanın kaynakla aynı olduğunu doğrular. Uygulama kişisel aile eklentisini katalog, altyazı ve aile erişimi için kullanmaya devam eder. Genel sağlayıcı rotası ile hazır native depo herhangi bir aile bağlantısı veya hesap bilgisi almaz.

Üretimdeki açık lisanslı Big Buck Bunny örneğinin yapılandırması `config/video-providers-public-sample.json` dosyasındadır. Bu sağlayıcı açık örnekleri getirir. Aile kataloğu ve altyazı erişimi kişisel bağlantı ile korunur.

[Nuvio sağlayıcı şablonu](https://github.com/yoruix/nuvio-providers/tree/template) · [Stremio metadata sözleşmesi](https://stremio.github.io/stremio-addon-sdk/api/responses/meta.html)

## TV kabul testi

Worker yayımlandıktan sonra mevcut APK’da aile eklentisini yenileyin. Eski manifest görünüyorsa kişisel eklentiyi yeniden ekleyin. **Big Buck Bunny** aratın, aile kataloğu sonucunu açın ve doğrudan kaynağın başladığını, sarmayı, Türkçe altyazıyı ve AutoSync’i kontrol edin.
