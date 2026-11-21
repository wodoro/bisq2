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

import bisq.i18n.TranslationFiles.Bundle;
import bisq.i18n.TranslationFiles.Scan;
import bisq.i18n.TranslationFiles.Translation;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Stream;

import static bisq.i18n.TranslationFiles.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that a translated value keeps the arguments of its English value when {@code Res.get(key, arguments)}
 * formats it with MessageFormat: the indexes whose argument appears in the formatted text equal the placeholder
 * indexes of the English value. An unescaped apostrophe in a translation, for example in "l'{0}", starts a quoted
 * literal, so the user sees "{0}" instead of the argument.
 * <p>
 * Translated files come from an external process and must not be edited here. The values which lose arguments today
 * are listed in {@code known-lost-arguments.txt}. The list can only shrink: a value which loses an argument and is
 * not listed fails, and a listed value which no longer loses one, or whose file or key is gone, fails too.
 * <p>
 * Only lost arguments are checked. An apostrophe which MessageFormat drops after the last argument is not detected.
 * The English values, and a translation whose placeholder indexes as written differ from English, are checked by
 * {@link TranslationPlaceholderParityTest}.
 */
@Slf4j
public class TranslationArgumentsTest {
    private static final String BASELINE = "/known-lost-arguments.txt";
    private static final String BASELINE_NAME = "known-lost-arguments.txt";

