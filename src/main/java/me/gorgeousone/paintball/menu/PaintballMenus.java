package me.gorgeousone.paintball.menu;

import me.gorgeousone.paintball.ConfigSettings;
import me.gorgeousone.paintball.PaintballPlugin;
import me.gorgeousone.paintball.arena.PbArena;
import me.gorgeousone.paintball.arena.PbArenaHandler;
import me.gorgeousone.paintball.command.game.GameLeaveCommand;
import me.gorgeousone.paintball.command.game.PlayerStatsCommand;
import me.gorgeousone.paintball.game.LobbyProfile;
import me.gorgeousone.paintball.game.PbLobby;
import me.gorgeousone.paintball.game.PbLobbyHandler;
import me.gorgeousone.paintball.game.RoundRules;
import me.gorgeousone.paintball.game.SessionAction;
import me.gorgeousone.paintball.game.SessionSettings;
import me.gorgeousone.paintball.game.TeamQueue;
import me.gorgeousone.paintball.kit.KitType;
import me.gorgeousone.paintball.kit.PbKitHandler;
import me.gorgeousone.paintball.team.TeamType;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.InventoryHolder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static me.gorgeousone.paintball.menu.ChestMenus.button;

public final class PaintballMenus {
    private static final Predicate<Player> EVERYONE = p -> true;
    private static final Predicate<Player> CONFIGURE = Presentation::canConfigure;
    private static final Predicate<Player> MODERATE = Presentation::canModerate;
    private static final Predicate<Player> ADMIN = CONFIGURE.or(MODERATE);
    private static final int PAGE_SIZE = 45;
    private static final String PLUS_MINUS = "Sol tık + · Sağ tık −";

    private final PaintballPlugin plugin;
    private final PbLobbyHandler lobbies;
    private final PbArenaHandler arenas;
    private final PbKitHandler kits;
    private final ChestMenus chests;

    public PaintballMenus(PaintballPlugin plugin, PbLobbyHandler lobbies, PbArenaHandler arenas, PbKitHandler kits) {
        this.plugin = plugin;
        this.lobbies = lobbies;
        this.arenas = arenas;
        this.kits = kits;
        chests = new ChestMenus(action -> plugin.getServer().getScheduler().runTask(plugin, action));
        plugin.getServer().getPluginManager().registerEvents(chests, plugin);
    }

