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

package bisq.wallet;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The form of BIP39 seed words of the English list, which a user types to restore a wallet. musigd checks the words
 * against the list and the checksum; this check only keeps a malformed input from reaching the daemon. No message names
 * a word, as the words give the funds.
 */
public final class WalletSeedWords {
    static final Set<Integer> WORD_COUNTS = Set.of(12, 15, 18, 21, 24);
    // Every word of the BIP39 English list has 3 to 8 lowercase letters
    private static final Pattern WORD = Pattern.compile("[a-z]{3,8}");

    private WalletSeedWords() {
    }

    /**
     * Splits the typed text at whitespace and lowercases it.
     *
     * @throws IllegalArgumentException if the text is no list of 12, 15, 18, 21 or 24 words of the English form
     */
    public static List<String> parse(String text) {
        String trimmed = text.strip();
        List<String> words = trimmed.isEmpty()
                ? List.of()
                : Arrays.stream(trimmed.split("\\s+")).map(word -> word.toLowerCase(Locale.ROOT)).toList();
        checkArgument(WORD_COUNTS.contains(words.size()),
                "The seed words must be 12, 15, 18, 21 or 24 words, not " + words.size());
        checkArgument(words.stream().allMatch(word -> WORD.matcher(word).matches()),
                "A seed word holds a character or a length which no word of the English list has");
        return words;
    }
}
