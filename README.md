![Imgur](https://i.imgur.com/6mZ64Jn.png)

Minecraft Paintball is a fast paced shooter game where 2 teams battle each other with paintball guns. Players who get painted from helmet to boots are stunned and must hope for team mates to revive them with one of their 3 water bombs. The team with the last players standing wins.

[![asdf](https://i.imgur.com/20UGlyQ.png)](https://www.youtube.com/watch?v=9hdtzApqch0)

## Download

You can download the latest version of the plugin here:  
https://www.spigotmc.org/resources/minecraft-paintball.109438/

## ZurnaCraft fork

### Oyuncu ve yönetim menüleri

- `/pb`, `/pb menu` ve `/pb menü` oyuncu sandığını açar. Türkçe kök takma adı `/boyatopu`. `/pb yardım` oyun modlarını ve geç izlemeyi açıklar. Komut veya oyuncu menüsü, gerekirse katılımdan önce seni lobinin dünyasına götürür. Arena oyu tek turda, arena rotasyonu ise seride kullanılır.
- Etkinlik sunucusunda isteğe bağlı **Paintball Menüsü** pusulası, izin verilen dünyalarda sağ tıkla aynı oyuncu menüsünü açar. Varsayılan ayar kapalıdır. Pusula hızlı erişim çubuğunun 5. yuvasına gelir. Etkinlik paketi `--menu-compass` ile hazırlanırsa yalnızca tam adı `Spawn` olan dünyadaki uygun sunucu girişlerinde envanter, zırh, ikinci el ve imleçteki eşyalar silinir. Bekleyen envanter yedeği veya aynı bağlantıda devam eden ya da tamamlanan bir geri yükleme varsa giriş temizliği atlanır. Sonraki kontrollerde 5. yuva doluysa pusula yer açılmasını bekler. `/pb menu` her zaman normal komut izinleriyle kullanılabilir. [Etkinlik yapılandırması](docs/stage7-event-deployment.md)
- `/pb menü yönetim` veya `/pb menu admin` lobi seçimini açar. `paintball.configure` tur, kadro, rotasyon, profiller ve genel ayarlar içindir. `paintball.moderator` tek tur/seri başlatma, durum, duraklatma, devam ve durdurma içindir. `/pb session configure` için `paintball.configure` yeterlidir. Takımlı modlarda yönetim menüsündeki **Tek tur başlat · Rastgele takımlar** seçeneği kadroyu yalnız o tur için karıştırır.
- Sayısal kutular oyunda kullanılan sınırlandırılmış değeri gösterir. **Sol tık artırır**, **sağ tık azaltır**. Takımlı modlarda 1v1, 2v2 ve 3v3 hazır düğmeleri vardır. Takım başına 0 esnek kadro, 1–64 tam NvN kadrodur. FFA takım boyutu 0 kullanır. Tam kadro büyütülürken kapasite gerekiyorsa yukarı çıkar. Arena rotasyonunda bağlı arenayı sol tıkla bir sıra öne al, sağ tıkla çıkarma onayını aç.
- Üç lobi profili tur ve oturum ayarlarını saklar. Dolu yuva sol tıkla uygulanır, sağ tıkla üzerine yazılır. Bozuk yuva günlükte belirtilir ve boş olarak açılır. Varsayılanları yükleme arena bağlarını ve kayıtlı yuvaları korur. Genel ve silah ayarları her lobi için ortak varsayılanlardır. Genel ayarlar veya `/pb reload` uygulanmadan önce bütün geri sayımların, turların ve oturumların bitmesi gerekir. Genel minimum düşerse bağlı arenası ve yeterli kadrosu olan boşta lobiler geri sayıma girer. Dosyadan yeniden okuma, ayarları ve dil dosyasını kapsar. Lobi ve arena kayıtları açılışta okunur.
- Geliştirme TAB örneği, PAPI anahtarları, msnChat sahipliği ve istemcide doğrulanacak davranışlar [Stage 3 sunum notlarında](docs/stage3-sunum.md).

### Modes and rounds

| Mode | Rules | Result at the time limit |
| --- | --- | --- |
| `elimination` | Team friendly fire is blocked. Water bombs heal or revive teammates. Eliminating the other team ends the round. | More surviving players wins. Equal survivor counts draw. |
| `tdm` | Enemy eliminations count toward the team's score limit. Players respawn. | More team eliminations wins. Equal scores draw. |
| `dm` | Each player competes individually. Eliminations count toward the player's score limit. Players respawn. | Among online players still on the round roster, most eliminations wins, then fewest deaths. Equal leading records or an empty eligible roster draw. |

TDM and DM kits have no water bombs. Respawn tries safe unoccupied points after the configured delay and prefers the point farthest from living players. A point must be at least two blocks from every living player. If the first attempt fails, the game retries after one second. A second failure cancels the round. Spawn protection expires on the gameplay clock or on the player's first successful shot. The sidebar shows the mode, timer, spectator count, individual rankings, and team scores or survivors where applicable.

On Paper 1.20.4, the boss bar at the top of the screen shows the current phase and remaining time in `mm:ss` during the lobby countdown, round preparation, match, and session intermission. The boss bar follows the same timers as gameplay and freezes when the session pauses. Spectators who join a round see its current timer. The bar clears when the timer ends or is cancelled and disappears for players who leave Paintball.

Run `/pb arena add-spawn <arena> <ember|ice|neutral>` at each spawn point with `paintball.configure`. DM uses `neutral` only. Check the one-based indexes with `/pb arena list-spawns <arena>` and remove points with `/pb arena remove-spawn <arena> <ember|ice|neutral> <index>`. Legacy arena YAML still loads. Neutral points are stored in `spawns.neutral`. Spawns must be in the lobby and arena world, with safe footing and headroom. DM, TDM and exact-team profiles need a distinct point per starter. Team spawn lists may overlap if enough distinct blocks can be assigned across both teams. The flexible elimination profile can reuse safe points within a team.

### Commands and sessions

- `/pb start [lobby]` starts one round using the configured profile and the lobby's arena vote. `--random` overrides its team policy for that round. When an ordinary round ends, late spectators exit and get their original inventory back. Participants return to the lobby.
- `/pb session start <lobby>` starts an explicit series. Each new round follows the lobby's linked arena order, wraps at the end, and skips unavailable or incompatible arenas. If none is usable, the series ends. Late joins with room spectate until the round boundary. The series keeps each member's original inventory snapshot across rounds.
- `/pb session pause|resume|stop|status <lobby>` controls or inspects the session. Pause suspends combat, the round clock and continuation into the next round. The result display and arena cleanup can finish while paused. Stop cancels active work and returns session members to the lobby. The same stop command can stop an ordinary round. A session waits at the lobby if too few players remain and continues when enough join. Use `/pb leave` to exit Paintball and restore your inventory.
- `/pb session configure <lobby> <elimination|tdm|dm> <team-size> <capacity> <score> <seconds> <respawn-seconds> <protection-seconds> <rounds> <intermission-seconds> <preserve|shuffle|balanced>` updates an idle lobby. Profile configuration requires `paintball.configure`. Round and session lifecycle commands and session status require `paintball.moderator`.

A team size of `0` gives a flexible roster and is required in DM. Set `1`, `2`, `3` or another positive N for exactly N players per team. Capacity is 2–128 and must cover the whole exact roster. Flexible rosters use the server minimum, bounded by their capacity. The score range is 1–1000, the round time is 1–3600 seconds, the respawn delay is 1–30 seconds, and protection is 0–10 seconds. A session supports 1–50 rounds and a 0–300 second intermission after the round result display. `preserve` keeps previous teams and honors queued preferences where space permits. `shuffle` redraws teams each round. `balanced` distributes players by session standings in alternating pairs. Standalone elimination remains the default when a lobby has no profile.

Profiles can also be specified under a lobby in `lobbies.yml`. Set `round.mode`, `team-size`, `capacity`, `score-limit`, `seconds`, `respawn-seconds` and `protection-seconds` within `round`. Set `rounds`, `intermission-seconds` and `team-policy` within `session`. Rotation order follows the `arenas` list. An unconfigured lobby uses flexible elimination with a 300-second clock. Explicit sessions default to three rounds, a ten-second intermission and `preserve`.

Round and session rankings use eliminations descending, deaths ascending, and shared competition ranks (1, 1, 3). Session rankings aggregate completed rounds. Team session results use round wins, with tied totals producing a draw. DM has individual results only. Lifetime totals count each completed round once, including the kills and deaths of participants who left. Reward recipients are the eligible online players at the moment the result is decided. Commands run once when the result display ends or the completed round is stopped. A recipient who leaves Paintball can still receive the reward while online. Players offline when their reward is dispatched are skipped. Rejoining cannot add a recipient or replay a skipped reward. Stopping an unfinished round records an aborted round and runs no end or reward commands.

## İstatistik kalıcılığı

Varsayılan `persistence.backend: local` ile turlar, oturumlar ve sonuçlar kimlik bilgisi gerektirmeden eklentinin `persistence/local/` dizinine yazılır. MariaDB kullanan kurulumlar `persistence.backend: mariadb` seçer ve bağlantı ayarlarını sunucu sürecinin ortamından verir. Komut, oyuncu menüsü ve PAPI aynı UUID önbelleğini kullanır. `/pb stats` kendi istatistiğini, `/pb stats <uuid>` çevrimdışı oyuncuyu gösterir. Çevrimiçi oyuncu adı da kullanılabilir. İlk istekte yükleniyor durumu çıkarsa biraz sonra tekrar aç.

Eski YAML toplamları açık onayla kopyalardan içe alınabilir. Kurulum, kesinti davranışı, işçi doğrulaması ve SQL raporları [Stage 4 kalıcılık notlarında](docs/stage4-persistence.md).

## Player recovery and arena cleanup

Place the lobby and its arena spawns in the same world. The player menu and `/pb join <lobby>` share the same entry flow. From another world, Paintball checks admission eligibility, then uses a normal Bukkit teleport to the lobby spawn so server world-change hooks can run. On the next server tick it checks the pending request, online UUID, destination world, and target lobby state before running the usual admission checks and taking the snapshot. Same-world entry runs immediately. Paintball blocks cross-world teleports and portals while it owns the session inventory.

Each player can have one pending transfer. A cancelled teleport leaves inventory and membership untouched. `/pb leave`, disconnect, and plugin shutdown cancel pending admission. A changed or removed lobby can invalidate the request. If the transfer already moved the player, cancelling admission leaves them at their current location.

The snapshot belongs to the world where admission occurs. If the configured exit is in another world, recovery uses the snapshot origin. The next-tick handoff gives synchronous Bukkit world-change hooks time to finish. Inventory plugins that apply profiles asynchronously or on later ticks need explicit coordination before they can be used safely with this flow. The world transfer, snapshot, and admission do not form a crash-atomic operation.

Paintball writes a UUID-named snapshot under `backups/inventory/` before admission changes the player's state. Leave, disconnect, and lobby closure attempt a synchronous restore. If the return teleport is cancelled or the restore fails, the player leaves the Paintball roster and the backup remains. Use `/pb leave` to retry. If the original world is loaded and you are already in it, use `/pb leave --here` to recover at your current location without a teleport. Recover before collecting new items because the snapshot replaces the current inventory. Existing name-prefixed backups work when there is one matching file. Backups without a recorded origin use their legacy exit and cannot use `--here`.

A round reserves its arena through results and cleanup. Paintball records the reservation in `backups/arenas/`. If a schematic paste fails or the server stops before the reset finishes, the arena stays unavailable across plugin loads. Correct the cause and run `/pb arena reset <arena>` with `paintball.configure` to retry. The arena becomes selectable only after the paste succeeds and the reservation marker is removed. A running round cannot be reset with this command.

See the [remaining implementation checklist](docs/implementation-checklist.md) for planned features and client verification.

## Contributing

Any contributions you make are **greatly appreciated**.

If you have a suggestion that would make this better, please fork the repo and create a pull request. You can also simply open an issue with the tag "enhancement".
Don't forget to give the project a star! Thanks again!

1. Fork the Project
2. Create your Feature Branch (`git checkout -b feature/AmazingFeature`)
3. Commit your Changes (`git commit -m 'Add some AmazingFeature'`)
4. Push to the Branch (`git push origin feature/AmazingFeature`)
5. Open a Pull Request

## Event deployment

The [Stage 7 handoff](docs/stage7-event-deployment.md) covers private configuration staging, worker checks, rollback and real-client acceptance for the Paintball event server.
