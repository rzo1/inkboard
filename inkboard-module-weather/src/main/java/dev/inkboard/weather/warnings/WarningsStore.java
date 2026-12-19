package dev.inkboard.weather.warnings;

import dev.inkboard.weather.io.AtomicFiles;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The last successful warnings fetch per location as a small JSON file in the data directory
 * ({@code <data>/weather/dwd-warnings-<lat>_<lon>.json}), written atomically, so a restart renders the last known
 * state at once. Format:
 * <pre>
 * {"format":"inkboard-dwd-warnings","version":1,"location":"49.070_9.150","fetchedAt":"2026-12-08T12:20:00Z",
 *  "warnings":[{"id":"...","eventCode":"52","event":"STURMBÖEN","group":"WIND","kind":"WARNING","level":2,...}]}
 * </pre>
 * An unreadable or corrupt file is logged and ignored (the next fetch replaces it).
 */
public final class WarningsStore {

    static final String FORMAT = "inkboard-dwd-warnings";
    static final int VERSION = 1;

    private static final System.Logger LOG = System.getLogger(WarningsStore.class.getName());

    private final Path directory;

    public WarningsStore(Path directory) {
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    public Path fileFor(LocationKey location) {
        return directory.resolve("dwd-warnings-" + location.id() + ".json");
    }

    public void save(LocationKey location, WarningSet set) throws IOException {
        AtomicFiles.write(fileFor(location), serialize(location, set).getBytes(StandardCharsets.UTF_8));
    }

    public Optional<WarningSet> load(LocationKey location) {
        Path file = fileFor(location);
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Cannot read cached warnings " + file + ": " + e);
            return Optional.empty();
        }
        try {
            return Optional.of(deserialize(location, text));
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Ignoring corrupt cached warnings " + file + ": " + e);
            return Optional.empty();
        }
    }

    static String serialize(LocationKey location, WarningSet set) {
        JsonArrayBuilder warnings = Json.createArrayBuilder();
        for (Warning w : set.warnings()) {
            JsonObjectBuilder json = Json.createObjectBuilder()
                    .add("id", w.id())
                    .add("event", w.event())
                    .add("group", w.group().name())
                    .add("kind", w.kind().name())
                    .add("level", w.level())
                    .add("headline", w.headline())
                    .add("description", w.description())
                    .add("instruction", w.instruction())
                    .add("sent", w.sent().toString())
                    .add("onset", w.onset().toString())
                    .add("areaName", w.areaName());
            put(json, "eventCode", w.eventCode());
            put(json, "expires", w.expires() == null ? null : w.expires().toString());
            if (w.warnCellId() != null) {
                json.add("warnCellId", w.warnCellId());
            }
            warnings.add(json);
        }
        return Json.createObjectBuilder()
                .add("format", FORMAT)
                .add("version", VERSION)
                .add("location", location.id())
                .add("fetchedAt", set.fetchedAt().toString())
                .add("warnings", warnings)
                .build().toString();
    }

    static WarningSet deserialize(LocationKey location, String text) {
        JsonObject root;
        try (JsonReader reader = Json.createReader(new StringReader(text))) {
            root = reader.readObject();
        }
        if (!FORMAT.equals(root.getString("format", null)) || root.getInt("version", -1) != VERSION) {
            throw new IllegalArgumentException("not a warnings cache file of version " + VERSION);
        }
        if (!location.id().equals(root.getString("location", null))) {
            throw new IllegalArgumentException("file is for location " + root.getString("location", null));
        }
        List<Warning> warnings = new ArrayList<>();
        for (JsonValue value : root.getJsonArray("warnings")) {
            JsonObject w = value.asJsonObject();
            String expires = optional(w, "expires");
            JsonValue cell = w.get("warnCellId");
            warnings.add(new Warning(w.getString("id"), optional(w, "eventCode"), w.getString("event"),
                    WarningGroup.valueOf(w.getString("group")), WarningKind.valueOf(w.getString("kind")),
                    w.getInt("level"), w.getString("headline"), w.getString("description"),
                    w.getString("instruction"), Instant.parse(w.getString("sent")),
                    Instant.parse(w.getString("onset")), expires == null ? null : Instant.parse(expires),
                    w.getString("areaName"), cell instanceof JsonNumber number ? number.longValue() : null));
        }
        return new WarningSet(Instant.parse(root.getString("fetchedAt")), warnings);
    }

    private static void put(JsonObjectBuilder json, String key, String value) {
        if (value != null) {
            json.add(key, value);
        }
    }

    private static String optional(JsonObject json, String key) {
        return json.get(key) instanceof JsonString text ? text.getString() : null;
    }
}
