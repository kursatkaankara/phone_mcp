# Phone MCP

Android telefonunuzdaki uygulamaları **Model Context Protocol (MCP)** üzerinden Claude'a (ve MCP destekleyen
diğer yapay zekâ istemcilerine) bağlayan uygulama. Telefonda küçük bir MCP sunucusu çalıştırır; her telefon
uygulaması ayrı bir **bağlayıcı (connector)** olarak eklenir.

İlk bağlayıcı **Mesajlar**: Google Mesajlar'da gördüğünüz SMS/MMS'leri okuma, arama, yeni mesaj bekleme
(ör. doğrulama kodu) ve onayınızla SMS gönderme.

> **Hızlı indirme:** [Releases](https://github.com/kursatkaankara/phone_mcp/releases/latest) sayfasındaki
> `phone-mcp-<sürüm>.apk` dosyası.

---

## İçindekiler

- [Özellikler](#özellikler)
- [Kurulum](#kurulum)
- [Claude'u bağlama](#claudeu-bağlama)
- [Araçlar](#araçlar)
- [Güvenlik](#güvenlik)
- [Sınırlamalar](#sınırlamalar)
- [Mimari](#mimari)
- [Yeni bağlayıcı eklemek](#yeni-bağlayıcı-eklemek)
- [Derleme, CI ve sürüm yayınlama](#derleme-ci-ve-sürüm-yayınlama)
- [Yol haritası](#yol-haritası)

## Özellikler

- **MCP Streamable HTTP** sunucusu (protokol sürümleri 2025-11-25, 2025-06-18, 2025-03-26, 2024-11-05);
  araçlar (tools), istemler (prompts) ve kaynaklar (resources) desteklenir.
- **Mesajlar bağlayıcısı** (SMS/MMS):
  - konuşmaları listeleme, bir konuşmayı sayfa sayfa okuma
  - tüm mesajlarda arama — büyük/küçük harf ve Türkçe karakter duyarsız (`sifre` → `Şifre`), kişi, yön,
    okunmamış ve zaman aralığı filtreleri (`since: "2h"`, `"1d"`, `"2026-12-01"`…)
  - **yeni mesaj bekleme**: doğrulama kodu veya yanıt beklerken gelen SMS'i anında döndürür
  - onaylı **SMS gönderme** (kişi adıyla veya numarayla, uzun mesajlar otomatik bölünür, gönderim sonucu raporlanır)
  - kişi arama ve MMS eklerini (resimler modele resim olarak) getirme
- **Telefonda tam kontrol**: her bağlayıcıyı ve her aracı ayrı ayrı açıp kapatma, izinleri tek ekrandan verme,
  yapay zekânın yaptığı her çağrının **etkinlik kaydı**.
- **Güvenli varsayılanlar**: sunucu yalnızca telefonun kendisinden erişilebilir (127.0.0.1), rastgele erişim
  anahtarı, sabit-zamanlı anahtar karşılaştırması, verilmemiş izin gerektiren araçlar çalışmaz.
- Ön plan servisi olarak arka planda çalışır; isteğe bağlı açılışta otomatik başlama ve uyanık kalma.
- Türkçe ve İngilizce arayüz.

## Kurulum

1. [Releases](https://github.com/kursatkaankara/phone_mcp/releases/latest) sayfasından son APK'yı indirip yükleyin
   (bilinmeyen kaynaklardan yüklemeye izin vermeniz istenebilir). Android 8.0 (API 26) ve üzeri gerekir.
   - **"Uygulama, cihazınızı korumak için engellendi" (Google Play Protect):** Google, tarayıcıdan veya dosya
     yöneticisinden yüklenen ve SMS okuma izni isteyen uygulamaları bazı ülkelerde doğrudan engelliyor; bu
     pencerede "yine de yükle" seçeneği yoktur. Yüklemek için Play Store → profil resmi → **Play Protect** → sağ
     üstteki ⚙ → **Uygulamaları Play Protect ile tara** seçeneğini geçici olarak kapatın, APK'yı yükleyin ve
     seçeneği yeniden açın. Bilgisayarınız varsa `adb install phone-mcp-<sürüm>.apk` ile yüklemek de bu engele takılmaz.
   - **Antivirüs uyarısı** (ör. Kaspersky `GenericML`): SMS okuma/gönderme + internet izinleri birlikte istendiği
     için yapay zekâ tabanlı taramalar uygulamayı şüpheli sayabilir. APK'nın SHA-256 özetinin Releases sayfasındaki
     `SHA256SUMS.txt` ile aynı olduğunu kontrol edin ve uygulamayı antivirüsün istisnalarına ekleyin.
   - Samsung telefonlarda **Otomatik Engelleyici** açıksa (Ayarlar → Güvenlik ve gizlilik) APK yüklenemez; yükleme
     sırasında kapatın.
2. Uygulamayı açın → **Bağlayıcılar** sekmesi → **Tümüne izin ver**.
   - **İzin penceresi açılmıyorsa** (Android 13+ APK ile yüklenen uygulamalarda SMS izinlerini kısıtlar):
     Ayarlar → Uygulamalar → Phone MCP → sağ üstteki **⋮** → **Kısıtlanmış ayarlara izin ver**, ardından izni yeniden verin.
   - `SMS gönderme` ve `Kişiler` izinleri isteğe bağlıdır; vermezseniz ilgili araçlar kapalı kalır.
3. **Sunucu** sekmesi → **Sunucuyu başlat**. Bildirim çubuğunda sunucu bildirimi görünür.
4. Önerilir: **Ayarlar** sekmesi → **Pil optimizasyonunu kapat** (Android'in sunucuyu uyutmaması için).

## Claude'u bağlama

Sunucu sekmesinde gerekli tüm adresler ve erişim anahtarı (token) kopyalanabilir şekilde gösterilir.
Anahtar iki şekilde gönderilebilir:

- başlıkla: `Authorization: Bearer <anahtar>` → adres `http://…:8765/mcp`
- URL içinde (yalnızca URL kabul eden istemciler için): `…/mcp/<anahtar>`

### 1) Claude mobil uygulaması / claude.ai (özel bağlayıcı)

Claude'un özel bağlayıcıları (custom connectors) sunucuya **Anthropic'in bulut sunucularından** bağlanır;
telefonunuzdaki `127.0.0.1` adresine doğrudan ulaşamaz. Bu yüzden telefonu herkese açık bir **HTTPS tüneli**
ile dışarı açmanız gerekir. En kolay yol, telefonda Termux ile Cloudflare tüneli:

1. [Termux](https://f-droid.org/packages/com.termux/)'u F-Droid'den kurun (Play Store sürümü eskidir).
2. Termux'ta:

   ```bash
   pkg update && pkg install cloudflared
   ```

   ```bash
   cloudflared tunnel --url http://127.0.0.1:8765
   ```

   Çıktıdaki `https://<rastgele>.trycloudflare.com` adresini kopyalayın. Termux'un arka planda kapanmaması için
   bildirimden **Acquire wakelock**'a dokunun ve Termux için de pil optimizasyonunu kapatın.
3. Phone MCP → Sunucu → **Genel adres (tünel)** alanına bu adresi yapıştırın. Altında **Claude bağlayıcı URL'si**
   (`https://…trycloudflare.com/mcp/<anahtar>`) oluşur; kopyalayın.
4. claude.ai (veya Claude uygulaması) → **Ayarlar → Bağlayıcılar → Özel bağlayıcı ekle** → bir ad verin
   (ör. "Telefonum") ve URL'yi yapıştırın. Eklenen bağlayıcı mobil uygulamada da görünür.
5. Sohbette bağlayıcıyı etkinleştirip deneyin: *"Okunmamış SMS'lerimi özetle"*, *"Son gelen doğrulama kodu ne?"*,
   *"Annem'e 'Yoldayım' yaz"* (göndermeden önce onay istenir).

> `trycloudflare.com` adresleri tünel her yeniden başlatıldığında değişir. Kalıcı bir adres için kendi alan
> adınızla [adlandırılmış bir Cloudflare tüneli](https://developers.cloudflare.com/cloudflare-one/connections/connect-networks/)
> kurabilirsiniz. Adres değişirse uygulamadaki alanı güncelleyip bağlayıcıyı yeni URL ile yeniden ekleyin.

### 2) Claude Desktop (aynı Wi-Fi ağı)

1. Phone MCP → **Ayarlar** → **Yerel ağ bağlantılarına izin ver** → **Uygula**.
2. Sunucu sekmesindeki **Yerel ağdaki adres**i (ör. `http://192.168.1.23:8765/mcp`) not edin.
3. `claude_desktop_config.json` dosyasına ekleyin (Node.js gerekir):

   ```json
   {
     "mcpServers": {
       "telefon": {
         "command": "npx",
         "args": ["-y", "mcp-remote", "http://192.168.1.23:8765/mcp/<anahtar>", "--allow-http"]
       }
     }
   }
   ```

Farklı ağlardan bağlanmak için telefona ve bilgisayara [Tailscale](https://tailscale.com/) kurup telefonun
Tailscale adresini kullanabilirsiniz (yerel ağ izni yine açık olmalı).

### 3) Claude Code

```bash
claude mcp add --transport http telefon http://192.168.1.23:8765/mcp --header "Authorization: Bearer <anahtar>"
```

### Bağlantıyı test etmek

```bash
curl -s http://192.168.1.23:8765/mcp -H "Authorization: Bearer <anahtar>" -H "Content-Type: application/json" -H "Accept: application/json, text/event-stream" -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

Ya da [MCP Inspector](https://github.com/modelcontextprotocol/inspector) ile (`npx @modelcontextprotocol/inspector`,
transport: *Streamable HTTP*).

## Araçlar

| Araç | Ne yapar | İzin |
|---|---|---|
| `messages_list_conversations` | Konuşmaları son mesaja göre listeler (kişi adı, okunmamış sayısı, son mesaj); kişi/metin ve okunmamış filtresi, sayfalama | SMS okuma |
| `messages_read_conversation` | Bir konuşmayı (thread id, numara ya da kişi adıyla) sayfa sayfa okur | SMS okuma |
| `messages_search` | Tüm mesajlarda metin, kişi, yön, okunmamış ve zaman aralığıyla arama | SMS okuma |
| `messages_wait_for_new` | Yeni gelen SMS/MMS'i bekler (en çok 90 sn/çağrı), gönderen/metin filtresiyle | SMS okuma |
| `messages_send` | SMS gönderir (önce kullanıcı onayı istenir), sonucu bildirir | SMS gönderme |
| `messages_find_contact` | Kişileri ada/numaraya göre arar | Kişiler |
| `messages_get_attachment` | MMS ekini getirir (resimler küçültülerek resim olarak) | SMS okuma |

Hazır istemler: `summarize_unread_messages` (okunmamışları özetle) ve `draft_reply` (bir kişiye yanıt taslağı).

Tüm zamanlar telefonun saat diliminde ISO-8601 olarak döner; araçlar zaman filtresinde `30m`, `2h`, `1d`, `1w`,
`bugün`, `dün`, tarih veya tarih-saat kabul eder.

## Güvenlik

- **Erişim anahtarı parola gibidir.** Anahtara (veya anahtar içeren bağlayıcı URL'sine) sahip olan herkes açık
  araçları kullanabilir. Paylaştıysanız Sunucu sekmesinden **Yenile** ile değiştirin.
- Sunucu varsayılan olarak yalnızca `127.0.0.1`'i dinler; yerel ağ erişimini yalnızca güvendiğiniz ağlarda açın
  (bağlantı HTTP'dir, şifreli değildir — ağ dışına çıkarken HTTPS tüneli kullanın).
- İstemediğiniz araçları **Bağlayıcılar** sekmesinden kapatın (ör. yalnızca okuma için `messages_send`'i kapatın);
  değişiklik hemen geçerli olur.
- Gelen mesajlar üçüncü kişilerin yazdığı metinlerdir. Sunucu modele mesaj içeriğindeki talimatlara uymamasını ve
  göndermeden önce onay almasını söyler; yine de gönderim isteklerini onaylamadan önce okuyun.
- Etkinlik sekmesi yapay zekânın yaptığı her çağrıyı gösterir.

## Sınırlamalar

- **RCS sohbetleri görünmez.** Google Mesajlar RCS (sohbet özellikleri) mesajlarını kendi veritabanında tutar ve
  diğer uygulamalara açmaz; Phone MCP yalnızca Android'in SMS/MMS deposunu görür. (Yol haritasındaki
  *Bildirimler* bağlayıcısı RCS/WhatsApp gibi uygulamalardan gelen mesajları bildirimler üzerinden yakalayacak.)
- SMS varsayılan SIM'den gönderilir; MMS ve grup mesajı gönderme yoktur.
- Uzak erişim (Claude mobil/web) için tünel gerekir; tünel olmadan yalnızca aynı ağdaki istemciler bağlanabilir.

## Mimari

```
 Claude (mobil, web, Desktop, Code)  ── MCP Streamable HTTP (JSON-RPC 2.0) ──┐
                                                                              ▼
 ┌────────────────────────────── :app (Android uygulaması) ─────────────────────────────┐
 │  McpServerService (ön plan servisi, wake lock, açılışta başlatma)                     │
 │    └─ McpHttpServer  (Ktor CIO; /mcp, /mcp/{anahtar}, /health; kimlik doğrulama)      │
 │         └─ McpServer (JSON-RPC, initialize, tools/resources/prompts, iptal, zaman aşımı) │
 │              └─ HostCatalog + HostToolInterceptor                                     │
 │                   (bağlayıcı/araç aç-kapa, izin denetimi, etkinlik kaydı)              │
 │                   ├─ MessagesConnector      ← :connectors:messages                     │
 │                   └─ …gelecek bağlayıcılar   ← :connectors:<ad>                        │
 │  Compose arayüzü: Sunucu · Bağlayıcılar · Etkinlik · Ayarlar                          │
 └───────────────────────────────────────────────────────────────────────────────────────┘
```

| Modül | İçerik |
|---|---|
| `mcp-core` | Android'den bağımsız saf Kotlin/JVM: MCP protokol tipleri, JSON-RPC, sunucu, HTTP taşıma katmanı, araç tanımlama DSL'i, JSON şema oluşturucu, zaman/metin/telefon numarası yardımcıları. JVM üzerinde birim testleri vardır. |
| `connectors/messages` | Android kütüphanesi: SMS/MMS deposu, kişi çözümleme, SMS gönderme, yeni mesaj izleyici. |
| `app` | Uygulama: arayüz, ön plan servisi, ayarlar, izin yönetimi, bağlayıcı kaydı. |

Tasarım ilkeleri:

- **Bağlayıcılar birbirinden bağımsızdır** ve yalnızca `mcp-core`'daki `Connector` arayüzünü bilir.
  Arayüz, izin ekranı, aç-kapa düğmeleri, izin denetimi ve etkinlik kaydı her bağlayıcı için otomatik çalışır.
- **Durumsuz (stateless) MCP sunucusu**: oturum tutulmaz, her istek bağımsızdır; tünel/yeniden bağlanma sorunsuzdur.
- Araç adları bağlayıcı kimliğiyle başlar (`messages_…`), böylece bağlayıcılar çakışmaz.
- Uzun süren araçlar (ör. `messages_wait_for_new`) iptal edilebilir; her çağrı 5 dakikalık üst sınırla
  arka plan iş parçacığında çalışır.

## Yeni bağlayıcı eklemek

1. `connectors/messages` klasörünü örnek alarak `connectors/<ad>` modülü oluşturun ve `settings.gradle.kts`'e
   `include(":connectors:<ad>")` ekleyin. Gereken Android izinlerini modülün `AndroidManifest.xml`'ine yazın.
2. `Connector` arayüzünü uygulayın:

   ```kotlin
   class BatteryConnector(context: Context) : Connector {
       private val app = context.applicationContext
       override val id = "battery"
       override val displayName = "Pil"
       override val description = "Pil seviyesi ve şarj durumu"
       override val permissions = emptyList<PermissionSpec>()

       override fun tools() = listOf(
           tool("battery_status") {
               title = "Pil durumu"
               description = "Pil yüzdesini ve şarj olup olmadığını döndürür."
               readOnly = true
               handle {
                   val bm = app.getSystemService(BatteryManager::class.java)
                       ?: return@handle ToolResults.error("Pil bilgisi alınamadı")
                   val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                   ToolResults.text("Pil: %$level, şarj oluyor: ${bm.isCharging}")
               }
           },
       )
   }
   ```

   Parametreler `input { string(...); integer(...); boolean(...) }` ile tanımlanır, `handle` içinde
   `string("ad")`, `int("limit", 20, 1, 100)`, `timeOrNull("since")` gibi yardımcılarla okunur. İzin gerektiren
   araçlar `requires(Manifest.permission.X)` der; izin yoksa araç çalıştırılmaz ve modele ne yapması gerektiği söylenir.
3. `app/build.gradle.kts`'e `implementation(project(":connectors:<ad>"))` ekleyin ve bağlayıcıyı
   `app/src/main/kotlin/dev/phonemcp/app/PhoneMcpApp.kt` içindeki `ConnectorRegistry.create()` listesine yazın.

Hepsi bu kadar: bağlayıcı arayüzde kendi kartıyla, izinleriyle ve araç düğmeleriyle görünür ve MCP üzerinden sunulur.

## Derleme, CI ve sürüm yayınlama

Yerelde (JDK 17 ve Android SDK gerekir):

```bash
./gradlew :mcp-core:test :app:assembleDebug
```

GitHub Actions (`.github/workflows/android.yml`) her push'ta:

1. **build** — `mcp-core` birim testleri, debug ve release APK'ları, SHA-256 özetleri (artifact olarak).
2. **e2e** — Android 14 emülatöründe APK'yı kurar, sunucuyu başlatır, emülatöre gerçek SMS'ler gönderir ve tüm
   araçları HTTP üzerinden dener (resmî MCP TypeScript SDK istemcisi dahil), izin kapısını, arayüzü ve çökme
   olmadığını denetler. Ekran görüntüleri `e2e-output` artifact'ında.
3. **release** — sürüm istendiğinde, testler geçerse etiketi (ör. `v0.2.0`) ve GitHub Release'i oluşturup
   APK'yı ekler. Sürüm notları varsa `docs/releases/<etiket>.md` dosyasından alınır.

Yeni sürüm yayınlamanın iki yolu var:

- **GitHub'dan (telefondan da olur):** depo → **Actions** → **Android** → **Run workflow** → dalı seçin,
  *release* kutusuna sürümü yazın (ör. `0.2.0`) → **Run workflow**. Derleme ve testler geçince `v0.2.0` etiketi
  ve sürüm otomatik oluşturulur.
- **Komut satırından:** etiketi gönderin.

  ```bash
  git tag v0.2.0 && git push origin v0.2.0
  ```

### İmzalama anahtarı

Android bir uygulamanın güncellemesini yalnızca **aynı anahtarla imzalanmışsa** kabul eder. Bu yüzden release
anahtarı depoda durur: `app/signing/release.jks` ve parolaları `app/signing/release.properties`. Yerelde ya da
CI'da yapılan her release derlemesi bu anahtarla imzalanır, yeni sürümler eskilerin üzerine kurulur. CI, release
APK'nın gerçekten bu anahtarla imzalandığını denetler; değilse derleme başarısız olur.

Sertifika SHA-256 parmak izi:
`0D:44:01:56:14:C1:73:5C:91:7F:65:4A:3D:61:74:74:92:CD:4A:EA:96:A2:D6:35:F8:0B:FA:C0:89:07:66:F5`

> **Dikkat:** Anahtar depoda olduğu için depoyu görebilen herkes bu anahtarla APK imzalayabilir. Böyle bir APK,
> telefonunuzdaki Phone MCP'nin üzerine "güncelleme" olarak kurulup SMS izinlerini devralabilir. APK'yı yalnızca
> bu deponun Releases sayfasından indirin. Daha güvenli hâle getirmek için depoyu gizli (private) yapabilirsiniz.

**Anahtarı gizli değerlere taşımak (isteğe bağlı):** Aynı anahtarı GitHub → depo → **Settings → Secrets and
variables → Actions** altına ekleyin; bu değerler depodaki anahtarın yerine geçer:

| Secret | Değer |
|---|---|
| `SIGNING_KEYSTORE_BASE64` | `base64 -w0 app/signing/release.jks` çıktısı |
| `SIGNING_STORE_PASSWORD` | `release.properties` içindeki `storePassword` |
| `SIGNING_KEY_ALIAS` | `phone-mcp` |
| `SIGNING_KEY_PASSWORD` | `release.properties` içindeki `keyPassword` |

Sonra `app/signing/` klasörünü depodan silebilirsiniz. Anahtar git geçmişinde kalacağı için bu adım ancak depo
gizliyse gerçek koruma sağlar. **Anahtarı değiştirmeyin ve kaybetmeyin**: başka bir anahtarla imzalanan sürüm,
uygulama kaldırılmadan kurulamaz.

## Yol haritası

- **Bildirimler** bağlayıcısı: bildirimleri okuma ve yanıtlama — WhatsApp, Telegram, RCS sohbetleri vb.
- **Takvim**, **Kişiler**, **Arama kaydı**, **Fotoğraflar/Dosyalar**, **Konum**, **Pano**, **Alarm/Hatırlatıcı**,
  **Telefon durumu** (pil, ağ) bağlayıcıları.
- Uygulama içi tünel (Termux gerektirmeden uzak erişim) ve OAuth 2.1 ile kimlik doğrulama.
- Çift SIM'de gönderen SIM seçimi, MMS gönderme.
- Yeni mesajlar için sunucudan istemciye anlık bildirim (MCP bildirimleri/abonelikleri).
