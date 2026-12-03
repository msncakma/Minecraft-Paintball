# Stage 3 sunum ve doğrulama

## İzole geliştirme kurulumu

1. Paintball ve PlaceholderAPI ile başlat. Paintball GUI ve kendi Bukkit panosu tek başına kullanılabilir. Dolan lobi otomatik tur başlatmaya devam eder.
2. TAB panosunu denemek için Paintball yapılandırmasında `presentation.bukkit-sidebar: false` seç. `examples/tab-stage3` altındaki iki YAML örneğinden ilgili bölümleri izole TAB yapılandırmasına aktar. Paintball listede doğrudan oyuncu adı yazmaz. Örnek, TAB ad biçimine takım rengini ve durum etiketini taşır. TAB sürümüne özgü anahtarları ve yerel eklentilerin davranışını test ortamında kontrol et. [TAB liste adı biçimi](https://github.com/NEZNAMY/TAB/wiki/Feature-guide%3A-Tablist-name-formatting) · [TAB skor panosu](https://github.com/NEZNAMY/TAB/wiki/Feature-guide%3A-Scoreboard)
3. Sohbeti msnChat biçimlendirecekse Paintball yapılandırmasında `presentation.external-chat: true` ayarla. Paintball, `msnChat` adıyla etkin eklentiyi başlangıçta algılarsa kendi biçimlendiricisini de devre dışı bırakır. Dış biçimlendirici PAPI destekliyorsa isteğe göre `%paintball_list_prefix%` ile adı biçimlendirebilir. msnChat kurulumuna ait biçim sözdizimi bu depoda sabitlenmedi. Pano ve sohbet sahibi başlangıçta belirlenir.
4. İzleyici üyeliğinde Paintball, Bukkit oyuncu gizlemeyi uygular. Yeniden bağlanan oyuncular için de uygular. Örnek TAB kurulumu yapay liste girdisi üretmemesi için global liste ve layout özelliklerini kapatır. TAB ad biçimi gizlilik mekanizması değildir. Özellikle proxy listesi, harici vanish yönetimi ve farklı TAB sürümlerinde hem varlık hem liste görünürlüğünü iki istemciyle kontrol et.

## PlaceholderAPI

| Alan | Anahtarlar (`%paintball_<anahtar>%`) |
| --- | --- |
| Üyelik | `active`, `role`, `observer`, `lobby` |
| Takım ve liste | `team`, `team_color`, `list_prefix` |
| Tur ve oturum | `mode`, `round_state`, `arena`, `seconds`, `session`, `participants`, `spectators` |
| YAML toplamları | `games_played`, `games_won`, `games_lost`, `kills`, `deaths`, `kd`, `revives` |
| Kit toplamları | `rifle_*`, `shotgun_*`, `machine_gun_*` için `times_used`, `shots_fired`, `bullet_hits`, `accuracy` |

Ana iş parçacığı çevrimiçi oyuncuların UUID'leriyle her 5 tick'te değişmez bir sunum görüntüsü yayımlar. PAPI ve asenkron sohbet, oyuncudan yalnız UUID'yi alır ve görüntüyü okur. Aynı UUID'yi taşıyan farklı bir `OfflinePlayer` nesnesi aynı yayımlanmış değerleri alır. İlk yayın öncesinde ve UUID çevrimiçi görüntüde yer almıyorsa alan çözümlenmez. %paintball_observer% izleyici rolünü gösterir. Görünürlüğe karar vermek için Bukkit gizleme kullanılır.

### MariaDB aşamasına kalan istatistik I/O

İlk çevrimiçi PAPI görüntüsü ve tur sonrası toplam yenilemesi ana sunucu iş parçacığında istatistik dizinini tarayıp YAML okur. Tur sonuçlarının YAML yazımı ve komut ile menü istatistiklerinin disk okumaları da ana iş parçacığında yapılır. Bu yollar sonraki MariaDB aşamasında ana iş parçacığından taşınacak.

## Takım arkadaşı parlaması

Takım arkadaşı parlaması kapalı ve eklenti bunu başlangıçta günlüğe yazar. Bu checkout ve worker Maven önbelleğinde doğrulanmış, sabit sürümlü bir paket adaptörü bulunmadı. İzole sunucu için hedef Paper/Minecraft ve ProtocolLib veya PacketEvents sürümü sabitlenince alıcı bazlı entity metadata adaptörü eklenebilir. Adaptör yalnız canlı takım arkadaşı çifti ve aynı etkin tur için, alıcının zaten görebildiği takip edilen varlıkta mevcut bayrakları koruyarak glow bitini sunmalı. Tur ve takım değişiminde, ölümde, ayrılmada ve izlemeye geçişte alıcıya orijinal metadata geri gönderilmeli. Observer için spawn/show paketi gönderilmemeli. FFA, rakip takım, izleyici ve önceki tur çiftleri iki gerçek istemciyle sınanmalı.

## Doğrulama katmanları

- Statik inceleme, komut ve menülerin aynı lobi yöntemlerine ulaşmasını, YAML şemasını ve atanmış sunum sahipliğini kapsar.
- Mockito testleri, sandık tıklaması ve sürüklemeyi, normal envanterden ayrımı, yetki ve güncellik kontrolünü, kapanış veya kopma sonrası sıra bekleyen tıklamayı, etkin sayısal değerleri, tek tur rastgele başlangıç onayını, UUID sorgusunu, bozuk profil yuvasını ve disk hatasından sonra aynı ekranda rotasyon düzenlemeyi kapsar. Lobi oluşturma ve konum değişikliklerinin geri alımı ile genel kayıt ve yeniden okuma sonrası tek geri sayım da test edilir. Yeniden okuma testi taklit eklentiyle çalışır.
- Gerçek istemcide hotbar/shift/çift tıklama, eşya/işaretçi senkronizasyonu, yetki değişikliği, karşılıklı izleyici gizleme ve terfi, TAB/MSN ile birlikte pano/liste/sohbet, renk ve Türkçe metin taşmaları bekliyor. Komut tetikleyicileri ve sohbet şablonları dosyadan yönetilir. Sunum sahipliği açılışta uygulanır.

Worker doğrulaması `mvn -B -o clean package` ile 72 test çalıştırdı. Önceki 64 test ve inceleme düzeltmelerine eklenen 8 regresyon testi geçti. Hata, başarısız test veya atlama yok.
