# Stage 4 Paintball kalıcılığı

## Kurulum

Varsayılan ayar, kimlik bilgisi gerektirmeyen yerel depodur.

```yaml
persistence:
    backend: local
```

Yerel depo, tamamlanmış ve iptal edilmiş oyun kayıtlarını eklentinin `persistence/local/` dizininde saklar. Oyun istatistiklerinde durum `local` görünür. Bu dizin büyüyen bir arşivdir. Bir UUID önbelleğe ilk kez alındığında arşiv arka planda taranır.

MariaDB için ayrılmış bir veritabanı ve eklentiye özel bir hesap hazırlayın. Uygulama mevcut veritabanı içinde kendi `pb_*` tablolarını ve görünümlerini kurar. V1 kurulumu için şema kapsamında `CREATE`, `CREATE VIEW`, `DROP` (MariaDB `CREATE OR REPLACE VIEW`), `SELECT` ve `INSERT` yetkileri gerekir. Veritabanı ve kullanıcı hazırlığı DBA işlemidir. JDBC URL’sinde yalnız adres, isteğe bağlı port ve veritabanı adı bulunur.

```yaml
persistence:
    backend: mariadb
```

| Süreç ortam anahtarı | Değer |
| --- | --- |
| `PAINTBALL_DB_URL` | Örnek `jdbc:mariadb://db.example.invalid:3306/paintball` |
| `PAINTBALL_DB_USER` | Eklentiye ayrılan kullanıcı |
| `PAINTBALL_DB_PASSWORD` | Sunucu sürecine gizli değer olarak enjekte edilen parola |
| `PAINTBALL_DB_TLS` | Varsayılan `verify-full`. Yalnız izole yerel test için `disable`. |

Ayar sunucu süreci başlarken okunur. TLS sunucu adına ve JVM’nin güvendiği sertifikaya göre doğrulanır. MariaDB seçildiğinde eksik veya geçersiz bağlantı ayarında istatistikler çevrimdışı görünür ve sonuçlar `persistence/mariadb/` altında birikir. Yerel ve MariaDB dizinleri birbirinden bağımsızdır. Backend değiştirmek, bir depodaki verileri diğerine taşımaz. MariaDB yazım günlüğü doluyken bağlantı hedefi değiştirilirse bekleyen kayıtlar yeni hedefe gider. Aynı şemada farklı sunuculardan gelen kayıtların kimliği UUID üzerinden korunur.

