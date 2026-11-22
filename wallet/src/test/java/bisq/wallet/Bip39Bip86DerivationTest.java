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

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Every expected value comes from a BIP text, never from the helper: BIP39 (test vectors, passphrase "TREZOR"),
// BIP86 (root key of its test vector) and BIP32 (master key of test vector 1). The one exception is the tprv root:
// no BIP lists it (BIP49 lists the master key of these words with its own uprv version bytes, BIP84 a zprv root);
// it is the BIP86 root re-encoded with the testnet version bytes of BIP32, recomputed outside this code for a review
class Bip39Bip86DerivationTest {
    static final List<String> ABANDON_ABOUT = Stream.concat(Collections.nCopies(11, "abandon").stream(),
            Stream.of("about")).toList();

    @Test
    void bip39SeedOfTheFirstTestVector() {
        assertEquals("c55257c360c07c72029aebc1b53c05ed0362ada38ead3e3e9efa3708e53495531f09a6987599d18264c1e1c92f2cf1"
                        + "41630c7a3c4ab7c81b2f001698e7463b04",
                HexFormat.of().formatHex(Bip39Bip86Derivation.seed(ABANDON_ABOUT, "TREZOR")));
    }

    // 24 words, the length which musigd creates
    @Test
    void bip39SeedOfThe24WordTestVector() {
        List<String> words = List.of(("letter advice cage absurd amount doctor acoustic avoid "
                + "letter advice cage absurd amount doctor acoustic avoid "
                + "letter advice cage absurd amount doctor acoustic bless").split(" "));

        assertEquals("c0c519bd0e91a2ed54357d9d1ebef6f5af218a153624cf4f2da911a0ed8f7a09e2ef61af0aca007096df430022f7a2"
                        + "b6fb91661a9589097069720d015e4e982f",
                HexFormat.of().formatHex(Bip39Bip86Derivation.seed(words, "TREZOR")));
    }

    @Test
    void rootKeyOfTheBip86TestVector() {
        byte[] seed = Bip39Bip86Derivation.seed(ABANDON_ABOUT, "");

        assertEquals("xprv9s21ZrQH143K3GJpoapnV8SFfukcVBSfeCficPSGfubmSFDxo1kuHnLisriDvSnRRuL2Qrg5ggqHKNVpxR86QEC8w35uxmGo"
                        + "ggxtQTPvfUu",
                Bip39Bip86Derivation.masterKey(seed, Bip39Bip86Derivation.MAINNET_PRIVATE));
    }

    @Test
    void rootKeyOfTheBip86TestVectorWithTestnetVersionBytes() {
        byte[] seed = Bip39Bip86Derivation.seed(ABANDON_ABOUT, "");

        assertEquals("tprv8ZgxMBicQKsPe5YMU9gHen4Ez3ApihUfykaqUorj9t6FDqy3nP6eoXiAo2ssvpAjoLroQxHqr3R5nE3a5dU3DHTjTgJDd7z"
                        + "rbniJr6nrCzd",
                Bip39Bip86Derivation.masterKey(seed, Bip39Bip86Derivation.TESTNET_PRIVATE));
    }

    @Test
    void masterKeyOfBip32TestVector1() {
        byte[] seed = HexFormat.of().parseHex("000102030405060708090a0b0c0d0e0f");

        assertEquals("xprv9s21ZrQH143K3QTDL4LXw2F7HEK3wJUD2nW2nRk4stbPy6cq3jPPqjiChkVvvNKmPGJxWUtg6LnF5kejMRNNU3TGtRBeJgk33y"
                        + "uGBxrMPHi",
                Bip39Bip86Derivation.masterKey(seed, Bip39Bip86Derivation.MAINNET_PRIVATE));
    }

    @Test
    void externalBip86DescriptorOfACoinType() {
        assertEquals("tr(tprvKEY/86h/1h/0h/0/*)", Bip39Bip86Derivation.externalDescriptor("tprvKEY", 1));
        assertEquals("tr(tprvKEY/86h/0h/0h/0/*)", Bip39Bip86Derivation.externalDescriptor("tprvKEY", 0));
    }
}
