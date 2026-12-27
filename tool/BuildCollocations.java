import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compiles the static read-only collocation index (`collocations.kcol`, magic `"KCOL"` v1) from
 * pinned open-source dictionary sources (PLAN §9.11, T10-C01, T10-C04):
 *
 * <ul>
 *   <li>Chinese: `third_party/rime-essay/essay.txt` (LGPL-3.0) aligned to both Traditional and
 *       Simplified forms via `third_party/opencc/data/dictionary/TSCharacters.txt` (Apache-2.0),
 *       scored with smoothed pointwise mutual information (lift × log frequency) so generic
 *       high-frequency suffixes do not dominate.
 *   <li>Japanese: `.deps/mozc/dictionary00..09.txt` (BSD-3-Clause; falls back to
 *       `third_party/mozc/src/data/dictionary_oss/dictionary00..09.txt`), splitting 3–4 character
 *       compound words into `(prefix, next)` pairs scored from Mozc word cost.
 * </ul>
 *
 * <p>No hardcoded word rules or corpus overrides are permitted. Build output; never committed.
 */
public final class BuildCollocations {
    private static final int VERSION = 1;
    private static final int MAX_ZH_SINGLE = 128;
    private static final int MAX_ZH_MULTI = 8;
    private static final int MAX_JA = 16;
    private static final long ZH_MIN_FREQ_2 = 50L;
    private static final long ZH_MIN_FREQ_MULTI = 300L;
    private static final double ZH_SMOOTH_TOTAL = 100_000.0;
    private static final double ZH_SMOOTH_MARGINAL = 500.0;
    private static final double ZH_MIN_PMI = 1.0;
    private static final int JA_MAX_COST = 7800;
    private static final int LANG_ZH = 0;
    private static final int LANG_JA = 1;

    private static final class Entry {
        final String next;
        final int weight; // 1..255
        final int lang;   // 0=zh, 1=ja

        Entry(String next, int weight, int lang) {
            this.next = next;
            this.weight = weight;
            this.lang = lang;
        }
    }

