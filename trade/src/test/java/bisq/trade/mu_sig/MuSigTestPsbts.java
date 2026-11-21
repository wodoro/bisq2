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

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Custom payout PSBTs of the form musigd returns (two inputs, buyer and seller output, BIP174 version 0), with their
 * transaction ID computed here, independent of {@link MuSigPsbtUnsignedTx}.
 */
public final class MuSigTestPsbts {
    public record Fixture(byte[] psbt, String txId) {
    }

    // The outputs of a response to the mediation result 120,000 / 80,000 sat of a 200,000 sat pot, at a fee of 200 sat
    public static final long BUYER_OUTPUT = 119_900;
    public static final long SELLER_OUTPUT = 79_900;
    public static final String TX_ID = customPayout(BUYER_OUTPUT, SELLER_OUTPUT).txId();
    public static final String OTHER_TX_ID = customPayout(BUYER_OUTPUT, SELLER_OUTPUT, 2).txId();

    private MuSigTestPsbts() {
    }

    // The PSBT of TX_ID
    public static byte[] psbt() {
        return customPayout(BUYER_OUTPUT, SELLER_OUTPUT).psbt();
    }

    // Another PSBT of TX_ID, as the other trader signs it
    public static byte[] psbtOfOtherSigner() {
        return customPayout(BUYER_OUTPUT, SELLER_OUTPUT, 1, 2).psbt();
    }

    // The PSBT of OTHER_TX_ID
    public static byte[] otherTxPsbt() {
        return customPayout(BUYER_OUTPUT, SELLER_OUTPUT, 2).psbt();
    }

    // The PSBT of TX_ID with an unknown global entry which makes it the given size (at least 450 bytes)
    public static byte[] psbtOfSize(int size) {
        byte[] psbt = psbt();
        int valueLength = size - psbt.length - 5;
        ByteArrayOutputStream padded = new ByteArrayOutputStream();
        padded.write(psbt, 0, 5);
        padded.writeBytes(new byte[]{0x01, (byte) 0xfc, (byte) 0xfd, (byte) valueLength, (byte) (valueLength >> 8)});
        padded.writeBytes(new byte[valueLength]);
        padded.write(psbt, 5, psbt.length - 5);
        return padded.toByteArray();
    }

    // The transaction of TX_ID as CustomCloseTrade returns it: signed, with a BIP144 witness of one 64 byte signature
    // per input
    public static byte[] signedTx() {
        return signedTx(1);
    }

    // The signed transaction of OTHER_TX_ID
    public static byte[] otherSignedTx() {
        return signedTx(2);
    }

    private static byte[] signedTx(int variant) {
        byte[] tx = unsignedTx(BUYER_OUTPUT, SELLER_OUTPUT, variant);
        ByteArrayOutputStream signed = new ByteArrayOutputStream();
        signed.write(tx, 0, 4);
        signed.writeBytes(new byte[]{0x00, 0x01});
        signed.write(tx, 4, tx.length - 8);
        for (int input = 0; input < 2; input++) {
            signed.writeBytes(new byte[]{0x01, 0x40});
            signed.writeBytes(new byte[64]);
        }
        signed.write(tx, tx.length - 4, 4);
        return signed.toByteArray();
    }

    public static Fixture customPayout(long buyerOutput, long sellerOutput) {
        return customPayout(buyerOutput, sellerOutput, 1);
    }

    // Each variant spends other inputs, so it has another transaction ID
    public static Fixture customPayout(long buyerOutput, long sellerOutput, int variant) {
        return customPayout(buyerOutput, sellerOutput, variant, 0);
    }

    // A signer other than 0 adds an entry to the first input map, which stands in for its signature
    private static Fixture customPayout(long buyerOutput, long sellerOutput, int variant, int signer) {
        byte[] tx = unsignedTx(buyerOutput, sellerOutput, variant);
        ByteArrayOutputStream psbt = new ByteArrayOutputStream();
        psbt.writeBytes(new byte[]{0x70, 0x73, 0x62, 0x74, (byte) 0xff, 0x01, 0x00, (byte) tx.length});
        psbt.writeBytes(tx);
        // End of the global map
        psbt.write(0);
        if (signer != 0) {
            psbt.writeBytes(new byte[]{0x02, (byte) 0xfc, (byte) signer, 0x01, (byte) signer});
        }
        // End of the maps of two inputs and two outputs
        psbt.writeBytes(new byte[4]);
        return new Fixture(psbt.toByteArray(), txId(tx));
    }

    private static byte[] unsignedTx(long buyerOutput, long sellerOutput, int variant) {
        ByteBuffer tx = ByteBuffer.allocate(178).order(ByteOrder.LITTLE_ENDIAN);
        tx.putInt(2).put((byte) 2);
        for (int vout = 0; vout < 2; vout++) {
            byte[] prevTxId = new byte[32];
            Arrays.fill(prevTxId, (byte) variant);
            tx.put(prevTxId).putInt(vout).put((byte) 0).putInt(0xffffffff);
        }
        tx.put((byte) 2);
        for (long amount : new long[]{buyerOutput, sellerOutput}) {
            byte[] p2tr = new byte[34];
            p2tr[0] = 0x51;
            p2tr[1] = 0x20;
            Arrays.fill(p2tr, 2, 34, (byte) 0x11);
            tx.putLong(amount).put((byte) 34).put(p2tr);
        }
        tx.putInt(0);
        return tx.array();
    }

    private static String txId(byte[] tx) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            byte[] hash = sha256.digest(sha256.digest(tx));
            byte[] reversed = new byte[hash.length];
            for (int i = 0; i < hash.length; i++) {
                reversed[i] = hash[hash.length - 1 - i];
            }
            return HexFormat.of().formatHex(reversed);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