    @Test
    public void translationsKeepTheArgumentsOfEnglishOrAreInTheBaseline() throws IOException, URISyntaxException {
        Scan scan = TranslationFiles.scan(TranslationFiles.resourceDir());
        assertFalse(scan.bundles().isEmpty());
        assertEquals(List.of(), scan.filesWithoutBase());
        long sharedPairs = scan.bundles().stream()
                .flatMap(bundle -> bundle.translations().stream()
                        .flatMap(translation -> translation.values().stringPropertyNames().stream())
                        .filter(key -> bundle.values().containsKey(key)))
                .count();
        assertTrue(sharedPairs > 0);
        List<String> baseline = readBaseline();
        log.info("Lost arguments: {} shared pairs, {} known pairs in {}",
                sharedPairs, baseline.stream().filter(line -> !isComment(line)).count(), BASELINE_NAME);

        List<String> failures = failures(scan, baseline);
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    public void translationWhichKeepsTheArgumentsPasses(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Duration of the trade: {0}");
        write(dir, "a_fr.properties", "k=Duree de l''echange : {0}");

        assertEquals(List.of(), failures(TranslationFiles.scan(dir), List.of()));
    }

    @Test
    public void unlistedLostArgumentFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Duration of the trade: {0}");
        write(dir, "a_fr.properties", "k=Duree de l'echange : {0}");

        List<String> failures = failures(TranslationFiles.scan(dir), List.of());

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("a_fr.properties: k: translated value keeps arguments [], "
                + "English has [0]"), failures.get(0));
        assertTrue(failures.get(0).contains("add this line to " + BASELINE_NAME + ": a_fr.properties\tk"),
                failures.get(0));
    }

    @Test
    public void changedIndexIsLeftToTheParityTest(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0}");
        write(dir, "a_de.properties", "k=Sende {1}");
        Scan scan = TranslationFiles.scan(dir);

        assertEquals(List.of(), failures(scan, List.of()));
        assertEquals(List.of(), failures(scan, List.of("a_de.properties\tk")));
        List<String> arityFailures = TranslationPlaceholderParityTest.arityFailures(scan);
        assertEquals(1, arityFailures.size(), arityFailures.toString());
        assertTrue(arityFailures.get(0).startsWith("a_de.properties: k: "), arityFailures.get(0));
    }

    @Test
    public void listedValueWithAChangedIndexSyncsInTwoSteps(@TempDir Path dir) throws IOException {
        // Step 1, the parity test fails and this one is silent; step 2, the value is fixed and the line must go.
        List<String> baseline = List.of("a_fr.properties\tk");
        write(dir, "a.properties", "k=Duration of the trade: {0}");

        write(dir, "a_fr.properties", "k=Duree de l'echange : {1}");
        Scan changedIndex = TranslationFiles.scan(dir);
        assertEquals(List.of(), failures(changedIndex, baseline));
        assertEquals(1, TranslationPlaceholderParityTest.arityFailures(changedIndex).size());

        write(dir, "a_fr.properties", "k=Duree de l'echange : {0}");
        Scan restoredStillLossy = TranslationFiles.scan(dir);
        assertEquals(List.of(), failures(restoredStillLossy, baseline));
        assertEquals(List.of(), TranslationPlaceholderParityTest.arityFailures(restoredStillLossy));

        write(dir, "a_fr.properties", "k=Duree de l''echange : {0}");
        assertEquals(List.of("a_fr.properties: k: now keeps the arguments of English; "
                + "remove this baseline line from " + BASELINE_NAME + ": a_fr.properties\tk"),
                failures(TranslationFiles.scan(dir), baseline));
    }

    @Test
    public void englishDefectIsLeftToTheParityTest(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Duration of the trade: l'{0}");
        write(dir, "a_fr.properties", "k=Duree de l''echange : {0}");

        assertEquals(List.of(), failures(TranslationFiles.scan(dir), List.of()));
        assertEquals(1, TranslationPlaceholderParityTest.quoteSafetyFailures(TranslationFiles.scan(dir)).size());
    }

    @Test
    public void apostropheDroppedAfterTheLastArgumentIsNotDetected(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Duration: {0}");
        write(dir, "a_fr.properties", "k={0} d'echange");

        assertEquals(List.of(), failures(TranslationFiles.scan(dir), List.of()));
    }

    @Test
    public void listedLostArgumentPasses(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Duration of the trade: {0}");
        write(dir, "a_fr.properties", "k=Duree de l'echange : {0}");

        assertEquals(List.of(), failures(TranslationFiles.scan(dir), List.of("# header", "a_fr.properties\tk")));
    }

    @Test
    public void listedValueWhichKeepsTheArgumentsFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Duration of the trade: {0}");
        write(dir, "a_fr.properties", "k=Duree de l''echange : {0}");

        List<String> failures = failures(TranslationFiles.scan(dir), List.of("a_fr.properties\tk"));

        assertEquals(List.of("a_fr.properties: k: now keeps the arguments of English; "
                + "remove this baseline line from " + BASELINE_NAME + ": a_fr.properties\tk"), failures);
    }

    @Test
    public void listedKeyOrFileWhichIsGoneFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0}", "englishOnly=Send {0}");
        write(dir, "a_fr.properties", "k=Envoyer {0}", "removed=Envoyer l'{0}");

        List<String> failures = failures(TranslationFiles.scan(dir), List.of(
                "a_fr.properties\tenglishOnly",
                "a_fr.properties\tremoved",
                "b_fr.properties\tk"));

        assertEquals(3, failures.size(), failures.toString());
        for (String failure : failures) {
            assertTrue(failure.contains("file or key not found; remove this baseline line"), failure);
        }
    }

    @Test
    public void keyOnlyInTheTranslationIsIgnored(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0}", "untranslated=Send {0}");
        write(dir, "a_fr.properties", "k=Envoyer {0}", "removed=Envoyer l'{0}");

        assertEquals(List.of(), failures(TranslationFiles.scan(dir), List.of()));
    }

    @Test
    public void unsortedOrMalformedBaselineFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0}", "l=Send {0}");
        write(dir, "a_fr.properties", "k=Envoyer l'{0}", "l=Envoyer l'{0}");

        assertEquals(List.of(BASELINE_NAME + " must be sorted and free of duplicates"),
                failures(TranslationFiles.scan(dir), List.of("a_fr.properties\tl", "a_fr.properties\tk")));
        assertEquals(List.of(BASELINE_NAME + ": line 'a_fr.properties k' must be <file>.properties<TAB><key>"),
                failures(TranslationFiles.scan(dir), List.of("a_fr.properties k", "a_fr.properties\tl")));
    }

    @Test
    public void indexAboveTheCapIsLeftToTheParityTest(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0}", "l=Send {10000}");
        write(dir, "a_de.properties", "k=Sende {10000}", "l=Sende {0}");

        assertEquals(List.of(), failures(TranslationFiles.scan(dir), List.of()));
    }

    @Test
    public void translationWhichIsNotAPatternFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0}");
        write(dir, "a_fr.properties", "k=Envoyer {0");

        List<String> failures = failures(TranslationFiles.scan(dir), List.of());

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("a_fr.properties: k: not a valid MessageFormat pattern"),
                failures.get(0));
    }

    @Test
    public void translationWithATypedPlaceholderFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Fee: {0}");
        write(dir, "a_de.properties", "k=Gebuehr: {0,number}");

        List<String> failures = failures(TranslationFiles.scan(dir), List.of());

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("a_de.properties: k: not a valid MessageFormat pattern for String "
                + "arguments: placeholder 0 has a typed format element"), failures.get(0));
    }

    @Test
    public void realUnlistedApostropheBeforeAPlaceholderFails(@TempDir Path dir)
            throws IOException, URISyntaxException {
        List<String> baseline = copyMuSigFiles(dir);
        Set<String> listed = new TreeSet<>(baseline);
        Mutation mutation = mutateFirstUnlisted(dir, listed, value -> value.contains("''{")
                ? Optional.of(value.replaceFirst("''\\{", "'{"))
                : Optional.empty());

        List<String> failures = failures(TranslationFiles.scan(dir), baseline);

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith(mutation.fileName() + ": " + mutation.key() + ": translated value"),
                failures.get(0));
        assertTrue(failures.get(0).contains("add this line"), failures.get(0));
    }

    @Test
    public void realUnlistedChangedIndexIsLeftToTheParityTest(@TempDir Path dir)
            throws IOException, URISyntaxException {
        List<String> baseline = copyMuSigFiles(dir);
        Set<String> listed = new TreeSet<>(baseline);
        Mutation mutation = mutateFirstUnlisted(dir, listed, value -> value.contains("{0}") && !value.contains("{1}")
                ? Optional.of(value.replace("{0}", "{1}"))
                : Optional.empty());
        Scan scan = TranslationFiles.scan(dir);

        assertEquals(List.of(), failures(scan, baseline));
        List<String> arityFailures = TranslationPlaceholderParityTest.arityFailures(scan);
        assertEquals(1, arityFailures.size(), arityFailures.toString());
        assertTrue(arityFailures.get(0).startsWith(mutation.fileName() + ": " + mutation.key() + ": "),
                arityFailures.get(0));
    }

    @Test
    public void realListedValueWhichKeepsTheArgumentsFails(@TempDir Path dir) throws IOException, URISyntaxException {
        List<String> baseline = copyMuSigFiles(dir);
        Set<String> listed = new TreeSet<>(baseline);
        Scan scan = TranslationFiles.scan(dir);
        Bundle bundle = TranslationFiles.onlyBundle(scan);
        String entry = bundle.translations().stream()
                .flatMap(translation -> translation.values().stringPropertyNames().stream()
                        .filter(key -> bundle.values().containsKey(key))
                        .filter(key -> !TranslationFiles.rawIndexes(bundle.values().getProperty(key)).isEmpty())
                        .map(key -> translation.fileName() + "\t" + key))
                .filter(pair -> !listed.contains(pair))
                .sorted()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Test data gone: no unlisted mu_sig pair whose English "
                        + "value has placeholders. Update this test to the current files."));
        listed.add(entry);

        List<String> failures = failures(scan, new ArrayList<>(listed));

        assertEquals(List.of(entry.replace("\t", ": ") + ": now keeps the arguments of English; "
                + "remove this baseline line from " + BASELINE_NAME + ": " + entry), failures);
    }

    static List<String> failures(Scan scan, List<String> baselineLines) {
        List<String> failures = new ArrayList<>();
        List<String> entries = new ArrayList<>();
        for (String line : baselineLines) {
            if (isComment(line)) {
                continue;
            }
            String[] parts = line.split("\t", -1);
            if (parts.length != 2 || !parts[0].endsWith(".properties") || parts[1].isEmpty()) {
                failures.add(BASELINE_NAME + ": line '" + line + "' must be <file>.properties<TAB><key>");
                return failures;
            }
            entries.add(line);
        }
        if (!entries.equals(new ArrayList<>(new TreeSet<>(entries)))) {
            failures.add(BASELINE_NAME + " must be sorted and free of duplicates");
            return failures;
        }
        Set<String> listed = new TreeSet<>(entries);

        Set<String> sharedPairs = new TreeSet<>();
        for (Bundle bundle : scan.bundles()) {
            for (Translation translation : bundle.translations()) {
                for (String key : new TreeSet<>(translation.values().stringPropertyNames())) {
                    String englishValue = bundle.values().getProperty(key);
                    if (englishValue == null) {
                        continue;
                    }
                    String pair = translation.fileName() + "\t" + key;
                    sharedPairs.add(pair);
                    String context = translation.fileName() + ": " + key + ": ";
                    String translatedValue = translation.values().getProperty(key);
                    // TranslationPlaceholderParityTest makes the raw indexes of an English value equal to the
                    // formatted ones. Using the raw indexes here keeps an English defect out of this check, so it
                    // is reported once there and does not turn up as a change of every translation of the key.
                    Set<Integer> englishIndexes;
                    Set<Integer> translatedRawIndexes;
                    try {
                        englishIndexes = TranslationFiles.rawIndexes(englishValue);
                        translatedRawIndexes = TranslationFiles.rawIndexes(translatedValue);
                    } catch (IllegalArgumentException e) {
                        // An index above the cap; TranslationPlaceholderParityTest reports it once.
                        continue;
                    }
                    Set<Integer> rawIndexes = new TreeSet<>(englishIndexes);
                    rawIndexes.addAll(translatedRawIndexes);
                    int markerCount = TranslationFiles.markerCount(rawIndexes);
                    Set<Integer> translatedIndexes;
                    try {
                        translatedIndexes = TranslationFiles.formattedIndexes(translatedValue, markerCount);
                    } catch (IllegalArgumentException e) {
                        failures.add(context + "not a valid MessageFormat pattern for String arguments: "
                                + e.getMessage());
                        continue;
                    }
                    if (!translatedRawIndexes.equals(englishIndexes)) {
                        // An arity failure of TranslationPlaceholderParityTest, whose message gives the fix. The
                        // baseline only takes arguments lost to quoting, so this check must not ask for a line.
                        continue;
                    }
                    boolean lost = !englishIndexes.equals(translatedIndexes);
                    if (lost && !listed.contains(pair)) {
                        failures.add(context + "translated value keeps arguments " + translatedIndexes
                                + ", English has " + englishIndexes + ". Do not edit translated files: report the "
                                + "value to the translation maintainers, then add this line to " + BASELINE_NAME
                                + ": " + pair);
                    } else if (!lost && listed.contains(pair)) {
                        failures.add(context + "now keeps the arguments of English; remove this baseline line from "
                                + BASELINE_NAME + ": " + pair);
                    }
                }
            }
        }
        for (String entry : listed) {
            if (!sharedPairs.contains(entry)) {
                failures.add(entry.replace("\t", ": ") + ": file or key not found; remove this baseline line from "
                        + BASELINE_NAME + ": " + entry);
            }
        }
        return failures;
    }

    private static boolean isComment(String line) {
        return line.isBlank() || line.startsWith("#");
    }

    private static List<String> readBaseline() throws IOException {
        try (InputStream inputStream = TranslationArgumentsTest.class.getResourceAsStream(BASELINE)) {
            assertNotNull(inputStream, BASELINE);
            return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
    }

    private record Mutation(String fileName, String key) {
    }

    /**
     * Copies the mu_sig files and returns the baseline lines of the mu_sig translations.
     */
    private static List<String> copyMuSigFiles(Path dir) throws IOException, URISyntaxException {
        Path resources = TranslationFiles.resourceDir();
        try (Stream<Path> stream = Files.list(resources)) {
            for (Path file : stream.toList()) {
                String name = file.getFileName().toString();
                if (name.equals("mu_sig.properties") || name.startsWith("mu_sig_")) {
                    Files.copy(file, dir.resolve(name));
                }
            }
        }
        return readBaseline().stream().filter(line -> line.startsWith("mu_sig_")).toList();
    }

    /**
     * Applies the mutation to the first single line value of a mu_sig translation which is not listed, whose key is
     * in English and for which the mutation returns a new value.
     */
    private static Mutation mutateFirstUnlisted(Path dir,
                                                Set<String> listed,
                                                Function<String, Optional<String>> mutation)
            throws IOException {
        Properties english = TranslationFiles.onlyBundle(TranslationFiles.scan(dir)).values();
        List<Path> files;
        try (Stream<Path> stream = Files.list(dir)) {
            files = stream.filter(file -> file.getFileName().toString().startsWith("mu_sig_")).sorted().toList();
        }
        for (Path file : files) {
            String fileName = file.getFileName().toString();
            Optional<String> key = TranslationFiles.mutateFirstValue(file, (candidate, value) ->
                    english.containsKey(candidate) && !listed.contains(fileName + "\t" + candidate)
                            ? mutation.apply(value)
                            : Optional.empty());
            if (key.isPresent()) {
                return new Mutation(fileName, key.get());
            }
        }
        throw new IllegalStateException("Test data gone: no unlisted single line value of a mu_sig translation "
                + "accepts the mutation. Update this test to the current files.");
    }
}