    public void closeMenus() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof ChestMenu) player.closeInventory();
        }
    }

    public void closeMenu(Player player) {
        InventoryHolder holder = player.getOpenInventory().getTopInventory().getHolder();
        if (holder instanceof ChestMenu) ((ChestMenu) holder).close(player);
    }

    public void openPlayer(Player player) {
        PbLobby lobby = lobbies.getLobby(player.getUniqueId());
        ChestMenu menu = chests.create(player, "Oyuncu", EVERYONE, membershipState(player, lobby));
        if (lobby == null) {
            button(menu, 10, Material.ENDER_PEARL, "Lobiye katıl", (p, c) -> lobbyList(p, false, 0),
                    "Bir lobi seç.");
        } else {
            String role = lobby.isSpectating(player.getUniqueId()) ? "İzleyici" : "Katılımcı";
            button(menu, 4, Material.PAPER, role + " · " + lobby.getName(), null, lobby.sessionStatus());
            button(menu, 10, Material.IRON_HOE, "Kit seç", (p, c) -> openKit(p, lobby), "Lobide silahını seç.");
            button(menu, 12, Material.RED_WOOL, "Takım tercihi", (p, c) -> openTeam(p, lobby),
                    "Bir sonraki tur için tercih belirt.");
            button(menu, 14, Material.MAP, "Arena oyu", (p, c) -> openVote(p, lobby, 0),
                    "Tek turun arenası için oy ver.");
            button(menu, 16, Material.OAK_DOOR, "Ayrıl", (p, c) -> {
                p.closeInventory();
                GameLeaveCommand.leave(lobbies, p, false);
            }, "Paintball'dan çık ve envanterini geri al.");
        }
        button(menu, 29, Material.BOOK, "Nasıl oynanır?", (p, c) -> openHelp(p));
        button(menu, 33, Material.WRITABLE_BOOK, "İstatistiklerim", (p, c) -> {
            p.closeInventory();
            PlayerStatsCommand.showStats(plugin, p, p);
        }, PlayerStatsCommand.state(plugin, player.getUniqueId()));
        if (ADMIN.test(player)) button(menu, 49, Material.COMPARATOR, "Yönetim", (p, c) -> openAdmin(p, 0));
        player.openInventory(menu.inventory);
    }

    public void openHelp(Player player) {
        ChestMenu menu = chests.create(player, "Nasıl oynanır?", EVERYONE, () -> true);
        button(menu, 10, Material.WATER_BUCKET, "Eleme", null,
                "Rakip takımın ayakta kalan son oyuncusunu ele.",
                "Su bombası takım arkadaşını iyileştirir veya canlandırır.");
        button(menu, 12, Material.IRON_SWORD, "Takımlı skor (TDM)", null,
                "Elemeler takım skoruna eklenir.", "Elenince yeniden doğarsın.");
        button(menu, 14, Material.GOLDEN_SWORD, "Herkes tek (FFA)", null,
                "Her oyuncu kendi skoru için oynar.", "Elenince yeniden doğarsın.");
        button(menu, 16, Material.SHIELD, "1v1, 2v2, 3v3 ve NvN", null,
                "İki takımda da belirtilen sayıda oyuncu gerekir.");
        button(menu, 22, Material.ENDER_EYE, "Geç katılım", null,
                "Boş yer varsa devam eden turu izlersin.",
                "Seride tur bitince lobiye geçersin. Tek tur bitince çıkarsın.");
        button(menu, 31, Material.COMPASS, "İlk adım", null,
                "Oyuncu menüsünden bir lobiye katıl.",
                "Kitini seç. Başlangıç için yeterli kadroyu bekle.");
        if (ADMIN.test(player)) {
            List<String> help = new ArrayList<>();
            if (CONFIGURE.test(player)) {
                help.add("Lobi ayarları için /pb menü yönetim veya /pb session configure.");
                help.add("Eski istatistik kopyaları için /pb stats-migrate.");
            }
            if (MODERATE.test(player)) help.add("Lobi yönetiminden tek turu, rastgele takımları veya oturumu seç.");
            button(menu, 33, Material.COMPARATOR, "Yönetim işlemleri", (p, c) -> openAdmin(p, 0),
                    help.toArray(new String[0]));
        }
        back(menu, this::openPlayer);
        player.openInventory(menu.inventory);
    }

    public void openAdmin(Player player, int page) {
        lobbyList(player, true, page);
    }

    private void lobbyList(Player player, boolean admin, int page) {
        ChestMenu menu = chests.create(player, admin ? "Lobi yönetimi" : "Lobiler", admin ? ADMIN : EVERYONE,
                admin ? () -> true : membershipState(player, null));
        List<PbLobby> ordered = lobbies.getLobbies().stream().sorted(Comparator.comparing(PbLobby::getName))
                .collect(Collectors.toList());
        for (int i = page * PAGE_SIZE; i < Math.min(ordered.size(), (page + 1) * PAGE_SIZE); i++) {
            PbLobby lobby = ordered.get(i);
            button(menu, i % PAGE_SIZE, Material.CHEST, lobby.getName(), (p, c) -> {
                assertRegistered(lobby);
                if (admin) lobbyAdmin(p, lobby);
                else {
                    p.closeInventory();
                    lobbies.enterLobby(p, lobby);
                }
            }, "Dünya · " + lobby.getJoinSpawn().getWorld().getName(),
                    Presentation.mode(lobby.getRules().mode()), lobby.sessionStatus());
        }
        if (ordered.isEmpty()) button(menu, 22, Material.BARRIER, "Yapılandırılmış lobi yok", null);
        if (admin && CONFIGURE.test(player)) {
            button(menu, 48, Material.REPEATER, "Genel varsayılanlar", (p, c) -> tuning(p, false));
            button(menu, 50, Material.IRON_HOE, "Silah ayarları", (p, c) -> tuning(p, true));
        }
        pages(menu, page, ordered.size(), next -> lobbyList(player, admin, next));
        back(menu, this::openPlayer);
        player.openInventory(menu.inventory);
    }

    public void openKit(Player player, PbLobby lobby) {
        lobby.assertCanChoose(player);
        ChestMenu menu = chests.create(player, "Kit seç", EVERYONE, membershipState(player, lobby));
        int slot = 20;
        KitType current = kits.getKitType(player.getUniqueId());
        for (KitType kit : KitType.values()) {
            List<String> lore = new ArrayList<>(List.of(kit.gunLore));
            lore.add(kit == current ? "Seçili" : "Seçmek için tıkla.");
            button(menu, slot++, kit.getGun(), kit.gunName, (p, c) -> {
                lobby.chooseKit(p, kit);
                openKit(p, lobby);
            }, lore.toArray(new String[0]));
        }
        back(menu, this::openPlayer);
        player.openInventory(menu.inventory);
    }

    private void openTeam(Player player, PbLobby lobby) {
        lobby.assertCanChoose(player);
        if (lobby.getRules().freeForAll()) throw new IllegalStateException("FFA'da takım yok.");
        ChestMenu menu = chests.create(player, "Takım tercihi", EVERYONE, lobbyState(lobby).and(membershipState(player, lobby)));
        button(menu, 12, Material.RED_WOOL, "Kor (Ember)", (p, c) -> lobby.chooseTeam(p, TeamType.EMBER));
        button(menu, 14, Material.LIGHT_BLUE_WOOL, "Buz (Ice)", (p, c) -> lobby.chooseTeam(p, TeamType.ICE));
        button(menu, 22, Material.PAPER, "Takım dağılımı", null, "Takımları koru politikası, yer varsa tercihini kullanır.",
                "Aynı takıma tekrar tıklamak tercihi kaldırır.");
        back(menu, this::openPlayer);
        player.openInventory(menu.inventory);
    }

    public void openVote(Player player, PbLobby lobby, int page) {
        lobby.assertCanChoose(player);
        ChestMenu menu = chests.create(player, "Arena oyu", EVERYONE, lobbyState(lobby).and(membershipState(player, lobby)));
        List<PbArena> rotation = lobby.getArenas();
        for (int i = page * PAGE_SIZE; i < Math.min(rotation.size(), (page + 1) * PAGE_SIZE); i++) {
            PbArena arena = rotation.get(i);
            button(menu, i % PAGE_SIZE, Material.MAP, arena.getSpacedName(), (p, c) -> {
                lobby.vote(p, arena);
                openVote(p, lobby, page);
            }, arena == lobby.voteOf(player.getUniqueId()) ? "Oyun bu arenada · Tıklayıp geri al." : "Oy vermek için tıkla.");
        }
        if (rotation.isEmpty()) button(menu, 22, Material.BARRIER, "Bağlı arena yok", null);
        pages(menu, page, rotation.size(), next -> openVote(player, lobby, next));
        back(menu, this::openPlayer);
        player.openInventory(menu.inventory);
    }

    private void lobbyAdmin(Player player, PbLobby lobby) {
        ChestMenu menu = chests.create(player, lobby.getName(), ADMIN, lobbyState(lobby));
        button(menu, 4, Material.PAPER, Presentation.mode(lobby.getRules().mode()), null,
                lobby.sessionStatus(), "Kadro sınırı · " + lobby.getRules().rosterLimit());
        if (MODERATE.test(player)) {
            int slot = 10;
            for (SessionAction action : SessionAction.values()) {
                button(menu, slot++, action == SessionAction.STOP ? Material.RED_CONCRETE : Material.CLOCK, action.label,
                        (p, c) -> sessionAction(p, lobby, action));
            }
            button(menu, 15, Material.ENDER_PEARL, "Tek tur başlat", (p, c) ->
                    confirm(p, MODERATE, lobbyState(lobby), "Tek tur başlat",
                            "Arena oyu ve geçerli kadro kullanılır.", lobby::startGame, viewer -> lobbyAdmin(viewer, lobby)));
            if (!lobby.getRules().freeForAll()) {
                button(menu, 16, Material.ENDER_EYE, "Tek tur başlat · Rastgele takımlar", (p, c) ->
                        confirm(p, MODERATE, lobbyState(lobby), "Rastgele takımlarla başlat",
                                "Arena oyu kullanılır ve geçerli kadro karıştırılır.",
                                () -> lobby.startGame(true), viewer -> lobbyAdmin(viewer, lobby)));
            }
        }
        if (CONFIGURE.test(player)) {
            button(menu, 29, Material.COMPARATOR, "Tur ve kadro", (p, c) -> rules(p, lobby));
            button(menu, 31, Material.MAP, "Arena rotasyonu", (p, c) -> rotation(p, lobby, 0));
            button(menu, 33, Material.BOOKSHELF, "Kayıtlı profiller", (p, c) -> profiles(p, lobby));
        }
        back(menu, p -> openAdmin(p, 0));
        player.openInventory(menu.inventory);
    }

    private void sessionAction(Player player, PbLobby lobby, SessionAction action) {
        if (action == SessionAction.STOP || action == SessionAction.START) {
            confirm(player, MODERATE, lobbyState(lobby), action.label,
                    action == SessionAction.STOP ? "Devam eden tur veya oturum kapanır." : "Geçerli kadro ve ayarlarla başlat.",
                    () -> action.execute(player, lobby), p -> lobbyAdmin(p, lobby));
        } else {
            action.execute(player, lobby);
            lobbyAdmin(player, lobby);
        }
    }

    private void rules(Player player, PbLobby lobby) {
        lobby.assertConfigurable();
        ChestMenu menu = chests.create(player, "Tur ve kadro", CONFIGURE, lobbyState(lobby));
        RoundRules r = lobby.getRules();
        SessionSettings s = lobby.getSessionSettings();
        button(menu, 4, Material.COMPASS, Presentation.mode(r.mode()), (p, c) -> {
            RoundRules.Mode mode = cycle(RoundRules.Mode.values(), r.mode(), c);
            apply(p, lobby, new RoundRules(mode, mode == RoundRules.Mode.DM ? 0 : r.teamSize(), r.capacity(),
                    r.scoreLimit(), r.seconds(), r.respawnSeconds(), r.protectionSeconds()), s);
        }, "Sol tık sonraki · Sağ tık önceki");
        if (!r.freeForAll()) {
            for (int size = 1; size <= 3; size++) {
                int teamSize = size;
                button(menu, 9 + size, Material.SHIELD, size + "v" + size, (p, c) -> setTeamSize(p, lobby, teamSize));
            }
            number(menu, 14, "Takım başına (0 = esnek)", r.teamSize(), 0, 64, 1, v -> setTeamSize(player, lobby, v));
            number(menu, 13, "Takım başına · 8'li adım", r.teamSize(), 0, 64, 8, v -> setTeamSize(player, lobby, v));
        }
        number(menu, 15, "Kapasite", r.capacity(), Math.max(2, 2 * r.teamSize()), 128, 1,
                v -> apply(player, lobby, new RoundRules(r.mode(), r.teamSize(), v, r.scoreLimit(), r.seconds(),
                        r.respawnSeconds(), r.protectionSeconds()), s));
        number(menu, 19, "Skor sınırı (TDM/FFA)", r.scoreLimit(), 1, 1000, 1,
                v -> apply(player, lobby, new RoundRules(r.mode(), r.teamSize(), r.capacity(), v, r.seconds(),
                        r.respawnSeconds(), r.protectionSeconds()), s));
        number(menu, 20, "Süre (sn)", r.seconds(), 1, 3600, 1,
                v -> apply(player, lobby, new RoundRules(r.mode(), r.teamSize(), r.capacity(), r.scoreLimit(), v,
                        r.respawnSeconds(), r.protectionSeconds()), s));
        number(menu, 23, "Süre (sn) · 60'lı adım", r.seconds(), 1, 3600, 60,
                v -> apply(player, lobby, new RoundRules(r.mode(), r.teamSize(), r.capacity(), r.scoreLimit(), v,
                        r.respawnSeconds(), r.protectionSeconds()), s));
        number(menu, 24, "Skor sınırı · 20'li adım", r.scoreLimit(), 1, 1000, 20,
                v -> apply(player, lobby, new RoundRules(r.mode(), r.teamSize(), r.capacity(), v, r.seconds(),
                        r.respawnSeconds(), r.protectionSeconds()), s));
        number(menu, 21, "Yeniden doğuş (TDM/FFA, sn)", r.respawnSeconds(), 1, 30, 1,
                v -> apply(player, lobby, new RoundRules(r.mode(), r.teamSize(), r.capacity(), r.scoreLimit(), r.seconds(),
                        v, r.protectionSeconds()), s));
        number(menu, 22, "Doğuş koruması (sn)", r.protectionSeconds(), 0, 10, 1,
                v -> apply(player, lobby, new RoundRules(r.mode(), r.teamSize(), r.capacity(), r.scoreLimit(), r.seconds(),
                        r.respawnSeconds(), v), s));
        number(menu, 28, "Tur sayısı", s.rounds(), 1, 50, 1,
                v -> apply(player, lobby, r, new SessionSettings(v, s.intermissionSeconds(), s.teamPolicy())));
        number(menu, 29, "Tur arası (sn)", s.intermissionSeconds(), 0, 300, 1,
                v -> apply(player, lobby, r, new SessionSettings(s.rounds(), v, s.teamPolicy())));
        number(menu, 30, "Tur arası (sn) · 10'lu adım", s.intermissionSeconds(), 0, 300, 10,
                v -> apply(player, lobby, r, new SessionSettings(s.rounds(), v, s.teamPolicy())));
        button(menu, 31, Material.SHIELD, Presentation.policy(s.teamPolicy()), (p, c) ->
                apply(p, lobby, r, new SessionSettings(s.rounds(), s.intermissionSeconds(),
                        cycle(TeamQueue.Policy.values(), s.teamPolicy(), c))), "Sol tık sonraki · Sağ tık önceki");
        back(menu, p -> lobbyAdmin(p, lobby));
        player.openInventory(menu.inventory);
    }

    private void apply(Player player, PbLobby lobby, RoundRules r, SessionSettings s) {
        lobby.configure(r, s);
        rules(player, lobby);
    }

    private void setTeamSize(Player player, PbLobby lobby, int teamSize) {
        RoundRules r = lobby.getRules();
        apply(player, lobby, new RoundRules(r.mode(), teamSize, Math.max(r.capacity(), teamSize * 2),
                r.scoreLimit(), r.seconds(), r.respawnSeconds(), r.protectionSeconds()), lobby.getSessionSettings());
    }

    private void rotation(Player player, PbLobby lobby, int page) {
        lobby.assertConfigurable();
        List<PbArena> listed = lobby.getArenas();
        List<PbArena> options = new ArrayList<>(listed);
        arenas.getArenas().stream().filter(a -> !listed.contains(a) && lobbies.availableFor(lobby, a))
                .sorted(Comparator.comparing(PbArena::getName)).forEach(options::add);
        ChestMenu menu = chests.create(player, "Arena rotasyonu", CONFIGURE, lobbyState(lobby));
        for (int i = page * PAGE_SIZE; i < Math.min(options.size(), (page + 1) * PAGE_SIZE); i++) {
            PbArena arena = options.get(i);
            int position = listed.indexOf(arena);
            if (position < 0) {
                button(menu, i % PAGE_SIZE, Material.PAPER, arena.getSpacedName(), (p, c) -> {
                    if (arenas.getArena(arena.getName()) != arena) throw new IllegalStateException(Presentation.STALE);
                    List<PbArena> candidate = lobby.getArenas();
                    candidate.add(arena);
                    lobbies.replaceRotation(lobby, candidate);
                    rotation(p, lobby, page);
                }, "Rotasyonun sonuna ekle.", neutralSpawnStatus(arena));
            } else {
                button(menu, i % PAGE_SIZE, Material.MAP, (position + 1) + " · " + arena.getSpacedName(), (p, c) -> {
                    if (c == ClickType.RIGHT) {
                        confirm(p, CONFIGURE, lobbyState(lobby), "Arenayı çıkar", arena.getSpacedName(),
                                () -> {
                                    List<PbArena> candidate = lobby.getArenas();
                                    candidate.remove(arena);
                                    lobbies.replaceRotation(lobby, candidate);
                                },
                                viewer -> rotation(viewer, lobby, 0));
                    } else {
                        List<PbArena> candidate = lobby.getArenas();
                        if (position > 0) Collections.swap(candidate, position, position - 1);
                        lobbies.replaceRotation(lobby, candidate);
                        rotation(p, lobby, page);
                    }
                }, "Sol tık bir sıra öne al · Sağ tık çıkar", neutralSpawnStatus(arena));
            }
        }
        pages(menu, page, options.size(), next -> rotation(player, lobby, next));
        back(menu, p -> lobbyAdmin(p, lobby));
        player.openInventory(menu.inventory);
    }

    private static String neutralSpawnStatus(PbArena arena) {
        int count = arena.getNeutralSpawns().size();
        return count == 0 ? "FFA: nötr nokta yok · /pb arena add-spawn <arena> neutral"
                : "FFA: " + count + " kayıtlı nötr nokta · Güvenlik tur başında kontrol edilir.";
    }

    private void profiles(Player player, PbLobby lobby) {
        lobby.assertConfigurable();
        ChestMenu menu = chests.create(player, "Kayıtlı profiller", CONFIGURE, lobbyState(lobby));
        for (int slot = 1; slot <= 3; slot++) {
            int profileSlot = slot;
            LobbyProfile profile = lobby.savedProfile(slot);
            button(menu, 10 + slot * 2, Material.BOOK, "Profil " + slot, (p, c) -> {
                boolean load = c == ClickType.LEFT && profile != null;
                confirm(p, CONFIGURE, lobbyState(lobby), load ? "Profili uygula" : "Profili kaydet",
                        load ? "Geçerli tur ve oturum ayarları değiştirilir." : "Geçerli tur ve oturum ayarları bu yuvaya yazılır.",
                        () -> {
                            if (load) lobby.configure(profile.round, profile.session);
                            else lobby.saveProfile(profileSlot);
                        }, viewer -> profiles(viewer, lobby));
            }, profile == null ? "Boş · Tıkla ve kaydet." : Presentation.mode(profile.round.mode())
                    + " · Sol tık uygula · Sağ tık kaydet");
        }
        button(menu, 31, Material.REDSTONE, "Lobi varsayılanlarını yükle", (p, c) ->
                confirm(p, CONFIGURE, lobbyState(lobby), "Varsayılanları yükle",
                        "Geçerli tur ve oturum ayarları sıfırlanır.",
                        () -> lobby.configure(null, SessionSettings.DEFAULT), viewer -> profiles(viewer, lobby)));
        back(menu, p -> lobbyAdmin(p, lobby));
        player.openInventory(menu.inventory);
    }

    private void tuning(Player player, boolean weapons) {
        long revision = plugin.getTuningRevision();
        BooleanSupplier current = () -> plugin.getTuningRevision() == revision;
        ChestMenu menu = chests.create(player, weapons ? "Silah ayarları" : "Genel varsayılanlar", CONFIGURE, current);
        List<Setting> settings = weapons ? Setting.WEAPONS : Setting.GAME;
        int slot = 10;
        for (Setting setting : settings) {
            Number value = setting.effectiveValue();
            button(menu, slot++, Material.REPEATER, setting.label + " · " + value, (p, c) -> {
                plugin.saveTuning(java.util.Map.of(setting.path, setting.typed(setting.adjust(Double.parseDouble(value.toString()), c == ClickType.LEFT))));
                tuning(p, weapons);
            }, PLUS_MINUS + setting.step, "Uygulama için tüm lobiler boşta olmalı.");
        }
        if (!weapons) {
            int seconds = ConfigSettings.COUNTDOWN_SECS;
            number(menu, 19, "Geri sayım (sn) · 30'lu adım", seconds, 5, 600, 30, value -> {
                plugin.saveTuning(java.util.Map.of("countdown.seconds", value));
                tuning(player, false);
            });
        }
        button(menu, 40, Material.REDSTONE, "Varsayılanları yükle", (p, c) -> confirm(p, CONFIGURE, current,
                "Varsayılanları yükle", "Bu sayfadaki ayarlar paket varsayılanlarına döner.",
                () -> plugin.restoreTuning(settings.stream().map(setting -> setting.path).collect(Collectors.toList())),
                viewer -> tuning(viewer, weapons)));
        back(menu, p -> openAdmin(p, 0));
        player.openInventory(menu.inventory);
    }

    private void confirm(Player player, Predicate<Player> access, BooleanSupplier current, String label, String detail,
                         Runnable apply, Consumer<Player> returnTo) {
        ChestMenu menu = chests.create(player, "İşlemi onayla", access, current);
        button(menu, 22, Material.LIME_CONCRETE, label, (p, c) -> {
            apply.run();
            returnTo.accept(p);
        }, detail, "Uygulamak için tıkla.");
        back(menu, returnTo);
        player.openInventory(menu.inventory);
    }

    private void assertRegistered(PbLobby lobby) {
        if (lobbies.getLobby(lobby.getName()) != lobby) throw new IllegalStateException(Presentation.STALE);
    }

    private MenuState lobbyState(PbLobby lobby) {
        List<?> initial = lobby.menuState();
        long revision = plugin.getTuningRevision();
        return () -> plugin.getTuningRevision() == revision && lobbies.getLobby(lobby.getName()) == lobby
                && initial.equals(lobby.menuState());
    }

    private MenuState membershipState(Player player, PbLobby lobby) {
        UUID id = player.getUniqueId();
        Object membership = lobby == null ? null : lobby.getMembership(id);
        return () -> lobbies.getLobby(id) == lobby && (lobby == null || lobby.getMembership(id) == membership);
    }

    private interface MenuState extends BooleanSupplier {
        default MenuState and(MenuState other) {
            return () -> getAsBoolean() && other.getAsBoolean();
        }
    }

    private static void back(ChestMenu menu, Consumer<Player> back) {
        button(menu, 49, Material.ARROW, "Geri", (p, c) -> back.accept(p));
    }

    private static void pages(ChestMenu menu, int page, int count, IntConsumer open) {
        if (page > 0) button(menu, 45, Material.ARROW, "Önceki sayfa", (p, c) -> open.accept(page - 1));
        if ((page + 1) * PAGE_SIZE < count) button(menu, 53, Material.ARROW, "Sonraki sayfa", (p, c) -> open.accept(page + 1));
    }

    private static <E extends Enum<E>> E cycle(E[] values, E current, ClickType click) {
        return values[Math.floorMod(current.ordinal() + (click == ClickType.LEFT ? 1 : -1), values.length)];
    }

    private static void number(ChestMenu menu, int slot, String label, int value, int min, int max, int step,
                               IntConsumer update) {
        button(menu, slot, Material.REPEATER, label + " · " + value, (p, c) ->
                update.accept(Math.max(min, Math.min(max, value + (c == ClickType.LEFT ? step : -step)))),
                PLUS_MINUS + step, "Aralık · " + min + "–" + max);
    }
}
