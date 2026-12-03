package me.gorgeousone.paintball.stats;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

/** Owns all stats I/O. A reservation ensures an active game can always enqueue its final result. */
public final class StatsService implements AutoCloseable {
    private static final int MAX_CACHE = 512;
    private static final int MAX_REQUESTS = 128;
    private static final long CACHE_MILLIS = 15_000;
    private final ScheduledExecutorService worker;
    private final int capacity;
    private final Logger log;
    private final Path root, journal, quarantine;
    private final String url, user, password, tlsMode;
    private final boolean remote;
    private final Queue<Write> writes = new ConcurrentLinkedQueue<>();
    private final AtomicInteger occupied = new AtomicInteger();
    private final AtomicInteger unjournaled = new AtomicInteger();
    private final Map<UUID, CacheEntry> cache = new LinkedHashMap<>(16, .75f, true);
    private final Set<UUID> reads = new LinkedHashSet<>();
    private volatile boolean ready, closing, quarantined, migrating;
    private boolean initialized;
    private volatile String health = "loading";
    private volatile String migration = "Geçiş henüz çalıştırılmadı.";
    private volatile boolean migrationRequested;
    private long retryAfter, pingAfter;
    private MariaStats db;
    private FileChannel lockChannel;
    private FileLock lock;

    public StatsService(Path root, String url, String user, String password, Logger log) {
        this(root, url, user, password, "verify-full", log, 64);
    }

    public StatsService(Path root, String url, String user, String password, String tlsMode, Logger log) {
        this(root, url, user, password, tlsMode, log, 64);
    }

    StatsService(Path root, String url, String user, String password, String tlsMode, Logger log, int capacity) {
        this.root = root;
        this.remote = url != null;
        this.url = url;
        this.user = user;
        this.password = password;
        this.tlsMode = tlsMode;
        this.log = log;
        this.capacity = capacity;
        String backend = remote ? "mariadb" : "local";
        journal = root.resolve(backend);
        quarantine = root.resolve(backend + "-quarantine");
        worker = Executors.newSingleThreadScheduledExecutor(task -> new Thread(task, "Paintball stats"));
        worker.scheduleWithFixedDelay(this::tick, 0, 100, TimeUnit.MILLISECONDS);
    }

    public boolean canStart() {
        return ready && !closing && !migrating && unjournaled.get() == 0 && occupied.get() < capacity;
    }

    public synchronized Ticket reserve() {
        if (!canStart()) return null;
        occupied.incrementAndGet();
        return new Ticket();
    }

    public static final class SessionTickets {
        public final Ticket session;
        public final Ticket firstRound;

        public SessionTickets(Ticket session, Ticket firstRound) {
            this.session = session;
            this.firstRound = firstRound;
        }
    }

    public synchronized SessionTickets reserveSession() {
        if (!canStart() || occupied.get() > capacity - 2) return null;
        occupied.addAndGet(2);
        return new SessionTickets(new Ticket(), new Ticket());
    }

    private static final class Write {
        final EventSnapshot event;
        final boolean start;

        Write(EventSnapshot event, boolean start) {
            this.event = event;
            this.start = start;
        }
    }

    public final class Ticket {
        private boolean used;
        private UUID started;

        public void checkpointStart(EventSnapshot snapshot) {
            if (used || started != null || snapshot.ended != EventSnapshot.UNKNOWN_END) {
                throw new IllegalStateException("Invalid stats start checkpoint");
            }
            started = snapshot.id;
            writes.add(new Write(snapshot, true));
        }

        public void submit(EventSnapshot snapshot) {
            if (used || (started != null && !started.equals(snapshot.id))) {
                throw new IllegalStateException("Invalid stats result ticket");
            }
            used = true;
            unjournaled.incrementAndGet();
            writes.add(new Write(snapshot, false));
        }

        public void cancel() {
            if (used || started != null) throw new IllegalStateException("Stats ticket already used");
            used = true;
            occupied.decrementAndGet();
        }
    }

    private static final class CacheEntry {
        final StatsView view;
        final long until;
        boolean dirty;

        CacheEntry(StatsView view) {
            this.view = view;
            until = System.currentTimeMillis() + CACHE_MILLIS;
        }
    }

