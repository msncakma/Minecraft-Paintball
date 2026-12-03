# Paintball uygulama kontrol listesi

## Stage 1 inceleme düzeltmeleri

- [x] Envanter sahipliğini tek dünya ile sınırla. Oyuncu katılmadan önce lobi dünyasına normal sunucu akışıyla gelir. Lobi ve takım doğma noktaları aynı dünyada olmalıdır. Üyelik varken dünyalar arası Bukkit teleport ve portal olayları iptal edilir. Plugin başka bir envanter deposuna yazmaz.
- [x] Bekleyen üyeliği UUID üzerinden çıkış ve kapanışa görünür yap. Teleport, iksir etkisi ve oyun modu çağrılarından sonra üyelik ve turu doğrula. Yarım kalan katılımda kadro, pano, kit, oy ve snapshot sahipliğini temizle.
- [x] Teleport iptalinde snapshot'ı sakla. `/pb leave` tekrar dener. `/pb leave --here` yalnız snapshot dünyasında ve kadro dışındayken konumu değiştirmeden kurtarır. Kurtarma mevcut envanterin üzerine yazar. Dünya kaydı olmayan eski yedekler eski çıkış yolunu kullanır.
- [x] Doğal ve stand üzerinden atılan su bombalarını splash aşamasında tüket. Sunucu atışı iptal ederse veya çağrı önceki tura aitse stand atışı eşya harcamaz. Başlangıç teleportu içinden ayrılan oyuncuyu tekrar donatma.
- [x] Tur görevlerini, projectile'ları, takımları ve panoyu ayrı ayrı temizle. Başarısız paste arenayı kalıcı işaretle kapalı tutar. Yetkili `/pb arena reset <arena>` ile paste işlemini tekrar dener.

Bu akışlar Bukkit çağrı sırasını modelleyen test doubles ile sınanır. Gerçek envanter eklentisi profil yükleme/kaydetme sırası, Bukkit iptalini geçersiz kılan veya sunucu iç API'leriyle dünya değiştiren eklentiler, gerçek istemci görünürlüğü ve WorldEdit paste davranışı bu testlerin kapsamı dışındadır. Bukkit oyuncu verisinin kaydı, yedek silme ve WorldEdit dünya kaydı ayrı işlemlerdir. Ani süreç/disk kesintisi için atomik işlem garantisi yoktur.

## Oyun modları ve oturumlar

- [x] Eleme, TDM ve FFA kurallarını ortak tur motoruna taşı. Elemede dost ateşi engelini ve su bombasıyla canlandırmayı koru. TDM/FFA'da ölüm başına tek skor, süre/skor sınırı ve güvenli yeniden doğuş uygula.
- [x] Takımlı modlara 1v1, 2v2, 3v3 ve NvN tam kadro profilleri, FFA'ya ayrı kapasite ve tarafsız doğma noktaları ekle. Başlatmadan önce kadro ve doğma noktalarını doğrula. Varsayılan eleme profilinin esnek başlangıcını koru.
- [x] Oturum üyeliğini tur kadrosundan ayır. Geç gelenleri sonraki tur için sıraya al. Birden çok tur, arena rotasyonu, dengeli takım politikaları, duraklatma ve kontrollü bitiş ekle. Tur galibiyetlerini oturum sonucundan ayır ve eşit K/D'ye ortak sıra ver.

Worker testleri, önceki turun mermi ve yeniden doğuş çağrılarının elenmesini, aynı ölümün bir kez sayılmasını, korumayı bitiren ilk başarılı atışı, güvenli nokta bulunamadığında tek yeniden denemeyi, süre beraberliğini, kesin kadro ve nötr doğma kapasitesini doğruluyor. Oturum testleri arena temizliği, izleyici terfisi ve sonraki rezervasyonun çağrı sırasını, çıkıştan sonra kadro beklemeyi, yedek dosyasının tur arasında korunmasını ve tek maç izleyicisinin çıkışını kapsıyor.

- [x] Tamamlanan turun istatistiklerini ve çevrimiçi ödül alıcılarını sonuç anında sabitle. Normal bitişte ve sonuç ekranında durdurmada komutları bir kez tetikle. Paintball'dan ayrılan alıcı çevrimiçiyse ödül alabilir. Komut çalıştırılırken çevrimdışı olan alıcı atlanır ve yeniden girişte ödül tekrarlanmaz. Yarım kalan tur iptal olarak saklanır ve ödül komutu üretmez.
- [x] FFA zaman aşımında kazananı çevrimiçi aktif tur kadrosundan seç, ayrılan oyuncunun K/D geçmişini koru. Çakışan takım doğma noktalarından geçerli 1v1 ve 2v2 yerleşimi seç.
- [x] Başlangıç ve yeniden doğuş teleportu içinden durdurmada, dış çağrı döndükten sonra lobi veya çıkış konumuna dön. Tur ve kadro sahipliğini kaybeden çağrı ekipman değiştirmez. Worker testleri aynı oyuncunun hızlı yeniden girişini ve yeni üyeliğinin korunmasını kapsar.

## Menü ve sunum

