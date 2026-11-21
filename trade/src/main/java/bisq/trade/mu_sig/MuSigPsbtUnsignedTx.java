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

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The unsigned transaction of a BIP174 (version 0) PSBT, which musigd's SignCustomPayoutTx returns and the peer
 * forwards. bisq2 derives the transaction ID and the output amounts from it instead of trusting the values stated
 * next to the PSBT. Only the global map is read; the input and output maps are left to musigd.
 */
@Getter
@ToString
@EqualsAndHashCode
public final class MuSigPsbtUnsignedTx {
    private static final byte[] MAGIC = {0x70, 0x73, 0x62, 0x74, (byte) 0xff};
    private static final int GLOBAL_UNSIGNED_TX = 0x00;
    private static final long MAX_MONEY_SATS = 21_000_000L * 100_000_000L;

    // Hex in the byte order Bitcoin displays, as musigd's txId
    private final String txId;
    private final List<Long> outputAmounts;

    private MuSigPsbtUnsignedTx(String txId, List<Long> outputAmounts) {
        this.txId = txId;
        this.outputAmounts = List.copyOf(outputAmounts);
    }

    /**
     * @throws IllegalArgumentException if the bytes are no PSBT with exactly one unsigned transaction in its global map
     */
    public static MuSigPsbtUnsignedTx fromPsbt(byte[] psbt) {
        ByteBuffer buffer = ByteBuffer.wrap(psbt).order(ByteOrder.LITTLE_ENDIAN);
        checkArgument(psbt.length > MAGIC.length && Arrays.equals(read(buffer, MAGIC.length), MAGIC),
                "The PSBT has no PSBT magic");
        byte[] unsignedTx = null;
        while (true) {
            int keyLength = readLength(buffer);
            if (keyLength == 0) {
                break;
            }
            byte[] key = read(buffer, keyLength);
            byte[] value = read(buffer, readLength(buffer));
            if (key.length == 1 && key[0] == GLOBAL_UNSIGNED_TX) {
                checkArgument(unsignedTx == null, "The PSBT holds two unsigned transactions");
                unsignedTx = value;
            }
        }
        checkArgument(unsignedTx != null, "The PSBT holds no unsigned transaction");
        return fromUnsignedTx(unsignedTx);
    }

    // BIP174: the transaction is in the serialization without witness, and every scriptSig is empty
    private static MuSigPsbtUnsignedTx fromUnsignedTx(byte[] tx) {
        ByteBuffer buffer = ByteBuffer.wrap(tx).order(ByteOrder.LITTLE_ENDIAN);
        read(buffer, 4);
        int inputCount = readLength(buffer);
        checkArgument(inputCount > 0, "The unsigned transaction has no inputs");
        for (int i = 0; i < inputCount; i++) {
            read(buffer, 36);
            checkArgument(readLength(buffer) == 0, "The unsigned transaction has a scriptSig");
            read(buffer, 4);
        }
        int outputCount = readLength(buffer);
        List<Long> outputAmounts = new ArrayList<>(outputCount);
        for (int i = 0; i < outputCount; i++) {
            checkArgument(buffer.remaining() >= 8, "The unsigned transaction ends inside an output");
            long amount = buffer.getLong();
            checkArgument(amount >= 0 && amount <= MAX_MONEY_SATS, "An output amount is out of range");
            outputAmounts.add(amount);
            read(buffer, readLength(buffer));
        }
        read(buffer, 4);
        checkArgument(!buffer.hasRemaining(), "The unsigned transaction has trailing bytes");
        return new MuSigPsbtUnsignedTx(txId(tx), outputAmounts);
    }

    /**
     * The transaction ID of a serialized transaction, with or without its witness (BIP144), as musigd's
     * CustomCloseTrade returns it signed. The ID is the hash of the serialization without the witness.
     *
     * @throws IllegalArgumentException if the bytes are no complete transaction with at least one input
     */
    public static String txIdOfTransaction(byte[] tx) {
        ByteBuffer buffer = ByteBuffer.wrap(tx).order(ByteOrder.LITTLE_ENDIAN);
        byte[] version = read(buffer, 4);
        // A transaction without witness never has 0 inputs, so a 0 here is the BIP144 marker
        boolean hasWitness = buffer.remaining() >= 2 && tx[4] == 0x00 && tx[5] == 0x01;
        if (hasWitness) {
            read(buffer, 2);
        }
        int inputsAndOutputsStart = buffer.position();
        int inputCount = readLength(buffer);
        checkArgument(inputCount > 0, "The transaction has no inputs");
        for (int i = 0; i < inputCount; i++) {
            read(buffer, 36);
            read(buffer, readLength(buffer));
            read(buffer, 4);
        }
        int outputCount = readLength(buffer);
        for (int i = 0; i < outputCount; i++) {
            read(buffer, 8);
            read(buffer, readLength(buffer));
        }
        int inputsAndOutputsEnd = buffer.position();
        if (hasWitness) {
            for (int i = 0; i < inputCount; i++) {
                int itemCount = readLength(buffer);
                for (int item = 0; item < itemCount; item++) {
                    read(buffer, readLength(buffer));
                }
            }
        }
        byte[] lockTime = read(buffer, 4);
        checkArgument(!buffer.hasRemaining(), "The transaction has trailing bytes");
        ByteBuffer withoutWitness = ByteBuffer.allocate(8 + inputsAndOutputsEnd - inputsAndOutputsStart);
        withoutWitness.put(version)
                .put(tx, inputsAndOutputsStart, inputsAndOutputsEnd - inputsAndOutputsStart)
                .put(lockTime);
        return txId(withoutWitness.array());
    }

    private static String txId(byte[] tx) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            byte[] hash = sha256.digest(sha256.digest(tx));
            for (int i = 0; i < hash.length / 2; i++) {
                byte b = hash[i];
                hash[i] = hash[hash.length - 1 - i];
                hash[hash.length - 1 - i] = b;
            }
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // A CompactSize which must fit the remaining bytes, so that no length allocates more than the input holds
    private static int readLength(ByteBuffer buffer) {
        checkArgument(buffer.hasRemaining(), "The data ends before a length");
        int first = buffer.get() & 0xff;
        long length;
        if (first < 0xfd) {
            length = first;
        } else if (first == 0xfd) {
            checkArgument(buffer.remaining() >= 2, "The data ends inside a length");
            length = buffer.getShort() & 0xffff;
            checkArgument(length >= 0xfd, "A length is not minimally encoded");
        } else if (first == 0xfe) {
            checkArgument(buffer.remaining() >= 4, "The data ends inside a length");
            length = buffer.getInt() & 0xffffffffL;
            checkArgument(length > 0xffff, "A length is not minimally encoded");
        } else {
            checkArgument(buffer.remaining() >= 8, "The data ends inside a length");
            length = buffer.getLong();
            checkArgument(Long.compareUnsigned(length, 0xffffffffL) > 0, "A length is not minimally encoded");
        }
        checkArgument(length >= 0 && length <= buffer.remaining(), "A length exceeds the data");
        return (int) length;
    }

    private static byte[] read(ByteBuffer buffer, int length) {
        checkArgument(buffer.remaining() >= length, "The data ends early");
        byte[] bytes = new byte[length];
        buffer.get(bytes);
        return bytes;
    }
}
