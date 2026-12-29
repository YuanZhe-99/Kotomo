import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipFile;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Compiles read-only study indexes. Run from the repository root with JDK 21.
 * <pre>
 * javac -encoding UTF-8 -d build/study-tools lexicon/BuildJpDict.java lexicon/StudyData.java
 * java -Xmx1g -cp build/study-tools StudyData --extract
 * java -Xmx1g -cp build/study-tools StudyData build/study
 * </pre>
 * Only the source maintainer runs --extract. Ordinary builds use the checked-in compact TSV
 * plus the same CC-CEDICT archive as EmojiData. No network access in either code path.
 */
public final class StudyData {
    private static final Path SOURCE = Path.of("lexicon/study.tsv");
    private static final Pattern CEDICT = Pattern.compile("(\\S+) (\\S+) \\[([^]]+)] /(.+)/");
    private static final Pattern HEAD = Pattern.compile("^\\{\"word\": \"([^\"]{1,64})\", \"lang_code\": \"(en|ja|zh)\"");
    private static final Set<String> POS = Set.of("noun", "verb", "adj", "adv", "pron", "prep", "conj", "intj", "name", "num", "det", "phrase");
    private static final Set<String> INFLECT = Set.of("plural", "third-person", "past", "participle", "comparative", "superlative");
    private static final Set<String> NONCURRENT = Set.of("archaic", "obsolete", "rare", "historical", "dated", "dialectal");
    private static final Set<String> SLANG = Set.of("slang", "vulgar");
    private static final Set<String> SPECIALIST = Set.of("植物", "動物", "鉱物", "化学", "生物学", "医学", "数学", "物理学");
    private static final Pattern NAME_OR_POINTER = Pattern.compile("^(姓氏|姓|人名|女性人名|男性人名|同上|同前|同上所述|同左)[。.]?$");
    private static final List<String> PAIRS = List.of("zh-ja", "en-ja", "en-zh", "ja-zh", "ja-en");

    /** Reads the source pins and produces either the compact text or the APK's six binary layers. */
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Expected --extract or an output directory");
        var data = (Map<?, ?>) json(Files.readString(Path.of("build-lock.json"))).get("dataSources");
        var cedict = verified(data, "cc-cedict", "cc-cedict/cedict_1_0_ts_utf-8_mdbg.zip", "");
        if (args[0].equals("--extract")) {
            extract(data, cedict);
            return;
        }
        var dir = Files.createDirectories(Path.of(args[0]));
        var rows = new ArrayList<BuildJpDict.Entry>();
        readChinese(cedict, (word, traditional, pinyin, gloss) -> {
            var senses = Arrays.stream(gloss.split("/")).filter(g -> !g.isBlank() && !g.startsWith("CL:"))
                .map(g -> new BuildJpDict.Sense(g, "", List.of())).toList();
            if (!senses.isEmpty()) rows.add(entry(word, List.of(word, traditional), pinyin, "", "", senses));
        });
        write(dir, "zh-en", rows);
        rows.clear();
        var pairs = new LinkedHashMap<String, List<BuildJpDict.Entry>>();
        for (var pair : PAIRS) pairs.put(pair, new ArrayList<>());
        try (var in = Files.newBufferedReader(SOURCE)) {
            for (String line; (line = in.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                var c = line.split("\t", -1);
                if (c.length != 9 || !pairs.containsKey(c[0]) || c[1].isBlank() || c[8].isBlank())
                    throw new IOException("Invalid study row");
                var keys = new LinkedHashSet<String>();
                keys.add(c[1]);
                if (!c[2].isEmpty()) keys.addAll(Arrays.asList(c[2].split("\\|")));
                if (c[0].startsWith("en-")) {
                    if (!c[5].isEmpty()) keys.addAll(Arrays.asList(c[5].split(", ")));
                    keys = new LinkedHashSet<>(keys.stream().map(s -> s.toLowerCase(Locale.ROOT)).toList());
                }
                if (c[0].startsWith("ja-") && !c[3].isEmpty()) keys.add(c[3]);
                var sense = new BuildJpDict.Sense(c[8], c[6], c[7].isEmpty() ? List.of() : List.of(c[7]));
                pairs.get(c[0]).add(entry(c[1], List.copyOf(keys), c[3], c[4], c[5], List.of(sense)));
            }
        }
        for (var pair : PAIRS) write(dir, pair, pairs.remove(pair));
    }

