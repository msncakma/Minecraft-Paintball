# Paintball operatör teslimi

## Paintball Menüsü pusulası

**Durum: Canlıya kuruldu (3 Aralık 2026, 22:35 +03).** Worker üzerinde MariaDB entegrasyonu dahil 146 Java testi (0 failure/error/skipped) ve 8 Python testi geçti. JAR SHA-256 `3e2392aded9be591aeb406e3f17f83ecee1ff9477e2a7bbd2d66d96c2455ffed`. İlk bağımsız incelemenin aynı bağlantıda geri yükleme, Spawn dışı temizlik ve PDC değer doğrulaması bulguları düzeltildi; tekrar incelemede bu üç koruma doğrulandı. Tekrar incelemenin Spawn allowlist'ten çıkarılınca temizliğin de durması notu bilinçli güvenli davranış olarak korundu: pusula verilemeyen dünyada envanter silinmez. İlk RED denemesi eksik sınıf/metot nedeniyle derleme hatasıydı; davranışsal RED kanıtı diye sunulmaz. İzole Paper aracı sabit worker hostname kontrolünde engellendi; kullanıcı ek izole testi erteleyip doğrudan kurulum ve kendisinin istemci testi yapmasını açıkça onayladı. Tam durmuş sunucu ve DB veri yedeği `/home/worker/workspace/paintball-rollbacks/20261203T223455/` altında, SHA-256 doğrulandı. JAR ve yalnız Paintball configi atomik kuruldu; `menu-compass.enabled: true`, `allowed-worlds: [Spawn]`, `clear-inventory-on-join: true`. Config SHA-256 `45b8adfdb131c19a50fb500cb79d4510c317e17ec66d883e40764a7af36bf438`. 22:35:17 Paper Done, 6 arena/1 lobi/MariaDB/TAB/glow ve `10.10.0.3:19815` doğrulandı; yeni JVM 72486. Yeni açılışta bilinen GrimAC SLF4J mesajları dışında ERROR/SEVERE/Exception yok. İstemci kabulü bekliyor; `/reload` kullanılmadı.

- Varsayılan kapalı. Etkinlik paketi için açıkça `--menu-compass` seçilirse `Spawn` dünyasında pusula ve giriş temizliği etkinleşir. `allowed-worlds` listesine dünya eklemek yalnızca pusulanın kullanım alanını genişletir. Tam adı `Spawn` olan dünyadaki uygun sunucu girişinde envanter, zırh, ikinci el ve imleçteki eşyalar silinir. Bekleyen lobi girişi, kit veya izleyici sahipliği, envanter yedeği ya da aynı bağlantıda devam eden veya tamamlanan bir geri yükleme varsa temizlik atlanır. Sağ tık `/pb menu` ile aynı oyuncu menüsünü açar ve güncel izinleri kullanır.
- İzole Paper istemci kabulünde boş ve dolu envanterle giriş, 5. yuvayı boşaltarak pusula alma, yeniden bağlanma, dünya geçişi, ölüm, kit/izleyici çıkışı ve izin değişimini kontrol edin. Normal pusulayla aynı işlemleri deneyin. İşaretli pusula için Q, F, sayı tuşları, shift-click, sandık, sürükleme ve yaratıcı mod kopyalamayı deneyin. [Worker doğrulaması ve hazırlık](stage7-event-deployment.md)

## Kurulu güncelleme: etkinlik panosu, PvP uyarısı ve bossbar

**Durum (3 Aralık 2026, 17:11 +03):** Son kaynak paketi kontrollü biçimde yalnız etkinlik sunucusuna kuruldu. `/reload` kullanılmadı.

