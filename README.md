# NuvioTRlns

NuvioTRlns, izinli bir film ve dizi arşivinden Türkçe dublajlı veya Türkçe altyazılı akışları bulmak için geliştirilmiş bir Node.js ve React uygulamasıdır. Depo boş bir katalogla başlar. Kendi barındırdığınız, lisans koşulları izin veren veya kullanma ve gerekirse yayımlama yetkiniz olan bağlantıları ekleyin.

## Kurulum

Node.js 24 ve npm gerekir. Tek sunucu süreci kullanılır. Kalıcı durum `data/state.json` dosyasına yazılır.

```sh
git clone https://github.com/lonesnkh/NuvioTRlns.git
cd NuvioTRlns
npm ci
npm run build
npm start
```

Yönetim panelini `http://127.0.0.1:4173` adresinde açın. Kaynak eklemeden önce `.env.example` dosyasını `.env` adıyla kopyalayın ve `SOURCE_ORIGINS` alanına kullandığınız JSON, video ve altyazı kökenlerini virgülle ayırarak yazın. Örneğin `https://arsiv.example.org,https://cdn.example.org`. Yapılandırma değişince sunucuyu yeniden başlatın.

1. Panelde kaynağın adını, benzersiz kimliğini, türünü ve JSON adresini girin. Kullanım iznini onaylayın.
2. **Test et** ile JSON şemasını ve bağlantıların erişilebilirliğini denetleyin. Tek kaynak testi yayın durumunu değiştirmez.
3. **Kataloğu güncelle** ile etkin kaynakların tamamını kontrol edip yayın görünümüne alın. Düzenleme, silme ve devre dışı bırakma işlemleri sonraki başarılı katalog güncellemesinde yayına yansır.
4. Yerel periyodik kontrol için `.env` dosyasında `REFRESH_INTERVAL_MINUTES=720` ayarlayabilirsiniz. Kabul edilen aralık 15–1440 dakikadır. Varsayılan `0` zamanlayıcıyı kapatır.

Herhangi bir etkin kaynak başarısız olursa panel sorunlu kaynağı gösterir ve önceki başarılı katalog yayında kalır. Kullanım izni sona eren bir bağlantıyı beklemeden kaldırmanız gerekirse ilgili yayını erişime kapatın, bağlantıyı kaynağından kaldırın ve temiz kataloğu yayımlayın. Kontrol bir HTTP yanıtının ilk baytlarını ve içerik türünü denetler. Oynatma kalitesini, HLS/DASH parçalarının tamamını, dublajı veya altyazı senkronunu doğrulamak için cihazda oynatma testi yapın.

## Android telefon ve Android TV

| Kullanım | Nuvio’ya eklenecek adres |
| --- | --- |
| Android telefon JavaScript video provider | `https://<sunucu>/manifest.json` adresini **Ayarlar → Eklentiler / Plugins** bölümündeki provider deposu olarak ekleyin. |
| Android TV JavaScript video provider | TV’nin `scrapers` biçimi için `https://<sunucu>/tv/manifest.json` adresini kullanın. JavaScript eklenti menüsü cihaz sürümüne göre değişebilir. |
| Harici altyazı ve video HTTP eklentisi | `https://<sunucu>/addon/manifest.json` adresini **Ayarlar → İçerik ve Keşif → Addons** bölümünde ekleyin. Nuvio hesabınız üzerinden de kurabilirsiniz. |

Sunucunun 4174 portundaki yayın dinleyicisi varsayılan olarak yalnızca bu bilgisayarda erişilebilir. Telefon veya TV için `PUBLIC_HOST=0.0.0.0` ve cihazlardan erişilebilen `PUBLIC_BASE_URL` değerini ayarlayın. Normal kullanımda yayın portunu HTTPS sağlayan ters proxy arkasına alın. Yönetim paneli 4173 portunda loopback’e bağlı kalır. Yayın adresinin erişim kontrolü ağ veya ters proxy üzerinden sağlanır. Yönetim portunu proxy üzerinden dışarı açmayın.

JavaScript provider, Nuvio şablonundaki `getStreams(tmdbId, mediaType, season, episode)` sözleşmesini kullanır. Türkçe dublaj, gömülü Türkçe altyazı ve arşivde eşleşen harici Türkçe altyazıyla akışları etiketler. Oynatıcıya harici altyazı sağlamak için HTTP eklentisini de kurun. HTTP eklentisini tek başına hem video hem altyazı için kullanabilirsiniz. Yalnızca dublaj için kurulum URL’sine `?dil=dublaj`, yalnızca altyazılı akışlar için `?dil=altyazi` ekleyin. Varsayılan görünüm ikisini de listeler.

HTTP eklentisi film ve dizi bölümlerinde TMDB ve IMDb kimliklerini kabul eder. Nuvio’nun başka bir katalogdan açtığı başlığı IMDb ile istemesi durumunda hem video hem de altyazı kaydına ilgili `imdbId` değerini girin. Dizi kayıtlarında `tmdbId` ve `imdbId` dizinin kimlikleridir. Sezon ve bölüm sayıları ayrı alanlardır. Eklenti bağımsız bir keşif veya metadata kataloğu sunmaz. Desteklenen istek örnekleri:

