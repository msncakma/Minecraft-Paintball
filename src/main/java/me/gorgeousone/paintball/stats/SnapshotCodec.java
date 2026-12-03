package me.gorgeousone.paintball.stats;

import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

final class SnapshotCodec {
    static final int MAX_BYTES = 2 * 1024 * 1024;

    static byte[] hash(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    static byte[] encode(EventSnapshot event) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(event.targetRounds == 0 ? 1 : 2);
            if (event.targetRounds != 0) out.writeInt(event.targetRounds);
            write(out, event.id.toString());
            write(out, event.session == null ? null : event.session.toString());
            write(out, event.kind);
            write(out, event.lobby);
            write(out, event.mode);
            write(out, event.arena);
            write(out, event.status);
            write(out, event.winningTeam);
            write(out, event.winner == null ? null : event.winner.toString());
            out.writeLong(event.started);
            out.writeLong(event.ended);
            out.writeInt(event.completedRounds);
            out.writeInt(event.emberScore);
            out.writeInt(event.iceScore);
            out.writeInt(event.participants.size());
            for (EventSnapshot.Participant p : event.participants) {
                write(out, p.id.toString());
                write(out, p.team);
                out.writeBoolean(p.departed);
                out.writeInt(p.games);
                out.writeInt(p.wins);
                out.writeInt(p.kills);
                out.writeInt(p.deaths);
                out.writeInt(p.revives);
                out.writeInt(p.guns.size());
                for (Map.Entry<String, EventSnapshot.Gun> entry : new TreeMap<>(p.guns).entrySet()) {
                    write(out, entry.getKey());
                    EventSnapshot.Gun gun = entry.getValue();
                    out.writeInt(gun.uses);
                    out.writeInt(gun.shots);
                    out.writeInt(gun.hits);
                }
            }
        }
        byte[] payload = bytes.toByteArray();
        if (payload.length > MAX_BYTES - 32) throw new IOException("Snapshot exceeds maximum size");
        bytes.write(hash(payload));
        return bytes.toByteArray();
    }

    static EventSnapshot decode(byte[] bytes) throws IOException {
        if (bytes.length < 36 || bytes.length > MAX_BYTES) throw new IOException("Journal size");
        byte[] payload = Arrays.copyOf(bytes, bytes.length - 32);
        if (!Arrays.equals(hash(payload), Arrays.copyOfRange(bytes, payload.length, bytes.length))) {
            throw new IOException("Journal checksum");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int version = in.readInt();
            if (version != 1 && version != 2) throw new IOException("Journal version");
            int targetRounds = version == 2 ? count(in, 50) : 0;
            if (version == 2 && targetRounds == 0) throw new IOException("Journal target");
            UUID id = uuid(in), session = uuid(in);
            String kind = read(in), lobby = read(in), mode = read(in), arena = read(in);
            String status = read(in), team = read(in);
            UUID winner = uuid(in);
            long started = in.readLong(), ended = in.readLong();
            int completed = in.readInt(), ember = in.readInt(), ice = in.readInt();
            int minimum = ended == EventSnapshot.UNKNOWN_END ? -1 : 0;
            if (completed < minimum || completed > 50 || ember < minimum || ice < minimum) {
                throw new IOException("Journal scores");
            }
            int size = count(in, EventSnapshot.MAX_PARTICIPANTS);
            List<EventSnapshot.Participant> participants = new ArrayList<>(size);
            Set<UUID> ids = new HashSet<>();
            for (int i = 0; i < size; i++) {
                UUID player = uuid(in);
                if (player == null || !ids.add(player)) throw new IOException("Journal player");
                String playerTeam = read(in);
                boolean departed = in.readBoolean();
                int games = count(in, Integer.MAX_VALUE), wins = count(in, games);
                int kills = count(in, Integer.MAX_VALUE), deaths = count(in, Integer.MAX_VALUE);
                int revives = count(in, Integer.MAX_VALUE), gunCount = count(in, 16);
                Map<String, EventSnapshot.Gun> guns = new HashMap<>();
                for (int g = 0; g < gunCount; g++) {
                    String gun = read(in);
                    EventSnapshot.Gun stats = new EventSnapshot.Gun(count(in, Integer.MAX_VALUE),
                            count(in, Integer.MAX_VALUE), count(in, Integer.MAX_VALUE));
                    if (guns.put(gun, stats) != null) throw new IOException("Duplicate gun");
                }
                participants.add(new EventSnapshot.Participant(player, playerTeam, departed, games,
                        wins, kills, deaths, revives, guns));
            }
            if (in.read() != -1 || id == null || !Set.of("ROUND", "SESSION", "LEGACY").contains(kind)
                    || !Set.of("COMPLETED", "ABORTED").contains(status)
                    || (ended == EventSnapshot.UNKNOWN_END && !status.equals("ABORTED"))) throw new IOException("Journal fields");
            return new EventSnapshot(id, session, kind, lobby, mode, arena, status, team, winner,
                    started, ended, completed, ember, ice, participants, targetRounds);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new IOException("Malformed journal fields", e);
        }
    }

    private static int count(DataInputStream in, int max) throws IOException {
        int value = in.readInt();
        if (value < 0 || value > max) throw new IOException("Journal count");
        return value;
    }

    private static UUID uuid(DataInputStream in) throws IOException {
        String value = read(in);
        return value == null ? null : UUID.fromString(value);
    }

    private static void write(DataOutputStream out, String value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) out.writeUTF(value);
    }

    private static String read(DataInputStream in) throws IOException {
        return in.readBoolean() ? in.readUTF() : null;
    }
}
