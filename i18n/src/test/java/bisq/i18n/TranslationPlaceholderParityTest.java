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
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.UnaryOperator;

import static bisq.i18n.TranslationFiles.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Two guards for the English i18n files, which this project edits, against their translations, which an external
 * process produces.
 * <p>
 * Arity parity: a translated value has the same raw placeholder indexes as its English value. A translation of an
 * older English text is kept until the external process translates the new text. If an English edit changes the
 * placeholders of an existing key, the old translations are then formatted with the wrong arguments.
 * <p>
 * Quote safety: an English value with placeholders keeps every placeholder under MessageFormat, which
 * {@code Res.get(key, arguments)} uses. A single apostrophe starts a quoted literal there, so the placeholders after
 * it are printed as text, and every locale which falls back to English shows them. Translated values are not checked
 * for quote safety: the external process which produces them owns that defect, and {@link TranslationArgumentsTest}
 * keeps it from growing.
 * <p>
 * An English value without placeholders is not checked, because {@code Res.get(key)} returns it as written. If code
 * passes arguments for such a key, MessageFormat drops its single apostrophes; that is not detected.
 * <p>
 * A typed format element such as {0,number} fails quote safety on purpose. {@code Res.decode} formats a value with
 * String arguments from a peer, and a typed element throws for a String; {@code ResTest} rejects it in every file for
 * the same reason. Arity parity counts it as its index, so only one of the two checks reports it.
 */
@Slf4j
public class TranslationPlaceholderParityTest {
    @Test
    public void translationsHaveTheRawPlaceholderIndexesOfEnglish() throws IOException, URISyntaxException {
        Scan scan = TranslationFiles.scan(TranslationFiles.resourceDir());
        int translations = 0;
        int sharedKeys = 0;
        for (Bundle bundle : scan.bundles()) {
            for (Translation translation : bundle.translations()) {
                translations++;
                for (String key : translation.values().stringPropertyNames()) {
                    if (bundle.values().containsKey(key)) {
                        sharedKeys++;
                    }
                }
            }
        }
        log.info("Arity parity: {} English bases, {} translations, {} shared keys",
                scan.bundles().size(), translations, sharedKeys);
        assertFalse(scan.bundles().isEmpty());
        assertTrue(translations > 0);
        assertTrue(sharedKeys > 0);

        List<String> failures = arityFailures(scan);
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    public void englishValuesKeepEveryPlaceholderWhenFormatted() throws IOException, URISyntaxException {
        Scan scan = TranslationFiles.scan(TranslationFiles.resourceDir());
        int englishKeys = scan.bundles().stream().mapToInt(bundle -> bundle.values().size()).sum();
        log.info("Quote safety: {} English keys", englishKeys);
        assertTrue(englishKeys > 0);

        List<String> failures = quoteSafetyFailures(scan);
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    public void equalPlaceholderIndexesPass(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0} to {1}");
        write(dir, "a_de.properties", "k=Sende {0} an {1}");

        assertEquals(List.of(), arityFailures(TranslationFiles.scan(dir)));
    }

    @Test
    public void translationWhichDropsAnIndexFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0} to {1}");
        write(dir, "a_de.properties", "k=Sende {0}");