- [x] Yetki ve güncel durum kontrolü yapan sandık tipi yönetim menüsü ekle. Ayar profili, mod, kadro, süre, skor, kit, arena ve oturum işlemlerini kapsa. Yönetim ve oyuncu menülerini `InventoryHolder` ile tanı ve sayı tuşu, sürükleme, shift-click yollarını test et.
- [x] Türkçe oyuncu menüsü ve yardım, katılım, kit, oylama, istatistik ve izleyici durumunu ortak metinlerden sun.
- [x] TAB listesi ve sidebar için ana iş parçacığı görüntüsü ile PAPI alanları ekle. msnChat için sohbet sahipliği seçimini ve izole TAB örneğini belgele. İzleyiciyi mevcut Bukkit gizleme yoluyla koru.
- [x] Stage 3 incelemesinde rotasyonu tıklama başına yeni kopyayla kaydet. Kayıt hatasında lobi oluşturmayı ve giriş/çıkış değişikliklerini geri al. Genel minimum düşünce uygun boşta lobilerde tek geri sayım başlat. Menü ve komut yetkilerini işlem türüne göre uygula.
- [x] Bozuk profil yuvasını günlükle ve atla. Etkin sayısal ayarları göster. Takımlı tek tur için rastgele başlangıç sun. Sunum görüntülerini UUID ile yayımla.
- [ ] TAB ve msnChat birlikteyken gerçek istemci liste adı, takım rengi, pano sahipliği ve izleyici gizliliğini doğrula.
- [x] Paper 1.20.4 ve isteğe bağlı ProtocolLib 5.4.0 için yalnız canlı takım arkadaşına alıcı bazlı parlamayı uygula. Varsayılan kapalıdır. [Stage 5 uygulaması](stage5-teammate-glow.md)
- [x] Stage 5 worker package verification and isolated Paper startup passed, including feature-disabled, missing-ProtocolLib and official-ProtocolLib branches. Later release verification reached 104 Java tests, zero failures/errors/skips.
- [ ] Gerçek istemcilerle parlamayı, görünürlüğü ve geri yüklemeyi doğrula; startup/unit tests do not prove client-visible behavior.

Stage 2 düzeltmeleri kapsamında profil kaydından sonra yeterli kadronun otomatik geri sayımı yeniden başlar. Lobi yüklemede bulunamayan arena kaydı uyarıyla atlanır. Etkin seride lobi rotasyon bağlantıları kilitlenir. Konsoldan oyuncu adı olmadan oyuncu katılımı istenirse Türkçe kullanım mesajı verilir. Eski PAPI kit vuruşu anahtarı artık vuruş değerini döndürür.

Statik kontroller, mock kapsamı ve açık istemci senaryoları [Stage 3 notlarında](stage3-sunum.md).


## Kalıcılık ve geçiş

- [x] Tur, oturum ve katılımcı sonuçlarını sabit UUID ile dondur. MariaDB şemasını sürümle. Ayrılan katılımcıların kayıtlarını, sonuç ekranında durdurulan serinin tamamlanmış turlarını ve iptal durumunu sakla.
- [x] JDBC ve istatistik dosyası işlemlerini sınırlı arka plan yazıcısına taşı. Kuyruk basıncını, çevrimdışı yazım günlüğünü, karantinayı, kapanışı ve yeniden oynatmayı worker testlerinde doğrula.
- [x] Açık onayla kopya YAML dosyalarını yedekle ve doğrula. SHA-256 ve UUID ile tekrarları önle. Çelişen kaynakları karantinaya al. YAML toplamlarını tarihli raporlara ekleme.
- [x] Komut, menü ve PAPI istatistiklerini ortak UUID önbelleğinden sun. MariaDB üzerinde şema tekrarı, aynı sonuç tekrarı, süreç kesintisi, sıralama ve zaman pencerelerini doğrula. [Stage 4 kurulum ve raporlama](stage4-persistence.md)

## İzole sunucu ve istemci doğrulaması

- [ ] İzole sunucuda envanter eklentisiyle iki dünyaya farklı eşya, zırh ve offhand koy. Önce normal dünya geçişiyle lobiye gel, katıl, oyun içinde portal ve dış teleport iptalini, ayrıldıktan sonra iki dünya envanterini karşılaştır. İlk iki tick içinde çıkış/yeniden giriş, iptal edilen dönüş ve yerinde kurtarma, tur ortası kopma ve sonuç sayacındaki kapanışta XP, efekt, uçuş ve çarpışmayı doğrula.
- [ ] İki istemciyle normal ve rastgele eleme başlangıcı, son eleme ve canlandırma, geç izleyici görünürlüğü, önceki turun mermisi/su bombası, canlandırma standı, pano iadesini doğrula. Geçersiz schematic ile karantinayı ve dosya onarıldıktan sonra yönetici resetini gerçek WorldEdit üzerinden sına.
- [ ] İzole sunucuda gerçek istemcilerle TDM ve DM vuruşlarını, yeniden doğuşu ve korumayı, güvenli nokta doluyken yeniden denemeyi, kenar blok ve dünya sınırı koşullarını, nötr arenayı, tur rotasyonunu, izleyici terfisini, duraklatmayı ve skor panosunu doğrula.
- [ ] İzole Paper sunucusunda başlangıç ve yeniden doğuş teleportu olayının içinden oturumu durdur. Gerçek istemcide son lobi/çıkış konumunu ve ekipmanı kontrol et. Hızlı ayrılma ve yeniden katılmada son konumu ve yeni üyeliği doğrula.
- [ ] Gerçek istemci ve izole Paper ile istatistik menüsü, komut ve PAPI durumlarını doğrula. TAB/msnChat bütünleşmesini ayrı aşamada doğrula.
