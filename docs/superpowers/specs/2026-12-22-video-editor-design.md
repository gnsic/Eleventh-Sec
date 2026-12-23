# Eleventh Sec: Android için kare hassasiyetinde, çok katmanlı video düzenleyici

## Bağlam

Depo boş (yalnızca LICENSE ve README), yani uygulama sıfırdan yazılacak.

**İstediğin:** sade, süssüz, performans odaklı bir Android video düzenleyici. Yeni projede çözünürlük ve FPS seçilir, proje tamamen boş başlar. Sınırsız sayıda bağımsız video, görsel, metin ve ses katmanı eklenebilir. Oynatma kafası, kesmeler ve klip uçları yalnızca tam karelere oturur.

**Sorularıma verdiğin yanıtlar:** anahtar kareler, hız değiştirme, geçiş ve solma, ayrıca **daha çok hazır geçiş efekti**. Oynatma kafası ortada sabit, çizelge kayar. Android 10 ve üzeri. Renk ayarını seçmedin, kapsam dışı.

**Benim okumam (yanlışsa düzelt):** Bunu kendi videoların için istiyorsun. Ağır ve reklamlı mobil düzenleyicilerin yerine, kesmenin gördüğün kareye düştüğüne güvenebileceğin hızlı bir araç arıyorsun.

## Kullanıcı ne görecek

**1. Proje listesi → Yeni proje.** Çözünürlük: 1920×1080, 1080×1920, 3840×2160, 2160×3840, 1080×1080, 1280×720 veya özel. FPS: 24 / 30 / 60. Oluşturunca hiç katmanı olmayan boş düzenleyici açılır.

**2. Düzenleyici** (dikey; yatayda ve tablette önizleme ile ayar paneli yan yana):

```
 ‹ Proje 1  1920×1080·30     ↶ ↷  Dışa aktar
┌───────────────────────────────────────────┐
│                 ÖNİZLEME                  │  dokun: seç · sürükle: taşı
└───────────────────────────────────────────┘  iki parmak: ölçekle/döndür
 00:00:03:12     |<  <  ▶  >  >|   00:00:10:00
────┬──────────────────┬──────────────────────
    │  3:08   3:10     ▼     3:14    3:16
 T o│       [ Başlık   ┃     ]
 G o│              [   ┃ logo.png ]
 V o│ [ kamera1        ┃ ]◇[ kamera2       ]     ◇ = geçiş
 S o│ [ ~~~müzik~~~~~~~┃~~~~~~~~~~~~~~~~~~ ]
 +  │                  ┃
────┴──────────────────┴──────────────────────
 Böl  Baştan kırp  Sondan kırp  Hız  Dönüşüm  Ses  Solma  Sil
```

**3. Katmanlar.** Eklenen her medya varsayılan olarak kendi katmanına gelir. Katman eklenir, silinir, sırası değişir, gizlenir/susturulur, kilitlenir. Görüntü katmanları istenirse video, görsel ve metni birlikte tutar (fotoğraftan videoya geçiş yapılabilsin diye). Ses katmanları yalnızca ses alır.

**4. Düzenleme.** Böl, baştan/sondan kırp (düğmeyle veya tutamaçla), basılı tutup taşı (katmanlar arası dahil), çoğalt, sil, boşluğu kapatarak sil, videodan sesi ayır, geri al/yinele. Sürüklerken klip uçlarına ve kafaya mıknatıslanır.
- **Dönüşüm:** konum, ölçek, döndürme, opaklık; sayısal giriş var.
- **Anahtar kareler:** dönüşüm değerleri ve ses düzeyi için; doğrusal / yumuşak / sabit geçişli.
- **Hız:** %25–%400, sesin perdesi korunur.
- **Metin:** yazı tipi ailesi, boyut, renk, kalın/italik, hizalama, dış çizgi, arka plan.

**5. Geçişler: 32 hazır efekt.** İki bitişik klibin arasındaki ◇ işaretine dokunup seçilir, süre kare cinsinden ayarlanır.

| Grup | Efektler |
|---|---|
| Temel (3) | Çapraz geçiş, siyah üzerinden, beyaz üzerinden |
| Kaydır (4) / İt (4) | Sol, sağ, yukarı, aşağı |
| Sil (5) | Dört yön ve çapraz |
| Şekil (6) | Daire aç, daire kapa, saat, jaluzi, kapı, dama |
| Hareket (5) | Yakınlaş, uzaklaş, döndür, kamçı sola, kamçı sağa |
| Efekt (5) | Bulanık, piksel, parazit, parlama, dalga |

**6. Dışa aktarma.** MP4, H.264 veya cihaz destekliyorsa H.265, AAC ses; projenin çözünürlüğü ve FPS'iyle. Kalite: düşük/orta/yüksek. Uygulama arka plandayken sürer, iptal edilebilir, sonuç galeriye kaydedilir.

