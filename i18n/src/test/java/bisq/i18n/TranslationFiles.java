/*
 * This file is part of Bisq.
 *
 * Bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * Bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.i18n;

import java.io.IOException;
import java.io.Reader;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Format;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Reads the i18n property files of one directory and groups each translation with its English base file.
 * <p>
 * A file {@code <stem>.properties} is an English base if a {@code <stem>_zh-Hans.properties} translation exists, as
 * the translation process creates one for every English file, or if no other file name is a prefix of the stem cut
 * at a '_', as for a new English file without translations. Every other file is a translation of the longest base
 * whose stem is such a prefix: {@code bisq_easy_pt_BR} belongs to {@code bisq_easy} even if {@code bisq_easy_pt}
 * exists, and {@code trade_apps_de} belongs to {@code trade_apps}, not to {@code trade}. A base without a zh-Hans
 * translation whose stem ends with a locale suffix that a translation uses, such as {@code b_de} without
 * {@code b}, is a translation whose base is missing; its own translations are reported with it.
 * <p>
 * Not detected: a new English file without translations whose stem extends an existing base, such as
 * {@code trade_ext} next to {@code trade}, is read as a translation of that base until its zh-Hans translation
 * exists.
 */
final class TranslationFiles {
    private static final String SUFFIX = ".properties";
    private static final String REFERENCE_LOCALE = "zh-Hans";
    private static final Pattern RAW_INDEX = Pattern.compile("\\{\\s*(\\d+)\\s*[,}]");
    // Private use characters do not occur in the property files, so a marker cannot be confused with text.
    private static final char MARKER_START = 0xE000;
    private static final char MARKER_END = 0xE001;
    // Res.get passes a few arguments. The cap keeps a typo such as {99999999} from sizing a huge marker array. The
    // MessageFormat of the JDK rejects an index from 10000 on as well.
    static final int MAX_INDEX = 9999;

    record Translation(String fileName, Properties values) {
    }

    record Bundle(String fileName, Properties values, List<Translation> translations) {
    }

    record Scan(List<Bundle> bundles, List<String> filesWithoutBase) {
    }

    private TranslationFiles() {
    }

    static Path resourceDir() throws URISyntaxException {
        return Path.of(TranslationFiles.class.getResource("/default.properties").toURI()).getParent();
    }

