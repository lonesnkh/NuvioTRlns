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

Örnek adresleri kendi izinli adreslerinizle değiştirin. `movie` için TMDB kimliği yeterlidir. `tv` için dizinin TMDB kimliğine sezon ve bölüm eklenir. Özel bölümlerde sezon `0` olabilir. `tr`, `tur` ve `tr-TR` Türkçe olarak işlenir. Harici dosya TMDB kimliği, tür, sezon ve bölümle eşleştirilir. Sürüm ve zamanlama uyumunu kaynakta doğrulayın. TMDB API anahtarı gerekmez. MVP, TMDB’den metadata çekmez ve kimlikleri kaynağın beyanından okur.

Medya adresleri MP4, MKV, HLS veya DASH uzantılı olmalıdır. Altyazıda SRT, VTT, ASS ve SSA desteklenir. Sunucu yalnızca izin listesindeki, yönlendirme gerektirmeyen, kullanıcı bilgisi ve sorgu parametresi içermeyen HTTPS adreslerini denetler. İmzalı, oturum gerektiren ve özel IP’ye çözülen kaynaklar desteklenmez. JSON başına 1 MiB, kaynak başına 250 kayıt ve toplam 30 kaynak sınırı vardır.

## GitHub Actions ile herkese açık katalog

`CI` akışı PR ve `main` dalına yapılan güncellemelerde test ve derlemeyi çalıştırır. `Kaynak kontrolü ve katalog` akışı varsayılan dalda Türkiye saatiyle 05.19 ve 17.19 için planlanır. **Actions → Run workflow** ile manuel de tetiklenebilir.

1. Yalnızca herkese açık şekilde yayımlama izniniz olan kaynakları panelden **JSON dışa aktar** ile alın ve `config/public-sources.json` dosyasına koyun. Bu dosya yerel panel kaydınızdan bağımsızdır.
2. **Settings → Secrets and variables → Actions → Variables** altında `SOURCE_ORIGINS` değerini tanımlayın. İlk kontrolü yerelde `npm run check:sources` ile yapabilirsiniz. Otomatik yayını açmak için `PUBLISH_PUBLIC_CATALOG=true` ekleyin.
3. İş akışı bütün etkin kaynaklar başarılıysa yalnızca değişen `catalog.json` dosyasını normal bir Git push ile yayımlar. Başarısız kontrol veya reddedilen push, önceki commit’i yerinde bırakır. Kaynak sağlık raporu Actions çıktılarında yedi gün saklanır. Dal koruması bot push’unu engelliyorsa yerelde doğruladığınız katalog değişikliğini normal PR üzerinden birleştirin.
4. Birleştirmeden sonra JavaScript provider deposu olarak `https://raw.githubusercontent.com/lonesnkh/NuvioTRlns/main/manifest.json` adresini ekleyin. Android TV için `https://raw.githubusercontent.com/lonesnkh/NuvioTRlns/main/tv/manifest.json` adresini kullanın. İki provider manifesti de yayımlanan `catalog.json` dosyasını okur. HTTP altyazı eklentisi ve yerel panel için çalışan Node.js sunucusu gerekir.

GitHub’daki kaynak yapılandırması ve üretilen katalog herkese açılabilir. Özel arşivler için yayın akışını kapalı tutup panelin yerel zamanlayıcısını kullanın. URL yoluna da API anahtarı, oturum jetonu veya parola koymayın. Yayın erişimini geri çekmeniz gerekirse kaynak sunucusundaki izni de geri alın. Daha önce yayımlanmış adresler Git geçmişinde ve istemci önbelleğinde bulunabilir.

## Altyazı servisleri ve API anahtarları

| Servis | MVP durumu | Gerekli ayar |
| --- | --- | --- |
| Doğrudan izinli altyazı JSON kaynağı | Katalog güncellemesi ve HTTP eklentisi var. | API anahtarı gerekmez. |
| SubDL | Panelde TMDB kimliğiyle Türkçe aday araması var. Sonuç, servis kayıt kimliklerini gösterir. İndirme, katalog aktarımı ve oynatıcıya yayın henüz eklenmedi. | `SUBDL_API_KEY` |
| OpenSubtitles | Servis kaydı var. Arama, oturum açma ve indirme bağdaştırıcısı bekliyor. | Bağdaştırıcı için `OPENSUBTITLES_API_KEY` planlandı. |
| SubSource | Servis kaydı var. TMDB eşleştirme, arama ve indirme bağdaştırıcısı bekliyor. | Bağdaştırıcı için `SUBSOURCE_API_KEY` planlandı. |

SubDL anahtarını yalnızca Node.js sürecinin ortamında veya Git tarafından yok sayılan `.env` dosyasında saklayın. Panel, provider betiği ve katalog anahtarın değerini almaz. Şu anki Actions işi altyazı servisi anahtarlarına ihtiyaç duymaz. İleride otomasyon bunu gerektirirse Actions Secrets kullanın. [SubDL geliştirici belgesi](https://subdl.com/developers) · [SubSource API belgesi](https://subsource.net/api-docs) · [OpenSubtitles API çalışma alanı](https://opensubtitles.stoplight.io/)

## Yeni provider ve geliştirme

- Aynı kaynak biçimini kullanan yeni bir arşiv için panelden yeni kayıt açmak yeterlidir. Yeni bir besleme biçimi gerektiğinde `server/model.js` içindeki doğrulama ile `server/catalog.js` içindeki katalog üretimini genişletin.
- Yeni bir Nuvio JavaScript provider için `providers/nuviotrlns.cjs.js` dosyasındaki CommonJS sözleşmesini, Promise zincirini ve bağımlılıksız çalışma şeklini kullanın. `manifest.json` ve `tv/manifest.json` dosyalarına aynı benzersiz kimlikle ekleyin. TV manifestinde provider konumunu `../providers/<dosya>.js` biçiminde yazın. Harici altyazı bağdaştırıcılarını `server/subtitles/services.js` içinde kaydedin.
- `npm test` TMDB ve bölüm eşleştirmesini, dil filtrelerini, kaynak yönetimi API’sini, önceki kataloğun korunmasını, provider ve HTTP eklenti sözleşmelerini ve taklit SubDL yanıtını denetler. `npm run build` paneli derler.
- Gerçek Android/Android TV oynatması ve gerçek SubDL hesabıyla API çağrısı için cihaz ve servis hesabı doğrulaması bekliyor. Depo başlangıçta bağlantı içermediğinden, Nuvio’da oynatabilmek için en az bir izinli kaynak ekleyin.