## Kare hassasiyeti nasıl garanti ediliyor

- Çizelgedeki **her konum tam sayı kare numarasıdır** (kafa, klip başı/sonu, kesme, geçiş, solma, anahtar kare). Modelde saniye veya kesirli değer tutulmaz, bu yüzden alt kare konumu ifade bile edilemez.
- Klibin kaynaktaki başlangıcı 1/100 kare biriminde tam sayı, hız tam sayı yüzdedir. Bölünce sağ parçanın başlangıcı `sourceIn + k × speedPct` olur; hiçbir hızda yuvarlama yoktur.
- Kare → zaman dönüşümü yalnızca çözücü/kodlayıcı sınırında, her seferinde kare numarasından hesaplanır. Toplanarak birikmez.
- Ses 48 kHz işlenir: 24/30/60 FPS'de kare başına tam 2000/1600/800 örnek düşer, ses kesmeleri de tam karededir.
- FPS'i projeden farklı kaynaklarda (29,97, değişken hızlı telefon videosu, 60→30) gösterilecek kare, dosyadaki gerçek zaman damgalarından, titremeye dayanıklı toleransla seçilir.
- Kaydırma hareketi kareye yuvarlanır, çizim ofseti `kare × piksel/kare` olur. Kafa iki kare arasında hiç görünmez.
- Önizleme ve dışa aktarma aynı `FramePlanner` çıktısını çizer; gördüğün kare, çıkan karedir.

## Teknik yaklaşım

**Kotlin, kendi motoru:** MediaCodec donanım çözücü → GPU dokusu → OpenGL ES 3.0 birleştirici → ekran ya da donanım kodlayıcı. Pikseller CPU'ya inmez. Hazır kütüphane kullanmıyorum: Media3'ün düzenleme önizleyicisi (`CompositionPlayer`) resmî belgesinde hâlâ "erken önizleme / deneysel"; FFmpeg ise CPU'da çalıştığı için yavaş ve uygulamayı büyütüyor.

**Arayüz doğrudan Android View + Canvas.** Compose ve AndroidX yok; hızlı açılış, küçük APK (hedef 3 MB altı). İnternet izni istenmez.

**Performans kararları**
- Çözücü havuzu: sıradaki klip kesmeden önce hazırlanır; aynı kaynağın bitişik parçaları tek çözücüyle kesintisiz sürer. Donanım çözücü yetmezse yazılım çözücüye düşülür.
- Gezinme: son istek kazanır; ileri adımda çözmeye devam edilir, geri adımda yakın kareler GPU önbelleğinden gelir.
- Oynatma: ses ana saattir. Yetişmeyen görüntü karesi atlanır, ses-görüntü kayması olmaz. Durunca her zaman tam doğru kare gösterilir.
- Önizleme ekran boyutunda, dışa aktarma proje çözünürlüğünde çizilir. Duraklatılmışken GPU çalışmaz.
- Küçük resim ve dalga formu arka planda üretilir, diske önbelleklenir, oynatma sırasında durur.
- Çizelge yalnızca görünen klipleri çizer, çizim sırasında bellek ayırmaz.

**Araçlar:** AGP 9.5.3, Gradle 9.6+, Kotlin 2.5, JDK 21; `minSdk 29`, `target/compileSdk 36`; JSON için kotlinx.serialization.

## Dosya yapısı

`core/`: saf Kotlin, Android bağımlılığı yok, saniyeler içinde test edilir
- `time/FrameRate.kt`: kare ↔ µs/ns/ses örneği, saat:dakika:saniye:kare zaman kodu
- `model/Project.kt`: değişmez model: `Project(width, height, fps, layers)`, `Layer(kind, hidden, muted, locked, clips)`, `Clip(start, duration, sourceIn, speedPct, content, transform, volume, fadeIn, fadeOut, keyframes, transitionIn)`
- `edit/TimelineEditor.kt`: tüm düzenleme işlemleri saf fonksiyon + tek normalizasyon adımı (sıralı, çakışmasız, geçişler geçerli); `edit/History.kt`, `edit/Snapper.kt`
- `plan/FramePlanner.kt`: (proje, kare) → çizim listesi; `plan/SourceSampler.kt`: kare → kaynak zaman damgası
- `audio/Mixer.kt`, `Resampler.kt`, `TimeStretcher.kt`; `io/ProjectJson.kt`

`app/`
- `media/`: `VideoSource.kt` (kareye tam arama), `DecoderPool.kt`, `AudioSource.kt`, `MediaProbe.kt`, `Thumbnails.kt`, `Waveforms.kt`
- `gl/`: `EglCore.kt`, `Compositor.kt`, `Transitions.kt` (32 efekt), `TextRasterizer.kt`, `ImageTextures.kt`
- `player/PreviewEngine.kt`, `player/AudioOutput.kt`; `export/Exporter.kt`, `export/ExportService.kt`
- `ui/ProjectListActivity.kt`, `ui/editor/EditorActivity.kt`, `TimelineView.kt`, `PreviewView.kt`, özellik panelleri
- `res/values` (İngilizce) ve `res/values-tr` (Türkçe)