- Worker doğrulaması: Surefire raporlarında 130 Java testi, 0 failure / 0 error / 0 skipped. Bağımsız Codex statik incelemesi `passed: true`, bulgu yok. Aynı JAR beş izole Paper açılış senaryosunu geçti.
- Kurulum öncesi tam sunucu yedeği ve MariaDB yedeği `/home/worker/workspace/paintball-rollbacks/20261203T170826/` altında; `SHA256SUMS` doğrulandı. DB yedeği altı temel tablonun veri dump'ı (`paintball-data-before.sql`) ve V1 şema tanımıdır (`paintball-v1-schema.sql`); DB hesabında `SHOW VIEW` olmadığından view'ları kapsayan tam `mariadb-dump` alınamadı. View'lar türetilmiş; uygulama şeması sürüm 1.
- Geri dönüşte etkinlik sunucusunu temiz durdurup JAR/TAB'ı `event-before.tar` içinden geri al; eski JAR SHA-256 `d456fba4e9b4e2e499f2fd98bb23c30937954f5ab06f830c18367845319e1f02`, eski TAB SHA-256 `4f8181ca3b04809a5be8eba8554e0e61089b47eddf35067f41d4c25780098d87`. Uygulama verisi yeni açılıştan sonra değiştiğinden SQL yedeğini canlı DB üzerine körlemesine geri yükleme.
- Kurulu JAR: `/home/worker/etkinlik/plugins/Minecraft-Paintball-1.3.3.jar`, SHA-256 `db2d2d85d688ae530e21e0231151bfb75fd218b0dab60154f9bea563e6e3625e`.
- Kurulu TAB config: `/home/worker/etkinlik/plugins/TAB/config.yml`, SHA-256 `7d95a0f1efc98ada365dc93604614aea0f0a65935b2a31d82f242ffea411f596`; diğer TAB ayarlarına dokunulmadı.
- 17:11:08 açılışı: TAB v6.1.0, ProtocolLib v5.4.0 ve MinecraftPaintball v1.3.3 etkin; MariaDB backend hazır; 6 arena ve 1 lobi yüklendi; takım glow etkin; Paper `Done` verdi ve `10.10.0.3:19815` dinlemesi açıldı. GrimAC'nin önceden görülen SLF4J(W) mesajları ERROR seviyesine yönleniyor; Paintball/TAB açılış hatası görülmedi.
- Yedek anındaki DB: sürüm 1, 18 legacy satırı, 30 tamamlanmış tur sonucu, 15 event. Sonraki açılıştan sonra sorgu 33 tur sonucu ve 16 event gösterdi; rollback'te DB'yi eski dump ile körlemesine ezmeyin.
- Üç istemci bağlandı; açılış/menü etkileşimi görüldü ancak tam istemci kabulü **geçti** sayılmadı. Aşağıdaki istemci testleri operatör tarafından tamamlanmalı. SMP/auth/lobi/proxyye işlem yapılmadı.
- **TAB/skorboard sadeleştirmesi kuruldu (3 Aralık 2026, 21:30 +03):** 0 oyuncu doğrulanıp yalnız etkinlik sunucusu kontrollü durduruldu; temiz kayıt ve backup `/home/worker/workspace/paintball-rollbacks/20261203T212807/`. Sadece `TAB/config.yml` atomik değiştirildi; JAR ve diğer plugin configleri değiştirilmedi. Yeni TAB SHA-256 `b119fa0591b64d98f42b61aa7fb9ed1935ffe6408f014047072cb05f9cf962df`; scoreboard-team ayarı ve oyuncu rol/takım önekleri korundu. 21:30:30 açılışı: TAB v6.1.0 ve MinecraftPaintball v1.3.3 etkin, 6 arena/1 lobi/MariaDB/ProtocolLib glow yüklendi, Paper `Done` verdi, `10.10.0.3:19815` yeniden dinliyor. Worker'da 6 Python testi geçti; gerçek istemci görünüm testi operatörde bekliyor. `/reload` kullanılmadı; başka sunuculara dokunulmadı.

## Önceki kurulu paket ve sınırlar

Kurulu son JAR SHA-256: `d456fba4e9b4e2e499f2fd98bb23c30937954f5ab06f830c18367845319e1f02`.

Worker üzerinde MariaDB entegrasyonu dahil **119 Java testi**, sıfır hata/başarısızlık/atlama ile geçti. Aynı JAR; glow kapalı, ProtocolLib eksik, ProtocolLib mevcut, özel MariaDB ve TAB/msnChat birlikte olmak üzere beş izole Paper açılış senaryosunu geçti. Bu kanıtlar gerçek çok oyunculu oynanış/istemci görünürlüğü doğrulaması değildir.

Giriş-gateway incelemesindeki iki P2 bulgu regresyon testleriyle düzeltildi; bağımsız tekrar inceleme geçti. Son paket 3 Aralık 2026 tarihinde etkinlik sunucusuna yedekli ve kontrollü başlangıçla kuruldu. Kurulan hash, altı arena/bir lobi, glow ve açılış doğrulandı. MariaDB şeması 1 ve eski istatistik kaydı 18 olarak tekrar sorgulandı. Kurulum kaydı worker üzerinde `~/workspace/paintball-nightly-stage7/final-install-result.json` dosyasındadır. Gerçek istemci kabulü hâlâ açık.

## Günlük kullanım

- Oyuncu menüsü: `/pb menu`
- Yardım: `/pb menu help`
- Yetkili yönetimi: `/pb menu admin`
- Doğrudan katılım: `/pb join Paintball`
- Ayrılma: `/pb leave`
- İstatistik: `/pb stats`

