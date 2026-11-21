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

package bisq.trade.mu_sig;

import org.junit.jupiter.api.Test;

import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MuSigPsbtUnsignedTxTest {
    // Built and hashed with Python hashlib, independent of this code
    private static final String PSBT_HEX = "70736274ff0100b20200000002" + "01".repeat(32) + "0000000000ffffffff"
            + "01".repeat(32) + "0100000000ffffffff022c5f010000000000225120" + "11".repeat(32)
            + "fce9000000000000225120" + "11".repeat(32) + "000000000000000000";
    private static final String TX_ID = "f8be725517d1533a96e17eabd8ed0a7d3d0dd6ca084769bd53dd451597f94f25";

    @Test
    void theTransactionIdAndOutputsAreTheUnsignedTransactions() {
        MuSigPsbtUnsignedTx tx = MuSigPsbtUnsignedTx.fromPsbt(HexFormat.of().parseHex(PSBT_HEX));

        assertThat(tx.getTxId()).isEqualTo(TX_ID);
        assertThat(tx.getOutputAmounts()).containsExactly(89_900L, 59_900L);
        assertThat(MuSigTestPsbts.customPayout(89_900, 59_900).txId()).isEqualTo(TX_ID);
    }

    @Test
    void otherGlobalEntriesAreSkipped() {
        byte[] psbt = HexFormat.of().parseHex(PSBT_HEX.replace("70736274ff", "70736274ff" + "02fb00" + "0400000000"));

        assertThat(MuSigPsbtUnsignedTx.fromPsbt(psbt).getTxId()).isEqualTo(TX_ID);
    }

    @Test
    void anythingButOneWellFormedUnsignedTransactionIsRefused() {
        String tx = PSBT_HEX.substring(16, PSBT_HEX.length() - 10);
        for (String hex : List.of(
                "",
                "70736274ff",
                "70736274fe" + PSBT_HEX.substring(10),
                // No unsigned transaction
                "70736274ff00",
                // Two unsigned transactions
                "70736274ff0100b2" + tx + "0100b2" + tx + "00",
                // The map does not end
                PSBT_HEX.substring(0, 16 + tx.length()),
                // A length beyond the data
                "70736274ff0100ff" + tx + "00",
                // A non-minimal length
                "70736274ff0100fdb200" + tx + "00",
                // Trailing bytes inside the transaction
                "70736274ff0100b3" + tx + "0000",
                // A scriptSig
                "70736274ff0100b3" + tx.replaceFirst("0000000000ffffffff", "000000000151ffffffff") + "00",
                // No inputs
                "70736274ff01000a" + "02000000" + "00" + "00" + "00000000" + "00")) {
            assertThatThrownBy(() -> MuSigPsbtUnsignedTx.fromPsbt(HexFormat.of().parseHex(hex)))
                    .as(hex)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    // The unsigned transaction of PSBT_HEX with a BIP144 witness of one 64 byte signature per input: the witness is
    // not part of the transaction ID
    @Test
    void theTransactionIdOfASignedTransactionLeavesOutItsWitness() {
        String unsignedTx = PSBT_HEX.substring(16, PSBT_HEX.length() - 10);
        String witness = ("01" + "40" + "5a".repeat(64)).repeat(2);
        String signedTx = unsignedTx.substring(0, 8) + "0001" + unsignedTx.substring(8, unsignedTx.length() - 8)
                + witness + unsignedTx.substring(unsignedTx.length() - 8);

        assertThat(MuSigPsbtUnsignedTx.txIdOfTransaction(HexFormat.of().parseHex(signedTx))).isEqualTo(TX_ID);
        assertThat(MuSigPsbtUnsignedTx.txIdOfTransaction(HexFormat.of().parseHex(unsignedTx))).isEqualTo(TX_ID);
        assertThat(MuSigPsbtUnsignedTx.txIdOfTransaction(MuSigTestPsbts.signedTx())).isEqualTo(MuSigTestPsbts.TX_ID);

        for (String hex : List.of(
                "",
                "070809",
                // The witness ends early
                signedTx.substring(0, signedTx.length() - 8 - 2) + unsignedTx.substring(unsignedTx.length() - 8),
                // Trailing bytes
                signedTx + "00",
                // No inputs
                "02000000" + "00" + "00" + "00000000")) {
            assertThatThrownBy(() -> MuSigPsbtUnsignedTx.txIdOfTransaction(HexFormat.of().parseHex(hex)))
                    .as(hex)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void anOutputAmountAboveTheMoneySupplyIsRefused() {
        byte[] psbt = MuSigTestPsbts.customPayout(21_000_000L * 100_000_000L + 1, 1).psbt();

        assertThatThrownBy(() -> MuSigPsbtUnsignedTx.fromPsbt(psbt)).isInstanceOf(IllegalArgumentException.class);
    }
}