        List<String> failures = arityFailures(TranslationFiles.scan(dir));

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("a_de.properties: k: English indexes [0, 1], translated indexes [0]"),
                failures.get(0));
        assertTrue(failures.get(0).contains("new key name"), failures.get(0));
    }

    @Test
    public void translationWhichAddsAnIndexFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0}");
        write(dir, "a_de.properties", "k=Sende {0} an {1}");

        List<String> failures = arityFailures(TranslationFiles.scan(dir));

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("a_de.properties: k: English indexes [0], translated indexes [0, 1]"),
                failures.get(0));
    }

    @Test
    public void translationWithADifferentIndexFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0}");
        write(dir, "a_de.properties", "k=Sende {1}");

        List<String> failures = arityFailures(TranslationFiles.scan(dir));

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("a_de.properties: k: English indexes [0], translated indexes [1]"),
                failures.get(0));
    }

    @Test
    public void typedPlaceholderCountsAsItsIndex(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send { 0 } and {1,number}");
        write(dir, "a_de.properties", "k=Sende {0} und {1}");

        assertEquals(List.of(), arityFailures(TranslationFiles.scan(dir)));
    }

    @Test
    public void quotedPlaceholderCountsAsAnIndex(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Write '{0}' and {1}");
        write(dir, "a_de.properties", "k=Schreibe '{0}' und {1}");
        write(dir, "b.properties", "k=Write '{0}' and {1}");
        write(dir, "b_de.properties", "k=Schreibe {1}");

        List<String> failures = arityFailures(TranslationFiles.scan(dir));

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("b_de.properties: k: English indexes [0, 1], translated indexes [1]"),
                failures.get(0));
    }

    @Test
    public void loneApostropheInATranslationIsNotAnArityFailure(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Duration of the trade: {0}");
        write(dir, "a_fr.properties", "k=Duree de l'echange : {0}");

        assertEquals(List.of(), arityFailures(TranslationFiles.scan(dir)));
    }

    @Test
    public void keyOnlyInTheTranslationIsIgnored(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0}");
        write(dir, "a_de.properties", "k=Sende {0}", "removed=Alt {0} {1}");

        assertEquals(List.of(), arityFailures(TranslationFiles.scan(dir)));
    }

    @Test
    public void localeVariantBelongsToTheEnglishBase(@TempDir Path dir) throws IOException {
        write(dir, "bisq_easy.properties", "k=Send {0} to {1}");
        write(dir, "bisq_easy_af_ZA.properties", "k=Stuur {0}");
        write(dir, "bisq_easy_pt.properties", "k=Envie {0} para {1}");
        write(dir, "bisq_easy_pt_BR.properties", "k=Envie {0} para {1}");

        Scan scan = TranslationFiles.scan(dir);

        assertEquals(1, scan.bundles().size());
        assertEquals("bisq_easy.properties", scan.bundles().get(0).fileName());
        assertEquals(List.of("bisq_easy_af_ZA.properties", "bisq_easy_pt.properties", "bisq_easy_pt_BR.properties"),
                scan.bundles().get(0).translations().stream().map(Translation::fileName).toList());
        List<String> failures = arityFailures(scan);
        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("bisq_easy_af_ZA.properties: k:"), failures.get(0));
    }

    @Test
    public void bundleWhoseNameExtendsAnotherBundleIsABase(@TempDir Path dir) throws IOException {
        write(dir, "trade.properties", "k=Send {0}");
        write(dir, "trade_de.properties", "k=Sende {0}");
        write(dir, "trade_zh-Hans.properties", "k={0}");
        write(dir, "trade_apps.properties", "k=Open {0} with {1}");
        write(dir, "trade_apps_de.properties", "k=Oeffne {0}");
        write(dir, "trade_apps_zh-Hans.properties", "k={0} {1}");

        Scan scan = TranslationFiles.scan(dir);

        assertEquals(List.of("trade.properties", "trade_apps.properties"),
                scan.bundles().stream().map(Bundle::fileName).toList());
        assertEquals(List.of("trade_apps_de.properties", "trade_apps_zh-Hans.properties"),
                scan.bundles().get(1).translations().stream().map(Translation::fileName).toList());
        List<String> failures = arityFailures(scan);
        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("trade_apps_de.properties: k: English indexes [0, 1]"), failures.get(0));
    }

    @Test
    public void newBundleWithoutTranslationsIsABase(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0}");
        write(dir, "a_de.properties", "k=Sende {0}");
        write(dir, "b.properties", "k=Send {0} to {1}");

        Scan scan = TranslationFiles.scan(dir);

        assertEquals(List.of("a.properties", "b.properties"), scan.bundles().stream().map(Bundle::fileName).toList());
        assertEquals(List.of(), scan.bundles().get(1).translations());
        assertEquals(List.of(), arityFailures(scan));
    }

    @Test
    public void translationsOfAMissingBaseAllFail(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0}");
        write(dir, "a_pt.properties", "k=Envie {0}");
        write(dir, "x_pt.properties", "k=Envie {0}");
        write(dir, "x_pt_BR.properties", "k=Envie {0}");

        Scan scan = TranslationFiles.scan(dir);

        assertEquals(List.of("x_pt.properties", "x_pt_BR.properties"), scan.filesWithoutBase());
        assertEquals(2, arityFailures(scan).size());
    }

    @Test
    public void translationWithoutBaseFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0}");
        write(dir, "a_de.properties", "k=Sende {0}");
        write(dir, "b_de.properties", "k=Sende {0}");

        List<String> failures = arityFailures(TranslationFiles.scan(dir));

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("b_de.properties: no English base file"), failures.get(0));
    }

    @Test
    public void realTranslationWithoutItsBaseFails(@TempDir Path dir) throws IOException, URISyntaxException {
        Path resources = TranslationFiles.resourceDir();
        for (String name : List.of("default.properties", "default_de.properties", "mu_sig_de.properties")) {
            Files.copy(resources.resolve(name), dir.resolve(name));
        }

        List<String> failures = arityFailures(TranslationFiles.scan(dir));

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("mu_sig_de.properties: no English base file"), failures.get(0));
    }

    @Test
    public void realTranslationWithARemovedPlaceholderFails(@TempDir Path dir) throws IOException, URISyntaxException {
        Path resources = TranslationFiles.resourceDir();
        Files.copy(resources.resolve("mu_sig.properties"), dir.resolve("mu_sig.properties"));
        Files.copy(resources.resolve("mu_sig_tl.properties"), dir.resolve("mu_sig_tl.properties"));
        Properties english = TranslationFiles.onlyBundle(TranslationFiles.scan(dir)).values();
        String key = mutateFirstValueWithOneIndexZero(dir.resolve("mu_sig_tl.properties"), english,
                value -> value.replaceFirst("\\{0}", ""));

        List<String> failures = arityFailures(TranslationFiles.scan(dir));

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("mu_sig_tl.properties: " + key + ": "), failures.get(0));
    }

    @Test
    public void englishValueWithALoneApostropheBeforeAPlaceholderFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "ok=Can''t {0}", "noPlaceholder=Can't", "bad=Can't {0}");

        List<String> failures = quoteSafetyFailures(TranslationFiles.scan(dir));

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("a.properties: bad: raw indexes [0], formatted indexes []"),
                failures.get(0));
        assertTrue(failures.get(0).contains("write an apostrophe as ''"), failures.get(0));
    }

    @Test
    public void englishValueWithALoneApostropheAfterThePlaceholdersFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k={0} can't");

        List<String> failures = quoteSafetyFailures(TranslationFiles.scan(dir));

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("a.properties: k: a single apostrophe"), failures.get(0));
    }

    @Test
    public void quoteSafetyIgnoresTranslations(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Duration of the trade: {0}");
        write(dir, "a_fr.properties", "k=Duree de l'echange : {0}");

        assertEquals(List.of(), quoteSafetyFailures(TranslationFiles.scan(dir)));
    }

    @Test
    public void englishValueWhichIsNotAPatternFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0} {1");

        List<String> failures = quoteSafetyFailures(TranslationFiles.scan(dir));

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("a.properties: k: not a valid MessageFormat pattern"), failures.get(0));
    }

    @Test
    public void englishValueWithATypedPlaceholderFails(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Fee: {0,number,#.##}");
        write(dir, "a_de.properties", "k=Gebuehr: {0,number,#.##}");
        Scan scan = TranslationFiles.scan(dir);

        assertEquals(List.of("a.properties: k: not a valid MessageFormat pattern for String arguments: placeholder 0 "
                + "has a typed format element, which throws for the String arguments of Res.decode; write {0} and "
                + "format in code"), quoteSafetyFailures(scan));
        assertEquals(List.of(), arityFailures(scan));
    }

    @Test
    public void translationWithAnIndexAboveTheCapFailsNamingFileAndKey(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0}");
        write(dir, "a_de.properties", "k=Sende {99999999999}");

        List<String> failures = arityFailures(TranslationFiles.scan(dir));

        assertEquals(List.of("a_de.properties: k: placeholder index 99999999999 is above 9999"), failures);
    }

    @Test
    public void englishValueWithAnIndexAboveTheCapFailsOnce(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {10000}");
        write(dir, "a_de.properties", "k=Sende {10000}");
        Scan scan = TranslationFiles.scan(dir);

        List<String> failures = quoteSafetyFailures(scan);

        assertEquals(List.of("a.properties: k: not a valid MessageFormat pattern for String arguments: "
                + "placeholder index 10000 is above 9999"), failures);
        assertEquals(List.of(), arityFailures(scan));
    }

    @Test
    public void malformedPropertiesFileNamesTheFile(@TempDir Path dir) throws IOException {
        write(dir, "a.properties", "k=Send {0}");
        write(dir, "a_de.properties", "k=Sende \\u12");

        IOException exception = assertThrows(IOException.class, () -> TranslationFiles.scan(dir));

        assertTrue(exception.getMessage().startsWith("a_de.properties: not a valid properties file"),
                exception.getMessage());
    }

    @Test
    public void realEnglishValueWithAnElisionBeforeAPlaceholderFails(@TempDir Path dir)
            throws IOException, URISyntaxException {
        Path resources = TranslationFiles.resourceDir();
        Files.copy(resources.resolve("mu_sig.properties"), dir.resolve("mu_sig.properties"));
        Properties english = TranslationFiles.onlyBundle(TranslationFiles.scan(dir)).values();
        String key = mutateFirstValueWithOneIndexZero(dir.resolve("mu_sig.properties"), english,
                value -> value.replaceFirst("\\{0}", "l'{0}"));

        List<String> failures = quoteSafetyFailures(TranslationFiles.scan(dir));

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).startsWith("mu_sig.properties: " + key + ": "), failures.get(0));
    }

    static List<String> arityFailures(Scan scan) {
        List<String> failures = new ArrayList<>();
        for (String fileName : scan.filesWithoutBase()) {
            failures.add(fileName + ": no English base file. A translation is compared with the English file whose "
                    + "name is the longest prefix of its name; an English file has a _zh-Hans translation.");
        }
        for (Bundle bundle : scan.bundles()) {
            for (Translation translation : bundle.translations()) {
                for (String key : new TreeSet<>(translation.values().stringPropertyNames())) {
                    String englishValue = bundle.values().getProperty(key);
                    if (englishValue == null) {
                        continue;
                    }
                    String context = translation.fileName() + ": " + key + ": ";
                    Set<Integer> englishIndexes;
                    try {
                        englishIndexes = TranslationFiles.rawIndexes(englishValue);
                    } catch (IllegalArgumentException e) {
                        // quoteSafetyFailures reports the English value.
                        continue;
                    }
                    Set<Integer> translatedIndexes;
                    try {
                        translatedIndexes = TranslationFiles.rawIndexes(translation.values().getProperty(key));
                    } catch (IllegalArgumentException e) {
                        failures.add(context + e.getMessage());
                        continue;
                    }
                    if (!englishIndexes.equals(translatedIndexes)) {
                        failures.add(context + "English indexes " + englishIndexes
                                + ", translated indexes " + translatedIndexes + ". Change the placeholders of an "
                                + "existing key only by using a new key name; do not edit translated files.");
                    }
                }
            }
        }
        return failures;
    }

    static List<String> quoteSafetyFailures(Scan scan) {
        List<String> failures = new ArrayList<>();
        for (Bundle bundle : scan.bundles()) {
            for (String key : new TreeSet<>(bundle.values().stringPropertyNames())) {
                String value = bundle.values().getProperty(key);
                String context = bundle.fileName() + ": " + key + ": ";
                Set<Integer> rawIndexes;
                Set<Integer> formattedIndexes;
                try {
                    rawIndexes = TranslationFiles.rawIndexes(value);
                    if (rawIndexes.isEmpty()) {
                        // Res.get(key) without arguments returns the text as written, so an apostrophe is correct
                        // there.
                        continue;
                    }
                    int markerCount = TranslationFiles.markerCount(rawIndexes);
                    formattedIndexes = TranslationFiles.formattedIndexes(value, markerCount);
                } catch (IllegalArgumentException e) {
                    failures.add(context + "not a valid MessageFormat pattern for String arguments: " + e.getMessage());
                    continue;
                }
                if (!formattedIndexes.equals(rawIndexes)) {
                    failures.add(context + "raw indexes " + rawIndexes + ", formatted indexes " + formattedIndexes
                            + ". A single apostrophe starts MessageFormat quoting and hides the placeholders after "
                            + "it; write an apostrophe as '' in a value that contains placeholders.");
                } else if (value.replace("''", "").indexOf('\'') >= 0) {
                    failures.add(context + "a single apostrophe is dropped by MessageFormat in a value that "
                            + "contains placeholders; write an apostrophe as ''. This also rejects quoted "
                            + "literals such as '{'.");
                }
            }
        }
        return failures;
    }

    /**
     * Applies the mutation to the first single line value of the file whose key is in the English values and whose
     * value contains {0} once and no apostrophe, and returns that key.
     */
    private static String mutateFirstValueWithOneIndexZero(Path file,
                                                           Properties english,
                                                           UnaryOperator<String> mutation) throws IOException {
        return TranslationFiles.mutateFirstValue(file, (key, value) ->
                        english.containsKey(key) && value.split("\\{0}", -1).length == 2 && !value.contains("'")
                                ? Optional.of(mutation.apply(value))
                                : Optional.empty())
                .orElseThrow(() -> new IllegalStateException("Test data gone: " + file.getFileName()
                        + " has no single line value with one {0} and no apostrophe whose key is in English. "
                        + "Update this test to the current files."));
    }
}