    /** Callable by PAPI on any thread. A cache miss only queues a UUID. */
    public synchronized StatsView view(UUID id) {
        CacheEntry entry = cache.get(id);
        if (!closing && (entry == null || entry.dirty || (remote && entry.until < System.currentTimeMillis()))
                && reads.size() < MAX_REQUESTS) {
            reads.add(id);
        }
        String state = health;
        if (state.equals("synced") || state.equals("local")) {
            if (quarantined) state = "quarantine";
            else if (entry != null && (entry.dirty || unjournaled.get() > 0)) {
                state = remote ? "pending" : "local_pending";
            }
        }
        if (entry == null) {
            return new StatsView(state.equals("synced") || state.equals("local") ? "loading" : state, Map.of());
        }
        return state.equals("synced") || state.equals("local") ? entry.view : entry.view.withStatus(state + "_cached");
    }

    public String migrationStatus() { return migration; }

    public synchronized boolean requestMigration() {
        if (closing || migrationRequested || migrating) return false;
        migrationRequested = true;
        migration = "Geçiş sırada. Depo hazır ve oyunlar boşta olduğunda başlayacak.";
        return true;
    }

    private void tick() {
        try {
            initialize();
            append(8);
            if (remote && System.currentTimeMillis() >= retryAfter) sync();
            if (migrationRequested && occupied.get() == 0 && (!remote || "synced".equals(health))) migrate();
            if (!remote || "synced".equals(health)) refresh(4);
            if (!remote) health = "local";
            ready = true;
        } catch (IOException | RuntimeException e) {
            ready = false;
            setHealth("error", "İstatistik dosyalarına erişilemiyor. Kuyruk korunuyor, yeni turlar bekletiliyor.");
        }
    }

    private void initialize() throws IOException {
        if (initialized) return;
        Files.createDirectories(journal);
        Files.createDirectories(quarantine);
        if (lockChannel == null) {
            lockChannel = FileChannel.open(root.resolve(".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        }
        if (lock == null) lock = lockChannel.tryLock();
        if (lock == null) throw new IOException("Journal already open");
        forceDirectory(root);
        forceDirectory(root.getParent());
        try (DirectoryStream<Path> files = Files.newDirectoryStream(quarantine)) {
            quarantined = files.iterator().hasNext();
        }
        recoverInterrupted();
        if (remote) {
            int pending = 0;
            try (DirectoryStream<Path> entries = Files.newDirectoryStream(journal, "*.pb")) {
                for (Path entry : entries) pending = Math.addExact(pending, 1);
            }
            occupied.set(pending);
        }
        initialized = true;
        ready = true;
        if (!remote) health = "local";
    }

    private void recoverInterrupted() throws IOException {
        Map<Path, EventSnapshot> sessions = new LinkedHashMap<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(journal, "*.open")) {
            for (Path path : entries) {
                JournalRecord record = readRecord(path, ".open");
                if (record == null) continue;
                EventSnapshot start = record.event;
                Path result = journal.resolve(start.id + ".pb");
                JournalRecord existing;
                try {
                    existing = readRecord(result, ".pb");
                } catch (NoSuchFileException e) {
                    existing = null;
                }
                if (existing == null) {
                    if (start.kind.equals("SESSION")) {
                        sessions.put(path, start);
                        continue;
                    }
                    publish(result, record.bytes);
                }
                deleteCheckpoint(path);
            }
        }
        for (var entry : sessions.entrySet()) {
            EventSnapshot start = entry.getValue();
            publish(journal.resolve(start.id + ".pb"), SnapshotCodec.encode(recoverSession(start)));
            deleteCheckpoint(entry.getKey());
        }
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(journal, "*.part")) {
            for (Path path : entries) moveToQuarantine(path, "interrupted-write");
        }
    }

    private void deleteCheckpoint(Path path) throws IOException {
        Files.delete(path);
        forceDirectory(journal);
    }

    private EventSnapshot recoverSession(EventSnapshot start) throws IOException {
        Map<UUID, EventSnapshot> children = new HashMap<>();
        if (remote) {
            try {
                openDatabase();
                for (EventSnapshot child : db.sessionRounds(start.id)) children.put(child.id, child);
            } catch (SQLException e) {
                throw new IOException("Session recovery requires access to synced rounds", e);
            }
        }
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(journal, "*.pb")) {
            for (Path path : entries) {
                JournalRecord record = readRecord(path, ".pb");
                if (record == null) continue;
                EventSnapshot child = record.event;
                if (start.id.equals(child.session) && child.kind.equals("ROUND")) {
                    children.putIfAbsent(child.id, child);
                }
            }
        }
        return SessionRecovery.reconcile(start, children.values());
    }

    private static final class JournalRecord {
        final EventSnapshot event;
        final byte[] bytes;

        JournalRecord(EventSnapshot event, byte[] bytes) {
            this.event = event;
            this.bytes = bytes;
        }
    }