    static Scan scan(Path dir) throws IOException {
        Set<String> stems = new TreeSet<>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(SUFFIX))
                    .forEach(name -> stems.add(name.substring(0, name.length() - SUFFIX.length())));
        }

        Set<String> bases = new TreeSet<>();
        for (String stem : stems) {
            if (hasReferenceTranslation(stem, stems) || longestPrefix(stem, stems) == null) {
                bases.add(stem);
            }
        }

        Map<String, List<String>> translationStemsByBase = new TreeMap<>();
        Set<String> localeSuffixes = new TreeSet<>();
        for (String stem : stems) {
            if (!bases.contains(stem)) {
                // Not null: the shortest prefix of a stem which is not a base has no prefix itself, so it is a base.
                String base = longestPrefix(stem, bases);
                translationStemsByBase.computeIfAbsent(base, key -> new ArrayList<>()).add(stem);
                localeSuffixes.add(stem.substring(base.length() + 1));
            }
        }

        List<Bundle> bundles = new ArrayList<>();
        List<String> filesWithoutBase = new ArrayList<>();
        for (String stem : bases) {
            List<String> translationStems = translationStemsByBase.getOrDefault(stem, List.of());
            if (!hasReferenceTranslation(stem, stems) && endsWithLocaleSuffix(stem, localeSuffixes)) {
                filesWithoutBase.add(stem + SUFFIX);
                translationStems.forEach(translationStem -> filesWithoutBase.add(translationStem + SUFFIX));
                continue;
            }
            List<Translation> translations = new ArrayList<>();
            for (String translationStem : translationStems) {
                translations.add(new Translation(translationStem + SUFFIX, load(dir.resolve(translationStem + SUFFIX))));
            }
            bundles.add(new Bundle(stem + SUFFIX, load(dir.resolve(stem + SUFFIX)), List.copyOf(translations)));
        }
        return new Scan(List.copyOf(bundles), List.copyOf(filesWithoutBase));
    }

    /**
     * The indexes written as {n} or {n,...} in the text, whether MessageFormat would format them or not.
     *
     * @throws IllegalArgumentException if an index is above {@link #MAX_INDEX}
     */
    static Set<Integer> rawIndexes(String value) {
        Set<Integer> indexes = new TreeSet<>();
        Matcher matcher = RAW_INDEX.matcher(value);
        while (matcher.find()) {
            String digits = matcher.group(1);
            int index;
            try {
                index = Integer.parseInt(digits);
            } catch (NumberFormatException e) {
                index = Integer.MAX_VALUE;
            }
            if (index > MAX_INDEX) {
                throw new IllegalArgumentException("placeholder index " + digits + " is above " + MAX_INDEX);
            }
            indexes.add(index);
        }
        return indexes;
    }

    /**
     * The indexes whose argument MessageFormat puts into the output, found by formatting with one distinct marker
     * per index from 0 to {@code markerCount - 1}.
     *
     * @throws IllegalArgumentException if the value is not a valid pattern for String arguments, which includes a
     *                                  typed format element such as {0,number}: Res.decode formats every value with
     *                                  String arguments from a peer, see ResTest
     */
    static Set<Integer> formattedIndexes(String value, int markerCount) {
        MessageFormat messageFormat = new MessageFormat(value);
        Format[] formats = messageFormat.getFormatsByArgumentIndex();
        for (int i = 0; i < formats.length; i++) {
            if (formats[i] != null) {
                throw new IllegalArgumentException("placeholder " + i + " has a typed format element, which "
                        + "throws for the String arguments of Res.decode; write {" + i + "} and format in code");
            }
        }
        Object[] markers = new Object[markerCount];
        for (int i = 0; i < markerCount; i++) {
            markers[i] = MARKER_START + Integer.toString(i) + MARKER_END;
        }
        String formatted = messageFormat.format(markers);
        Set<Integer> indexes = new TreeSet<>();
        for (int i = 0; i < markerCount; i++) {
            if (formatted.indexOf((String) markers[i]) >= 0) {
                indexes.add(i);
            }
        }
        return indexes;
    }

    static int markerCount(Set<Integer> rawIndexes) {
        return rawIndexes.stream().mapToInt(Integer::intValue).max().orElse(-1) + 1;
    }

    /**
     * The one English base of a directory into which a test copied a single bundle.
     */
    static Bundle onlyBundle(Scan scan) {
        if (scan.bundles().size() != 1) {
            throw new IllegalStateException("Expected one English base, found "
                    + scan.bundles().stream().map(Bundle::fileName).toList());
        }
        return scan.bundles().get(0);
    }

    static void write(Path dir, String fileName, String... lines) throws IOException {
        Files.write(dir.resolve(fileName), List.of(lines), StandardCharsets.UTF_8);
    }

    /**
     * Replaces the value of the first single line entry {@code key=value} for which the mutation returns a new value,
     * and returns its key. The mutation gets the key and the value as written in the file. Comments and the lines of
     * a value which continues over several lines are skipped. The file is then read with {@link Properties} again,
     * so that a line which this simple parser reads differently fails the test instead of mutating another key.
     * <p>
     * Pass only a file which the test copied into its {@code @TempDir}. A file from {@link #resourceDir()} is the
     * build output which the other tests of the same run read.
     */
    static Optional<String> mutateFirstValue(Path file, BiFunction<String, String, Optional<String>> mutation)
            throws IOException {
        List<String> lines = new ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8));
        boolean continued = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            boolean continuation = continued;
            String stripped = line.stripLeading();
            boolean comment = !continuation && (stripped.startsWith("#") || stripped.startsWith("!"));
            continued = !comment && endsWithLineContinuation(line);
            int separator = line.indexOf('=');
            if (continuation || comment || continued || separator <= 0) {
                continue;
            }
            String key = line.substring(0, separator);
            Optional<String> mutated = mutation.apply(key, line.substring(separator + 1));
            if (mutated.isPresent()) {
                Properties before = load(file);
                lines.set(i, key + "=" + mutated.get());
                Files.write(file, lines, StandardCharsets.UTF_8);
                Properties after = load(file);
                Set<String> changedKeys = new TreeSet<>(before.stringPropertyNames());
                changedKeys.addAll(after.stringPropertyNames());
                changedKeys.removeIf(name -> Objects.equals(before.getProperty(name), after.getProperty(name)));
                if (!changedKeys.equals(Set.of(key))) {
                    throw new IllegalStateException(file.getFileName() + ": changing line " + (i + 1)
                            + " changed the keys " + changedKeys + ", expected only " + key);
                }
                return Optional.of(key);
            }
        }
        return Optional.empty();
    }

    private static boolean endsWithLineContinuation(String line) {
        int backslashes = 0;
        for (int i = line.length() - 1; i >= 0 && line.charAt(i) == '\\'; i--) {
            backslashes++;
        }
        return backslashes % 2 == 1;
    }

    private static boolean hasReferenceTranslation(String stem, Set<String> stems) {
        return stems.contains(stem + "_" + REFERENCE_LOCALE);
    }

    /**
     * The longest proper prefix of the stem, cut at a '_', which is in the candidates, or null.
     */
    private static String longestPrefix(String stem, Set<String> candidates) {
        for (int i = stem.lastIndexOf('_'); i > 0; i = stem.lastIndexOf('_', i - 1)) {
            String prefix = stem.substring(0, i);
            if (candidates.contains(prefix)) {
                return prefix;
            }
        }
        return null;
    }

    private static boolean endsWithLocaleSuffix(String stem, Set<String> localeSuffixes) {
        for (int i = stem.indexOf('_'); i > 0; i = stem.indexOf('_', i + 1)) {
            if (localeSuffixes.contains(stem.substring(i + 1))) {
                return true;
            }
        }
        return false;
    }

    private static Properties load(Path file) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IllegalArgumentException e) {
            throw new IOException(file.getFileName() + ": not a valid properties file: " + e.getMessage(), e);
        }
        return properties;
    }
}