Yönetim menüsünden mod, kadro, tur sayısı, arena rotasyonu ve başlangıç işlemlerini kullanın. Sabit 1v1/2v2/3v3 profillerinde gereken kadro hazır olmadan başlangıç beklenmez. Tur, oturum ve kariyer sonuçları farklı kapsamlar; `K/D` satırındaki iki sayı eleme/ölüm adetleridir.

## Arena sınırları

Altı arena ve `Paintball` lobisi kurulu. FFA için şu anda yalnız `The_Painted_Gardens` üzerinde beş neutral doğma noktası gerçek hedef dünyada zemin, ayak ve baş blokları şematikle karşılaştırılarak doğrulandı. Başlangıçta en fazla beş FFA oyuncusuyla bu haritayı seçin. Diğer haritaları, neutral noktalar fiziksel olarak doğrulanmadan FFA rotasyonuna eklemeyin. Geometri kontrolü rekabet dengesi veya görsel istemci testi yerine geçmez.

## Tek oturumluk istemci kabul listesi

Önce değerli eşya kullanmadan, kolay tanınan test eşyalarıyla deneyin. 3v3 için altı oyuncu; görünürlük kontrolleri için ayrıca bir izleyici gerekir.

1. **Yeni giriş:** Etkinliğe normal bağlanıp `Spawn` dünyasındayken oyuncu menüsünden katılın. Beklenen: normal dünya geçişi ardından Paintball katılımı; elle dünya değiştirme gerekmemeli. Geçiş sırasında ayrılınca daha sonra kendiliğinden kadroya alınmamalı.
2. **Menüler/yetkiler:** Yardım ve yönetim ekranlarını açın. Yetkisiz oyuncu yönetim ayarı değiştirememeli. Shift-click, sayı tuşu ve sürükleme menü eşyalarını dışarı taşımamalı.
3. **Takımlı modlar:** 1v1 eleme, 2v2 TDM ve 3v3 oynayın. Takım arkadaşı glow'u görünmeli; rakip ve izleyici bu glow bilgisini almamalı. Son eleme sonuca dahil olmalı. TDM ölümü bir kez saymalı ve yeniden doğuş koruması çalışmalı.
4. **FFA:** The_Painted_Gardens'ta farklı neutral noktalarda başlayın. Takım glow'u olmamalı; kişisel skor ve süre/skor sınırı doğru sonuç vermeli.
5. **Çok tur/izleme:** Birden fazla tur seçin. Geç gelen mevcut turda görünmez izlemeli ve uygun sonraki turda otomatik katılmalı. Her tur tekrar join gerekmemeli. Kopma ve yeniden girişte eski görevler yanlış kadroya dokunmamalı.
6. **Sunum/sonuç:** TAB, sohbet ve sağ pano aynı takım/rolü göstermeli. Sohbet her mesajda ilk üçü tekrar etmemeli. Resmî kazanan, geçmiş K/D sırasından ayrı anlaşılmalı. Eşit eleme ve ölümde ortak sıra beklenir.
7. **Geri dönüş:** Ayrılma ve oturum sonunda eşya/zırh/offhand, XP, oyun modu ve uçuş durumunu karşılaştırın. Ardından `/pb stats` ile sonuç kapsamını kontrol edin.

Bu liste kullanıcı tarafından henüz tamamlanmış sayılmıyor. Hata raporuna seçilen mod/arena, tur numarası, oyuncunun rolü, yapılan işlem ve beklenen/gerçek sonucu yazın.

## Bakım ve geri dönüş

`/reload`, `paper reload` veya canlı plugin yeniden yükleme kullanmayın. Yalnız etkinlik sunucusunda kontrollü durdurma, durmuş veri yedeği ve süreç başlangıcı uygulanır. `start.sh` otomatik yeniden başlatma döngüsü içerdiğinden yalnız `stop` göndermek güvenli dosya değiştirme penceresi sağlamaz.

Doğrulanmış ilk geri dönüş paketi: `~/workspace/paintball-rollbacks/20261203T100319/`. FFA/Multiverse ayarından önceki paket: `~/workspace/paintball-rollbacks/20261203T144958/`. Son giriş düzeltmesinden önceki paket: `~/workspace/paintball-rollbacks/20261203T151811/`. Her yeni kurulum kendi tarihli yedeğini de almalı. SQL sonuçlarını veya yeni oyuncu verilerini eski yedekle körlemesine ezmeyin. Kimlik bilgileri Git dışında özel ortam dosyasındadır.
