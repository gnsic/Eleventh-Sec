# Eleventh-Sec

Android için kare hassasiyetinde, çok katmanlı video düzenleyici. Sade, hızlı, reklamsız; internet izni istemez.

- **Boş başlayan projeler:** 1920×1080, 1080×1920, 3840×2160, 2160×3840, 1080×1080, 1280×720 ya da özel boyut; 24, 30 veya 60 fps.
- **Sınırsız katman:** video, görsel, metin ve ses; her katman ayrı ayrı taşınır, gizlenir, susturulur, kilitlenir.
- **Kare hassasiyeti:** oynatma kafası, kesmeler ve klip uçları yalnızca tam karelere oturur. Kesmek görüntüyü değiştirmez.
- **Düzenleme:** böl, kırp, taşı, çoğalt, sil, boşluğu kapatarak sil, sesi ayır, geri al / yinele, mıknatıslanma.
- **Anahtar kareler:** konum, ölçek, döndürme, opaklık ve ses düzeyi.
- **Hız:** %25–%400, sesin perdesi korunur.
- **32 hazır geçiş**, ayrıca görüntü ve ses için baştan / sondan solma.
- **Dışa aktarma:** MP4 (H.264 ya da cihaz destekliyorsa H.265, AAC). Arka planda sürer, galeriye kaydeder.

Android 10 ve üzeri gerekir. Arayüz telefonun diline göre Türkçe ya da İngilizcedir.

## Derleme

JDK 21 ve Android SDK 36 gerekir.

```sh
./gradlew :app:assembleRelease     # app/build/outputs/apk/release/app-release.apk
```

Derlenen APK, güncellemeler üst üste kurulabilsin diye depodaki ortak geliştirme anahtarıyla
(`app/dev.keystore`) imzalanır. Anahtar herkese açık olduğundan bu yalnızca kişisel kurulum içindir.

0.1.0'dan sonraki sürümleri CI, yayımlamadan önce özel anahtarla yeniden imzalar. `app/signing-lineage`
imzanın eski anahtardan yenisine devredildiğini kanıtlar; 0.1.0 bu sayede silinmeden güncellenir. Bu belge
gizli değildir. Özel anahtar ve parolası yalnızca GitHub Secrets'ta (`RELEASE_KEYSTORE`, `RELEASE_PASSWORD`)
ve sahibinin yedeklerinde durur; kaybolursa kurulu uygulamalar bir daha güncellenemez. İmzalayan iş `release`
ortamında koşar: gizli değerler yalnızca o ortamda durur, ortam da yalnızca `main` dalına açılırsa başka
hiçbir dal anahtara ulaşamaz. Yeni anahtarla imzalı bir sürüm kurulduktan sonra üstüne yerelde derlenen
APK kurulamaz.

## Yeni sürüm

`app/build.gradle.kts` içinde `versionName` ve `versionCode` artırılır, `docs/releases/<sürüm>.md` yayın notu
yazılır. Değişiklik ana dala girip bütün testlerden geçince CI, APK'yı [Releases](https://github.com/gnsic/Eleventh-Sec/releases)
sayfasında yayımlar. Sürüm artmadıysa yeni yayın açılmaz.

## Testler

```sh
./gradlew :core:test                                      # model, düzenleme, planlama, ses (saniyeler sürer)
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
python3 tools/device-tests.py                             # bağlı telefonda ya da emülatörde
./gradlew :app:assembleRelease && python3 tools/release-smoke.py  # küçültülmüş APK; yalnızca `adb root` veren emülatörde
python3 tools/testmedia/verify.py build/device-tests/files  # dışa aktarılanları ffprobe ile denetler
node tools/shaders/check.cjs                              # 32 geçişi Chromium'da (WebGL2) denetler; Playwright gerekir
```

Cihaz testleri uygulamanın ayrı kimlikli sürümünde (`com.gnsic.eleventhsec.debug`) koşar, asıl
uygulamadaki projelere dokunmaz. Test videolarının her karesi kendi numarasını taşır; dışa aktarılan her
karenin düzenlemede istenen kare olduğu bu numaradan okunur.

## Yapı

- `core/`: saf Kotlin, Android bağımlılığı yok. Proje modeli (`model`), düzenleme işlemleri (`edit`), hangi
  karede ne çizileceği (`plan`), ses işleme (`audio`), oynatma saati (`play`), çizelge matematiği (`ui`), kayıt (`io`).
- `app/`: Android tarafı. Çözücüler (`media`), OpenGL ES 3.0 birleştirici ve geçişler (`gl`), önizleme
  (`player`), dışa aktarma (`export`), ekranlar (`ui`). Compose ve AndroidX kullanılmaz.

Konumlar modelde yalnızca tam sayı kare numarası olarak durur, saniye ya da kesirli değer tutulmaz; önizleme
ile dışa aktarma aynı planı çizer. Ayrıntılar ve gerekçeler: [tasarım belgesi](docs/superpowers/specs/2026-12-22-video-editor-design.md).

## Sınırlar

- Aynı anda *görünen* yüksek çözünürlüklü video sayısını telefonun çözücüsü belirler. Önizleme gerekirse kare
  atlar, dışa aktarma atlamaz. Zaman koduna uzun basınca çizim süresi, atlanan kare ve çözücü sayısı görünür.
- Medya kopyalanmaz, yerinden okunur. Dosya silinir ya da taşınırsa klip "Medya bulunamadı" olur ve yeniden bağlanabilir.
- Android 10'da dışa aktarılan dosya 4 GB'ı geçemez.
- Renk ayarı, HDR çıktı, özel yazı tipi ve düşük çözünürlüklü vekil dosyalar yoktur.
