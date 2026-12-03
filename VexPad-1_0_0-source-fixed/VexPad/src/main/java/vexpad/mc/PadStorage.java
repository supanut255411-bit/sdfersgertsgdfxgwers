package vexpad.mc;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import org.slf4j.Logger;

import vexpad.core.Pad;
import vexpad.core.PadRegistry;
import vexpad.core.Settings;

/** JSON persistence: global settings in config/vexpad.json, pads per world in {@code <world>/vexpad/pads.json}. */
final class PadStorage {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** Wrapper so the file can grow new top-level keys later. */
    private static final class Doc {
        int version = 1;
        List<Pad> pads = new ArrayList<>();
    }

    private PadStorage() {
    }

    static Settings loadSettings(Path file, Logger log) {
        Settings s = new Settings();
        if (Files.isRegularFile(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                Settings read = GSON.fromJson(r, Settings.class);
                if (read != null) s = read;
            } catch (IOException | JsonParseException e) {
                log.warn("Could not read {} ({}); using defaults.", file, e.getMessage());
            }
        }
        s.sanitize();
        // write back so every key (including ones added by newer versions) is visible to the admin
        try {
            writeAtomic(file, GSON.toJson(s));
        } catch (IOException e) {
            log.warn("Could not write {}: {}", file, e.getMessage());
        }
        return s;
    }

    static List<Pad> loadPads(Path file, Settings cfg, Logger log) {
        List<Pad> out = new ArrayList<>();
        if (!Files.isRegularFile(file)) return out;
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Doc doc = GSON.fromJson(r, Doc.class);
            if (doc == null || doc.pads == null) return out;
            PadRegistry probe = new PadRegistry();
            for (Pad p : doc.pads) {
                if (p == null) continue;
                String bad = p.sanitize(cfg);
                if (bad == null) bad = probe.add(p);
                if (bad != null) {
                    log.warn("Skipping pad '{}' from {}: {}", p.name, file.getFileName(), bad);
                    continue;
                }
                out.add(p);
            }
        } catch (IOException | JsonParseException e) {
            // keep the broken file for the admin instead of silently overwriting it on the next save
            Path backup = file.resolveSibling(file.getFileName() + ".broken");
            try {
                Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                // best effort
            }
            log.error("Could not read {} ({}). A copy was kept as {}.", file, e.getMessage(), backup.getFileName());
        }
        return out;
    }

    static void savePads(Path file, Collection<Pad> pads) throws IOException {
        Doc doc = new Doc();
        doc.pads = new ArrayList<>(pads);
        writeAtomic(file, GSON.toJson(doc));
    }

    private static void writeAtomic(Path file, String json) throws IOException {
        Path dir = file.toAbsolutePath().getParent();
        if (dir != null) Files.createDirectories(dir);
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, json, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