Bağımlılıklar Connector/J 3.5.8 ve HikariCP 5.1.0 olarak sabittir. [Connector/J sürüm notları](https://mariadb.com/docs/release-notes/connectors/java/3.5/3.5.8), [Connector/J TLS](https://mariadb.com/docs/connectors/mariadb-connector-j/using-tls-ssl-with-mariadb-java-connector), [HikariCP sürüm geçmişi](https://github.com/brettwooldridge/HikariCP/blob/dev/CHANGES)

## Yazım ve kesinti davranışı

- Tur ve oturum başlangıçları için yer ayrılır. Tur sonucu, kadro, takım, K/D, silah sayaçları ve kazanan sonuç açıklandığında sabitlenir. Oturum kadrosu sonradan katılanları ve ayrılanları da içerir. Oyuncunun oturum içinde farklı takımlara geçtiği durumlarda takım bilgisi tur kayıtlarından okunur. Seri sonunda yalnız tamamlanan turlar oturum toplamına girer.
- Tur veya oturum sonucu kuyruğa alındıktan sonra diske güvenli yazım tamamlanana dek yeni tur bekler. Bellek, etkin tur ve oturum rezervasyonları ile bekleyen MariaDB kayıtları toplamda 64 yuva kullanır. Bir rezervasyon başlangıç ve bitiş kaydını kapsar. MariaDB kesintisinde disk sağlamsa boş yuvalar kullanılabilir. Oturum ile ilk tur için iki yuva birlikte ayrılır. Tek boş yuva varsa tekli tur bu yuvayı kullanabilir. Yuvalar dolunca sonraki tur bekler. Sonuç ekranında durdurulan son tur serinin planını tamamladıysa seri `COMPLETED` olur. Plan tamamlanmadıysa seri `ABORTED` kalır ve o ana kadar tamamlanan turları içerir.
- Yazıcı dosya içeriğini ve dizin kaydını diske gönderir ve atomik yeniden adlandırma kullanır. MariaDB işlemi onaylandıktan sonra bekleyen dosyayı kaldırır. Aynı UUID ve aynı içeriğin tekrarında sayaç artmaz. Farklı içerikle aynı sonuç kimliği ve içeriği doğrulanamayan günlük dosyaları karantinaya alınır. Geçici okuma hatasında dosya yerinde kalır ve okuma yeniden denenir. Sunucu günlüğü karantina dosyasını bildirir. Karantina klasöründe kayıt varken önbellek kısmi veri durumunu gösterir.
- Normal kapanışta lobi önce son sonucu veya iptal kaydını sıraya alır. Yazıcı ana iş parçacığından bağımsız olarak yerel günlüğü bitirir. Disk arızasında yeni tur bekler ve sıradaki sonuç bellekten tekrar denenir. Kapanışta disk hâlâ yazılamıyorsa bellekte kalan sonuç sayısı sunucu günlüğüne yazılır. Ani süreç kaybında diske henüz ulaşmamış sonuç kurtarılamaz. Sonuçsuz tur başlangıcı açılışta `ABORTED` olarak korunur. Oturum kurtarma, bağlı tur kayıtlarını yerel günlükten ve MariaDB kullanılıyorsa veritabanından toplar. Hedef tur sayısı biliniyor ve tamamlandıysa son turun bitişi oturumun kurtarılan tamamlanma zamanı olarak kullanılır. Diğer durumlarda bitiş ve kazanan bilinmez. Okunabilir kaynaklarda gözlenen kadro ile tamamlanmış turların toplamları korunur. Tamamlanmamış bir MariaDB oturum kaydı varsa açılış kurtarması, daha önce aktarılmış turları okumak için veritabanına yeniden erişilmesini bekler.
- Yerel disk atomik taşımayı, dosya ve dizin senkronizasyonunu ve süreç kilidini desteklemelidir. Eklenti çalışırken günlük dosyalarını elle taşımayın. İkinci eklenti süreci aynı kalıcılık dizinini açamaz.

`/pb stats [çevrimiçi-ad|uuid]`, oyuncu menüsü ve PAPI ortak bir önbellek kullanır. Çevrimdışı UUID ilk erişimde arka plan okuması ister. Bir önceki okuma varsa kesinti sırasında son değer gösterilir. Önbellekte değer yoksa komut ve menü yükleme, çevrimdışı veya yazım bekliyor durumunu gösterir. `%paintball_stats_status%` ayrıntılı durum verir. Sayısal PAPI alanı henüz okunmadıysa boş kalabilir. Boş bir oyuncu kaydının gerçek toplamları okunduktan sonra sıfır görünür.

## Eski YAML toplamlarını içe alma

1. Eski `player_stats/` içeriğinin bir kopyasını alın. Aynı UUID’ye ait bulduğunuz tüm kopyaları eklenti veri dizinindeki `persistence/legacy-import/` dizinine birlikte koyun. Ad biçimi `<uuid>.yml` veya `<eskiOyuncuAdı><uuid>.yml`. Kaynak dizin değişmeden kalır.
2. `paintball.configure` yetkisiyle konsolda `pb stats-migrate confirm` veya oyunda `/pb stats-migrate confirm` çalıştırın. Onaylanan işlem, hedef depo hazır ve oyunlar boşta olduğunda başlar. `/pb stats-migrate status` sonucu gösterir.
3. Okunabilen kaynaklar doğrulama ve yazımdan önce SHA-256 adlarıyla `persistence/legacy-backup/` dizinine kopyalanır. Geçersiz içerikler ve aynı UUID’nin çelişen kopyaları `persistence/legacy-quarantine/` dizininde tutulur. Özet ve sunucu günlüğü çelişen UUID’leri gösterir. 2 MiB’ı aşan ve düzenli dosya olmayan girdiler okunmaz, raporlanır ve sahneleme dizininde kalır.
4. Aynı UUID’nin aynı kaynak baytları tekrar içe alınabilir. Birden fazla farklı kaynak bir aradaysa UUID atlanır. Önceden alınan toplamın karşısına yeni bir kopya çıkarsa mevcut toplam korunur ve yeni kopya karantinaya alınır. Legacy kayıtlarında yalnız kaynakta bulunan toplamlar ve silah sayaçları kullanılır. `pb_legacy` ve `pb_legacy_gun` bunları ayrı saklar. Zaman penceresinde veya son olay raporunda legacy veri görünmez.

## SQL raporları

V1 şeması JAR içindeki `sql/V1.sql` kaynağında bulunur. Aşağıdaki sorgular MariaDB içindir. UTC alanları milisaniyeli `DATETIME(3)` değerleridir.

```sql
SELECT id, kind, lobby, mode, arena, ended_utc, winning_team, winner_uuid
FROM pb_latest_event;

SELECT player_uuid, place, kills, deaths
FROM pb_latest_top3
ORDER BY place, player_uuid;

SELECT player_uuid, kills, deaths, kd
FROM pb_round_results
WHERE event_id = ?;

SELECT player_uuid, games, wins, kills, deaths, kd
FROM pb_session_totals
WHERE event_id = ?;

SELECT player_uuid, games, wins, kills, deaths, revives
FROM pb_lifetime_totals
WHERE player_uuid = ?;

SELECT id, arena, status, started_utc, ended_utc, winning_team, winner_uuid
FROM pb_rounds
WHERE session_id = ?
ORDER BY started_utc, id;
```

`pb_latest_event` son tamamlanan tur veya oturumu seçer. Takım galibiyetinde `winning_team`, bireysel galibiyette `winner_uuid` doludur. İkisi de boşsa sonuç beraberliktir. K/D sırası eleme azalan, ölüm artandır. İlk üç sıra eşitlikleri kapsar ve örneğin `1, 1, 3` dönebilir. Dönem liderliği için [parametreli sorgu](../src/main/resources/sql/window-leaderboard.sql) kullanılır. Parametre sırası dahil başlangıç UTC, hariç bitiş UTC, mod veya `NULL` ve mod tekrarı, arena veya `NULL` ve arena tekrarıdır. Bu sorgu yalnız tamamlanmış turları toplar. Oturum toplamı ve legacy toplamı ikinci kez eklenmez.

## Worker doğrulaması

Kaynak dizininden yalnız ayrılmış worker dizinine senkronize edin.

```sh
rsync -a --chmod=Dgo-w -e 'ssh -p 4380' --exclude=.git --exclude=target --exclude=build --exclude=.gradle --exclude=.idea ./ ai-worker:workspace/paintball-nightly-stage4/source/
ssh -p 4380 ai-worker
```

Aşağıdaki hazırlık, Ubuntu 24.04 worker üzerinde yeni ve kullanıcıya ait bir test veri dizini içindir. Paketler yalnız çalışma dizinine açılır.

```sh
stage="$HOME/workspace/paintball-nightly-stage4"
umask 077
mkdir -p "$stage/db-tools" "$stage/scratch"
cd "$stage/db-tools"
apt-get download mariadb-server-core mariadb-server mariadb-client-core libaio1t64 liburing2 libnuma1 libncurses6
for archive in *.deb; do dpkg-deb -x "$archive" . || exit; done
export LD_LIBRARY_PATH="$PWD/usr/lib/x86_64-linux-gnu"
ldd usr/sbin/mariadbd
ldd usr/bin/mariadb
usr/bin/mariadb-install-db --no-defaults --basedir="$PWD/usr" --datadir="$stage/private-db" \
    --tmpdir="$stage/scratch" --auth-root-authentication-method=socket --skip-test-db
cd "$stage/source"
JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$stage/scratch" mvn -B -ntp test
./scripts/stage4-worker-db.sh package
```

Fixture denetimi, ayrılmış stage kökünde ve `source` dizininde grup ve diğer kullanıcıların yazma iznini reddeder. Aynı koşul `private-db`, `scratch` ve varsa `source/target` dizinlerinin alt dizinleri için de geçerlidir. Yeni dizinler için `umask 077` kullanın. Önceden `775` olarak oluşturulmuş, size ait gerçek fixture köklerinde yalnız grup yazması varsa aşağıdaki komut onu kaldırır.

```sh
stage="$HOME/workspace/paintball-nightly-stage4"
(
    for dir in "$stage" "$stage/source" "$stage/private-db" "$stage/scratch" "$stage/source/target"; do
        if [ ! -e "$dir" ] && [ ! -L "$dir" ]; then continue; fi
        [ -d "$dir" ] && [ ! -L "$dir" ] && [ -O "$dir" ] &&
            [ "$(realpath -e -- "$dir")" = "$dir" ] || exit 1
        chmod g-w -- "$dir" || exit 1
    done
)
```

Alt dizinde izin hatası kalırsa harness'in bildirdiği yolu fixture içinde tek tek inceleyin. İzin değişikliği yalnız bu teste ayrılmış, sahibi olduğunuz dizinlere uygulanır. Sistem dizinlerine ve mevcut MariaDB hizmetinin yollarına dokunmayın.

`package` komutu özel socket üzerinden ayrı veritabanı ve geçici uygulama hesabı hazırlar. MariaDB yalnız `127.0.0.1:34641` üzerinde dinler. Entegrasyon testi bu süreci durdurup tekrar başlatır. Betik paketleme boyunca fixture kilidini tutar ve çıkışta özel MariaDB’yi kapatır. Aynı fixture üzerinde ikinci paketleme reddedilir. Testin kesinti adımları, etkin paketlemeden aktarılan kontrol belirteciyle MariaDB’yi durdurup başlatır. Betik veri, geçici dosya, günlük ve paket çıktısı yollarını sembolik bağlantılara karşı denetler. Sistem kurulumuna veya mevcut servise müdahale gerektiren bir durumda bu yolu durdurun. Paket `source/target/Minecraft-Paintball-1.3.3.jar` altında çıkar. Gerçek Minecraft istemcisiyle komut, menü, PAPI, sonuç ekranında durdurma ve DB kesintisi sırasında sonraki tur bekleme akışı henüz izole Paper üzerinde doğrulanacaktır.