    /** Maps the compact fields to the study profile of the existing KJPD record format. */
    private static BuildJpDict.Entry entry(String lemma, List<String> keys, String reading, String pos,
                                            String forms, List<BuildJpDict.Sense> senses) {
        return new BuildJpDict.Entry(lemma, pos, forms, keys, reading.isEmpty() ? List.of() :
            List.of(new BuildJpDict.Reading(reading, List.of(), true)), senses);
    }

    /** Writes explicit spelling keys only. A missing direction fails the build. */
    private static void write(Path dir, String pair, List<BuildJpDict.Entry> entries) throws IOException {
        if (entries.isEmpty()) throw new IOException("Missing study entries for " + pair);
        var bytes = BuildJpDict.encode(entries, false);
        Files.write(dir.resolve("study-" + pair + ".kdic"), bytes);
        System.out.println(pair + " entries=" + entries.size() + " bytes=" + bytes.length);
    }

    /** Rejects missing or mismatched files before opening any source data. */
    private static Path verified(Map<?, ?> pins, String id, String file, String key) throws Exception {
        var path = Path.of(".deps").resolve(file);
        Object hash = ((Map<?, ?>) pins.get(id)).get("sha256");
        if (!key.isEmpty()) hash = ((Map<?, ?>) hash).get(key);
        var digest = MessageDigest.getInstance("SHA-256");
        try (var in = Files.newInputStream(path)) {
            new java.security.DigestInputStream(in, digest).transferTo(OutputStream.nullOutputStream());
        }
        if (!HexFormat.of().formatHex(digest.digest()).equals(hash)) throw new IOException("Check build-lock.json for " + path);
        return path;
    }

    /** Receives both Chinese spellings of a single pronunciation and its own definitions. */
    private interface ChineseWord {
        /** Accepts one validated CC-CEDICT record, excluding comments. */
        void accept(String word, String traditional, String pinyin, String gloss);
    }

    /** Streams the verified MDBG archive, preserving alternate pronunciations. */
    private static void readChinese(Path file, ChineseWord action) throws IOException {
        try (var zip = new ZipFile(file.toFile());
             var in = new BufferedReader(new InputStreamReader(zip.getInputStream(zip.getEntry("cedict_ts.u8")), UTF_8))) {
            for (String line; (line = in.readLine()) != null;) {
                var m = CEDICT.matcher(line);
                if (m.matches()) action.accept(m.group(2), m.group(1), m.group(3), m.group(4));
            }
        }
    }

