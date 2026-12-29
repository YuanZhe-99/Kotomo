import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Compiles Kotomo's built-in Japanese dictionary seed (and optional JMdict / pitch / Chinese gloss
 * tables) into a compact, read-only binary index (`jp_dict.kdic`) for sub-millisecond O(log N)
 * lookups without heap bloat.
 *
 * <p>Usage:
 * {@code java lexicon/BuildJpDict.java <output.kdic> [--seed lexicon/jp-dict-seed.json] [--jmdict <zipOrJson>] [--pitch <tsv>] [--zh <tsv>]}
 */
public final class BuildJpDict {
    private static final byte[] MAGIC = {'K', 'J', 'P', 'D'};
    private static final int VERSION = 1;
    private static final int HEADER_BYTES = 32;

    record Reading(String kana, List<Integer> pitches, boolean primary) {}

    record Sense(String zh, String en, List<String> readings) {}

    record Entry(
            String lemma,
            String pos,
            String transitivity,
            List<String> surfaces,
            List<Reading> readings,
            List<Sense> senses) {}

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: BuildJpDict <output.kdic> [--seed path] [--jmdict path] [--pitch tsv] [--zh tsv]");
            System.exit(2);
        }
        Path outPath = Path.of(args[0]);
        Path seedPath = Path.of("lexicon", "jp-dict-seed.json");
        Path jmdictPath = null;
        Path pitchPath = null;
        Path zhPath = null;

        for (int i = 1; i < args.length; i++) {
            switch (args[i]) {
                case "--seed" -> seedPath = Path.of(args[++i]);
                case "--jmdict" -> jmdictPath = Path.of(args[++i]);
                case "--pitch" -> pitchPath = Path.of(args[++i]);
                case "--zh" -> zhPath = Path.of(args[++i]);
                default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
            }
        }

        List<Entry> seedEntries = loadSeed(seedPath);
        Map<String, List<Integer>> extraPitches = pitchPath != null ? loadPitchTsv(pitchPath) : Map.of();
        Map<String, String> extraZh = zhPath != null ? loadZhTsv(zhPath) : Map.of();

        List<Entry> merged = new ArrayList<>(seedEntries);
        Set<String> seenKeys = new LinkedHashSet<>();
        for (Entry e : seedEntries) {
            for (Reading r : e.readings()) {
                seenKeys.add(e.lemma() + "\t" + r.kana());
            }
        }

        if (jmdictPath != null && Files.exists(jmdictPath)) {
            merged.addAll(loadJmdict(jmdictPath, seenKeys, extraPitches, extraZh));
        }

        byte[] binary = encode(merged);
        if (outPath.getParent() != null) Files.createDirectories(outPath.getParent());
        Path tmp = Path.of(outPath.toString() + ".tmp");
        Files.write(tmp, binary);
        Files.move(tmp, outPath, StandardCopyOption.REPLACE_EXISTING);
        System.out.printf("BuildJpDict: wrote %s (%d entries, %d bytes)%n", outPath, merged.size(), binary.length);
    }

    @SuppressWarnings("unchecked")
    private static List<Entry> loadSeed(Path seedPath) throws IOException {
        String text = Files.readString(seedPath, StandardCharsets.UTF_8);
        Map<String, Object> root = (Map<String, Object>) MiniJson.parse(text);
        List<Object> rawEntries = (List<Object>) root.get("entries");
        if (rawEntries == null) throw new IOException("Missing entries in " + seedPath);
        List<Entry> out = new ArrayList<>(rawEntries.size());
        for (Object item : rawEntries) {
            Map<String, Object> m = (Map<String, Object>) item;
            String lemma = (String) m.get("lemma");
            String pos = (String) m.getOrDefault("pos", "");
            String transitivity = (String) m.getOrDefault("transitivity", "");
            List<String> surfaces = ((List<Object>) m.getOrDefault("surfaces", List.of())).stream()
                    .map(Object::toString).toList();
            List<Reading> readings = new ArrayList<>();
            for (Object rObj : (List<Object>) m.getOrDefault("readings", List.of())) {
                Map<String, Object> rm = (Map<String, Object>) rObj;
                String kana = (String) rm.get("kana");
                boolean primary = Boolean.TRUE.equals(rm.get("primary"));
                List<Integer> pitches = new ArrayList<>();
                for (Object pObj : (List<Object>) rm.getOrDefault("pitches", List.of())) {
                    pitches.add(((Number) pObj).intValue());
                }
                readings.add(new Reading(kana, pitches, primary));
            }
            List<Sense> senses = new ArrayList<>();
            for (Object sObj : (List<Object>) m.getOrDefault("senses", List.of())) {
                Map<String, Object> sm = (Map<String, Object>) sObj;
                String zh = (String) sm.getOrDefault("zh", "");
                String en = (String) sm.getOrDefault("en", "");
                List<String> sReadings = ((List<Object>) sm.getOrDefault("readings", List.of())).stream()
                        .map(Object::toString).toList();
                senses.add(new Sense(zh, en, sReadings));
            }
            out.add(new Entry(lemma, pos, transitivity, surfaces, readings, senses));
        }
        return out;
    }

    private static Map<String, List<Integer>> loadPitchTsv(Path path) throws IOException {
        Map<String, List<Integer>> map = new HashMap<>();
        for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] cols = line.split("\t");
            if (cols.length < 3) continue;
            String key = cols[0].trim() + "\t" + cols[1].trim();
            List<Integer> pitches = new ArrayList<>();
            for (String num : cols[2].trim().split("[,;]")) {
                try {
                    int n = Integer.parseInt(num.trim());
                    if (n >= 0 && n <= 32) pitches.add(n);
                } catch (NumberFormatException ignored) {}
            }
            if (!pitches.isEmpty()) map.put(key, pitches);
        }
        return map;
    }

    private static Map<String, String> loadZhTsv(Path path) throws IOException {
        Map<String, String> map = new HashMap<>();
        for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] cols = line.split("\t", 3);
            if (cols.length >= 2) {
                map.putIfAbsent(cols[0].trim(), cols[1].trim());
            }
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    private static List<Entry> loadJmdict(
            Path path,
            Set<String> seenKeys,
            Map<String, List<Integer>> extraPitches,
            Map<String, String> extraZh) throws IOException {
        String json;
        if (path.toString().endsWith(".zip")) {
            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
                ZipEntry ze;
                String found = null;
                while ((ze = zis.getNextEntry()) != null) {
                    if (ze.getName().endsWith(".json")) {
                        found = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                        break;
                    }
                }
                if (found == null) return List.of();
                json = found;
            }
        } else {
            json = Files.readString(path, StandardCharsets.UTF_8);
        }
        Map<String, Object> root = (Map<String, Object>) MiniJson.parse(json);
        List<Object> words = (List<Object>) root.get("words");
        if (words == null) return List.of();
        List<Entry> out = new ArrayList<>();
        for (Object wObj : words) {
            Map<String, Object> w = (Map<String, Object>) wObj;
            List<Object> kanji = (List<Object>) w.getOrDefault("kanji", List.of());
            List<Object> kana = (List<Object>) w.getOrDefault("kana", List.of());
            if (kana.isEmpty()) continue;
            String primaryReading = null;
            List<Reading> readings = new ArrayList<>();
            List<String> surfaces = new ArrayList<>();
            for (Object kObj : kanji) {
                String text = (String) ((Map<String, Object>) kObj).get("text");
                if (text != null && !text.isEmpty()) surfaces.add(text);
            }
            for (int i = 0; i < kana.size(); i++) {
                String rText = (String) ((Map<String, Object>) kana.get(i)).get("text");
                if (rText == null || rText.isEmpty()) continue;
                String hira = toHiragana(rText);
                if (primaryReading == null) primaryReading = hira;
                if (kanji.isEmpty()) surfaces.add(rText);
                String surfaceKey = surfaces.isEmpty() ? rText : surfaces.get(0);
                List<Integer> pitches = extraPitches.getOrDefault(surfaceKey + "\t" + hira, List.of());
                readings.add(new Reading(hira, pitches, i == 0));
            }
            if (primaryReading == null || surfaces.isEmpty()) continue;
            String lemma = surfaces.get(0);
            if (seenKeys.contains(lemma + "\t" + primaryReading)) continue;
            List<Sense> senses = new ArrayList<>();
            String pos = "";
            String trans = "";
            for (Object sObj : (List<Object>) w.getOrDefault("sense", List.of())) {
                Map<String, Object> sm = (Map<String, Object>) sObj;
                if (pos.isEmpty()) {
                    List<String> tags = ((List<Object>) sm.getOrDefault("partOfSpeech", List.of())).stream()
                            .map(Object::toString).toList();
                    pos = mapJmdictPos(tags);
                    trans = mapJmdictTransitivity(tags);
                }
                List<String> glosses = new ArrayList<>();
                for (Object gObj : (List<Object>) sm.getOrDefault("gloss", List.of())) {
                    String g = (String) ((Map<String, Object>) gObj).get("text");
                    if (g != null && !g.isEmpty()) glosses.add(g);
                }
                if (!glosses.isEmpty()) {
                    String zh = extraZh.getOrDefault(lemma, "");
                    senses.add(new Sense(zh, String.join("; ", glosses), List.of()));
                }
            }
            if (senses.isEmpty()) continue;
            out.add(new Entry(lemma, pos, trans, surfaces, readings, senses));
        }
        return out;
    }

    private static String mapJmdictPos(List<String> tags) {
        for (String t : tags) {
            if (t.startsWith("v5")) return "五段";
            if (t.startsWith("v1")) return "一段";
            if (t.startsWith("vs")) return "サ変";
            if (t.equals("vk")) return "カ変";
            if (t.startsWith("adj-i")) return "い形";
            if (t.equals("adj-na")) return "な形";
            if (t.startsWith("n")) return "名词";
        }
        return "";
    }

    private static String mapJmdictTransitivity(List<String> tags) {
        boolean vt = tags.contains("vt");
        boolean vi = tags.contains("vi");
        if (vt && vi) return "自・他动词";
        if (vt) return "他动词";
        if (vi) return "自动词";
        return "";
    }

    private static String toHiragana(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '\u30A1' && c <= '\u30F6') sb.append((char) (c - 0x60));
            else sb.append(c);
        }
        return sb.toString();
    }

    /** Encodes Japanese layers with both reading and spelling lookup. */
    static byte[] encode(List<Entry> entries) throws IOException {
        return encode(entries, true);
    }

    /** Encodes a KJPD index. Study indexes use explicit keys only to isolate exact spellings. */
    static byte[] encode(List<Entry> entries, boolean implicitKeys) throws IOException {
        ByteArrayOutputStream recordsBuf = new ByteArrayOutputStream();
        DataOutputStream recOut = new DataOutputStream(recordsBuf);

        int[] entryOffsets = new int[entries.size()];
        Map<String, List<Integer>> keyToEntryIds = new LinkedHashMap<>();

        for (int idx = 0; idx < entries.size(); idx++) {
            Entry e = entries.get(idx);
            entryOffsets[idx] = recordsBuf.size();
            writeString(recOut, e.lemma());
            writeString(recOut, e.pos());
            writeString(recOut, e.transitivity());
            recOut.writeByte(Math.min(e.readings().size(), 255));
            for (int r = 0; r < Math.min(e.readings().size(), 255); r++) {
                Reading rd = e.readings().get(r);
                writeString(recOut, rd.kana());
                recOut.writeByte(rd.primary() ? 1 : 0);
                recOut.writeByte(Math.min(rd.pitches().size(), 255));
                for (int p = 0; p < Math.min(rd.pitches().size(), 255); p++) {
                    recOut.writeByte(rd.pitches().get(p) & 0xFF);
                }
            }
            recOut.writeShort(Math.min(e.senses().size(), 65535));
            for (int s = 0; s < Math.min(e.senses().size(), 65535); s++) {
                Sense se = e.senses().get(s);
                writeString(recOut, se.zh());
                writeString(recOut, se.en());
                recOut.writeByte(Math.min(se.readings().size(), 255));
                for (int sr = 0; sr < Math.min(se.readings().size(), 255); sr++) {
                    writeString(recOut, se.readings().get(sr));
                }
            }

            Set<String> keys = new LinkedHashSet<>();
            if (implicitKeys) keys.add(e.lemma());
            keys.addAll(e.surfaces());
            if (implicitKeys) for (Reading rd : e.readings()) keys.add(rd.kana());
            for (String k : keys) {
                if (!k.isEmpty()) {
                    keyToEntryIds.computeIfAbsent(k, ignored -> new ArrayList<>()).add(idx);
                }
            }
        }
        recOut.flush();

        // Sort keys strictly by unsigned UTF-8 byte order for fast byte-level binary search.
        List<Map.Entry<byte[], List<Integer>>> sortedKeys = new ArrayList<>(keyToEntryIds.size());
        for (Map.Entry<String, List<Integer>> kv : keyToEntryIds.entrySet()) {
            sortedKeys.add(Map.entry(kv.getKey().getBytes(StandardCharsets.UTF_8), kv.getValue()));
        }
        sortedKeys.sort((a, b) -> Arrays.compareUnsigned(a.getKey(), b.getKey()));

        ByteArrayOutputStream keysBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream postingsBuf = new ByteArrayOutputStream();
        DataOutputStream postOut = new DataOutputStream(postingsBuf);
        ByteArrayOutputStream indexBuf = new ByteArrayOutputStream();
        DataOutputStream idxOut = new DataOutputStream(indexBuf);

        int postingIndex = 0;
        for (Map.Entry<byte[], List<Integer>> kv : sortedKeys) {
            byte[] keyBytes = kv.getKey();
            List<Integer> ids = kv.getValue();
            int keyOffset = keysBuf.size();
            keysBuf.writeBytes(keyBytes);
            int count = Math.min(ids.size(), 65535);
            idxOut.writeInt(keyOffset);
            idxOut.writeShort(Math.min(keyBytes.length, 65535));
            idxOut.writeShort(count);
            idxOut.writeInt(postingIndex);
            for (int i = 0; i < count; i++) {
                postOut.writeInt(entryOffsets[ids.get(i)]);
                postingIndex++;
            }
        }
        idxOut.flush();
        postOut.flush();

        int indexCount = sortedKeys.size();
        int indexOffset = HEADER_BYTES;
        int keysOffset = indexOffset + indexBuf.size();
        int postingsOffset = keysOffset + keysBuf.size();
        int recordsOffset = postingsOffset + postingsBuf.size();

        ByteArrayOutputStream out = new ByteArrayOutputStream(recordsOffset + recordsBuf.size());
        DataOutputStream dos = new DataOutputStream(out);
        dos.write(MAGIC);
        dos.writeInt(VERSION);
        dos.writeInt(entries.size());
        dos.writeInt(indexCount);
        dos.writeInt(indexOffset);
        dos.writeInt(keysOffset);
        dos.writeInt(postingsOffset);
        dos.writeInt(recordsOffset);
        dos.write(indexBuf.toByteArray());
        dos.write(keysBuf.toByteArray());
        dos.write(postingsBuf.toByteArray());
        dos.write(recordsBuf.toByteArray());
        dos.flush();
        return out.toByteArray();
    }

    private static void writeString(DataOutputStream dos, String s) throws IOException {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 65535) bytes = Arrays.copyOf(bytes, 65535);
        dos.writeShort(bytes.length);
        dos.write(bytes);
    }

    /** Minimal strict JSON parser for standalone build-tool execution without external jars. */
    static final class MiniJson {
        private final String s;
        private int pos = 0;

        private MiniJson(String s) { this.s = s; }

        static Object parse(String text) { return new MiniJson(text).readValue(); }

        private void skipWs() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
        }

        private Object readValue() {
            skipWs();
            char c = s.charAt(pos);
            return switch (c) {
                case '{' -> readObject();
                case '[' -> readArray();
                case '"' -> readString();
                case 't' -> { pos += 4; yield Boolean.TRUE; }
                case 'f' -> { pos += 5; yield Boolean.FALSE; }
                case 'n' -> { pos += 4; yield null; }
                default -> readNumber();
            };
        }

        private Map<String, Object> readObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++;
            skipWs();
            if (s.charAt(pos) == '}') { pos++; return map; }
            while (true) {
                skipWs();
                String key = readString();
                skipWs();
                if (s.charAt(pos++) != ':') throw new IllegalArgumentException("Expected ':'");
                map.put(key, readValue());
                skipWs();
                char c = s.charAt(pos++);
                if (c == '}') return map;
                if (c != ',') throw new IllegalArgumentException("Expected ',' or '}'");
            }
        }

        private List<Object> readArray() {
            List<Object> list = new ArrayList<>();
            pos++;
            skipWs();
            if (s.charAt(pos) == ']') { pos++; return list; }
            while (true) {
                list.add(readValue());
                skipWs();
                char c = s.charAt(pos++);
                if (c == ']') return list;
                if (c != ',') throw new IllegalArgumentException("Expected ',' or ']'");
            }
        }

        private String readString() {
            pos++;
            StringBuilder sb = new StringBuilder();
            while (true) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    char e = s.charAt(pos++);
                    switch (e) {
                        case '"', '\\', '/' -> sb.append(e);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                            pos += 4;
                        }
                        default -> throw new IllegalArgumentException("Bad escape \\" + e);
                    }
                } else {
                    sb.append(c);
                }
            }
        }

        private Number readNumber() {
            int start = pos;
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (Character.isDigit(c) || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') pos++;
                else break;
            }
            String num = s.substring(start, pos);
            return num.contains(".") || num.contains("e") || num.contains("E")
                    ? Double.parseDouble(num)
                    : Long.parseLong(num);
        }
    }
}
