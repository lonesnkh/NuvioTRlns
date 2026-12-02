# NuvioTRlns yol haritası

1. Sunucu, sağlayıcı, katalog, altyazı ve hesap doğrulamalarını mümkün olduğunca otomatikleştir. Kullanıcının yapacağı ortak akış testlerinde Android telefonu önceliklendir.
2. Nuvio native ve Stremio arayüzlerini ortak, dinamik sağlayıcı motoruna bağla. API, standart eklenti arayüzü ve açıkça izinli HTML kaynakları için adaptörler kullan. Kullanıcının eklenti kurulumunu koru. Sürümlü GitHub dağıtımı, bütünlük doğrulaması ve sağlık denetimi ile APK derlemeden sağlayıcı eklenebilsin. Mimari film, dizi, anime, Asya dizisi, belgesel ve kişisel medyaya açık olsun.
3. Güvenli otomatik APK güncellemelerini önceliklendir. `org.nuviotrlns.tv` kimliğini koru ve ilk APK ile imza uyumluluğunu doğrula. Uygulama güvenilir sürüm kanalını kontrol etsin. Kurulumdan önce paket kimliği, sürüm, dosya bütünlüğü ve imzalayan sertifika doğrulansın. Uygulama verileri ve kayıtlı eklentiler korunsun. İmza değişimi gerekiyorsa bir defalık veri geçişini planla. Upstream güncelleyicisini kapalı tut.
   - Mevcut imzalarla eşleşen korumalı depolar, ortak doğrulayıcı ve GitHub sürüm hazırlama aracı hazır. Android sistem yükleyicisinde kabul doğrulaması ve açık sürüm yayını bekliyor.
4. Android telefon uygulamasını erken geliştir. Android ve Android TV arasında sağlayıcı, katalog, altyazı, hesap, eşitleme ve güncelleme altyapısını mümkün olduğunca ortak tut. TV kumandası ve telefon dokunmatik arayüzleri kendi ihtiyaçlarına göre ilerlesin.
5. Aranabilir aile kataloğunu genişlet. TMDB kimliklerini, orijinal adları, Türkçe açıklama ve ad aramasını, Türkiye yayın sağlayıcısı kategorilerini, trendleri ve türleri destekle. Metadata keşfi ve oynatılabilir katalog ayrı görünsün. TV arayüzünde yinelenen katalogları azalt.
   - Türkiye platform, yeni çıkanlar, anime ve tür filtreleri canlı aile manifestinde. Netflix, Disney+, anime, komedi ve yeni çıkanlar otomatik canlı kontrollerden geçti.
   - Bilinen sorun: Big Buck Bunny aile katalog API’sinde bulunuyor, TV aramasında görünmüyor. Cinemeta olası bir etken. Aile kataloğunun aramaya katılımını, manifest yenilemeyi ve sonuç birleştirmeyi önce otomatik testlerle incele.
6. Sağlayıcıları paralel ve zaman sınırlı sorgula. TMDB/IMDb, sezon ve bölüm eşleşmesini doğrula. Dil, çözünürlük, kalite, açılış süresi ve geçmiş başarıya göre sırala, tekrarları ele. Otomatik ve manuel seçim sun. Başarısız kaynakta alternatifi dene ve oynatma kesilirse zaman konumunu koru. Dublaj bulunmazsa orijinal ses ve Türkçe altyazıyı kullan. AutoSync ve mevcut altyazı servislerini koru.
7. Mevcut Supabase aile tablolarını ve RLS’yi kullan. İzleme ilerlemesi, geçmiş, izlemeye devam et, favoriler, listeler, oynatma tercihleri ve eklenti/katalog ayarlarını eşitle. Çevrimdışı değişiklikleri kalıcı sıraya al, cihazlar arası ilerleme çakışmalarını çöz ve Trakt’ı isteğe bağlı tut.
   - Sürüm denetimli Worker/Supabase işlemleri ve telefon ilerleme akışı hazır. Sırada canlı migration için ayrı yetkilendirme, iki hesapla otomatik kabul, telefon ayar ekranları ve TV bağlantısı var.
8. Windows istemcisini Android istemcilerinden sonra değerlendir. Aile hesabını, katalogları ve eşitlemeyi paylaş. İzleme geçmişine ve türe dayalı önerilerden sonra isteğe bağlı ücretsiz yapay zekâ seçeneklerini değerlendir. Kota dolduğunda temel öneriler devam etsin.

## Cihaz testi ve sürüm politikası

- Sunucu ve ortak uygulama akışlarında otomatik testlerin, GitHub CI kontrollerinin ve geliştiricinin doğrudan yaptığı doğrulamaların kapsamını koru.
- Kullanıcı testlerini her değişiklikten sonra istemek yerine, birden fazla geliştirmeyi kapsayan önemli sürümlerde tek bir kabul planında topla. Zorunlu manuel kontrolde önce Android telefonu kullan. Fiziksel Android TV testi yalnızca TV’ye özgü kritik değişikliklerde istenir.
- Big Buck Bunny gibi örnek içeriklerle aynı kullanıcı testini tekrarlama. Örnek içerik doğrulamasını mümkün olduğunca otomatik testlerle yap.
- Manuel olarak doğrulanmamış özellikleri ve açık kalan kontrolleri `PROJECT_STATUS.md` dosyasına yaz. Kritik bir engel yoksa kullanıcı testi sonucunu beklemeden yol haritasındaki sonraki geliştirmeye geç.
- Sunucu, sağlayıcı, katalog, altyazı ve hesap değişikliklerinde mevcut APK ile eklenti bağlantılarını kullan. Küçük değişiklikler için yeniden USB aktarımı, APK kurulumu veya bağlantının kumandayla tekrar girilmesi istenmez.

Video yalnızca yetkili kaynaktan cihaza gider. Torrent, P2P, video proxy’si ve erişim koruması aşma kapsam dışı. Ücretsiz Cloudflare ve Supabase planları korunur. API ve imzalama sırları GitHub’a konmaz. Sağlayıcının kaynak kodu lisansı, entegrasyon izni ve içerik hakkı ayrı belgelenir. Uzaktan sağlayıcı dağıtımında sürüm ve bütünlük doğrulanır. Çalışan altyazı, aile hesabı ve RLS davranışı her aşamada korunur.
