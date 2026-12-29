import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.tools.ToolProvider;

/**
 * Builds the English binary dictionary {@code main_en_us.dict} (spike S4) from a pinned word list
 * with AOSP LatinIME's dicttool. Run from the repository root:
 * {@code java tool/BuildEnglishDict.java [--offline] [output]}. The default output is
 * {@code build/lexicon/english/main_en_us.dict}.
 *
 * <p>Notes: every input is pinned and verified — the word list and the two compile-time jars by
 * SHA-256, the LatinIME tree by its git commit — and kept under {@code .deps/}, one directory each.
 * Inputs come from {@code build-lock.json}. The dictionary is build output and is never committed.
 * Needs git on the PATH and a JDK (javac). Exit status: 0 on success, 1 on any failure.
 */
public final class BuildEnglishDict {
    private static final Path DEPS = Path.of(".deps");
    private static boolean offline;

    /** Reads one flat record from the repository lock. Only HTTPS URLs and hexadecimal pins are accepted. */
    private record Input(String url, String digest) {
        /** Resolves one dictionary input, rejecting missing or duplicate records. */
        static Input read(String lock, String id, boolean git) throws IOException {
            var match = Pattern.compile("\"" + Pattern.quote(id) + "\"\\s*:\\s*\\{([^{}]*)}").matcher(lock);
            if (!match.find()) throw new IOException("Missing source " + id);
            String fields = match.group(1);
            var url = Pattern.compile("\"url\"\\s*:\\s*\"(https://[^\"\\\\]+)\"").matcher(fields);
            var digest = Pattern.compile("\"" + (git ? "commit" : "sha256") + "\"\\s*:\\s*\"([a-f0-9]{" + (git ? 40 : 64) + "})\"").matcher(fields);
            if (match.find() || !url.find() || !digest.find()) throw new IOException("Invalid source " + id);
            return new Input(url.group(1), digest.group(1));
        }

        /** Resolves a pinned JAR to its versioned cache directory. */
        Path jar() throws IOException, InterruptedException {
            String file = url.substring(url.lastIndexOf('/') + 1);
            return download(url, DEPS.resolve(file.replaceFirst("\\.jar$", "")).resolve(file), digest);
        }
    }