`.github/workflows/android.yml`: derleme, testler, emülatör testleri, APK

## Uygulama sırası

Her aşama önce testleriyle yazılır, geçince commit'lenir (dal: `claude/gracious-allen-thml2w`).

1. Bu belge `docs/superpowers/specs/2026-12-22-video-editor-design.md` olarak depoya; Android SDK kurulumu, Gradle iskeleti, CI.
2. `core`: zaman, model, düzenleme işlemleri, geri al, JSON.
3. `core`: FramePlanner, SourceSampler, anahtar kareler, geçiş zamanlaması.
4. GPU: birleştirici, metin/görsel dokuları, 32 geçiş.
5. Video çözme: kareye tam arama, çözücü havuzu, önbellek.
6. Ses: çözme, yeniden örnekleme, perde koruyan hız, karıştırıcı.
7. Önizleme motoru: gezinme ve oynatma.
8. Arayüz: proje listesi, çizelge, araç çubuğu, paneller.
9. Dışa aktarma ve ön plan hizmeti.
10. Uçtan uca testler, performans turu, taslak PR ve APK.

## Doğrulama

- **`./gradlew :core:test`**
  - Her hızda, her noktada bölme öncesi ve sonrası `FramePlanner` çıktısı kare kare aynı olmalı (kesmek hiçbir şeyi değiştirmez).
  - Binlerce rastgele düzenleme dizisinden sonra çakışma, sıfır süreli klip, kaynak dışına taşma olmamalı; geri al her adımı aynen döndürmeli.
  - Kaynak karesi seçimi 23,976/24/25/29,97/30/50/59,94/60/120 FPS ve değişken hızlı kaynaklarda doğrulanır.
- **Geçişler:** 32 shader yerel Chromium'da (WebGL2, aynı shader dili) çalıştırılır. Başlangıç ilk klibe, bitiş ikinci klibe piksel piksel eşit olmalı; görsel döküm gözle incelenir.
- **Uçtan uca, gerçek Android'de** (GitHub Actions'ta KVM'li emülatör, API 29 ve 35): her karesine numarası ikili desenle işlenmiş test videosu içe aktarılır, bölünür, taşınır, hızlandırılır, geçiş eklenir, dışa aktarılır. Çıkan **her karenin numarası** beklenenle karşılaştırılır; `ffprobe` ile kare sayısı ve sabit kare aralığı bağımsız doğrulanır. Ekran görüntüleri incelenir. CI kullanılamazsa emülatör burada, KVM'siz (yavaş) çalıştırılır.
- **Senin telefonunda:** APK'yı sohbetten gönderirim. Gerçek donanımda hız ve çözücü davranışı bu ortamda ölçülemez. Bunun için zaman koduna uzun basınca kare süresi, atlanan kare ve çözücü sayısını gösteren küçük bir tanı satırı ekliyorum.

## Verdiğim kararlar (itiraz edebilirsin)

- **Geçiş klipleri kaydırmaz.** Kesme noktasında ortalanır, kliplerin kırpılmış payını kullanır. Pay yoksa kenardaki kare sabit tutulur.
- **Yavaşlatma** klibi uzatır; çakışırsa yalnızca aynı katmandaki sonraki klipler gerektiği kadar ileri itilir. Hızlandırma boşluk bırakır.
- **Çözünürlük ve FPS** proje oluşturulduktan sonra değişmez.
- **Medya kopyalanmaz**, yerinden okunur. Dosya silinirse klip "medya bulunamadı" olur ve yeniden bağlanabilir.
- **Ad ve kimlik:** "Eleventh Sec", `com.gnsic.eleventhsec`. Arayüz dili telefona göre Türkçe veya İngilizce.
- **İmza:** Derlenen APK depodaki ortak geliştirme anahtarıyla imzalanır (yalnızca kişisel kurulum). 0.1.0'dan sonraki yayınları CI özel anahtarla yeniden imzalar; `app/signing-lineage` eski anahtardan devri kanıtlar, kurulu sürüm silinmeden güncellenir.

## Sınırlar ve kapsam dışı

- Katman sayısında yazılım sınırı yok. Aynı anda *görünen* 4K video sayısını telefonun çözücüsü belirler: önizleme gerekirse kare atlar, dışa aktarma kare atlamaz.
- İlk sürümde yok: renk ayarı, düşük çözünürlüklü vekil (proxy) dosyalar, HDR çıktı, özel yazı tipi yükleme, kamera/ekran kaydı, şablon, bulut.
