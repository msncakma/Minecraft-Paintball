package me.gorgeousone.paintball.stats;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.events.Event;
import org.yaml.snakeyaml.representer.Representer;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.SQLException;
import java.util.*;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Explicit import of a staged copy. Source files and content-addressed backups are retained. */
final class LegacyMigration {
    private static final Pattern NAME = Pattern.compile(
            "(?:[A-Za-z0-9_]{1,16})?([0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12})\\.yml");
    private static final Set<String> FIELDS = Set.of("games-played", "games-won", "kills", "deaths", "revives", "gun-stats");
    private static final Set<String> GUNS = Set.of("rifle", "shotgun", "machine-gun");
    private static final Set<String> GUN_FIELDS = Set.of("times-used", "shots-fired", "bullet-hits");

    interface Importer {
        boolean store(EventSnapshot snapshot, byte[] fingerprint) throws SQLException, IOException;
    }

    static String run(Path root, Importer importer, Logger log) throws IOException, SQLException {
        Path input = root.resolve("legacy-import");
        if (!Files.isDirectory(input, LinkOption.NOFOLLOW_LINKS)) return "legacy-import dizini bulunamadı.";
        Path backups = Files.createDirectories(root.resolve("legacy-backup"));
        Path quarantine = Files.createDirectories(root.resolve("legacy-quarantine"));
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(input, "*.yml")) {
            for (Path path : entries) {
                if (files.size() == 4096) return "En fazla 4096 YAML dosyasını aynı anda hazırlayın.";
                files.add(path);
            }
        }
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        DumperOptions dumper = new DumperOptions();
        Yaml yaml = new Yaml(new SafeConstructor(options), new Representer(dumper), dumper, options);
        Map<UUID, List<Candidate>> groups = new LinkedHashMap<>();
        Set<UUID> invalid = new HashSet<>();
        int rejected = 0;
        for (Path path : files) {
            var matcher = NAME.matcher(path.getFileName().toString());
            UUID id = matcher.matches() ? UUID.fromString(matcher.group(1)) : null;
            byte[] raw;
            try {
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Not a regular file");
                raw = StatsService.readBounded(path);
            } catch (IOException e) {
                if (id != null) invalid.add(id);
                rejected++;
                log.warning("Geçiş kaynağı okunamadı. UUID " + id);
                continue;
            }
            byte[] hash = SnapshotCodec.hash(raw);
            String fingerprint = hex(hash);
            Path backup = backups.resolve(fingerprint + ".yml");
            StatsService.publish(backup, raw);
            try {
                if (id == null || raw.length > 65536) throw new IllegalArgumentException("Invalid source");
                EventSnapshot.Participant totals = parse(id, load(yaml, raw));
                UUID record = UUID.nameUUIDFromBytes(("paintball-legacy-" + id).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                EventSnapshot snapshot = new EventSnapshot(record, null, "LEGACY", "", "", fingerprint,
                        "COMPLETED", null, null, 0, 0, 0, 0, 0, List.of(totals));
                groups.computeIfAbsent(id, ignored -> new ArrayList<>()).add(new Candidate(snapshot, hash, backup));
            } catch (IllegalArgumentException | YAMLException e) {
                if (id != null) invalid.add(id);
                StatsService.publish(quarantine.resolve(fingerprint + ".invalid.yml"), raw);
                log.warning("Geçersiz YAML geçiş kaynağı. UUID " + id + " SHA-256 " + fingerprint);
                rejected++;
            }
        }

        int accepted = 0;
        int conflicts = 0;
        for (var group : groups.entrySet()) {
            List<Candidate> candidates = group.getValue();
            Candidate first = candidates.get(0);
            boolean ambiguous = invalid.contains(group.getKey())
                    || candidates.stream().anyMatch(candidate -> !Arrays.equals(first.hash, candidate.hash));
            if (!ambiguous && importer.store(first.snapshot, first.hash)) {
                accepted++;
                continue;
            }
            conflicts++;
            for (Candidate candidate : candidates) {
                StatsService.publish(quarantine.resolve(group.getKey() + "-" + candidate.backup.getFileName()),
                        StatsService.readBounded(candidate.backup));
            }
            log.warning("Çelişen YAML geçiş kaynağı. UUID " + group.getKey());
        }
        return "Geçiş tamamlandı. Kabul edilen veya önceden kayıtlı UUID " + accepted
                + ", çelişen UUID " + conflicts + ", geçersiz dosya " + rejected + ".";
    }

    private static Object load(Yaml yaml, byte[] bytes) {
        String source = new String(bytes, StandardCharsets.UTF_8);
        int depth = 0;
        for (Event event : yaml.parse(new StringReader(source))) {
            switch (event.getEventId()) {
                case Alias:
                case SequenceStart:
                    throw new IllegalArgumentException("Unsupported YAML structure");
                case MappingStart:
                    if (++depth > 3) throw new IllegalArgumentException("Nested YAML");
                    break;
                case MappingEnd:
                    depth--;
                    break;
                default:
                    break;
            }
        }
        return yaml.load(source);
    }

    private static EventSnapshot.Participant parse(UUID id, Object document) {
        Map<?, ?> values = mapping(document, FIELDS);
        for (String key : List.of("games-played", "games-won", "kills", "deaths")) {
            if (!values.containsKey(key)) throw new IllegalArgumentException("Missing total");
        }
        int games = number(values, "games-played"), wins = number(values, "games-won");
        if (wins > games) throw new IllegalArgumentException("Invalid wins");
        Map<String, EventSnapshot.Gun> guns = new HashMap<>();
        if (values.containsKey("gun-stats")) {
            for (var entry : mapping(values.get("gun-stats"), GUNS).entrySet()) {
                Map<?, ?> counts = mapping(entry.getValue(), GUN_FIELDS);
                int uses = number(counts, "times-used");
                if (uses > games) throw new IllegalArgumentException("Invalid gun uses");
                guns.put(entry.getKey().toString().replace('-', '_'), new EventSnapshot.Gun(uses,
                        number(counts, "shots-fired"), number(counts, "bullet-hits")));
            }
        }
        return new EventSnapshot.Participant(id, null, false, games, wins, number(values, "kills"),
                number(values, "deaths"), number(values, "revives"), guns);
    }

    private static Map<?, ?> mapping(Object value, Set<String> fields) {
        if (!(value instanceof Map) || !fields.containsAll(((Map<?, ?>) value).keySet())) {
            throw new IllegalArgumentException("Unexpected YAML fields");
        }
        return (Map<?, ?>) value;
    }

    private static int number(Map<?, ?> values, String key) {
        if (!values.containsKey(key)) return 0;
        Object value = values.get(key);
        if (!(value instanceof Integer) || (int) value < 0) throw new IllegalArgumentException("Invalid total");
        return (int) value;
    }

    private static String hex(byte[] bytes) {
        StringBuilder value = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) value.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return value.toString();
    }

    private static final class Candidate {
        final EventSnapshot snapshot;
        final byte[] hash;
        final Path backup;

        Candidate(EventSnapshot snapshot, byte[] hash, Path backup) {
            this.snapshot = snapshot;
            this.hash = hash;
            this.backup = backup;
        }
    }
}