    /**
     * Fetches the inputs, compiles dicttool and converts the word list into a version 2 binary
     * dictionary.
     * Inputs: args[0] — optional output path.
     * Side effects: downloads into .deps/ when an input is missing or wrong; writes the output.
     */
    public static void main(String[] args) {
        offline = List.of(args).contains("--offline");
        Path out = Path.of(List.of(args).stream().filter(a -> !a.startsWith("--")).findFirst().orElse("build/lexicon/english/main_en_us.dict"));
        try {
            String lock = Files.readString(Path.of("build-lock.json"));
            Input words = Input.read(lock, "english-wordlist", false);
            var commit = Pattern.compile("/commit/([a-f0-9]{40})/").matcher(words.url());
            if (!commit.find()) throw new IOException("Unpinned English word list");
            Path wordlist = download(words.url(), DEPS.resolve("aosp-dictionaries-" + commit.group(1).substring(0, 12))
                    .resolve(words.url().substring(words.url().lastIndexOf('/') + 1)), words.digest());
            Path jsr305 = Input.read(lock, "jsr305", false).jar();
            Path junit = Input.read(lock, "junit", false).jar();
            Path latinime = checkout(DEPS.resolve("aosp-latinime"), Input.read(lock, "latinime-dicttool", true));
            Path classes = compileDicttool(latinime, List.of(jsr305, junit));
            Files.createDirectories(out.toAbsolutePath().getParent());
            Files.deleteIfExists(out);
            run(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                    classes + java.io.File.pathSeparator + jsr305,
                    "com.android.inputmethod.latin.dicttool.Dicttool", "makedict",
                    "-s", wordlist.toString(), "-d", out.toString(), "-2"));
            System.out.println("english dict: " + out + " (" + Files.size(out) + " bytes, sha256 "
                    + sha256(out) + ")");
        } catch (IOException | InterruptedException e) {
            System.err.println("build-english-dict: " + e.getMessage());
            System.exit(1);
        }
    }

    /**
     * Downloads url to target unless target already has the expected hash.
     * Returns: target. Side effects: replaces target; fails when the downloaded hash differs.
     */
    private static Path download(String url, Path target, String sha256)
            throws IOException, InterruptedException {
        if (Files.exists(target) && sha256(target).equals(sha256)) return target;
        if (offline) throw new IOException("Missing or invalid cached input " + target.getFileName());
        Files.createDirectories(target.getParent());
        Path part = target.resolveSibling(target.getFileName() + ".part");
        HttpResponse<InputStream> response = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL).build()
                .send(HttpRequest.newBuilder(URI.create(url)).build(),
                        HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() != 200) throw new IOException(url + ": HTTP " + response.statusCode());
        try (InputStream in = response.body()) {
            Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING);
        }
        String got = sha256(part);
        if (!got.equals(sha256)) {
            Files.delete(part);
            throw new IOException(url + ": sha256 " + got + ", expected " + sha256);
        }
        Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        return target;
    }

    /**
     * Makes dir a shallow checkout of LatinIME at the pinned commit.
     * Returns: dir. Side effects: runs git init/fetch/checkout in dir when HEAD differs.
     */
    private static Path checkout(Path dir, Input pin) throws IOException, InterruptedException {
        if (Files.isDirectory(dir.resolve(".git")) && head(dir).equals(pin.digest())) return dir;
        if (offline) throw new IOException("Missing or invalid cached LatinIME dicttool checkout");
        Files.createDirectories(dir);
        run(List.of("git", "-C", dir.toString(), "init", "-q"));
        run(List.of("git", "-C", dir.toString(), "fetch", "-q", "--depth", "1", pin.url(), pin.digest()));
        run(List.of("git", "-C", dir.toString(), "checkout", "-q", "--detach", "FETCH_HEAD"));
        if (!head(dir).equals(pin.digest())) throw new IOException(dir + ": wrong commit");
        return dir;
    }

    /** Returns the commit checked out in dir, or an empty string. */
    private static String head(Path dir) throws IOException, InterruptedException {
        Process p = new ProcessBuilder("git", "-C", dir.toString(), "rev-parse", "HEAD")
                .redirectErrorStream(true).start();
        String text = new String(p.getInputStream().readAllBytes()).trim();
        return p.waitFor() == 0 ? text : "";
    }

    /**
     * Compiles dicttool with the sources its Android.bp names (dicttool_aosp and dicttool_deps).
     * Returns: the class output directory. Side effects: writes .deps/dicttool-classes/.
     */
    private static Path compileDicttool(Path latinime, List<Path> classpath) throws IOException {
        List<String> sources = new ArrayList<>();
        for (String dir : List.of("tools/dicttool/src", "tools/dicttool/compat", "tools/dicttool/tests",
                "java/src/com/android/inputmethod/latin/makedict",
                "tests/src/com/android/inputmethod/latin/makedict", "common/src")) {
            try (Stream<Path> s = Files.walk(latinime.resolve(dir))) {
                s.filter(p -> p.toString().endsWith(".java")).forEach(p -> sources.add(p.toString()));
            }
        }
        for (String file : List.of("BinaryDictionary", "DicTraverseSession", "Dictionary",
                "NgramContext", "SuggestedWords", "settings/SettingsValuesForSuggestion",
                "utils/BinaryDictionaryUtils", "utils/CombinedFormatUtils", "utils/JniUtils",
                "define/DebugFlags", "define/DecoderSpecificConstants")) {
            sources.add(latinime.resolve("java/src/com/android/inputmethod/latin/" + file + ".java")
                    .toString());
        }
        sources.add(latinime.resolve("tests/src/com/android/inputmethod/latin/utils/ByteArrayDictBuffer.java")
                .toString());
        Path classes = DEPS.resolve("dicttool-classes");
        List<String> options = new ArrayList<>(List.of("-nowarn", "-encoding", "UTF-8", "-d",
                classes.toString(), "-cp", String.join(java.io.File.pathSeparator,
                        classpath.stream().map(Path::toString).toList())));
        options.addAll(sources);
        if (ToolProvider.getSystemJavaCompiler().run(null, null, null, options.toArray(String[]::new)) != 0) {
            throw new IOException("dicttool did not compile");
        }
        return classes;
    }

    /** Runs a command with inherited output; fails on a non-zero exit. */
    private static void run(List<String> command) throws IOException, InterruptedException {
        if (new ProcessBuilder(command).inheritIO().start().waitFor() != 0) {
            throw new IOException(String.join(" ", command) + ": failed");
        }
    }

    /** Returns the lower-case hex SHA-256 of a file. */
    private static String sha256(Path file) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
