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

package bisq.common.bitcoin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.HexFormat;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// BIP 173 and BIP 350 vectors plus Base58Check addresses. Expected scriptPubKeys were checked
// with an independent Python implementation of the BIP reference code.
class BitcoinAddressDecoderTest {
    @ParameterizedTest
    @CsvSource({
            "MAINNET, BC1QW508D6QEJXTDG4Y5R3ZARVARY0C5XW7KV8F3T4, 0014751e76e8199196d454941c45d1b3a323f1433bd6",
            "TESTNET, tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7, 00201863143c14c5166804bd19203356da136c985678cd4d27a1b8c6329604903262",
            "MAINNET, bc1pw508d6qejxtdg4y5r3zarvary0c5xw7kw508d6qejxtdg4y5r3zarvary0c5xw7kt5nd6y, 5128751e76e8199196d454941c45d1b3a323f1433bd6751e76e8199196d454941c45d1b3a323f1433bd6",
            "MAINNET, BC1SW50QGDZ25J, 6002751e",
            "MAINNET, bc1zw508d6qejxtdg4y5r3zarvaryvaxxpcs, 5210751e76e8199196d454941c45d1b3a323",
            "TESTNET, tb1qqqqqp399et2xygdj5xreqhjjvcmzhxw4aywxecjdzew6hylgvsesrxh6hy, 0020000000c4a5cad46221b2a187905e5266362b99d5e91c6ce24d165dab93e86433",
            "TESTNET, tb1pqqqqp399et2xygdj5xreqhjjvcmzhxw4aywxecjdzew6hylgvsesf3hn0c, 5120000000c4a5cad46221b2a187905e5266362b99d5e91c6ce24d165dab93e86433",
            "MAINNET, bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0, 512079be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798",
            "REGTEST, bcrt1phc8m8vansnl4utths947mjquprw20puwrrdfrwx8akeeu2tqwklsnxsvf0, 5120be0fb3b3b384ff5e2d77816bedc81c08dca7878e18da91b8c7edb39e296075bf",
            "REGTEST, bcrt1qwk6p86mzqmstcsg99qlu2mhsp3766u68jktv6k, 001475b413eb6206e0bc4105283fc56ef00c7dad7347",
            "REGTEST, 2N2x2bA28AsLZZEHss4SjFoyToQV5YYZsJM, a9146a70abd98acf1b0c9fe54a370cdcee69b3681b4887",
            "MAINNET, 1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2, 76a91477bff20c60e522dfaa3350c39b030a5d004e839a88ac",
            "MAINNET, 3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy, a914b472a266d0bd89c13706a4132ccfb16f7c3b9fcb87",
            "MAINNET, 38bZBj5peYS3Husdz7AH3gEUiUbYRD951t, a9144bc07b10e86df307c408da115896a0e8293c24c487",
            "TESTNET, mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn, 76a914243f1394f44554f4ce3fd68649c19adc483ce92488ac"
    })
    void validAddressDecodesToItsScriptPubKey(BitcoinNetwork network, String address, String scriptPubKeyHex) {
        assertThat(BitcoinAddressDecoder.decode(address, network).map(HexFormat.of()::formatHex))
                .contains(scriptPubKeyHex);
    }

    @ParameterizedTest
    @CsvSource({
            // BIP 350 invalid addresses
            "MAINNET, tc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vq5zuyut",
            "MAINNET, bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqh2y7hd",
            "TESTNET, tb1z0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqglt7rf",
            "MAINNET, BC1S0XLXVLHEMJA6C4DQV22UAPCTQUPFHLXM9H8Z3K2E72Q4K9HCZ7VQ54WELL",
            "MAINNET, bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kemeawh",
            "TESTNET, tb1q0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vq24jc47",
            "MAINNET, bc1p38j9r5y49hruaue7wxjce0updqjuyyx0kh56v8s25huc6995vvpql3jow4",
            "MAINNET, BC130XLXVLHEMJA6C4DQV22UAPCTQUPFHLXM9H8Z3K2E72Q4K9HCZ7VQ7ZWS8R",
            "MAINNET, bc1pw5dgrnzv",
            "MAINNET, bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7v8n0nx0muaewav253zgeav",
            "MAINNET, BC1QR508D6QEJXTDG4Y5R3ZARVARYV98GJ9P",
            "TESTNET, tb1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vq47Zagq",
            "MAINNET, bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7v07qwwzcrf",
            "TESTNET, tb1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vpggkg4j",
            "MAINNET, bc1gmk9yu",
            // Base58Check: bad checksum, and a mainnet address on test networks
            "MAINNET, 1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN3",
            "TESTNET, 1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2",
            "REGTEST, 3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy",
            // Right encoding, wrong network
            "MAINNET, tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7",
            "TESTNET, bcrt1qwk6p86mzqmstcsg99qlu2mhsp3766u68jktv6k",
            "REGTEST, bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0",
            "MAINNET, mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn",
            "MAINNET, not-an-address"
    })
    void invalidAddressIsRejected(BitcoinNetwork network, String address) {
        assertThat(BitcoinAddressDecoder.decode(address, network)).isEmpty();
    }

    @Test
    void emptyAndNullAreRejected() {
        assertThat(BitcoinAddressDecoder.decode("", BitcoinNetwork.MAINNET)).isEmpty();
        assertThat(BitcoinAddressDecoder.decode(null, BitcoinNetwork.MAINNET)).isEmpty();
    }

    @Test
    void scriptTypesAreClassified() {
        assertThat(classify(BitcoinNetwork.MAINNET, "1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2")).contains(BitcoinScriptType.P2PKH);
        assertThat(classify(BitcoinNetwork.MAINNET, "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy")).contains(BitcoinScriptType.P2SH);
        assertThat(classify(BitcoinNetwork.MAINNET, "BC1QW508D6QEJXTDG4Y5R3ZARVARY0C5XW7KV8F3T4")).contains(BitcoinScriptType.P2WPKH);
        assertThat(classify(BitcoinNetwork.TESTNET, "tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7")).contains(BitcoinScriptType.P2WSH);
        assertThat(classify(BitcoinNetwork.MAINNET, "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0")).contains(BitcoinScriptType.P2TR);
        // Valid encodings of witness versions without an allowed output type.
        assertThat(classify(BitcoinNetwork.MAINNET, "BC1SW50QGDZ25J")).isEmpty();
        assertThat(classify(BitcoinNetwork.MAINNET, "bc1zw508d6qejxtdg4y5r3zarvaryvaxxpcs")).isEmpty();
        assertThat(classify(BitcoinNetwork.MAINNET, "bc1pw508d6qejxtdg4y5r3zarvary0c5xw7kw508d6qejxtdg4y5r3zarvary0c5xw7kt5nd6y")).isEmpty();
    }

    private static Optional<BitcoinScriptType> classify(BitcoinNetwork network, String address) {
        return BitcoinScriptType.classify(BitcoinAddressDecoder.decode(address, network).orElseThrow());
    }
}
