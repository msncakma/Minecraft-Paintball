# Paintball dağıtım yetkisi ve geri dönüş kapısı

## Kullanıcının verdiği kapsam

Kullanıcı, Paintball etkinlik sunucusunda gerekli bağımlılık kurulumu, dosya aktarımı ve kontrollü yeniden başlatma işlemlerine izin verdi. Bu izin SMP, auth, lobi, proxy veya ortak veritabanlarında kapsam dışı değişiklik yetkisi değildir. Hiçbir `/reload` veya `reload confirm` işlemi yapılmaz.

## Dağıtımdan önce zorunlu kapılar

- Hedef servis, gerçek çalışma dizini, kullanılan Java ve mevcut çalışan sürüm salt okunur incelemeyle kesinleştirilir.
- Kaynak geliştirmeyi Codex, inceleme ve worker doğrulamasını Hermes yürütür; laptopta ağır derleme veya test yoktur.
- Yeni paket için worker test raporu ve izole Paper açılış doğrulaması alınır. Gerçek istemci kontrolleri ayrıca açıkça listelenir; otomatik test bunların yerine sayılmaz.
- Etkinlik sunucusu kontrollü durdurulur ve sürecin gerçekten çıktığı doğrulanır. Çalışırken dünya/veritabanı kopyasını tutarlı yedek saymayın.
- Eski JAR, değişecek bağımlılıklar, eklenti yapılandırması, arena/lobi kayıtları, oyuncu kurtarma dosyaları ve kalıcılık verileri tarihli geri dönüş paketine alınır. Gerekiyorsa ilgili dünyalar ve yalnız Paintball'a ayrılmış veritabanı da tutarlı biçimde yedeklenir.
- Yedek dosyaları ve bütünlük değerleri doğrulanır. Kimlik bilgileri rapora veya Git'e konmaz.
- Dosya listesi, önceki ve yeni paket hash'leri, geri dönüş komutları ve değişen şema sürümü işlem kaydına yazılır.
- Mevcut YAML istatistiklerini taşıma işlemi yedekli ve tekrar çalıştırılabilir olmalıdır. İstatistikler silinmez; üretim DB test fixture'ı olarak kullanılmaz.

## Kurulum ve kontrol

Yalnız hedef etkinlik servisine kontrollü kurulum yapılır. Başlangıç günlüğünde bağımlılıkların yüklenmesi, beklenen arena/lobi sayıları ve kalıcılığın gerçek hazır durumu kontrol edilir. Hatalı açılışta tekrar tekrar restart yapılmaz. Arka arkaya iki hata kuralı korunur.

## Geri dönüş

Başlangıç veya veri bütünlüğü kontrolü geçmezse yeni süreç durdurulur; doğrulanmış önceki JAR ve yapılandırma/bağımlılık seti geri konur. Şema değişikliği varsa eski sürümle uyumluluk incelenmeden yalnız JAR geri çevrilmez. Yedek veri yeni kurulumun ürettiği sonuçların üstüne körlemesine yazılmaz; kurulum sonrası veri önce ayrı korunur. Geri dönüşten sonra eski sürümün başlangıcı ve beklenen arena/lobi sayıları tekrar doğrulanır.

Bu belge yetki ve işlem kapılarını kaydeder; dağıtımın, yedeğin veya canlı doğrulamanın tamamlandığını iddia etmez.
