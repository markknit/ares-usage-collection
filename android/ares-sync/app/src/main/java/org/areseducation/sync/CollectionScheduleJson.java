package org.areseducation.sync;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

final class CollectionScheduleJson {
    static final int MAX_BYTES = 64 * 1024;
    private static final int MAX_COLLECTIONS = 600;
    private static final Pattern YEAR = Pattern.compile("20[0-9]{2}");
    private static final Pattern ID = Pattern.compile("20[0-9]{2}-Q[1-3]-(MID|END)");
    private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

    private CollectionScheduleJson() {
    }

    static String read(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int bytes;
        while ((bytes = input.read(buffer)) != -1) {
            if (bytes > MAX_BYTES - output.size()) {
                throw new IOException("Collection schedule is too large.");
            }
            output.write(buffer, 0, bytes);
        }
        return StandardCharsets.UTF_8.newDecoder()
                .decode(ByteBuffer.wrap(output.toByteArray())).toString();
    }

    static CollectionSchedule parse(String json) throws IOException {
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new IOException("Collection schedule is too large.");
        }
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            String schoolYear = "";
            String zone = "";
            List<CollectionSchedule.Collection> collections = new ArrayList<>();
            Set<String> fields = new HashSet<>();
            reader.beginObject();
            while (reader.hasNext()) {
                switch (field(reader, fields)) {
                    case "school_year": schoolYear = string(reader); break;
                    case "timezone": zone = string(reader); break;
                    case "collections": readCollections(reader, collections); break;
                    default: throw invalid();
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT || !YEAR.matcher(schoolYear).matches()
                    || collections.isEmpty() || collections.get(0).dueDate.getYear() != Integer.parseInt(schoolYear)
                    || !ZoneId.getAvailableZoneIds().contains(zone)) {
                throw invalid();
            }
            return new CollectionSchedule(ZoneId.of(zone), collections);
        } catch (IllegalStateException | DateTimeException e) {
            throw invalid();
        }
    }

    private static void readCollections(JsonReader reader, List<CollectionSchedule.Collection> collections)
            throws IOException {
        Set<String> ids = new HashSet<>();
        LocalDate previous = LocalDate.MIN;
        reader.beginArray();
        while (reader.hasNext()) {
            if (collections.size() >= MAX_COLLECTIONS) {
                throw invalid();
            }
            String id = "";
            String label = "";
            String rawDate = "";
            Set<String> fields = new HashSet<>();
            reader.beginObject();
            while (reader.hasNext()) {
                switch (field(reader, fields)) {
                    case "id": id = string(reader); break;
                    case "label": label = string(reader); break;
                    case "due_date": rawDate = string(reader); break;
                    default: throw invalid();
                }
            }
            reader.endObject();
            if (!ID.matcher(id).matches() || !ids.add(id) || label.codePoints().allMatch(Character::isWhitespace)
                    || label.length() > 120 || label.chars().anyMatch(Character::isISOControl)
                    || !DATE.matcher(rawDate).matches() || !rawDate.startsWith(id.substring(0, 4))) {
                throw invalid();
            }
            LocalDate date = LocalDate.parse(rawDate);
            if (!date.isAfter(previous)) {
                throw invalid();
            }
            collections.add(new CollectionSchedule.Collection(id, label, date));
            previous = date;
        }
        reader.endArray();
    }

    private static String field(JsonReader reader, Set<String> fields) throws IOException {
        String field = reader.nextName();
        if (!fields.add(field)) {
            throw invalid();
        }
        return field;
    }

    private static String string(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.STRING) {
            throw invalid();
        }
        return reader.nextString();
    }

    private static IOException invalid() {
        return new IOException("Invalid collection schedule.");
    }
}
