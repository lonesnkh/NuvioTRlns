# Android sürüm kanalı

Telefon paketi `org.nuviotrlns.phone`, TV paketi `org.nuviotrlns.tv`. İki istemci `client/` altındaki aynı doğrulama ve Android kurulum kodunu kullanır. TV kaynak hazırlayıcısı bu dosyaları sabit upstream sürümüne uygular.

## İmza ve ilk geçiş

`protect-signing.ps1`, yerel APK’nın sertifikasını doğrular ve mevcut özel anahtarı yeni parola ile PKCS#12 deposuna aktarır. Anahtar ve sertifika aynı kalır. Parola aynı Windows kullanıcısının DPAPI korumasıyla yerel tutulur. Kaynak depo ve mevcut APK değişmez. İmzalama dosyalarını Git çalışma dizini dışında tutun. Windows kullanıcısı ve makinesi değişirse erişim için ayrıca korumalı bir kurtarma yedeği gerekir.

Her platformun APK anahtarı ayrı. Sürüm bildirimi için üçüncü, şifreli P-256 anahtarı kullanılır. Derlemeye yalnızca Base64 DER SPKI **açık** anahtarı ve kanal adresi girer. İki mevcut APK da yerel sertifikalarıyla eşleşti. Aynı paket ve sertifikayla oluşturulan, sürüm numarası artmış yeni APK kurulu uygulamanın üzerine güncelleme olarak uygulanabilir. Mevcut eski APK’larda bu kanal bulunmadığı için güncelleyiciyi içeren ilk sürüm bir kez Android kurulumu gerektirir. Uygulamayı silmek veya aile bağlantılarını yeniden girmek güncelleme adımı değildir.

## Güvenli yedekleme ve kurtarma

Telefon ve TV’nin mevcut şifreli PKCS#12 depolarını ve bildirimlerin şifreli P-256 özel anahtarını iki ayrı, şifrelenmiş çevrimdışı ortama kopyalayın. Ortamları ayrı güvenli yerlerde saklayın. PKCS#12 ve P-256 parolalarını ayrı bir parola kasasına kaydedin. Windows DPAPI parola dosyaları makine ve kullanıcı profiline bağlı olduğundan tek başına kurtarma yedeği olarak kullanılmaz. Paket kimliklerini, anahtar takma adlarını, APK sertifikalarının SHA-256 özetlerini ve bildirimin DER SPKI açık anahtarını kurtarma notuna ekleyin.

Kaynak depoları değiştirmeden şifreli yedekleri geçici, erişimi sınırlı bir Windows dizinine geri yükleyin. `keytool -list -v` ile sertifikaları kontrol edin ve parolayı istemde girin. Ayrı bir test APK kopyasını geri yüklenen anahtarla imzalayın ve `apksigner verify --print-certs` ile önceki APK’nın sertifika özetine eşit olduğunu doğrulayın. P-256 anahtarı için yerelde imzalanan test bildiriminin kayıtlı açık anahtarla doğrulanmasını kontrol edin. Şifreli yedekler ve parolalar GitHub'a yüklenmez.

## Derleme

Her hedef için `NUVIOTRLNS_UPDATE_PUBLIC_KEY` aynı açık anahtar olmalı. `NUVIOTRLNS_UPDATE_CHANNEL` şu adreslerden birini alır:

- Telefon: `https://github.com/lonesnkh/NuvioTRlns/releases/latest/download/phone.json`
- TV: `https://github.com/lonesnkh/NuvioTRlns/releases/latest/download/tv.json`

İmza değişkenleri [telefon](../android-phone/README.md) ve [TV](../android-tv/README.md) kılavuzlarında. Telefon projesinde `-PphoneVersionCode` ve TV kaynak kopyasında `-PtvVersionCode` ile sürüm numarasını artırın. Mevcut paketlerin imzalarını korumayı test etmek için Android `apksigner verify --print-certs` çıktısındaki sertifika özetlerini karşılaştırın.

## GitHub sürümü

`NUVIOTRLNS_PHONE_CERT_SHA256` ve `NUVIOTRLNS_TV_CERT_SHA256` ortam değişkenleri eski APK’larla uyumlu, beklenen sertifika özetleridir. `NUVIOTRLNS_APKSIGNER_JAR`, `NUVIOTRLNS_AAPT2`, `NUVIOTRLNS_UPDATE_SIGNING_KEY_FILE`, gerekiyorsa `NUVIOTRLNS_UPDATE_SIGNING_KEY_PASSWORD` ve `NUVIOTRLNS_UPDATE_PUBLIC_KEY` yayın hazırlığında kullanılır. Hazırlayıcı APK imzasını, paketini, sürümü ve içeriği doğrudan APK’dan kontrol eder.

`sh
node android-release/prepare-release.mjs android-1 phone-build.apk tv-build.apk local-release-package
gh release create android-1 --repo lonesnkh/NuvioTRlns --target SOURCE_COMMIT --draft --title "NuvioTRlns Android" local-release-package/phone.apk local-release-package/tv.apk local-release-package/phone.json local-release-package/tv.json
`

Taslak açık kanala servis edilmez. Kabul tamamlandığında taslağı yayımlayıp en son sürüm olarak işaretleyin. İmzalı bildirim 30 gün geçerlidir. Kanal aynı APK için açık kalacaksa yayımlayan taraf süre dolmadan yeni imzalı bildirim yüklemelidir. Bildirim yoksa, süresi dolmuşsa veya doğrulama başarısızsa uygulama çalışmaya devam eder.

Uygulama açılışta en fazla altı saatte bir kontrol eder. GitHub başlangıç adresi sabit depo, platform ve dosya adına bağlanır. Yönlendirmeler aynı depodaki etiketli dosya ve GitHub sürüm varlığı alanlarıyla sınırlıdır. Bildirim imzası, APK SHA-256 özeti, paket, artan sürüm ve mevcut uygulama sertifikası doğrulanır. Kurulum Android’in sistem yükleyicisinde kullanıcı onayıyla yapılır.
