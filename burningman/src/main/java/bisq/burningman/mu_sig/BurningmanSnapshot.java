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

package bisq.burningman.mu_sig;

import bisq.common.bitcoin.BitcoinScriptType;
import bisq.common.proto.PersistableProto;
import bisq.common.proto.UnresolvableProtobufException;
import com.google.protobuf.ByteString;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * A usable burningman list (ADR-0007 D4): the receivers in computation order (share descending,
 * then scriptPubKey bytes ascending), identified by the oracle block height and the snapshot hash
 * of the raw list. Both peers of a trade derive the Redirect receivers and the trade fee receiver
 * from the same snapshot.
 */
@Getter
@EqualsAndHashCode
public final class BurningmanSnapshot implements PersistableProto {
    static final String FEE_RECEIVER_SEED_DOMAIN = "bisq-musig/trade-fee-receiver/v1";

    private final int height;
    private final byte[] hash;
    private final List<BurningmanReceiver> receivers;
    private final int totalWeight;

    BurningmanSnapshot(int height, byte[] hash, List<BurningmanReceiver> receivers) {
        checkArgument(height > 0, "height must be positive");
        checkArgument(hash.length == 32, "hash must have 32 bytes");
        checkArgument(!receivers.isEmpty(), "receivers must not be empty");
        this.height = height;
        this.hash = hash.clone();
        this.receivers = List.copyOf(receivers);
        this.totalWeight = receivers.stream().mapToInt(BurningmanReceiver::getWeight).sum();
        checkArgument(totalWeight > 0 && totalWeight <= BurningmanSnapshots.WEIGHT_SCALE, "totalWeight out of range");
    }

    @Override
    public bisq.burningman.protobuf.MuSigBurningmanSnapshot.Builder getBuilder(boolean serializeForHash) {
        return bisq.burningman.protobuf.MuSigBurningmanSnapshot.newBuilder()
                .setHeight(height)
                .setHash(ByteString.copyFrom(hash))
                .addAllReceivers(receivers.stream()
                        .map(receiver -> bisq.burningman.protobuf.MuSigBurningmanReceiver.newBuilder()
                                .setAddress(receiver.getAddress())
                                .setScriptPubKey(ByteString.copyFrom(receiver.getScriptPubKey()))
                                .setShare(receiver.getShare())
                                .setWeight(receiver.getWeight())
                                .build())
                        .toList());
    }

    @Override
    public bisq.burningman.protobuf.MuSigBurningmanSnapshot toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    /**
     * Restores a persisted snapshot as it was fixed at take time, without the age rule: a trade
     * keeps its snapshot for its whole life (ADR-0007 D5).
     */
    public static BurningmanSnapshot fromProto(bisq.burningman.protobuf.MuSigBurningmanSnapshot proto)
            throws UnresolvableProtobufException {
        try {
            List<BurningmanReceiver> receivers = proto.getReceiversList().stream()
                    .map(receiver -> {
                        byte[] scriptPubKey = receiver.getScriptPubKey().toByteArray();
                        checkArgument(BitcoinScriptType.classify(scriptPubKey).isPresent(),
                                "Persisted receiver has no allowed script type");
                        checkArgument(receiver.getWeight() == BurningmanSnapshots.toWeight(receiver.getShare()),
                                "Persisted receiver weight does not match its share");
                        return new BurningmanReceiver(receiver.getAddress(), scriptPubKey,
                                receiver.getShare(), receiver.getWeight());
                    })
                    .toList();
            for (int i = 1; i < receivers.size(); i++) {
                checkArgument(BurningmanSnapshots.COMPUTATION_ORDER.compare(receivers.get(i - 1), receivers.get(i)) < 0,
                        "Persisted receivers are not in computation order");
            }
            return new BurningmanSnapshot(proto.getHeight(), proto.getHash().toByteArray(), receivers);
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
        }
    }

    public byte[] getHash() {
        return hash.clone();
    }

    public boolean hasReference(int height, byte[] hash) {
        return this.height == height && Arrays.equals(this.hash, hash);
    }

    /**
     * The trade fee receiver (ADR-0007 D3): seed = SHA-256(domain || snapshot hash || UTF-8 trade
     * id), target = first 8 seed bytes as an unsigned big-endian integer mod W, and the receiver is
     * the first one in computation order whose running weight sum exceeds the target.
     */
    public BurningmanReceiver selectTradeFeeReceiver(String tradeId) {
        return selectByTarget(targetOf(hash, tradeId, totalWeight));
    }

    static long targetOf(byte[] snapshotHash, String tradeId, int totalWeight) {
        byte[] domain = FEE_RECEIVER_SEED_DOMAIN.getBytes(StandardCharsets.UTF_8);
        byte[] id = tradeId.getBytes(StandardCharsets.UTF_8);
        byte[] seed = BurningmanSnapshots.sha256(ByteBuffer.allocate(domain.length + snapshotHash.length + id.length)
                .put(domain)
                .put(snapshotHash)
                .put(id)
                .array());
        return Long.remainderUnsigned(ByteBuffer.wrap(seed, 0, Long.BYTES).getLong(), totalWeight);
    }

    BurningmanReceiver selectByTarget(long target) {
        long runningWeight = 0;
        for (BurningmanReceiver receiver : receivers) {
            runningWeight += receiver.getWeight();
            if (runningWeight > target) {
                return receiver;
            }
        }
        throw new IllegalStateException("Target " + target + " not below the total weight " + totalWeight);
    }

    @Override
    public String toString() {
        return "BurningmanSnapshot{height=" + height + ", hash=" + HexFormat.of().formatHex(hash)
                + ", receivers=" + receivers.size() + ", totalWeight=" + totalWeight + '}';
    }
}