    private JournalRecord readRecord(Path path, String suffix) throws IOException {
        try {
            byte[] bytes = readBounded(path);
            EventSnapshot event;
            try {
                event = SnapshotCodec.decode(bytes);
            } catch (IOException e) {
                throw new MalformedRecord(e.getMessage());
            }
            if (!path.getFileName().toString().equals(event.id + suffix)
                    || (suffix.equals(".open") && event.ended != EventSnapshot.UNKNOWN_END)
                    || (suffix.equals(".pb") && event.targetRounds != 0)) {
                throw new MalformedRecord("Journal checkpoint or ID");
            }
            return new JournalRecord(event, bytes);
        } catch (MalformedRecord e) {
            moveToQuarantine(path, suffix.equals(".open") ? "malformed-start" : "malformed");
            return null;
        }
    }

    private static final class MalformedRecord extends IOException {
        MalformedRecord(String reason) { super(reason); }
    }

    private void append(int limit) throws IOException {
        boolean appendedResult = false;
        for (int i = 0; i < limit; i++) {
            Write write = writes.peek();
            if (write == null) break;
            EventSnapshot event = write.event;
            Path started = journal.resolve(event.id + ".open");
            Path path = write.start ? started : journal.resolve(event.id + ".pb");
            publish(path, SnapshotCodec.encode(event));
            if (!write.start) {
                Files.deleteIfExists(started);
                forceDirectory(journal);
                if (!remote && event.kind.equals("ROUND") && event.status.equals("COMPLETED")) invalidate(event);
                if (!remote) occupied.decrementAndGet();
                appendedResult = true;
            }
            writes.remove();
            if (!write.start) unjournaled.decrementAndGet();
        }
        if (appendedResult && health.equals("synced")) health = "pending";
    }

    private void sync() throws IOException {
        try {
            openDatabase();
            boolean drained = true;
            try (DirectoryStream<Path> entries = Files.newDirectoryStream(journal, "*.pb")) {
                int processed = 0;
                for (Path path : entries) {
                    if (processed++ == 8) {
                        drained = false;
                        break;
                    }
                    JournalRecord record = readRecord(path, ".pb");
                    if (record == null) {
                        occupied.decrementAndGet();
                        continue;
                    }
                    EventSnapshot event = record.event;
                    try {
                        db.store(event, SnapshotCodec.hash(record.bytes));
                    } catch (MariaStats.SnapshotConflict e) {
                        moveToQuarantine(path, "conflict");
                        occupied.decrementAndGet();
                        continue;
                    }
                    Files.delete(path);
                    occupied.decrementAndGet();
                    forceDirectory(journal);
                    if (event.kind.equals("ROUND") && event.status.equals("COMPLETED")) invalidate(event);
                }
            }
            if (drained) {
                long now = System.currentTimeMillis();
                if (now >= pingAfter) {
                    db.ping();
                    pingAfter = now + 2000;
                }
                health = "synced";
            } else {
                health = "pending";
            }
        } catch (SQLException e) {
            retryAfter = System.currentTimeMillis() + 2000;
            pingAfter = 0;
            setHealth("offline", "MariaDB erişilemiyor. Sonuçlar yerel yazım günlüğünde bekliyor.");
        }
    }

    private void openDatabase() throws SQLException, IOException {
        if (db == null) {
            if (user == null || user.isBlank() || password == null || password.isEmpty()
                    || !url.matches("jdbc:mariadb://(?:[A-Za-z0-9.-]+|\\[[0-9a-fA-F:]+\\])(?::[0-9]{1,5})?/[A-Za-z0-9_]+")
                    || !Set.of("verify-full", "disable").contains(tlsMode)) {
                throw new SQLException("MariaDB runtime settings missing or invalid");
            }
            db = new MariaStats(url + "?connectTimeout=1000&socketTimeout=2000&sslMode=" + tlsMode, user, password);
        }
        db.initialize();
    }

    private void moveToQuarantine(Path path, String reason) throws IOException {
        Path destination = quarantine.resolve(path.getFileName() + "." + reason + "." + UUID.randomUUID());
        Files.move(path, destination, StandardCopyOption.ATOMIC_MOVE);
        forceDirectory(quarantine);
        forceDirectory(journal);
        quarantined = true;
        log.severe("İstatistik kaydı karantinada (" + reason + ") " + destination.getFileName());
    }

    private void setHealth(String state, String message) {
        if (!health.equals(state)) log.warning(message);
        health = state;
    }