```text
/addon/stream/movie/tt0000042.json
/addon/stream/series/tmdb%3A42%3A1%3A2.json
/addon/subtitles/series/tt0001420%3A1%3A2.json
```

JavaScript provider için yerel ağdaki Nuvio geliştirme sürümünde **Developer → Plugin Tester** üzerinden önce manifesti, sonra gerçek bir film ve bölümle oynatmayı deneyin. HTTP eklentisini her iki cihazda da ayrı olarak kurup bir Türkçe ses veya altyazı parçasını açın. [Provider geliştirme kılavuzu](https://github.com/yoruix/nuvio-providers/blob/template/DOCUMENTATION.md) · [Nuvio HTTP eklenti protokolü](https://nuvio.tv/docs/addon-protocol) · [Android TV JavaScript manifest modeli](https://github.com/NuvioMedia/NuvioTV/blob/dev/app/src/main/java/com/nuvio/tv/domain/model/Plugin.kt)

## Kaynak JSON biçimi

Video ve harici altyazı için ayrı HTTPS JSON dosyaları kullanın. Bir örnek video kaydı:

```json
{
  "schema": 1,
  "items": [
    {
      "type": "movie",
      "tmdbId": 42,
      "imdbId": "tt0000042",
      "title": "Örnek film",
      "url": "https://arsiv.example.org/izinli/film.mp4",
      "audio": ["tr"],
      "subtitles": ["en"],
      "quality": "1080p"
    }
  ]
}
```

Bir örnek harici altyazı kaydı:

```json
{
  "schema": 1,
  "items": [
    {
      "type": "tv",
      "tmdbId": 42,
      "imdbId": "tt0001420",
      "season": 1,
      "episode": 2,
      "title": "Türkçe",
      "url": "https://arsiv.example.org/izinli/altyazi.srt",
      "language": "tr"
    }
  ]
}
```

Örnek adresleri kendi izinli adreslerinizle değiştirin. `movie` için TMDB kimliği yeterlidir. `tv` için dizinin TMDB kimliğine sezon ve bölüm eklenir. Özel bölümlerde sezon `0` olabilir. `tr`, `tur` ve `tr-TR` Türkçe olarak işlenir. Harici dosya TMDB kimliği, tür, sezon ve bölümle eşleştirilir. Sürüm ve zamanlama uyumunu kaynakta doğrulayın. Temel katalog için TMDB API anahtarı gerekmez. Kimlikler besleme tarafından sağlanır.

Medya adresleri MP4, MKV, HLS veya DASH uzantılı olmalıdır. Altyazıda SRT, VTT, ASS ve SSA desteklenir. Sunucu yalnızca izin listesindeki, yönlendirme gerektirmeyen, kullanıcı bilgisi ve sorgu parametresi içermeyen HTTPS adreslerini denetler. İmzalı bağlantılar ve özel IP’ye çözülen kaynaklar desteklenmez. Alan eşleştirmeli JSON API için Bearer kimlik doğrulaması isteğe bağlıdır. JSON başına 1 MiB, kaynak başına 250 kayıt ve toplam 30 kaynak sınırı vardır.

## GitHub Actions ile herkese açık katalog

`CI` akışı PR ve `main` dalına yapılan güncellemelerde test ve derlemeyi çalıştırır. `Kaynak kontrolü ve katalog` akışı varsayılan dalda Türkiye saatiyle 05.19 ve 17.19 için planlanır. **Actions → Run workflow** ile manuel de tetiklenebilir.

1. Yalnızca herkese açık şekilde yayımlama izniniz olan kaynakları panelden **JSON dışa aktar** ile alın ve `config/public-sources.json` dosyasına koyun. Bu dosya yerel panel kaydınızdan bağımsızdır.
2. **Settings → Secrets and variables → Actions → Variables** altında `SOURCE_ORIGINS` değerini tanımlayın. İlk kontrolü yerelde `npm run check:sources` ile yapabilirsiniz. Otomatik yayını açmak için `PUBLISH_PUBLIC_CATALOG=true` ekleyin.
3. İş akışı bütün etkin kaynaklar başarılıysa yalnızca değişen `catalog.json` dosyasını normal bir Git push ile yayımlar. Başarısız kontrol veya reddedilen push, önceki commit’i yerinde bırakır. Kaynak sağlık raporu Actions çıktılarında yedi gün saklanır. Dal koruması bot push’unu engelliyorsa yerelde doğruladığınız katalog değişikliğini normal PR üzerinden birleştirin.
4. Birleştirmeden sonra JavaScript provider deposu olarak `https://raw.githubusercontent.com/lonesnkh/NuvioTRlns/main/manifest.json` adresini ekleyin. Android TV için `https://raw.githubusercontent.com/lonesnkh/NuvioTRlns/main/tv/manifest.json` adresini kullanın. İki provider manifesti de yayımlanan `catalog.json` dosyasını okur. HTTP altyazı eklentisi ve yerel panel için çalışan Node.js sunucusu gerekir.

GitHub’daki kaynak yapılandırması ve üretilen katalog herkese açılabilir. Özel arşivler için yayın akışını kapalı tutup panelin yerel zamanlayıcısını kullanın. URL yoluna da API anahtarı, oturum jetonu veya parola koymayın. Yayın erişimini geri çekmeniz gerekirse kaynak sunucusundaki izni de geri alın. Daha önce yayımlanmış adresler Git geçmişinde ve istemci önbelleğinde bulunabilir.

## Otomatik Türkçe altyazı ve API anahtarları

Nuvio video açarken kurulu HTTP eklentisinden altyazı isteyebilir. Kişisel eklenti, mümkün olduğunda listenin başında **Türkçe · Otomatik** parçasını sunar. Arşiv ve servislerdeki manuel parçalar listede kalır. Otomatik arama Nuvio HTTP eklentisi üzerinden çalışır.

Nuvio Masaüstü'nde **Ayarlar → Oynatma → Altyazılar → Tercih edilen altyazı dili** seçeneğini **Türkçe** yapın. Eklenti altyazılarını açılışta yükleme ayarı olan sürümlerde tercih edilen dili veya tüm altyazıları yüklemeyi seçin. Nuvio, tercihe uyan ilk harici parçayı kendi oynatma kurallarına göre seçebilir. Gömülü parça, başka bir eklenti, zorunlu altyazı ayarı veya el ile seçilmiş parça öncelik kazanabilir. [Nuvio eklenti protokolü](https://nuvio.tv/docs/addon-protocol) · [Nuvio Masaüstü seçim kodu](https://github.com/NuvioMedia/NuvioDesktop/blob/Dev/composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/PlayerScreenRuntimeTrackActions.kt#L231)

1. Kullanma izniniz ve servis koşulları çerçevesinde aşağıdaki anahtarlardan istediklerinizi sunucu ortamına veya Git dışında kalan `.env` dosyasına ekleyin.
2. `SUBTITLE_ONLINE_ENABLED=true` ayarlayın. Erişim için `node -e "console.log(require('node:crypto').randomBytes(32).toString('base64url'))"` ile rastgele değer oluşturup `SUBTITLE_ACCESS_TOKEN` olarak kaydedin.
3. Sunucuyu yeniden başlatın ve Android/Android TV'de **Addons** bölümüne `https://<sunucu>/p/<erişim-değeri>/addon/manifest.json` adresini ekleyin. Yerel denemede `http://127.0.0.1:4174` yalnızca aynı bilgisayardan erişilir. Kurulum bağlantısı erişim hakkı verir, herkese açık yerde ve erişim günlüklerinde paylaşmayın. Nuvio kurulum URL’sini hesabınızla eşitleyebilir. Erişimi geri almak için değeri değiştirip cihazlardaki eklentiyi yeniden kurun.

| Servis | Nereden alınır | Sunucu ayarı |
| --- | --- | --- |
| OpenSubtitles | OpenSubtitles.com hesabınızda API tüketicisi oluşturun. Hesapla indirme için kullanıcı adı ve parola da ayarlanabilir. [Başlangıç kılavuzu](https://opensubtitles.tawk.help/article/getting-started) | `OPENSUBTITLES_API_KEY`, isteğe bağlı `OPENSUBTITLES_USERNAME` ve `OPENSUBTITLES_PASSWORD` birlikte |
| SubDL | Hesabınızın panelindeki **API** bölümünden anahtar oluşturun. [Geliştirici belgesi](https://subdl.com/developers) | `SUBDL_API_KEY` |
| SubSource | Hesap panelinde **API & Plans** bölümünden anahtar oluşturun. [API belgesi](https://subsource.net/api-docs) | `SUBSOURCE_API_KEY` |
| TMDB | İsteğe bağlı. Hesap ayarlarındaki **API** bölümünden **API Read Access Token** alın. [TMDB API başlangıcı](https://developer.themoviedb.org/docs/getting-started) | `TMDB_READ_TOKEN` |

### Aynı Wi-Fi ağından bağlanma

Yönetim panelini bilgisayarın dışına açmadan yalnızca altyazı eklentisini yayınlamak için `PUBLIC_LAN_HOST` alanına Wi-Fi bağdaştırıcınızın özel IPv4 adresini, `PUBLIC_LAN_CIDR` alanına aynı ağın CIDR aralığını (ör. `192.168.50.0/24`), `PUBLIC_LAN_PORT` alanına boş bir port (varsayılan `4175`) yazın. Otomatik altyazı etkin olmalıdır. Mevcut `PUBLIC_HOST` ve `PUBLIC_BASE_URL` değerlerini değiştirmeden sunucuyu yeniden başlatın.

Bilgisayarda [kişisel eklenti kurulum sayfasını](http://127.0.0.1:4173/addon-kurulum) açın. Bağlantıyı kopyalayın veya QR kodunu telefonla okuyun. Telefon aynı güvenilir Wi-Fi ağına bağlıyken bağlantıyı doğrudan Nuvio **Ayarlar → İçerik ve Keşif → Addons** bölümüne ekleyin. Ardından erişim izniniz olan bir film veya bölümü açıp oynatıcıdaki altyazı menüsünü kontrol edin.

Bu adres HTTP kullanır ve yerel trafiği şifrelemez. Sadece güvenilir ağda kullanın. Router’da port yönlendirmesi açmayın ve bağlantıyı paylaşmayın. Ağ erişimi aygıtın güvenlik duvarına ve kablosuz istemci yalıtımına bağlıdır. Bilgisayarın Wi-Fi adresi değişirse ayarları güncelleyin ve eklentiyi yeniden kurun. Ağ dışında veya güvenilir olmayan ağlarda aşağıdaki HTTPS dağıtımını kullanın.

SubSource için IMDb kimliği gerekir. Nuvio'nun IMDb kimliği, katalogdaki `imdbId` veya isteğe bağlı TMDB harici kimlik sorgusu kullanılabilir. [TMDB film kimlikleri](https://developer.themoviedb.org/reference/movie-external-ids) · [TMDB dizi kimlikleri](https://developer.themoviedb.org/reference/tv-series-external-ids)

Arama TMDB/IMDb ve dizilerde sezon ile bölümü kullanır. Doğrulanmış dosya özeti en güçlü eşleşmedir. Tam sürüm adı, yayın türü, FPS ve kesin bölüm eşleşmesi ayrı puanlanır. Bilinen farklı sezon/bölüm elenir. Dosya özeti yoksa bariz FPS, yayın türü veya kurgu uyumsuzluğu da elenir. Nuvio Masaüstü dosya adı, boyut ve dosya özeti gönderebilir. FPS bilgisi video kaydında varsa değerlendirilir. SubDL sezon paketlerinde bölüm dosyası seçilir. SubSource ZIP içindeki bölüm adı doğrulanır.

Oynatıcı **Türkçe · Otomatik** parçasını istediğinde en iyi adaydan başlanır. Dosya indirilemez, bozuk çıkar veya geçerli zaman kodlu altyazıya dönüştürülemezse sıradaki servis denenir. En fazla üç deneme yapılır. Otomatik parça SRT ve WebVTT dosyalarını WebVTT olarak sunar. ASS ve SSA seçenekleri manuel listede kalır. Tekrarlanan sürümler manuel listeden azaltılırken, farklı servislerin ayrı kopyaları otomatik yedek olarak kullanılabilir.

Eklenti protokolü oynatıcıda parça seçimini zorlayan bir komut veya oynatıcıya yükleme hatası bildirimi tanımlamaz. Sunucu indirme ve biçim hatalarında yedek adaya geçebilir. Oynatıcı dosyayı aldıktan sonra parçayı reddederse veya sahne zamanlaması uyuşmazsa, mevcut Nuvio istemcisinde başka bir parçayı altyazı menüsünden seçebilirsiniz. Altyazı sesi analiz edilerek eşzamanlanmaz.

### Bağımsız oynatıcıya entegrasyon

`server/subtitles/match.js` içindeki `rankCandidates`, puanı ve eşleşme kanıtlarını döndürür. `server/subtitles/selection.js` içindeki `selectSubtitle`, adayları sırayla bir etkinleştirme işlevine verir. Gelecekteki istemcide bu işlev yalnızca oynatıcı dosyanın yüklendiğini onayladığında başarılı dönmeli. İndirme, ayrıştırma veya oynatıcı reddi sonraki adayı tetikler. Kullanıcı elle bir parça seçtiğinde, altyazıyı kapattığında veya video değiştiğinde bekleyen otomatik işlemi `AbortController` ile iptal edin. Böylece geç tamamlanan otomatik seçim kullanıcının tercihini değiştirmez.

Arama sonuçları geçici olarak bellekte tutulur. Servisler hata verirse çalışabilen servisler ve doğrudan altyazılar kullanılmaya devam eder. Kota sınırlarına uymak için aramalar kısa süreli önbelleğe alınır. İndirme yalnızca oynatıcı bir parça istediğinde başlar. Süresi dolmuş altyazı bağlantısı için içeriği yeniden açın. GitHub Actions statik katalog işi servis anahtarı gerektirmez. Şifre, anahtar veya eklenti erişim değerini repoya koymayın.

## Kaynak ekleme sihirbazı ve sağlık

Mevcut NuvioTRlns JSON şemasını veya **Alan eşleştirmeli JSON API** biçimini seçin. İkinci biçimde HTTPS GET yanıtı üst düzey bir liste veya `data.videos` benzeri alan içermeli. Her satırdaki TMDB kimliğini, başlığı ve medya URL’sini örneğin `media.tmdb_id`, `name` ve `playback.url` olarak eşleştirin. Dizi kayıtları için sezon ve bölüm, harici altyazı kayıtları için dil alanını da eşleştirin. **Bağlantıyı önizle** kayıt oluşturmadan şemayı ve dosya bağlantılarını denetler.

Bir API Bearer anahtarı istiyorsa sihirbaza yalnızca `SOURCE_TOKEN_ARSIV` biçimindeki ortam değişkeni adını girin. Değeri sunucuya verin. Anahtar yalnızca kayıtlı JSON adresine gönderilir. Video oynatma adresleri Nuvio cihazından doğrudan erişilebilir olmalı. Kimlik doğrulamalı kaynaklar GitHub statik katalog dışa aktarımına dahil edilmez. Sihirbaz genel JSON GET içindir. API’ye özel POST, sayfalama, DRM ve geçici oynatma jetonu üretme destek kapsamı dışındadır.

HLS ana listesinde `TYPE=AUDIO` ve `TYPE=SUBTITLES` dil bilgileri ayrı doğrulanır. Etiketlenmemiş ses ve MP4/MKV/DASH içindeki dil bilgisi kaynağın beyanı olarak kalır. Doğrudan altyazının dosya biçimi kontrol edilir. Sağlık raporu süreyi, erişim hatasını, son başarılı kontrolü ve ardışık hataları kaydeder. Bazı geçici bağlantı hatalarında tek tekrar yapılır. Bir etkin kaynak başarısızsa son başarılı katalog yayında kalır.

İsteğe bağlı video alanları `filename`, `release`, `fps`, `videoHash` ve `videoSize` eşleşmeyi güçlendirir. `videoHash` 16 haneli OpenSubtitles dosya özetidir. `videoSize` bayt cinsinden verilir.

## Bilgisayar kapalıyken çalışma

Sürekli açık bir Linux sunucusunda Docker Engine ve Compose ile çalıştırın. Sunucuya yöneltilmiş bir alan adı ve Caddy'nin HTTPS için erişebildiği 80/443 portları gerekir. GitHub deposu tek başına çalışma zamanı barındırmaz. Bulut hesabı, sunucu ve alan adı sağlandığında aşağıdaki kurulum yapılabilir.

1. Repoyu sunucuya klonlayın. `.env.example` dosyasını `.env` olarak kopyalayın. `NUVIO_DOMAIN`, izinli `SOURCE_ORIGINS`, gerekli servis anahtarları, `SUBTITLE_ONLINE_ENABLED=true`, `SUBTITLE_ACCESS_TOKEN` ve `REFRESH_INTERVAL_MINUTES=720` değerlerini belirleyin. `.env` dosyasına yalnızca sunucu hesabınız erişebilmeli.
2. `docker compose up -d --build` çalıştırın. `https://<sunucu>/healthz` adresinden servisi kontrol edin. Caddy kişisel eklenti ve sağlık uç noktasını HTTPS üzerinden sunar.
3. Yönetim paneli sunucuda loopback üzerinde çalışır. Kendi bilgisayarınızdan `ssh -L 4173:127.0.0.1:4173 <kullanıcı>@<sunucu>` ile bağlanıp `http://127.0.0.1:4173` adresini açın. SSH port yönlendirmesi için yerel 4173 boş olmalıdır.
4. Katalog, Compose `state` biriminde kalıcıdır. Güncelleme öncesi bu birimi yedekleyin. Git'ten güncelleyip aynı Compose komutunu çalıştırdığınızda veri birimi korunur.

## Yeni provider ve geliştirme

- Video sağlayıcıları `providers/` içindeki bağımlılıksız Hermes betiklerini, harici altyazılar `server/subtitles/` içindeki HTTP adaptörlerini kullanır. Yeni JavaScript provider’ı telefon ve TV manifestlerine aynı kimlikle ekleyin. `server/feed.js` izinli kaynakların alan eşleştirmesinden sorumludur.
- `npm test` kaynak yönetimi, başarısız yayında katalog koruması, her servis için HTTP sözleşmesi, sezon paketi seçimi, tekrar ayıklama ve Nuvio’ya altyazı aktarımını sınar. `npm run build` paneli derler.
- Servis hesabıyla başarılı arama/indirme ve Android telefon/TV oynatması için gerçek anahtarlarla cihaz kabul testi gerekir. Başlangıç kataloğu boş gelir.


## Aile için bulut altyazısı

Android telefon ve TV'de **Aile hesabı → Cihazı bağla** alanına aile erişim anahtarını girin. Aynı anahtar tüm aile cihazlarında kullanılır. Her cihaz mevcut aile hesabı altında ayrı bir Supabase oturumu oluşturur. Cihazın şifreli oturumu uygulama kapanınca ve aynı imzayla güncellenince saklanır.

Diğer istemciler aynı Worker kaynağındaki `POST /family/session` uç noktasına `familyKey` alanını JSON olarak gönderir. Yanıt ortak eklenti adresini ve cihaza özel oturumu içerir. Sonraki açılışlarda mevcut `POST /family/sync/refresh` akışı kullanılır.

Yönetici, 28 rastgele baytın küçük harfli hex gösterimini aile anahtarı olarak özel kanaldan verir. Worker Secret `FAMILY_ACCESS_CONFIG` mevcut hesabın UUID'sini `account`, anahtarın SHA-256 özetini `keyHash` ve bağımsız 32 baytlık base64url eklenti değerini `addonToken` olarak tutar. `nuviotrlns_family_shared_addons` tablosunda bu hesap için eklenti değerinin SHA-256 özeti kaydedilir. `FAMILY_ACCESS_AUTH_KEY` yalnızca Worker üzerinde bulunur. Aile eşitlemesi etkin olmalıdır.

Yeni cihaz bağlantılarını durdurmak için Cloudflare'da `FAMILY_ACCESS_CONFIG` Secret'ını kaldırıp değişikliği yayımlayın. Anahtarı yenilemek için aynı hesap ve ortak eklenti değeriyle yalnızca `keyHash` alanını değiştirin. Böylece eski anahtar yeni cihaz bağlayamaz ve bağlı cihazların mevcut oturumları korunur. Bir aile hesabının tüm erişimini durdurmak için Supabase'de aile üyeliğini pasifleştirin.

Cloudflare Worker, Türkçe altyazıları mevcut SubDL, SubSource, OpenSubtitles ve TMDB motoruyla arar. Uygun parçaları sıralar, otomatik WebVTT seçeneği için en çok üç adayı dener ve manuel seçenekleri korur. Nuvio'daki otomatik seçim ve AutoSync, istemcinin altyazı ayarlarına ve desteklediği protokole bağlıdır. Bulut eklentisi yalnızca altyazı sunar. Video trafiği doğrudan video kaynağı ile cihaz arasında kalır. Yerel yönetim paneli mevcut komutlarıyla çalışır.

### Bir kez yapılacak kurulum

1. Supabase Free projesinde bu deponun `supabase/migrations/` dizinindeki aile migration'ını uygulayın. Supabase Dashboard'da **Authentication > Providers** veya **Sign In / Up** sayfasından yeni kullanıcı kaydını ve anonim girişleri kapatın. **URL Configuration > Redirect URLs** listesine `https://<worker-alan-adı>/family` adresini ekleyin.
2. Yerel ve Git tarafından yok sayılan `.env` dosyasında `SUPABASE_URL`, `SUPABASE_PUBLISHABLE_KEY` ve yalnızca yerel davet yönetimi için `SUPABASE_SECRET_KEY` değerlerini tanımlayın. Supabase Dashboard'da **Connect** ve **Settings > API Keys** sayfalarını kullanın. Management API ile kurulum yaparken ayrı ve geçici `SUPABASE_ACCESS_TOKEN` gerekir. Şema için `database_migrations_write`, Auth için `auth_config_write` yetkileri gerekir. Kurulumdan sonra bu geçici değeri kaldırın.
3. Cloudflare Dashboard'dan hesap kimliğini, mevcut Worker adını ve `workers.dev` adresini alıp `.env` dosyasına `CLOUDFLARE_ACCOUNT_ID`, `CLOUDFLARE_WORKER_NAME` ve `CLOUDFLARE_WORKER_URL` olarak ekleyin. Aynı dosyada dört medya API anahtarını ve OpenSubtitles indirme hesabının kullanıcı adıyla parolasını tanımlayın. PowerShell'de `npm.cmd ci`, ardından `npx.cmd wrangler login` çalıştırın.
4. `npm.cmd run cloud:deploy` ile yayınlayın. Komut Cloudflare hesabını doğrular ve açıkça seçilen dokuz değeri Worker Secrets olarak gönderir. Supabase yönetici anahtarı, geçici yönetim anahtarı ve yerel addon erişim anahtarı yerelde kalır. `npm.cmd run cloud:deploy -- --verify` sağlık, aile sayfası ve herkese kapalı manifest rotasını kontrol eder.

### Davet ve oynatma

1. `npm.cmd run cloud:invite` ile davet edilecek kişinin e-posta adresini girin. Komut e-posta göndermeden tek kullanımlık bağlantı oluşturur ve yalnızca yerel `data/` dizinine kaydeder. Dosyadaki bağlantıyı doğru aile üyesiyle özel olarak paylaşın ve paylaşım sonrasında dosyayı kaldırın. Varsayılan Supabase e-posta servisinin Free plan kısıtları bu akışta devreye girmez.
2. Aile üyesi davet bağlantısını açar, parola belirler ve Worker'ın `/family` sayfasından giriş yapar. **Kişisel eklenti bağlantısı oluştur** düğmesiyle üretilen HTTPS bağlantısını Nuvio'nun Stremio eklentisi alanına ekler. Aynı hesap 30 gün geçerli en fazla dört bağlantı oluşturabilir. Paylaşıldığı düşünülen bağlantıları sayfadan iptal edip yenilerini üretin.
3. RLS, profil, izleme geçmişi, ilerleme, favori ve oynatma tercihlerini aktif aile üyesinin kimliğine göre sınırlar. Nuvio'nun mevcut altyazı eklentisi bu verileri yazmaz. Nuvio'daki hesap ve oynatma verilerinin cihazlar arası otomatik senkronizasyonu için gelecekte oynatıcı entegrasyonu gerekir.

### Ücretsiz kota ve uyumluluk

- Worker, Node uyumluluk katmanında `Buffer`, `yauzl` ve zlib kullanır. Sıkıştırılmış veya açılmış altyazı dosyalarını 384 KiB, ZIP dizinini 60 giriş ile sınırlar. Büyük sezon paketleri veya Free planın istek başına 10 ms CPU sınırına takılan arşivler elenebilir. Birden fazla kısıtlı sağlayıcı sonucunda altyazı listesi boş kalabilir.
- SQLite tabanlı Durable Object, IP/üye istek sayacını ve paylaşılan kısa süreli altyazı önbelleğini tutar. Günlük en çok 220 yeni arama ve 160 indirme işlemi kabul eder. Ayrıca servis bazında kotalar uygular. OpenSubtitles indirmesi Worker genelinde UTC günü başına sekizle sınırlıdır. Servisin kendi hesap sınırları da geçerlidir. Bu sınırlar Cloudflare'ın platform kotalarını genişletmez.
- Cloudflare ve Supabase Free planları erişim veya kullanım sınırına ulaştığında hizmet geçici olarak kesilebilir. Supabase Free projesi düşük etkinlik nedeniyle duraklatılırsa kontrol panelinden devam ettirin. Büyük ZIP dosyaları gerçekten gerekli olursa mevcut Node sunucusunu elinizde bulunan, sürekli açık ve güvenli HTTPS sunabilen bir makinede barındırmak aynı motoru daha esnek dosya sınırlarıyla kullanmanızı sağlar.
- Resmi kaynaklar [Cloudflare Workers limitleri](https://developers.cloudflare.com/workers/platform/limits/), [SQLite Durable Objects fiyatlandırması](https://developers.cloudflare.com/durable-objects/platform/pricing/) ve [Supabase Auth SMTP](https://supabase.com/docs/guides/auth/auth-smtp).

## İzinli video kaynak motoru

Aile video eklentisi, kendi izinli HTTPS adreslerinizi MP4, MKV, HLS veya DASH olarak listeler. Worker, etkin aile bağlantısını doğrular ve JSON listesi döndürür. Oynatıcı video, manifest ve segmentleri doğrudan kaynak sunucudan alır. Supabase kullanıcı yetkisini denetler. Worker kaynak sağlığı için kimlik bilgisi içermeyen, yönlendirmesiz HEAD istekleri yapar.

### Önce Nuvio masaüstünde deneyin

1. Panelde izinli JSON veya API kaynağını ekleyip etkinleştirin. Her kaynak ve video adresinin HTTPS kökenini yerel `.env` dosyasının `SOURCE_ORIGINS` listesine ekleyin. API kimlik bilgisi kullanılıyorsa `SOURCE_TOKEN_...` değerini yalnızca yerelde tutun. `TMDB_READ_TOKEN` doğrulama için gereklidir.
2. Doğrudan video adresi eklemek için aşağıdaki biçimde bir dosya hazırlayıp `VIDEO_SOURCES_FILE` ile gösterin. Paneldeki kaynaklar için varsayılan dosya `data/state.json` dosyasıdır.

```json
{
  "schema": 1,
  "rightsConfirmed": true,
  "name": "İzinli aile arşivi",
  "items": [
    {
      "type": "movie",
      "tmdbId": 10378,
      "imdbId": "tt1254207",
      "title": "Big Buck Bunny · W3C fragmanı · Blender Foundation (CC BY 3.0)",
      "url": "https://media.w3.org/2010/05/bunny/trailer.mp4"
    }
  ]
}
```

3. `npm.cmd run video:prepare` doğrulanmış listeyi Git'in yok saydığı `data/video-catalog.json` dosyasına yazar. Hazırlama tümüyle başarısızsa önceki liste korunur.
4. `npm.cmd run video:preview` çalışırken Nuvio **Stremio Eklentileri** alanına `http://127.0.0.1:4186/manifest.json` ekleyin. Önizleme bu bilgisayarla sınırlıdır. Filmi Nuvio içinde açıp **NuvioTRlns · Yerel Video Testi** kaynağını seçin. Mevcut aile altyazı eklentinizi açık tutabilirsiniz.

### Aile hesaplarıyla kullanım

`.env` dosyasında `VIDEO_CATALOG_ENABLED=true` kullanıp `npm.cmd run cloud:deploy` çalıştırın. Mevcut kişisel aile bağlantısı video ve altyazıyı birlikte sunar. **Big Buck Bunny (2008)** açık lisanslı deneme yayını varsayılan olarak eklenir. Nuvio eski eklenti bilgilerini gösterirse aynı kişisel bağlantıyla eklentiyi yeniden ekleyin. `VIDEO_CATALOG_ENABLED=false` ile sonraki yayında video kapatılır. Aranabilir aile kataloğu ve talep anında JSON/Stremio adaptörleri [dinamik sağlayıcı kılavuzunda](docs/dynamic-providers.md) açıklanır.

Worker, her beş dakikada bir sıradaki kaynağı kontrol eder ve başarılı bir kaynağı 12 saat sonra yeniden okumaya uygun sayar. Video kayıtları Cloudflare Free SQLite Durable Object içinde IMDb, TMDB, sezon ve bölümle indekslenir. Kataloğun tamamı Worker Secrets içine sığmak zorunda değildir ve yedi gün sonra topluca silinmez. Kaynak yanıt vermediğinde son başarılı liste saklanır. Yeni bir geçerli liste aynı kaynağın önceki kayıtlarının yerini atomik olarak alır. Oynatma öncesi HEAD kontrolü çalışmayan video bağlantılarını eler. Bilgisayarın açık olması ve liste güncellemeleri için Worker'ın yeniden yayımlanması gerekmez.

Kendi izinli kaynaklarınız için `VIDEO_FEEDS_FILE=data/video-feeds.json` kullanın. Bu dosya, bir defalık yayımlama sırasında okunur. Dosyadaki kaynak `url` ve `origins` alanları HTTPS olmalıdır. `origins` hem JSON kaynağını hem videoların kökenlerini kapsamalıdır. Kaynak video listesini `schema: 1`, `rightsConfirmed: true` ve `items` alanlarıyla yayımlar. Aşağıdaki yerel kaynak ayarı yalnızca biçim örneğidir.

```json
{
  "schema": 1,
  "includeSample": true,
  "feeds": [
    {
      "id": "aile-arsivi-1",
      "name": "İzinli aile arşivi",
      "url": "https://media.example.org/feed-1.json",
      "origins": ["https://media.example.org"],
      "rightsConfirmed": true
    }
  ]
}
```

Bir kaynak yanıtı 48 KiB ve 20 kayıtla, kurulum da 16 dış kaynakla sınırlıdır. Daha büyük listeleri ayrı JSON adreslerine bölün. Yeni bir köken veya kaynak eklemek için bir defa yeniden yayımlayın. Bir kaynağın yayın hakkı sona ererse kaynağı yapılandırmadan çıkarın veya kaynak JSON'unda `schema: 1` ve `rightsConfirmed: false` yayımlayın. Bir aile bağlantısı yalnızca katalog erişimini korur. Medya sunucusunda ayrıca erişim denetimi gerekiyorsa, oynatıcının doğrudan kullanabildiği yetkilendirme biçimi gerekir. [Workers Free kaynak sınırları](https://developers.cloudflare.com/workers/platform/limits/) · [SQLite Durable Objects fiyatlandırması](https://developers.cloudflare.com/durable-objects/platform/pricing/)

- Kaynaklar erişilebilirlik, ses tercihi, çözünürlük, kaynak önceliği, sürüm ve ölçülen yanıt süresine göre sıralanır. Birincil bağlantı kontrolde başarısız olursa sağlam alternatif ilk sıraya geçer. Oynatma başladıktan sonra bir segment veya cihaz kod çözücüsü hata verirse otomatik geçişi Nuvio'nun ilgili sürümü yönetir. Manuel seçim kullanılabilir.
- Varsayılan sıralama Türkçe sesi öne alır. Yerelde `VIDEO_PREFERRED_AUDIO=original` veya bir ISO dil kodu seçebilirsiniz. Katalog girdisindeki `audio` çalınabilir dilleri, `originalAudio` özgün dili belirtir. HLS ve DASH kayıtlarında açık ses ve çözünürlük verisi varsa manifestten okunur. Tek bir çok sesli yayın içinde ses parçasını oynatıcı yönetir. Mevcut AutoSync için dosya adı, dosya özeti ve boyut ipuçları korunur. Mevcut Nuvio uygulamasındaki aile hesabı oynatma tercihleri bu kaynak sırasını değiştirmez.
- Kaynaklar izin onayı ve HTTPS köken listesiyle sınırlandırılır. Kaynak başına doğrudan erişim, TMDB–IMDb eşleştirmesi ve dizi bölüm kimliği doğrulanır. P2P, torrent, kimlik bilgisi gömülü adresler ve açık video proxy rotası kabul edilmez. Kaynak sunucusuna özgü erişim gerektiren medya mevcut kapsamın dışındadır.
- Worker, kullanıcı başına dakikada 12 video isteği, günde 350 video isteği ve 1.200 sağlık kontrolüyle sınırlıdır. Her içerik için en çok sekiz aday ele alınır. Kaynak kontrolü kaynakta yapılan bir HEAD isteğidir. Video trafiği oynatıcı ve kaynak arasında kalır.
- Test örneğinin lisansı [Blender Foundation, CC BY 3.0](https://peach.blender.org/about/). Teknik proje karşılaştırması ve ölçüm kapsamı [video kaynağı incelemesinde](docs/video-kaynak-incelemesi.md).