    /** Builds deterministic vocabulary lists. Frequency sources select words only, never translations. */
    private static void extract(Map<?, ?> data, Path cedict) throws Exception {
        var english = new LinkedHashSet<String>();
        var frequencies = new HashMap<String, Integer>();
        var chinese = new HashSet<String>();
        var japanese = new HashSet<String>();
        var words = verified(data, "english-wordlist", "aosp-dictionaries-ff0cd52be8d9/main_en_US__experimental.combined", "");
        try (var lines = Files.lines(words)) {
            lines.filter(s -> s.startsWith(" word=") && s.contains(",f=")).map(s -> s.substring(6, s.indexOf(",f=")).toLowerCase(Locale.ROOT))
                .filter(s -> !s.isEmpty()).distinct().limit(16000).forEachOrdered(english::add);
        }
        for (var name : List.of("8105.dict.yaml", "base.dict.yaml")) {
            try (var lines = Files.lines(verified(data, "rime-ice", "rime-ice/" + name, "cn_dicts/" + name))) {
                lines.filter(s -> !s.startsWith("#")).forEach(s -> {
                    var c = s.split("\t");
                    if (c.length == 3 && c[2].matches("[0-9]{1,9}")) frequencies.merge(c[0], Integer.parseInt(c[2]), Math::max);
                });
            }
        }
        frequencies.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
            .limit(24000).forEach(e -> chinese.add(e.getKey()));
        var variants = new HashMap<String, Set<String>>();
        readChinese(cedict, (word, trad, reading, gloss) -> {
            if (!chinese.contains(word) || word.equals(trad)) return;
            chinese.add(trad);
            variants.computeIfAbsent(trad, k -> new TreeSet<>()).add(word);
            variants.computeIfAbsent(word, k -> new TreeSet<>()).add(trad);
        });
        var output = new LinkedHashSet<String>();
        var translations = new LinkedHashMap<String, Set<String>>();
        String name = java.net.URI.create((String) ((Map<?, ?>) data.get("jmdict-eng")).get("url")).getPath();
        var jm = verified(data, "jmdict-eng", "jmdict/" + name.substring(name.lastIndexOf('/') + 1), "");
        jmdict(jm, japanese, output);
        for (String target : List.of("zh", "ja")) {
            var file = target + "-extract.jsonl.gz";
            var archive = verified(data, "wiktextract", "wiktextract/" + file, target + "/" + file);
            var wanted = Map.of("zh", chinese, "en", english, "ja", japanese);
            try (var in = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(archive), 65536), UTF_8))) {
                for (String line; (line = in.readLine()) != null;) {
                    var head = HEAD.matcher(line);
                    if (!head.find()) continue;
                    var lang = head.group(2);
                    var key = lang.equals("en") ? head.group(1).toLowerCase(Locale.ROOT) : head.group(1);
                    if (!wanted.get(lang).contains(key)) continue;
                    if (lang.equals(target)) {
                        if (lang.equals("zh") && line.contains("\"translations\"")) {
                            for (var translation : objects(json(line), "translations")) {
                                if (!"en".equals(translation.get("lang_code"))) continue;
                                var en = text(translation.get("word"), 64);
                                if (english.contains(en.toLowerCase(Locale.ROOT)))
                                    translations.computeIfAbsent(en, k -> new LinkedHashSet<>()).add(key);
                            }
                        }
                    } else wiki(lang, target, json(line), variants, output);
                }
            }
        }
        // Use explicit bilingual translations only where English entries lack any Chinese gloss.
        var defined = new HashSet<String>();
        for (var line : output) if (line.startsWith("en-zh\t")) defined.add(line.split("\t", 3)[1].toLowerCase(Locale.ROOT));
        translations.forEach((en, meanings) -> {
            if (defined.contains(en.toLowerCase(Locale.ROOT))) return;
            boolean phrase = meanings.stream().anyMatch(s -> s.codePointCount(0, s.length()) > 1);
            meanings.stream().filter(zh -> zh.codePointCount(0, zh.length()) > 1 || (!phrase && frequencies.getOrDefault(zh, 0) >= 1000))
                .limit(3).forEach(zh -> output.add(String.join("\t", "en-zh", en, "", "", "", "", "", "", zh)));
        });
        var header = "# Kotomo study data. CC BY-SA 4.0. Adapted from JMdict (EDRDG), MDBG CC-CEDICT spelling pairs and Chinese/Japanese Wiktionary via Kaikki / Wiktextract. See THIRD_PARTY_NOTICES.md.\n"
            + "# pair\tlemma\taliases\treading\tpos\tforms\texample\ttranslation\tgloss\n";
        var ordered = output.stream().sorted(Comparator.comparing(s -> s.substring(0, s.indexOf('\t', 6)))).toList();
        var staged = Files.createTempFile(SOURCE.getParent(), "study-", ".tmp");
        try {
            Files.writeString(staged, header + String.join("\n", ordered) + "\n");
            if (Files.notExists(SOURCE) || Files.mismatch(SOURCE, staged) >= 0)
                Files.move(staged, SOURCE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staged);
        }
        for (var pair : PAIRS) System.out.println(pair + " records=" + output.stream().filter(s -> s.startsWith(pair)).count());
    }

    /** Selects common Japanese forms and their applicable English senses, respecting both restrictions. */
    private static void jmdict(Path file, Set<String> words, Set<String> output) throws IOException {
        try (var zip = new ZipFile(file.toFile());
             var in = new BufferedReader(new InputStreamReader(zip.getInputStream(zip.entries().nextElement()), UTF_8))) {
            for (String line; (line = in.readLine()) != null;) {
                if (!line.startsWith("{\"id\"") || !line.contains("\"common\":true")) continue;
                var row = json(line);
                var kanji = objects(row, "kanji");
                var kana = objects(row, "kana");
                var form = kanji.stream().filter(f -> Boolean.TRUE.equals(f.get("common"))).findFirst();
                for (var reading : kana) {
                    if ((form.isEmpty() || reading != kana.getFirst()) && !Boolean.TRUE.equals(reading.get("common"))) continue;
                    String kanaText = text(reading.get("text"), 64);
                    String word = form.isEmpty() ? kanaText : text(form.get().get("text"), 64);
                    if (word.isEmpty() || !allows(reading, "appliesToKanji", word)) continue;
                    if (kanaText.isEmpty()) continue;
                    words.add(word);
                    words.add(kanaText);
                    int count = 0;
                    for (var sense : objects(row, "sense")) {
                        if (!allows(sense, "appliesToKanji", word) || !allows(sense, "appliesToKana", kanaText)) continue;
                        if (!Collections.disjoint(strings(sense, "misc"), List.of("arch", "obs", "rare", "hist"))) continue;
                        var gloss = objects(sense, "gloss").stream().filter(g -> "eng".equals(g.get("lang")))
                            .map(g -> text(g.get("text"), 128)).filter(s -> !s.isEmpty()).limit(3).toList();
                        if (gloss.isEmpty()) continue;
                        String tag = strings(sense, "partOfSpeech").stream().findFirst().orElse("");
                        String pos = tag.startsWith("v") ? "verb" : tag.startsWith("adj") ? "adj" : tag.equals("n") ? "noun" : POS.contains(tag) ? tag : "";
                        output.add(String.join("\t", "ja-en", word, "", kanaText, pos, "", "", "", String.join(", ", gloss)));
                        if (++count == 2) break;
                    }
                }
            }
        }
    }

    /** Checks the publisher's explicit wildcard or applicable spelling list. */
    private static boolean allows(Map<?, ?> row, String key, String form) {
        var values = strings(row, key);
        return values.isEmpty() || values.contains("*") || values.contains(form);
    }

    /** Selects a compact set of modern senses. Examples and translations must share that sense. */
    private static void wiki(String lang, String target, Map<?, ?> row, Map<String, Set<String>> variants, Set<String> output) {
        String word = text(row.get("word"), 64);
        String pos = text(row.get("pos"), 16);
        if (word.isEmpty()) return;
        if (pos.equals("adj_noun")) pos = "adj";
        else if (pos.equals("unknown")) pos = "";
        else if (!POS.contains(pos)) return;
        boolean kanaWord = lang.equals("ja") && word.matches("[ぁ-ゖァ-ヶー]+");
        String reading = kanaWord ? word : "";
        var aliases = new LinkedHashSet<String>();
        if (lang.equals("zh") && variants.getOrDefault(word, Set.of()).size() == 1) aliases.addAll(variants.get(word));
        var forms = new LinkedHashSet<String>();
        for (var f : objects(row, "forms")) {
            String form = text(f.get("form"), 64);
            var tags = strings(f, "tags");
            if (lang.equals("ja") && reading.isEmpty() && word.equals(form) && tags.contains("canonical")) reading = ruby(word, f);
            if (form.isEmpty() || form.equals(word) || form.contains("|")) continue;
            if (kanaWord && tags.contains("alternative") && tags.contains("kanji") && Collections.disjoint(tags, NONCURRENT)) aliases.add(form);
            if (lang.equals("zh") && (tags.contains("Traditional-Chinese") || tags.contains("Simplified-Chinese"))) aliases.add(form);
            if (lang.equals("en") && tags.stream().anyMatch(INFLECT::contains) && forms.size() < 8) forms.add(form);
        }
        for (var sound : objects(row, "sounds")) {
            if (!reading.isEmpty()) break;
            if (lang.equals("en")) reading = text(sound.get("ipa"), 64);
            if (lang.equals("zh") && (strings(sound, "tags").contains("Pinyin") || strings(sound, "raw_tags").contains("拼音")))
                reading = text(sound.get("zh_pron"), 64);
        }
        int count = 0;
        var senses = new ArrayList<>(objects(row, "senses"));
        // Match the downloaded dictionaries. A subject label can also describe an everyday word.
        senses.sort(Comparator.comparingInt(s -> {
            if (!Collections.disjoint(strings(s, "tags"), SLANG)) return 2;
            return Collections.disjoint(strings(s, "raw_tags"), SPECIALIST) ? 0 : 1;
        }));
        for (var sense : senses) {
            var glosses = strings(sense, "glosses");
            if (glosses.isEmpty() || !Collections.disjoint(strings(sense, "tags"), NONCURRENT)) continue;
            String gloss = text(glosses.getLast(), 140);
            if (gloss.isEmpty() || NAME_OR_POINTER.matcher(gloss).matches()) continue;
            if (sense.containsKey("form_of") && !gloss.contains("簡寫") && !gloss.contains("简写") && !gloss.contains("簡稱") && !gloss.contains("简称")) continue;
            String example = "", translation = "";
            for (var e : objects(sense, "examples")) {
                if (e.containsKey("ref")) continue;
                String candidate = text(e.get("text"), 96);
                if (candidate.isEmpty()) continue;
                example = candidate;
                translation = text(e.get("translation"), 96);
                if (!translation.isEmpty()) break;
            }
            output.add(String.join("\t", lang + "-" + target, word, String.join("|", aliases), reading, pos,
                String.join(", ", forms), example, translation, gloss));
            if (++count == 3) break;
        }
    }

    /** Splices only the annotated Japanese characters, preserving kana outside the ruby spans. */
    private static String ruby(String word, Map<?, ?> form) {
        if (!(form.get("ruby") instanceof List<?> spans)) return "";
        var out = new StringBuilder();
        int offset = 0;
        for (var item : spans) {
            if (!(item instanceof List<?> span) || span.size() != 2) return "";
            String chars = text(span.get(0), 64);
            int start = word.indexOf(chars, offset);
            if (start < 0 || chars.isEmpty()) return "";
            out.append(word, offset, start).append(text(span.get(1), 64));
            offset = start + chars.length();
        }
        var kana = out.append(word.substring(offset)).toString();
        return kana.matches("[ぁ-ゖァ-ヶー]{1,64}") ? kana : "";
    }

    /** Parses a single verified JSON record without retaining a dataset in memory. */
    private static Map<?, ?> json(String line) { return (Map<?, ?>) BuildJpDict.MiniJson.parse(line); }

    /** Reads a list of records from an optional source field. */
    @SuppressWarnings("unchecked")
    private static List<Map<?, ?>> objects(Map<?, ?> row, String key) {
        return row.get(key) instanceof List<?> items ? (List<Map<?, ?>>) items : List.of();
    }

    /** Reads a list of strings from an optional source field. */
    @SuppressWarnings("unchecked")
    private static List<String> strings(Map<?, ?> row, String key) {
        return row.get(key) instanceof List<?> items ? (List<String>) items : List.of();
    }

    /** Keeps bounded NFC text without template fragments, links or control characters. */
    private static String text(Object raw, int max) {
        if (!(raw instanceof String s)) return "";
        var value = Normalizer.normalize(s.strip(), Normalizer.Form.NFC);
        if (value.contains("://") || value.contains("[[") || value.contains("]]")) return "";
        if (value.contains("{") || value.contains("}")) return "";
        return value.length() <= max && value.chars().noneMatch(c -> Character.isISOControl(c) || c == 0xfffd || c == 0x2028 || c == 0x2029) ? value : "";
    }
}
