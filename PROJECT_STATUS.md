# NuvioTRlns proje durumu

## Android ses ve altyazı uyumluluğu

- 0.2.1 fiziksel telefonda katalog ve temel oynatma testini geçti. Canlı TMDB ayrıntısında orijinal dil alanının eksik olduğu doğrulandı. Nuvio bu durumda cihaz diline dönebiliyor. Worker değişikliği, API'de bulunan orijinal dili katalog ve ayrıntılara ekliyor. Bu Worker değişikliği PR'da ve henüz canlıya dağıtılmadı.
- Android eklenti altyazı istekleri gerekirse aile Worker'ındaki IMDb/TMDB çapraz kimlik eşleşmesini kullanır. Media3'te eklenti altyazısının manuel okunması, mevcut AutoSync yolundaki boyut sınırı ve karakter kodlama algılamasını kullanır. Mevcut Media3 ve MPV motorları aynı kalır.
- Depo hataları ağ, TLS, HTTP durumu, manifest biçimi ve mevcut kaynak izinlerini ayırır. İzleLAN için mevcut kurulumu engelleyen izin kuralı yürürlüktedir.
- Yetkili sentetik iki sesli klipte İngilizce ve Türkçe parçalar listelendi ve tercihle değişti. Dahili Türkçe altyazı, özel aile WebVTT dosyasına geçiş ve manuel altyazı gecikmesi [Android geçiş kabulünde](https://github.com/lonesnkh/NuvioTRlns/actions/runs/47415924613) geçti. Aynı koşuda orijinal oynatma ve sağlayıcı regresyonları da geçti. SRT, VTT ve ASS zamanlama/karakter kodlaması için 17 yerel JVM testi, 57 Node testi ve [genel CI](https://github.com/lonesnkh/NuvioTRlns/actions/runs/47415924675) geçti. Kullanıcının bildirdiği belirli filmlerin sağlayıcı dosyaları test edilmedi.

## 0.2.1 telefon aile kataloğu

- 0.2.0 fiziksel telefonda kuruldu. Aile girişinden sonra ana ekran boştu çünkü özel aile manifesti Nuvio Mobile eklenti kaydına hiç bağlanmıyordu.
- Yeni sürüm profil açılınca aile manifestini yerleşik Stremio eklentisi olarak Nuvio'nun standart katalog, arama, ayrıntı ve yayın sorgularına bağlıyor. Cihazın kişisel bağlantısı şifreli kasadan okunuyor. Oynatıcı ve eklenti ayarlarında yalnızca uygulama içi güvenli adres bulunuyor. Mevcut aile altyazısı kendi özel dosya akışından çalışıyor.
- Keşif ekranındaki TMDB kataloğunun platform ve tür filtreleri canlı Worker manifestinden geliyor. Canlı sorgularda Netflix, Disney+, Prime Video, HBO Max, MUBI, tabii, anime, popüler ve yeni çıkan içerikler döndü. Apple TV Türkiye dizi sorgusu boş döndü. Türkçe ve özgün adla arama, özgün film adı, Türkçe açıklama ve dizide ikinci sezonun ilk bölümü doğrulandı.
- Eski Stremio kayıtları, sunucuya ulaşmadan etkinlik durumlarıyla aktarılıyor. Native sağlayıcı seçimleri eski şifreli repo kaydından geri yükleniyor. Altı geçiş ve üç orijinal Nuvio sağlayıcı/oynatıcı testi [Android kabulünde](https://github.com/lonesnkh/NuvioTRlns/actions/runs/47395028534) geçti. [Genel CI](https://github.com/lonesnkh/NuvioTRlns/actions/runs/47395028390) geçti.
- `e0e3760` kaynaklarından derlenen yerel telefon paketi `outputs/NuvioTRlns-Android-Phone-0.2.1.apk`. Paket kimliği `org.nuviotrlns.phone`, sürüm kodu 14. İmza 0.2.0 sertifikasıyla eşleşti. APK hizalaması geçti. 0.2.1 üretim dosyasının fiziksel telefonda 0.2.0 üzerine kurulması henüz denenmedi.

## Orijinal Nuvio Mobile tabanına geçiş

- İmzalı yerel Android telefon geçiş adayı `outputs/NuvioTRlns-Android-Phone-0.2.0.apk`. Paket `org.nuviotrlns.phone`, sürüm kodu 13. Android imza doğrulaması önceki 0.1.11 sürümünün sertifikasıyla eşleşti. APK hizalaması doğrulandı ve paket hata ayıklamaya kapalı. `android-mobile/sign-upgrade.ps1` anahtarı Gradle'a vermeden imzalar ve doğrular. APK ve imza malzemesi depoya eklenmedi.
- Üretim anahtarıyla imzalanan dosyanın fiziksel telefonda 0.1.11 üzerine kurulumu ve Android'de iki cihazlı canlı oturum kabulü açık. Yerel Windows emülatörü donanım hızlandırmasını başlatamadı ve ADB'ye bağlı cihaz yoktu. Emülatör kabulü eski şifreli veriyi ortak test sertifikasıyla yükseltti. Canlı PIN ve eşitleme Worker API'sinde doğrulandı. 0.2.0 kararlı dağıtım kanalına yayımlanmadı.

- Üretim dalı aynı 1.0.1 kaynağından ayrı bir derleme kopyası hazırlar. P2P ve orijinal güncelleyici kapalı. Upstream QuickJS ortamı ayrı Android UID'sinde çalışır. Betik ve sonuçlar Binder borusuyla, ağ çağrıları mevcut DNS, TLS, adres ve boyut denetimli ağ köprüsüyle taşınır. Sağlayıcı betiğine TMDB anahtarı veya aile oturumu aktarılmaz.
- Aynı paket kimliğiyle emülatör yükseltmesi, Android Keystore üzerinden şifreli aile oturumunu, repo kaydını ve ayrılmış profil kuyruklarını okudu. Yerel repo aktarımı önceki native/Stremio ayrımını ve etkinlik tercihlerini taşır. Yeni tabanda kalıcı aile anahtarı, mevcut oturum yenilemesi ve sunucu PIN doğrulaması için önceki Android istemcisinin Worker çağrıları kullanılıyor. Giriş geçidi yalnızca doğrulanmış profili özgün arayüze açar.
- İlk emülatör koşusunda güvenilir boru kapanırken Android `Remote side is dead` hatası verdi. Uzunluğu doğrulanan çerçeveli boruya geçildikten sonra ayrı UID, asenkron QuickJS, özel ağ engeli, P2P kapatması ve aynı paketle şifreli veri yükseltmesi [emülatör kabulünde](https://github.com/lonesnkh/NuvioTRlns/actions/runs/47343383431) geçti. Aynı koşuda orijinal oynatıcının HLS, DASH ve altyazı testleri de geçti.
- Profil sunucuda açıldıktan sonra mevcut izlemeye devam et kayıtları yeni tabanın profil alanına aktarılır. Eski aile arşivi kendi alanında açılır. Zaman damgası daha yeni yerel ilerlemeye öncelik verir. Oynatıcı kapanışındaki ilerleme aynı profilin eski şifreli kuyruğuna yazılır ve Worker revizyon denetimi kullanılır.
- Canlı Worker API kontrolü, kalıcı aile anahtarı ve oturum yenilemesinin aynı hesabı döndürdüğünü doğruladı. Profil listesi, PIN'siz profil açma ve profile ait izlemeye devam sorgusu geçti. Kontrol oynatma verisine yazmadı. Android üzerinden canlı PIN ve iki cihaz arasında ilerleme yazma kabulü açık.
- 0.2.0 takip değişikliği profil başına favorileri sayfalayarak, izleme listesini ayrı üyelikle ve oynatma tercihlerini revizyonla aktarır. İlk ilerleme yazısında yeni kayıt için mevcut Worker sözleşmesindeki `-1` kullanılır. Aile altyazısı HTTPS üzerinden uygulamanın özel önbelleğine alınır. Media3 yan altyazısı ve orijinal AutoSync bu dosyayı kullanır. Kişisel Worker bağlantısı oynatıcıya, repo motoruna veya altyazı tercihlerine yazılmaz.
- İki ayrı canlı aile oturumuyla açılan geçici PIN profili, yanlış PIN reddi ve bir oturumdan yazıp diğerinden okuma kontrolünü geçti. İlerleme, favori, liste ve oynatma tercihleri doğrulandı. Test profili silindi. Canlı Worker'dan 1968 yapımı Night of the Living Dead için Türkçe WebVTT indirildi. Bu kontroller API katmanında çalıştı. Android emülatörü profil aktarımı ve özel AutoSync dosyası için ayrı kabul içerir.
- Android profil testinde görülen `RecordTag` sınıf yükleme hatası için eski istemciden alınan Java record taşıyıcıları, üretilen mobil katmanda değişmez sınıflara çevrildi. Düzeltilmiş `f8b3824` sürümünde dört geçiş testi ve orijinal Nuvio'nun üç oynatma/sağlayıcı testi [Android kabulünde](https://github.com/lonesnkh/NuvioTRlns/actions/runs/47351473198) geçti. Geçiş testleri eski şifreli oturum ve repo verisini, profil bazlı favori, liste ve tercih aktarımını, özel AutoSync dosyasını ve sağlayıcı izolasyonunu kapsar. [Genel CI](https://github.com/lonesnkh/NuvioTRlns/actions/runs/47351473065) da geçti.
- Native sorgu IMDb kimliğini TMDB'ye çevirirken mevcut aile Worker'ının kimlik uç noktasını kullanır. Stremio sorguları manifestin kabul ettiği kimlik öneki için gerektiğinde ters eşleşmeyi kullanır. Sezon ve bölüm yanıtla uyuşmalıdır. Canlı Worker'da bir film ve dizi bölümü iki yönde doğrulandı. Worker ve Supabase şeması bu aşamada değişmedi.
- Orijinal FullDebug uygulaması ve Android kabul testi APK’ları hem Windows’ta hem GitHub’da derlendi. GitHub emülatöründe uygulama açılışı ve ilk üç çalışma zamanı testi geçti. Windows emülatörü yerel donanım hızlandırmasını kullanamadı.
- Telefon için [Nuvio Mobile 1.0.1](https://github.com/NuvioMedia/NuvioMobile/releases/tag/1.0.1), GPL-3.0, `3cfc311b494f25213f5b95a3afdfa619b83ceb50` kaynak tabanı seçildi. `android-mobile/prepare.mjs` kaynakları sabit revizyondan alır ve yalnızca otomatik kabul testini ekler. Orijinal uygulamanın çalışma motoru, oynatıcısı ve Compose ekranları kaynak ağacında birlikte derlenir.
- İlk kabulde test deposu ekleme ve kaldırma, sağlayıcı seçimi, film ve bölüm için asenkron JavaScript, oyuncu kaynak havuzunda Stremio sonucu ve ExoPlayer ile MPV altyazıları doğrulandı. Genişletilmiş kabul, iki yerel test videosunu HLS ve DASH olarak üretir ve sağlayıcıdan gelen adreslerle orijinal oynatıcının ilerlediğini kontrol eder. IMDb–TMDB çapraz eşlemesi ve izinli kullanıcı depolarıyla fiziksel cihaz kabulü açık.
- 0.1.11 teslimatı, Android TV, aile hesabı, Supabase ve Worker geçiş boyunca yerinde durur. Orijinal debug yapılandırması aile sırrı içermez ve geçiş paketi olarak dağıtılmaz.

## Nuvio Mobile sağlayıcı çalışma katmanı

- [Nuvio Mobile 1.0.1](https://github.com/NuvioMedia/NuvioMobile/releases/tag/1.0.1) GPL-3.0 kaynaklarından sağlayıcıların kullandığı JavaScript katmanının fetch, CommonJS kütüphane çözümleme ve temel yardımcıları alındı. Kaynak revizyonu ve uyarlamalar `nuvio-polyfill.js` başlığında kayıtlı.
- Mobile da Android’de QuickJS kullanıyor. Uygulama içinden ağ isteği yapan ve uygulama ayarlarından TMDB anahtarı alan üst motor yerine ayrı Android UID’si, Binder borusu, sınırlı ağ köprüsü ve mevcut Media3 bağlantısı kullanılıyor. Mevcut CryptoJS, URL ve DOM davranışı korunuyor. Mobile’a özgü WASM ve tüm host crypto API’leri aktarılmadı.
- Mobile zamanlayıcı köprüsü denemesi Android kabul testinde JavaScript hatasına yol açtı. Zamanlayıcı denemesi bu sürümün dışında tutuldu. Android kabul testi Promise, standart HTTP başlıkları, büyük eşzamanlı HTTPS yanıtları ve lisanslı içeriğin Media3’te oynatılmasını kapsar. Kullanıcı tarafından kurulan üçüncü taraf depoların fiziksel cihaz kabulü açık.

## 0.1.10 sağlayıcı aktarımı ve aile profilleri

- Fiziksel 0.1.9 testinde altı sağlayıcının boyut sınırına ulaştığı bildirildi. Eski sürüm HTTP 160 KiB, betik 128 KiB, Stremio 128 KiB, HTML 64 Ki karakter ve sonuç 48 Ki karakter sınırlarına sahipti. İlk üçü ortak boyut mesajıyla, HTML ve sonuç sınırlamaları boş veya uyumsuz yanıtla görünebiliyordu. Fiziksel cihazın her sağlayıcı için hangi sayısal sınıra takıldığı eski tanılamadan belirlenemiyor.
- Yeni sürümde HTTP 1 MiB, betik 384 KiB, HTML belge başına 512 Ki karakter ve sonuç 256 KiB. Betik, HTTP gövdesi ve sonuç Binder’da dosya tanıtıcısıyla taşınır. Tanılama aşamayı, HTTP durumunu ve boyut aşımında ölçülen alt sınırı/bütçeyi gösterir. TLS, özel adres engeli ve HTTP 403 kuralları yürürlükte. CI emülatörü aynı anda iki gerçek 512 KiB HTTPS yanıtını alıp lisanslı Sintel fragmanını Media3’te oynattı.
- Telefonda aile anahtarından sonra profil seçimi, avatar, profil düzenleme ve silme, PIN ve PIN’siz son profili hatırlama eklendi. Yeni profillerin geçmişi, favorileri, izleme listesi, ilerlemesi ve oynatma tercihleri ayrı. Profil PIN’i sunucuda doğrulanır, deneme sınırı uygulanır ve PIN değişimi eski profil oturumlarını geçersizleştirir. Canlı test iki geçici aileyle ve ayrı oturumlarla geçti.
- Mevcut kullanıcı verileri aynı arşivde erişilebilir. Arşiv henüz PIN korumalı yeni profil deposuna aktarılmadı. TV’nin kendi profil ve oynatma depolarının yeni aile profili API’sine bağlanması, profil kurtarma akışı, fiziksel 0.1.10 kabulü ve üçüncü taraf yetkili depoların oynatılması bekliyor. Bu aşamada telefon arayüzü tasarımına, kararlı APK dağıtımına veya ileri Media3 özelliklerine geçilmedi.

## Sağlayıcı motoru ve cihazlar arası sağlayıcı tercihleri

- PR #22, `main` revizyonu `102645a` ile birleştirildi. Fiziksel 0.1.8 testinde aile anahtarı, depo kurulumu ve sorgulamalar çalıştı. Kullanıcının denediği üçüncü taraf depolar oynatılabilir sonuç vermedi.
- Android ağ çağrıları artık QuickJS’in asenkron bağlamasını kullanıyor. Bir sağlayıcı aynı anda iki, toplam 12 HTTP isteği yapabilir. Yanıt sınırı 160 KB; gövde Binder üzerinden tek kez taşınır. Bağlantı, TLS, DNS, erişim, zaman aşımı ve boyut sınırı ayrı durumlar.
- En fazla 60 saniyelik arama, hazır uygun kaynak geldiğinde otomatik modda kısa bir ek beklemeyle tamamlanır. Manuel mod kalan sorguları bekler. Arama iptal edilebilir. Android 10 ve üstünde her native sorgunun ayrı izole hizmet örneği var. Android 8–9'da native görevler sırayla işlenir.
- Sağlayıcı tercihleri depo ve manifestteki kararlı kimlik üzerinden tutulur. Telefon ve TV aynı ailede mevcut RLS'li eklenti ayarları belgesini kullanır. Var olan Supabase tabloları ve aile giriş yöntemi yeterli.
- Anthology manifesti 33 giriş ve `movie`, `tv`, `series`, `anime`, `channel` türleri için biçim referansı olarak incelendi. Geliştirme sırasında üçüncü taraf repo kurulmadı veya betiği çalıştırılmadı. Android kabul testi, Blender Foundation’ın CC BY 3.0 lisanslı Sintel fragmanını W3C'nin HTTPS adresinden özel test sağlayıcısıyla açar. Kullanıcının üçüncü taraf depolarında fiziksel oynatma hâlâ açık kabul maddesidir.
- Canlı eşitleme doğrulaması iki geçici aile hesabıyla telefon–TV yönünde tercih okuma/yazma, başka hesabın erişememesi ve eski revizyonun reddini geçti. Geçici hesaplar kaldırıldı. Görsel telefon aşamasında koyu tema, beş sekme, öne çıkan görsel, kaydırılabilir afişler, yerel arama geçmişi, yazarken arama ve sezon seçimi hazır. Görsel ve performans kabulü fiziksel telefonda bekliyor.
- Sırada profil verisi ayrımı ve sunucuda PIN koruması, zengin detay ve kişiselleştirme, genişletilmiş Media3 kontrolleri, TV profil ekranı ve kararlı APK güncelleme yayını var.

## Android sağlayıcı sorgusu ve tanılama

- Fiziksel 0.1.7 testinde kalıcı aile anahtarı ve depo kurulumu çalıştı. Oynatma aramasında IMDb kimliği native sağlayıcıları atlıyordu. 14 saniyelik sınırı aşan depo görevlerinin önceki sonuçları da kayboluyordu. Telefon artık doğrulanmış TMDB/IMDb eşini kullanıyor ve tamamlanan sağlayıcı sonuçlarını bağımsız topluyor.
- Telefon en fazla altı sağlayıcı işi eşzamanlı yürütür. Depo başına sekiz sağlayıcı sınırı kaldırıldı. Arama bütçesi 30 saniye ve toplam 72 aday. Sorgulanmayan sağlayıcılar tanılamada görünür.
- NuvioTV karşılaştırmasında QuickJS uygulaması ortak `getStreams(tmdbId, mediaType, season, episode)` sözleşmesini ve nesne biçimli URL çıktısını kullanıyor. Kullanıcının tek tek kurduğu üçüncü taraf depolar fiziksel cihazda ayrıca doğrulanmayı bekliyor. Sağlayıcıya özel gizli kimlik bilgileri veya erişim gerektiren oynatma başlıkları aktarılmıyor. İzleLAN kısıtlaması sürüyor.
- Canlı Worker'da IMDb girişli film ve TMDB girişli dizi bölümü ters kimlikleriyle doğrulandı. Aile eklentisi erişilebilir. Telefonun sağlayıcı uyumluluk değişiklikleri 0.1.8 paketinde.
- Çoklu profil, isteğe bağlı profil PIN'i, telefon arayüzü ve oynatıcı tasarım aşamaları bu oynatma düzeltmesinin ardından bekliyor.

## Android aile hesabı için parolasız bağlantı

- Fiziksel telefondaki 0.1.6 hatasında Supabase kodu kabul etti. Sonraki eklenti isteği dört kişisel bağlantı sınırına ulaşıldığı için 403 döndürdü. Uygulama bu iki adımın hatasını aynı metinle gösteriyordu.
- 0.1.7, mevcut Supabase aile hesabına kalıcı ve değiştirilebilir bir aile erişim anahtarıyla bağlanır. Cihazlar ayrı Supabase oturumları ve tek ortak eklenti bağlantısı kullanır. Mevcut kişisel bağlantılar, hesap kimliği, eşitleme verileri ve RLS politikaları korunur. Uygulama anahtar yerine şifreli cihaz oturumunu saklar.
- Canlı Worker'da aynı anahtarla iki bağımsız oturum açıldı. Yeni test süreçleri kayıtlı yenileme belirteçleriyle eşitleme verisini okudu. Canlı TMDB kataloğu ve Türkçe WebVTT indirmesi başarılı. Manifestin bütçesi içerik isteklerinden ayrı. Üyenin katalog, video ve altyazı bütçeleri birbirini tüketmez. Fiziksel cihazda 0.1.7 yeniden başlatma testi bekliyor.

Güncelleme 3 Aralık 2026. PR #19 birleştirildi. Yerel `main` `1be018d` revizyonunda. Depo uyumluluğu ve telefon oynatma değişiklikleri `feat/repo-playback-reliability` dalında.

## Depo uyumluluğu ve otomatik oynatma

- Android 0.1.4 için kullanıcı aile girişi ve oynatmayı fiziksel telefonda doğruladı. Depo ekleme genel hata veriyordu. Yeni sürümde zaman aşımı, sunucu yanıt kodu, geçersiz manifest ve izin engeli ayrı gösterilir. Geçerli depolar, aynı listedeki başarısız bir giriş yüzünden kaybolmaz.
- Native 96 girişe kadar ayrıştırılır. İlk uygun sağlayıcılar içerik türüne göre seçilir, sağlayıcı hatası diğer girişleri devre dışı bırakmaz. İzinli HTTPS yönlendirmeleri ve bağlantıda DNS adres doğrulaması uygulanır. Stremio stream manifestleri ayrı çalışır ve yerel kalır. Native depo eşitlemesi mevcut API’yi kullanır.
- İzleLAN (36 native giriş), CVNFlix (24) ve MoonCrown (18, karma bildirimler içeriyor) bu aşamada manifest biçimiyle incelendi. İzleLAN’ın otomatik kurulum izni doğrulanmış değildir. Yeni üçüncü taraf oynatma veya otomatik etkinleştirme yapılmadı. Manitux hazır listeden çıkarıldı.
- Telefon, aile ve kullanıcı kaynaklarını paralel birleştirir. Oynatma geçmişi, ölçülen ses/çözünürlük ve açılış süresi yerel sıralamayı etkiler. Bağlantı kesintisi ayrı gösterilir. Başlangıç ve oynatma hatasında konum korunarak her aday bir defa denenir. Manuel kaynak, Media3 görüntü/ses/altyazı seçimi, Türkçe ses tercihi, AutoSync ve WebVTT zamanlama ayarı mevcut oynatıcıda.
- Worker’a aile ve açık erişim sağlık geçmişine göre sağlayıcı ağırlığı eklendi. Canlı dağıtım bekliyor. Türkçe/orijinal ses ve otomatik/manüel kaynak tercihi mevcut aile eşitlemesindeki revizyon kontrollü profil üzerinden paylaşılır. TV’nin özel regex ayarı korunur. WebVTT gecikmesi ve AutoSync seçimi telefonda yerel. Cihazlarda uçtan uca oynatma tercihleri, tüm içeriklerde TMDB/IMDb çapraz eşleşmesi ve üçüncü taraf oynatma kabulü bekliyor.
- Canlı API’de iki oturum arasında oynatma tercihi yazma ve okuma, eski revizyonun reddi, başka hesabın yalıtımı ve oturum yenileme doğrulandı. Aile manifesti ve otomatik Türkçe WebVTT yeniden geçti.

## Telefon QuickJS uyumluluğu

- Kullanıcı depoları, önceki ayrı Android UID’sinde QuickJS çalıştırır. NuvioTV 1.1.1’in GPL-3.0 uyumluluk katmanı, CommonJS/Promise/async-await, URL, Cheerio ve CryptoJS sözleşmesi için yeniden kullanıldı. QuickJS-kt 1.0.15, SDK 36 ile uyumlu sürüm. Birinci taraf eski sağlayıcı yolu korunuyor.
- HTTPS istekleri mevcut Binder köprüsünden geçer. GET, HEAD, POST, güvenli başlıklar, JSON/metin/ArrayBuffer ve denetimli yönlendirme vardır. DNS sonucu soket bağlantısında denetlenir. Aile/Supabase adresleri, özel ağlar ve kimlik bilgisi taşıyan başlıklar sağlayıcıya kapalı. Node.js modülleri, aile tokenleri, TMDB sırrı veya uygulama dosyaları verilmez.
- Kabul senaryoları async HTML ve POST/JSON sağlayıcıları, CryptoJS SHA-256, Cheerio, HTTP başlıkları, ArrayBuffer, zaman sınırı ve Media3 oynatmayı kapsar. Bunlar kontrollü test sağlayıcılarıdır. Dört harici depo ve gerçek içerik kapsamı bu PR’da değiştirilmedi.
- Supabase’in iki bekleyen eşitleme migration’ı canlıya uygulandı. İlerleme ve depo tablolarının RLS durumu doğrulandı. Worker `ba8a6e33-0bfa-478f-bfd7-fa5fcd2f5c83` sürümünde. Canlı API kabulü aynı hesabın iki oturumunda iki yönlü depo güncellemesini, eski revizyonun reddini, ayrı hesabın veri yalıtımını ve yenilenen tokeni doğruladı. Mevcut aile oturumu, katalog ve otomatik Türkçe WebVTT geçti. Geçici hesaplar kaldırıldı. Fiziksel cihazlarda eşitleme kabulü yapılmadı.

## Kullanıcı Nuvio depoları

- Telefonun **Nuvio depoları** ekranı tek bağlantı, satır listesi, JSON dizisi veya NuvioTR biçimindeki `plugins` listesini alır. İzin onayı, manifest doğrulaması, etkinleştirme, kapatma, kaldırma ve yenileme mevcut katalogdan erişilir. Aile Stremio akışı kendi sırasını korur, doğrudan native sonuçlar tekrarsız eklenir.
- Kullanıcının JavaScript modülü Android’in ayrı UID’li hizmetinde çalışır. CommonJS, global `getStreams`, senkron ve Promise sonuçları desteklenir. HTTPS GET köprüsü depo kökeniyle sınırlıdır. Aile tokenleri ve uygulama dosyaları hizmete geçmez. Tam Hermes/QuickJS eşdeğerliği, harici kütüphaneler ve başka kökenlere bağımlı modüller bekliyor.
- Yeni Supabase migration’ı mevcut hesabın RLS kuralları ve revizyon denetimi üzerinde depo URL’sini ve etkin durumunu eşitler. Telefon, bağlantı yoksa yerel listeyi korur. TV standart NuvioTV yükleyicisini kullanır; eşitlenerek gelen depolarda TV’nin kapatma ve kaldırma değişiklikleri geri yazılabilir. TV’de önceden elle kurulan depolar korunur.
- Migration canlıya uygulandı ve `FAMILY_SYNC_ENABLED` etkin. Önceden izin engeli kaydedilen dört sağlayıcı eklenmedi.

## Hazır eklenti bağlantıları

- Hazır depo referansları `config/addon-presets.json` dosyasında. NuvioTR `repos.json` bir koleksiyon dizini. İzleLAN yayın ve katalog manifestleri ayrı.
- TV, aile girişi olan cihazda uygulama öne geldiğinde kendi Worker’ımızın native deposunu NuvioTV’nin standart yükleyicisiyle kurmayı dener. Kurulum başarılıysa sonraki güncellemeler yine aynı yükleyiciden geçer. Manuel depolar ve genel eklenti açma/kapama tercihi korunur. Worker’ın açık native manifesti yalnızca açık dağıtım izniyle yapılandırılmış kaynak varken sunulur.
- Telefon, aile Stremio akışını kullanır. Giriş sonrasında kendi Worker’ımızın native manifesti ve CommonJS paketi otomatik hazırlanır. Aile sonucu boşsa TMDB kimliğiyle `getStreams` çalışır. Sonuçlar aynı Media3 oynatıcı, kaynak sırası ve Türkçe altyazı işlemlerinden geçer. Uyumluluk kapsamı CommonJS, senkron dönüş, Promise ve sınırlı HTTPS `fetch`. Tam Hermes, CryptoJS, özel istek başlıkları ve üçüncü taraf JS ön kurulumu bekliyor.
- Native kod Java köprüsü olmayan yorumlayıcıda çalışır. Paket boyutu, komut sayısı, ağ isteği sayısı ve veri boyutu sınırlıdır. Ağ erişimi aynı Worker’daki herkese açık runtime ve istenen içeriğin akış yolu ile sınırlı. Aile bağlantısı ve tokenler betiğe verilmez. Çalıştırıcı uygulama sürecinde olduğundan yalnızca birinci taraf paket kabul edilir.
- Merkezi Stremio adaptörü sağlayıcının manifestinde stream kaynağı, içerik türü ve kimlik öneki uyumunu kontrol eder. Video kaynak sunucusundan doğrudan gelir. Bu dal canlı Worker’ı veya APK yayınını değiştirmedi.

| Depo | Kurulum / etkinleştirme | Çalıştırma ve oynatma engeli |
| --- | --- | --- |
| NuvioTR | Kurulmadı, kapalı. | `repos.json` kurulum manifesti değil. Dizin altındaki sağlayıcılarda izin doğrulanmadı. |
| Turkish Nuvio | Kurulmadı, kapalı. | GPL-3.0 kod lisansı var. Kaynak sitelerin entegrasyon izni ve içerik hakları doğrulanmadı. |
| Manitux | Kurulmadı, kapalı. | İncelenen depolarda kod lisansı, entegrasyon ve içerik izni doğrulanmadı. |
| İzleLAN | Kurulmadı, kapalı. | Sağlayıcı yürütme izni, kod lisansı ve içerik hakları doğrulanmadı. Katalog manifesti tek başına yayın sağlamıyor. |

Bu dört depo için sağlayıcı çalıştırma veya oynatma kabulü yapılmadı. Tek seferlik kullanıcı onayına bağlanabilecek doğrulanmış kullanım koşulu kaydı bulunmadı. Yeni canlı içerik kapsamı doğrulanmadı.

## Önceden yapılandırılmış aile kaynakları

- Telefon, aile girişiyle kişisel manifesti alır ve varsa Oynatılabilir kataloğu önce açar. Filmde Oynat veya dizide bölüm seçildiğinde sunucunun ilk uygun kaynağı otomatik başlar. Sıradaki kaynak, mevcut konum, Türkçe WebVTT ve isteğe bağlı kaynak seçimi korunur. Sürüm derlemesinde kamuya açık aile Worker kökeni zorunludur, uygulama yalnızca aile e-postası ve parolasını ister.
- Merkezi Worker yapılandırması JSON, açıkça sunulan HTML veri bloğu ve uyumlu Stremio akış API’sini destekler. Kullanıcı repo eklemeden, aynı kişisel manifest üzerinden ekleme ve kaldırma uygulanır. Otomatik Worker testi izin verilen sağlayıcı eklendiğinde erişimi, yinelenen sonuçların elenmesini, iznin kaldırılmasını ve genel erişimin kapalı kalmasını doğrular. TV mevcut aile girişinde aynı kişisel manifesti otomatik kurar. TV oynatıcı davranışı bu aşamada değiştirilmedi.

| Sağlayıcı | Önceki incelemeye dayalı karar |
| --- | --- |
| NuvioTR | JSON depo dizini sağlayıcı keşfine uygun. Dizinin veya listelenen üçüncü tarafların toplu entegrasyon izni ve yayın hakları doğrulanmadı. Dizin içe aktarımı yapılmadı. |
| Turkish Nuvio | GPL-3.0, yükümlülükleriyle birlikte kod kullanımı sağlar. Kaynak sitelerin uygulama entegrasyon izni ve içerik hakları doğrulanmadı. Sağlayıcılar etkinleştirilmedi. |
| Manitux | Manifest ve sağlayıcı dosyaları Nuvio istemci sözleşmesiyle uyumlu. İncelenen depolarda kod lisansı, ayrıca entegrasyon izni ve yayın hakkı doğrulanmadı. |
| İzleLAN | Akış, altyazı ve katalog arayüzleri ilanda görülebiliyor. Scraper kodu lisansı, harici istemciye kullanım izni ve içerik hakları doğrulanmadı. |

Üçüncü taraflardan yeni bir yayın sağlayıcısı etkinleştirilmedi. Canlı oynatılabilir kapsam mevcut onaylı kayıtlarla sınırlı. Dinamik katalog için hak sahibinin izin verdiği resmi uç nokta ve medya kökeni gerekli. TMDB keşif sonuçları metadata olarak görünür. Bu değişiklikle canlı Worker veya APK sürümü yayımlanmadı.

## Ortak Android sürüm kanalı

- Mevcut telefon ve TV APK’larının sertifikaları yerel anahtarlarla eşleşti. Aynı anahtarları koruyan, rastgele parola ile şifrelenmiş PKCS#12 kopyaları ve Windows DPAPI korumalı parolalar Git dışında üretildi. Bildirimler için ayrı şifreli P-256 anahtarı oluşturuldu.
- Telefon ve TV ortak güncelleme doğrulayıcısını kullanıyor. GitHub Releases başlangıç adresleri paketlere ayrı. APK ve imzalı bildirim doğrulanır ve Android sistem yükleyicisi kullanıcı onayını alır. APK yüklemesi gerçek cihazda doğrulanmayı bekliyor. Eski APK’larda güncelleyici olmadığı için uyumlu ilk geçiş bir kez kurulum gerektirir. [Sürüm kanalı](android-release/README.md)

- Yeni yerel APK’lar `outputs/NuvioTRlns-Android-Phone-0.1.1.apk` ve `outputs/NuvioTRlns-Android-TV-0.1.1.apk`. Paket kimliği, yüksek sürüm kodu ve eski APK ile aynı sertifika her iki dosya için doğrulandı. 48 Node, altı telefon ve üç TV birim testi geçti. Telefon ve TV APK’ları ile ayrı P-256 anahtarıyla imzalanan güncelleme bildirimleri yerelde doğrulandı.
- PR #13. GitHub Releases üzerinde `android-1` taslağı oluşturuldu. İki APK ve iki imzalı bildirim yüklendi, uzak SHA-256 özetleri yerel dosyalarla eşleşti. Açık otomatik güncelleme kanalı yayımlanmadı.
- Mevcut imzalı APK çiftlerinin paket ve sertifikaları `apksigner` ve `aapt2` ile yeniden karşılaştırıldı. Telefon sürüm kodu 1 → 2, TV 1081 → 1082. Windows ortamında WHPX hızlandırması kullanılamadı. Telefon CI kabul betiği Android emülatöründe aynı imzalı test güncellemesini, yanlış imzanın reddini ve Keystore ile saklanan sentetik aile verisini sınar. Üretim APK’larıyla veri korunumu ve sistem yükleyicisi onay akışı ayrı kabul adımıdır. Taslak kapalı kaldı. Çevrimdışı yedekleme ve kurtarma [sürüm kanalı kılavuzuna](android-release/README.md) eklendi.

## Bağımsız Android telefon istemcisi

- `android-phone/` Android 8+ için telefon arayüzünü, aile girişini, Keystore ile aile bağlantısı saklamayı, keşif ve oynatılabilir katalogları ve doğrudan Media3 oynatmayı içeriyor. Telefon kimliği `org.nuviotrlns.phone` ve TV paketinden ayrı. Ortak Worker protokolü korunuyor.
- Telefon güncelleyicisi, TLS üzerinden sabit açık anahtarla imzalı sürüm bildirimini kontrol eder. APK’nın paket, sürüm, SHA-256 ve imza eşleşmesini doğrular. Kurulum Android’in onay ekranına bırakılır. Bildirim imzalama aracı ve Android için GitHub CI işi eklendi.
- 47 Node testi, dört telefon birim testi, Android lint ve test APK derlemesi yerelde geçti. İmzalı test APK’sı `outputs/NuvioTRlns-Android-Phone-0.1.0-test.apk` konumunda. APK kimliği, imzası ve geçici anahtarla imzalanan güncelleme bildirimi doğrulandı. Üretim anahtarları ve güncelleme kanalı yapılandırılmadı. Fiziksel telefon oynatma ve Android yükleyicisi kabul doğrulaması bekliyor. [Derleme ve yayın bilgileri](android-phone/README.md)
- Android CI kurulumu sabit sürümlü SDK adımını kullanıyor. Telefon, TMDB kategorilerini aile manifestinden okuyabiliyor.

## Bağımsız Android TV istemcisi

- `android-tv/prepare.mjs` NuvioTV 1.1.1’in `4cb3e3492a1e17a911702e74926bedecd593edea` sürümünü doğrular ve yerel GPL-3.0 yamasını uygular. Upstream oynatıcı, televizyon arayüzü, yerel sağlayıcı depoları ve Stremio yönetimi kullanılır. Paket kimliği `org.nuviotrlns.tv`. Kurulum ve kaynak kodu bilgileri [Android TV README](android-tv/README.md) dosyasında.
- Aile girişi mevcut Worker’ın oturum ve kişisel eklenti uç noktalarını kullanır. Parola ve oturum tokeni saklanmaz. Kişisel eklenti bağlantısı cihaza özel kalır ve upstream eklenti eşitlemesine dahil edilmez. Genel eklenti ayarlarıyla aile hesabı eşitlemesi henüz sunucuya bağlanmadı.
- AutoSync varsayılan olarak açık. Türkçe arayüz, ses ve altyazı tercihleri ile orijinal ses seçimi var. Aile Worker’ına ses tercihi iletilir. TMDB yapılandırıldığında ayrıntılar Türkçe özet ve orijinal başlığı tercih eder. Katalog araması kurulu sağlayıcılara bağlı. Kataloglar arasında Türkçe/orijinal ad eşleştirmesi henüz geliştirilmedi.
- P2P kaynakları listelenmez, torrent motoru ve upstream uygulama güncelleyicisi devre dışıdır. Yeni TV güncelleyicisi ortak doğrulayıcıyı kullanır ve APK’nın önceki imzası korunur.
- Geçici aile hesabıyla canlı Worker oturumu, kişisel eklenti manifesti, altyazı kaynağının ilanı ve orijinal ses seçeneğiyle doğrudan kaynak yanıtı doğrulandı. Geçici hesap silindi.
- JDK 17 ve Android SDK 36 ile `:app:assembleFullDebug` başarılı. İmzalı evrensel APK’nın paket adı ve Android TV başlatıcısı doğrulandı. APK yerelde `outputs/NuvioTRlns-Android-TV-0.1.0.apk` konumunda. SHA-256 `D4623E39C6ABE47544B9A07500B01C9FF17F104FB3935BD2FE8E84208488795C`. Derleme çıktısı ve imza anahtarı Git’e eklenmedi.
- 33 sunucu testi, üç Android birim testi ve GitHub CI geçti. Kullanıcı fiziksel TV’de kurulumu, açılışı, kumandayı, Türkçe arayüzü, aile girişini, otomatik eklenti kurulumunu, Türkçe altyazı seçimini, AutoSync’i, sarmayı, yeniden açılışta oturumun korunmasını, üçüncü taraf eklenti kurulumunu ve bilgisayar kapalıyken çalışmayı doğruladı.
- Big Buck Bunny canlı aile katalog API’sinde bulunuyor. Kullanıcı son fiziksel TV testinde aramada hâlâ görünmediğini bildirdi. Cinemeta olası bir etken ve neden doğrulanmadı. İnceleme katalog ve arama aşamasına ertelendi.
- Kalıcı geliştirme öncelikleri [yol haritasında](ROADMAP.md).

## Dinamik sağlayıcı ve native depo

- Aileye özel Stremio kataloğu, onaylı kaynakları IMDb kimliğiyle birleştiriyor. Dizilerde kaynak bulunan bölüm kimlikleri meta yanıtında listeleniyor. `catalogTitle`, `catalogAliases` ve `catalogDescription` alanları özgün başlık, Türkçe adla arama ve açıklama sağlıyor.
- İzinli JSON ve Stremio adaptörleri talep anında paralel sorgulanıyor. Kimlik ve bölüm TMDB’den doğrulanıyor. Dinamik sonuçlar mevcut sıralama ve AutoSync davranış ipuçlarını kullanıyor. Açık lisanslı örnek sağlayıcı yapılandırması `config/video-providers-public-sample.json`. Aile kapsamı ve açık sağlayıcı kapsamı ayrı.
- `feat/native-provider-install` dalında Worker `/native/v1/manifest.json` yolunda kullanılabilir Nuvio uzantı deposu sunuyor. Sürümlü CommonJS dosyası Worker’a paketleniyor ve SHA-256 özeti doğrulanıyor. Canlı manifestten indirilen JavaScript, TMDB 10378 için iki doğrudan video kaynağı döndürdü. 39 otomatik test geçti. Kurulum [dinamik sağlayıcı kılavuzunda](docs/dynamic-providers.md).
- Sağlayıcı sağlık geçmişi canlı. Son yedi UTC gününde başarılı, boş ve hatalı yanıtlar ile ortalama süre ayrı aile ve açık erişim sayaçlarında tutuluyor. Yetkili `/family/video-status` canlı doğrulandı.
- Aileye özel TMDB keşfi üretimde etkin. Film/dizi popüler ve haftalık trend sayfaları, Türkçe/orijinal adla arama ve ayrıntılar hazır. Dinamik motor, yayıncının açıkça sunduğu HTML veri bloğunu destekliyor. Canlı aile erişimi, ikinci katalog sayfası, trend, film ayrıntısı ve otomatik Türkçe WebVTT doğrulandı. Geçici test hesabı kaldırıldı.
- Türkiye platform, yeni çıkanlar, anime ve tür filtreleri canlı. Geçici aile hesabıyla Netflix, Disney+, anime, komedi ve yeni çıkanlar sorgularının her biri 20 metadata kaydı döndürdü. Türkçe ve orijinal adla arama, sayfalama, trend, aile girişi, özel erişim ve otomatik Türkçe WebVTT doğrulandı. Geçici hesap kaldırıldı. Apple TV abonelik filtresi daha önce Türkiye film verisinde boş döndü. Apple TV Store ayrı kiralama/satın alma filtresi olarak tanımlandı.
- Daha uzun dizilerde ek sezonlar, aile eşitlemesi, çevrimdışı değişiklik kuyruğu ve sağlık puanına dayalı kaynak sıralaması açık.

## Canlı sistem

- Cloudflare Workers Free üzerinde aile eklentisi 0.6.0 çalışıyor. Aile giriş sayfası `/family`. Aile üyeleri kendi kişisel bağlantılarını kullanır. Supabase şeması, RLS ve mevcut üye hesapları korundu.
- Mevcut aile hesapları, Supabase Auth davetleri ve PostgreSQL RLS ile korunuyor. Genel kayıt ve anonim giriş kapalı. Şema `supabase/migrations/20261202015803_family.sql`. İzleme verileri için altyapı var. Nuvio istemcileri bu verileri henüz eşitlemiyor.
- Worker `worker/index.js`, `worker/subtitles.js` ve `server/subtitles/` aracılığıyla OpenSubtitles, SubDL, SubSource ve TMDB kullanıyor. Türkçe altyazı sıralaması, otomatik WebVTT, yedek seçim ve AutoSync ipuçları mevcut. Altyazı önbelleği ve limitleri `FamilyState` içinde. Video byte’ları doğrudan kaynak sunucudan gelir. Worker yalnızca bağlantı/JSON verir ve medya sağlığı için HEAD kullanır.
- `worker/video-library.js` ayrı SQLite Durable Object içinde izinli kayıtları IMDb/TMDB, sezon ve bölümle indeksler. `worker/video-feeds.js` kaynakları doğrular. Beş dakikalık Cron beslemeleri sırayla kontrol eder. Sağlıklı kaynak 12 saat sonra yeniden doğrulanır. Hatalı güncellemede son başarılı liste korunur. Eski 4,8 KB ve yedi günlük katalog sınırı canlı veri için kalktı. Güncel sınırlar en çok 16 dış feed, feed başına 20 kayıt ve 48 KiB. Bilgisayarın açık kalması gerekmez.
- Canlı katalog `config/approved-video-sample.json` içindeki açık lisanslı Big Buck Bunny ile sınırlı. Geçici hesapla giriş ve kişisel manifest, Big Buck Bunny araması ve meta yanıtı, doğrudan aile video kaynakları ve gerçek bir bölüm için otomatik Türkçe WebVTT ile manuel altyazı seçenekleri canlı doğrulandı. Bağlantısız aile kataloğu 404 döndü. Geçici hesap kaldırıldı. Ücretli hizmet etkinleştirilmedi.
- Yerel panel `npm.cmd run build` ve `npm.cmd start` ile çalışır. Yönetim paneli ve yerel video önizlemesi ayrı akışlardır. Bulut dağıtımı `npm.cmd run cloud:deploy` ile yapılır. Gelecekte dağıtırken otomatik katalog kodunu içeren sürümü kullanın. `VIDEO_CATALOG_ENABLED` ve izinli feed ayarları README’de. Gizli değerler yerel `.env` ve Worker Secrets içinde kalır.

## Cihazlar arası eşitleme

- Yeni migration, mevcut aile tabloları ve RLS ile kullanıcıya ait ilerleme, geçmiş, favoriler ve oynatma tercihlerini sağlar. Kişisel listeler ile eklenti/katalog kimlikleri için ek tablolar kullanır. Eklenti erişim adresleri ve sırları ayar eşitlemesine dahil edilmez. İzlemeye devam sorgusu tamamlanmış kayıtları eler.
- Yazma işlemleri kayıt revizyonu ve işlem kimliğiyle yapılır. Sunucu eski revizyonu reddeder. Çevrimdışı telefon kuyruğu, cihaz Keystore’uyla ve hesap ile sunucuya bağlı saklanır. Çakışmada sunucu konumu korunur ve yerel işlem kuyrukta işaretlenir. Telefonun ilerleme kaydı, bölüm ve saniye bazında devam etme, izleme olayları ve izlemeye devam ekranı bağlandı.
- Supabase migration’ları canlı. Yapılandırma varsayılan kapalı, canlı Worker’da açık. Yerel PostgreSQL testleri hesap ayrımı, ilerleme çakışması, eski kayıtlar, tekrar edilen işlemler ve anonim erişimin engellenmesini kapsıyor. Favori/liste/ayar düzenleme ekranları, geçmiş ekranı, kuyruk çakışma arayüzü ve fiziksel telefon ile TV kabulü bekliyor.

## Eklenti incelemeleri

| Proje | Korunacak bulgu |
| --- | --- |
| NuvioTR | JSON depo dizini keşif ve envanter sağlıyor. Ayrı kod lisansı doğrulanamadı. |
| Turkish Nuvio | Hermes/CommonJS sağlayıcıları, ortak TMDB/HLS yardımcıları ve kaynak CI kontrolleri. Kod GPL-3.0. |
| Manitux | Sağlayıcılar, alan adı haritası ve katalog/meta ayrımı. İncelenen eklenti depolarında kod lisansı doğrulanmadı. |
| İzleLAN | Sürümlü yayın ve altyazı sağlayıcıları ile ayrı katalog manifesti. İç sıralama, sağlık algoritması ve kod lisansı doğrulanmadı. |

Birincil bağlantılar, statik ölçüm yöntemi ve izinli kaynak önerileri [video kaynak incelemesinde](docs/video-kaynak-incelemesi.md). Ölçümler manifest/dizin indirmesine ait. Dört projeden kod veya yayın adresi alınmadı.

## Sonraki aşama

1. Üretim imzalı telefon ve TV APK’larının sistem yükleyicisi geçişini ve veri korunumunu otomatik kabulde doğrula. Ardından açık sürüm kanalını değerlendir.
2. Kataloglar arası ortak ad eşleştirmesini ve Cinemeta sonuçlarının birleştirilmesini otomatik testlerle incele.
3. Ayrı yetkilendirme sonrası eşitleme migration’ını uygula. İki aile hesabıyla canlı otomatik doğrulama, TV bağlantısı ve telefonun ayar ekranları sırada.