    private synchronized void invalidate(EventSnapshot event) {
        for (EventSnapshot.Participant p : event.participants) {
            CacheEntry entry = cache.get(p.id);
            if (entry != null) {
                entry.dirty = true;
                if (reads.size() < MAX_REQUESTS) reads.add(p.id);
            }
        }
    }

    private synchronized UUID nextRead() {
        Iterator<UUID> iterator = reads.iterator();
        if (!iterator.hasNext()) return null;
        UUID id = iterator.next();
        iterator.remove();
        return id;
    }

    private void refresh(int limit) throws IOException {
        for (int i = 0; i < limit; i++) {
            UUID id = nextRead();
            if (id == null) return;
            StatsView result;
            try {
                result = remote ? db.read(id) : readLocal(id);
            } catch (IOException e) {
                synchronized (this) {
                    if (reads.size() < MAX_REQUESTS) reads.add(id);
                }
                throw e;
            } catch (SQLException e) {
                retryAfter = System.currentTimeMillis() + 2000;
                pingAfter = 0;
                setHealth("offline", "MariaDB istatistikleri okunamadı.");
                return;
            }
            synchronized (this) {
                cache.put(id, new CacheEntry(result));
                if (cache.size() > MAX_CACHE) cache.remove(cache.keySet().iterator().next());
            }
        }
    }

    private StatsView readLocal(UUID id) throws IOException {
        StatsView.Totals totals = new StatsView.Totals();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(journal, "*.pb")) {
            for (Path path : entries) {
                JournalRecord record = readRecord(path, ".pb");
                if (record == null) continue;
                EventSnapshot event = record.event;
                if (event.kind.equals("LEGACY") || (event.kind.equals("ROUND") && event.status.equals("COMPLETED"))) {
                    for (EventSnapshot.Participant p : event.participants) {
                        if (p.id.equals(id)) totals.add(p);
                    }
                }
            }
        }
        return totals.view("local");
    }

    private void migrate() {
        synchronized (this) {
            if (closing || occupied.get() != 0) return;
            migrating = true;
        }
        migration = "Geçiş çalışıyor.";
        try {
            migration = LegacyMigration.run(root, this::importLegacy, log);
        } catch (IOException | SQLException | RuntimeException e) {
            migration = "Geçiş kesildi. Yedekleri ve erişimi kontrol edip confirm ile yeniden çalıştırın.";
        } finally {
            migrationRequested = false;
            migrating = false;
        }
    }

    private boolean importLegacy(EventSnapshot event, byte[] fingerprint) throws IOException, SQLException {
        try {
            if (remote) db.store(event, fingerprint);
            else publish(journal.resolve(event.id + ".pb"), SnapshotCodec.encode(event));
            invalidate(event);
            return true;
        } catch (MariaStats.SnapshotConflict | FileAlreadyExistsException e) {
            return false;
        }
    }

    static byte[] readBounded(Path path) throws IOException {
        try (var in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = in.readNBytes(SnapshotCodec.MAX_BYTES + 1);
            if (bytes.length > SnapshotCodec.MAX_BYTES) throw new MalformedRecord("File exceeds size limit");
            return bytes;
        }
    }

    static void publish(Path path, byte[] bytes) throws IOException {
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            if (!Arrays.equals(bytes, readBounded(path))) throw new FileAlreadyExistsException(path.toString());
            forceDirectory(path.getParent());
            return;
        }
        Path temp = path.resolveSibling(path.getFileName() + ".part");
        try (FileChannel file = FileChannel.open(temp, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) file.write(buffer);
            file.force(true);
        }
        Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE);
        forceDirectory(path.getParent());
    }

    private static void forceDirectory(Path directory) throws IOException {
        try (FileChannel file = FileChannel.open(directory, StandardOpenOption.READ)) {
            file.force(true);
        }
    }

    @Override
    public synchronized void close() {
        if (closing) return;
        closing = true;
        worker.execute(() -> {
            try {
                initialize();
                append(2 * capacity);
            } catch (IOException | RuntimeException e) {
                log.severe("Kapanışta istatistik yazım günlüğü kaydedilemedi. Bellekte kalan kayıt: " + unjournaled.get());
            } finally {
                if (db != null) db.close();
                try {
                    if (lock != null) lock.close();
                    if (lockChannel != null) lockChannel.close();
                } catch (IOException e) {
                    log.warning("İstatistik yazım günlüğü kilidi kapatılamadı.");
                }
            }
        });
        worker.shutdown();
    }

    boolean awaitClosed(long seconds) throws InterruptedException {
        return worker.awaitTermination(seconds, TimeUnit.SECONDS);
    }
}