    public static void main(String[] args) throws IOException {
        File outFile = args.length >= 1 ? new File(args[0]) : new File("build/lexicon/collocations.kcol");
        boolean inspect = args.length >= 2 && "--inspect".equals(args[1]);
        Map<Integer, String> t2s = loadOpenCcChars(new File("third_party/opencc/data/dictionary/TSCharacters.txt"));

        // Keyed by prefix -> (lang + "\0" + next) so ZH and JA never crowd each other out on shared kanji (e.g. 新聞).
        Map<String, Map<String, Entry>> byPrefix = new HashMap<>();
        int zhAdded = buildChinese(new File("third_party/rime-essay/essay.txt"), t2s, byPrefix);
        int jaAdded = buildJapanese(byPrefix);

        // Trim each prefix independently per (lang, next-length bucket) so multi-char compounds do not
        // crowd out 1-char collocations and Traditional Chinese entries do not crowd out Japanese.
        Comparator<Entry> order = (a, b) -> {
            if (a.weight != b.weight) return Integer.compare(b.weight, a.weight);
            if (a.lang != b.lang) return Integer.compare(a.lang, b.lang);
            return compareUtf8(a.next, b.next);
        };
        List<byte[]> sortedPrefixes = new ArrayList<>(byPrefix.size());
        Map<String, List<Entry>> trimmed = new HashMap<>(byPrefix.size());
        long totalEntries = 0;
        for (Map.Entry<String, Map<String, Entry>> e : byPrefix.entrySet()) {
            List<Entry> zh1 = new ArrayList<>();
            List<Entry> zhM = new ArrayList<>();
            List<Entry> ja = new ArrayList<>();
            for (Entry item : e.getValue().values()) {
                if (item.lang == LANG_JA) ja.add(item);
                else if (item.next.length() == 1) zh1.add(item);
                else zhM.add(item);
            }
            zh1.sort(order);
            zhM.sort(order);
            ja.sort(order);
            List<Entry> list = new ArrayList<>();
            for (int i = 0; i < Math.min(MAX_ZH_SINGLE, zh1.size()); i++) list.add(zh1.get(i));
            for (int i = 0; i < Math.min(MAX_ZH_MULTI, zhM.size()); i++) list.add(zhM.get(i));
            for (int i = 0; i < Math.min(MAX_JA, ja.size()); i++) list.add(ja.get(i));
            list.sort(order);
            if (list.isEmpty()) continue;
            trimmed.put(e.getKey(), list);
            sortedPrefixes.add(e.getKey().getBytes(StandardCharsets.UTF_8));
            totalEntries += list.size();
        }
        sortedPrefixes.sort(Arrays::compareUnsigned);

        // Build deduplicated UTF-8 string pool.
        Map<String, Integer> poolOffsets = new HashMap<>();
        ByteArrayOutputStream pool = new ByteArrayOutputStream(1 << 20);
        int prefixCount = sortedPrefixes.size();
        int entryCount = (int) totalEntries;

        int[] pOff = new int[prefixCount];
        int[] pLen = new int[prefixCount];
        int[] pCnt = new int[prefixCount];
        int[] pFirst = new int[prefixCount];

        int[] eOff = new int[entryCount];
        int[] eLen = new int[entryCount];
        byte[] eWeight = new byte[entryCount];
        byte[] eLang = new byte[entryCount];

        int cursor = 0;
        for (int i = 0; i < prefixCount; i++) {
            String prefix = new String(sortedPrefixes.get(i), StandardCharsets.UTF_8);
            int[] po = intern(poolOffsets, pool, prefix);
            pOff[i] = po[0];
            pLen[i] = po[1];
            List<Entry> list = trimmed.get(prefix);
            pCnt[i] = list.size();
            pFirst[i] = cursor;
            for (Entry item : list) {
                int[] eo = intern(poolOffsets, pool, item.next);
                eOff[cursor] = eo[0];
                eLen[cursor] = eo[1];
                eWeight[cursor] = (byte) item.weight;
                eLang[cursor] = (byte) item.lang;
                cursor++;
            }
        }

        byte[] poolBytes = pool.toByteArray();
        File parent = outFile.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("cannot create directory " + parent);
        }
        try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(outFile), 1 << 16)) {
            ByteBuffer hdr = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
            hdr.put((byte) 'K').put((byte) 'C').put((byte) 'O').put((byte) 'L');
            hdr.putShort((short) VERSION);
            hdr.putShort((short) 0);
            hdr.putInt(prefixCount);
            hdr.putInt(entryCount);
            hdr.putInt(poolBytes.length);
            out.write(hdr.array());

            ByteBuffer pRec = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < prefixCount; i++) {
                pRec.clear();
                pRec.putInt(pOff[i]);
                pRec.putShort((short) pLen[i]);
                pRec.putShort((short) pCnt[i]);
                pRec.putInt(pFirst[i]);
                out.write(pRec.array());
            }

            ByteBuffer eRec = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < entryCount; i++) {
                eRec.clear();
                eRec.putInt(eOff[i]);
                eRec.putShort((short) eLen[i]);
                eRec.put(eWeight[i]);
                eRec.put(eLang[i]);
                out.write(eRec.array());
            }
            out.write(poolBytes);
        }

        System.out.printf("collocations: prefixes=%d entries=%d (zh=%d ja=%d) pool=%d bytes total=%d bytes -> %s%n",
                prefixCount, entryCount, zhAdded, jaAdded, poolBytes.length, outFile.length(), outFile.getPath());
        if (inspect) {
            for (String probe : new String[]{"读", "种", "喝", "吃", "新聞", "図書"}) {
                List<Entry> list = trimmed.get(probe);
                System.out.print("  probe '" + probe + "': ");
                if (list == null) {
                    System.out.println("(none)");
                } else {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < Math.min(10, list.size()); i++) {
                        if (i > 0) sb.append(", ");
                        Entry it = list.get(i);
                        sb.append(it.next).append(':').append(it.weight).append(it.lang == LANG_JA ? "(ja)" : "(zh)");
                    }
                    System.out.println(sb);
                }
            }
            for (String[] pair : new String[][]{{"读","书"},{"读","树"},{"种","树"},{"种","书"},{"新聞","記者"},{"喝","水"}}) {
                List<Entry> list = trimmed.get(pair[0]);
                String found = "0";
                if (list != null) for (Entry it : list) if (it.next.equals(pair[1])) found = it.weight + (it.lang == LANG_JA ? "(ja)" : "(zh)");
                System.out.println("  pair " + pair[0] + " -> " + pair[1] + " = " + found);
            }
        }
    }

    private static int[] intern(Map<String, Integer> map, ByteArrayOutputStream pool, String s) {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        Integer existing = map.get(s);
        if (existing != null) return new int[]{existing, bytes.length};
        int off = pool.size();
        pool.writeBytes(bytes);
        map.put(s, off);
        return new int[]{off, bytes.length};
    }

    private static int compareUtf8(String a, String b) {
        return Arrays.compareUnsigned(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<Integer, String> loadOpenCcChars(File file) throws IOException {
        Map<Integer, String> map = new HashMap<>();
        if (!file.isFile()) return map;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) == '#') continue;
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                String trad = line.substring(0, tab);
                String rhs = line.substring(tab + 1).trim();
                int sp = rhs.indexOf(' ');
                String simp = sp > 0 ? rhs.substring(0, sp) : rhs;
                if (trad.codePointCount(0, trad.length()) == 1 && !simp.isEmpty()) {
                    map.putIfAbsent(trad.codePointAt(0), simp);
                }
            }
        }
        return map;
    }

    private static String toSimplified(String s, Map<Integer, String> t2s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            String mapped = t2s.get(cp);
            if (mapped != null) sb.append(mapped); else sb.appendCodePoint(cp);
            i += Character.charCount(cp);
        }
        return sb.toString();
    }

    private static boolean isAllHan(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (!((cp >= 0x4e00 && cp <= 0x9fff) || (cp >= 0x3400 && cp <= 0x4dbf))) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    private static void addCount(Map<String, Long> map, String key, long delta) {
        map.merge(key, delta, Long::sum);
    }

    private static void putPair(Map<String, Map<String, Long>> pairs, Map<String, Long> cPrefix,
                                Map<String, Long> cNext, String p, String n, long freq) {
        pairs.computeIfAbsent(p, k -> new HashMap<>()).merge(n, freq, Long::sum);
        addCount(cPrefix, p, freq);
        addCount(cNext, n, freq);
    }

    private static int buildChinese(File essay, Map<Integer, String> t2s,
                                    Map<String, Map<String, Entry>> out) throws IOException {
        if (!essay.isFile()) throw new IOException("missing " + essay);
        Map<String, Map<String, Long>> pairs = new HashMap<>();
        Map<String, Long> cPrefix = new HashMap<>();
        Map<String, Long> cNext = new HashMap<>();
        long total = 0;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(essay), StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            while ((line = br.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                String word = line.substring(0, tab).trim();
                int len = word.length();
                if (len < 2 || len > 4 || !isAllHan(word)) continue;
                long freq;
                try {
                    freq = Long.parseLong(line.substring(tab + 1).trim());
                } catch (NumberFormatException ignored) {
                    continue;
                }
                if (freq < (len == 2 ? ZH_MIN_FREQ_2 : ZH_MIN_FREQ_MULTI)) continue;
                // Record Traditional form, and Simplified form whenever it differs.
                String simp = toSimplified(word, t2s);
                for (int pass = 0; pass < 2; pass++) {
                    if (pass == 1 && simp.equals(word)) break;
                    String w = pass == 0 ? word : simp;
                    if (w.length() != len) continue;
                    if (len == 2) {
                        putPair(pairs, cPrefix, cNext, w.substring(0, 1), w.substring(1, 2), freq);
                        total += freq;
                    } else if (len == 3) {
                        putPair(pairs, cPrefix, cNext, w.substring(0, 2), w.substring(2, 3), freq);
                        putPair(pairs, cPrefix, cNext, w.substring(0, 1), w.substring(1, 3), freq);
                        total += freq * 2;
                    } else if (len == 4) {
                        putPair(pairs, cPrefix, cNext, w.substring(0, 2), w.substring(2, 4), freq);
                        total += freq;
                    }
                }
            }
        }
        int added = 0;
        for (Map.Entry<String, Map<String, Long>> pe : pairs.entrySet()) {
            String p = pe.getKey();
            long cp = cPrefix.getOrDefault(p, 0L);
            for (Map.Entry<String, Long> ne : pe.getValue().entrySet()) {
                String n = ne.getKey();
                long cpn = ne.getValue();
                if (cpn < ZH_MIN_FREQ_2) continue;
                long cn = cNext.getOrDefault(n, 0L);
                double pmi = Math.log(((cpn + 1.0) * (total + ZH_SMOOTH_TOTAL)) /
                        ((cp + ZH_SMOOTH_MARGINAL) * (cn + ZH_SMOOTH_MARGINAL)));
                if (pmi < ZH_MIN_PMI) continue;
                int weight = (int) Math.round(pmi * Math.log1p(cpn) * 4.2);
                // A productive verb has a large marginal even when this particular object is
                // common. Give attested pairs a modest floor after the positive PMI test. Keep
                // the floor below the threshold for unsolicited next-word suggestions.
                if (p.length() == 1 && n.length() == 1 && cpn >= 500) {
                    weight = Math.max(weight, Math.min(110, (int) Math.round(11 * Math.log1p(cpn))));
                }
                if (weight < 1) weight = 1;
                if (weight > 255) weight = 255;
                Map<String, Entry> bucket = out.computeIfAbsent(p, k -> new HashMap<>());
                String key = LANG_ZH + "\0" + n;
                Entry prev = bucket.get(key);
                if (prev == null || weight > prev.weight) {
                    bucket.put(key, new Entry(n, weight, LANG_ZH));
                    added++;
                }
            }
        }
        return added;
    }

    private static int buildJapanese(Map<String, Map<String, Entry>> out) throws IOException {
        File dir = new File(".deps/mozc");
        if (!new File(dir, "dictionary00.txt").isFile()) {
            dir = new File("third_party/mozc/src/data/dictionary_oss");
        }
        if (!new File(dir, "dictionary00.txt").isFile()) {
            System.err.println("collocations: warning: Mozc dictionary00..09.txt not found; skipping Japanese collocations");
            return 0;
        }
        Map<String, Map<String, Integer>> bestCost = new HashMap<>();
        for (int i = 0; i < 10; i++) {
            File f = new File(dir, String.format("dictionary%02d.txt", i));
            if (!f.isFile()) continue;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8), 1 << 16)) {
                String line;
                while ((line = br.readLine()) != null) {
                    String[] parts = line.split("\t", 5);
                    if (parts.length < 5) continue;
                    String surface = parts[4].trim();
                    int len = surface.length();
                    if (len < 3 || len > 4 || !isAllHan(surface)) continue;
                    int cost;
                    try {
                        cost = Integer.parseInt(parts[3]);
                    } catch (NumberFormatException ignored) {
                        continue;
                    }
                    if (cost > JA_MAX_COST || cost < 0) continue;
                    if (len == 4) {
                        recordCost(bestCost, surface.substring(0, 2), surface.substring(2, 4), cost);
                    } else {
                        recordCost(bestCost, surface.substring(0, 2), surface.substring(2, 3), cost);
                        recordCost(bestCost, surface.substring(0, 1), surface.substring(1, 3), cost + 500);
                    }
                }
            }
        }
        int added = 0;
        for (Map.Entry<String, Map<String, Integer>> pe : bestCost.entrySet()) {
            String p = pe.getKey();
            for (Map.Entry<String, Integer> ne : pe.getValue().entrySet()) {
                String n = ne.getKey();
                int cost = ne.getValue();
                int weight = (int) Math.round((9500.0 - cost) / 22.0);
                if (weight < 1) weight = 1;
                if (weight > 255) weight = 255;
                Map<String, Entry> bucket = out.computeIfAbsent(p, k -> new HashMap<>());
                String key = LANG_JA + "\0" + n;
                Entry prev = bucket.get(key);
                if (prev == null || weight > prev.weight) {
                    bucket.put(key, new Entry(n, weight, LANG_JA));
                    added++;
                }
            }
        }
        return added;
    }

    private static void recordCost(Map<String, Map<String, Integer>> best, String p, String n, int cost) {
        best.computeIfAbsent(p, k -> new HashMap<>()).merge(n, cost, Math::min);
    }
}
