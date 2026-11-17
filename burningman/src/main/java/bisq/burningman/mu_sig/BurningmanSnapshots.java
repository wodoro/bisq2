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

import bisq.burningman.AuthorizedBurningmanListByBlock;
import bisq.burningman.BurningmanData;
import bisq.common.bitcoin.BitcoinAddressDecoder;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.bitcoin.BitcoinScriptType;
import com.google.common.annotations.VisibleForTesting;
import lombok.extern.slf4j.Slf4j;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/**
 * The entry, list, hash and conflict rules of ADR-0007 D4, D5 and D7 that turn oracle-signed
 * burningman lists into usable snapshots. Everything here is frozen per MuSigProtocol.VERSION:
 * changing a rule or a constant changes amounts or addresses that both peers must agree on.
 */
@Slf4j
public final class BurningmanSnapshots {
    static final String HASH_DOMAIN = "bisq-musig/bm-snapshot/v1";
    public static final int WEIGHT_SCALE = 10_000;
    // Needs maintainer ratification (ADR-0007 Open point 4).
    public static final double MIN_INCLUDED_SHARE_SUM = 0.9;
    // Needs maintainer ratification (ADR-0007 Open point 5): depends on the oracle publication cadence.
    public static final long MAX_SNAPSHOT_AGE_MS = TimeUnit.DAYS.toMillis(7);
    // Peers accept a taker's snapshot at one of their two newest usable heights (ADR-0007 D5).
    public static final int NUM_ACCEPTED_HEIGHTS = 2;
    // The lookup runs for each take request and each publish, so a problem of a stored list is logged
    // at warn once and then at debug. The bound keeps the memory of a node with many bad lists small.
    private static final int MAX_REMEMBERED_PROBLEMS = 256;
    private static final Set<String> REPORTED_PROBLEMS = Collections.synchronizedSet(Collections.newSetFromMap(
            new LinkedHashMap<String, Boolean>() {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    return size() > MAX_REMEMBERED_PROBLEMS;
                }
            }));

    // Lists are ordered by address bytes, then share bits, for the hash and before merging, so the
    // result does not depend on the order an oracle published the entries in.
    private static final Comparator<BurningmanData> HASH_ORDER = (a, b) -> {
        int byAddress = Arrays.compareUnsigned(utf8(a.getReceiverAddress()), utf8(b.getReceiverAddress()));
        return byAddress != 0
                ? byAddress
                : Long.compareUnsigned(Double.doubleToRawLongBits(a.getCappedBurnAmountShare()),
                Double.doubleToRawLongBits(b.getCappedBurnAmountShare()));
    };

    public static final Comparator<BurningmanReceiver> COMPUTATION_ORDER =
            Comparator.comparingDouble(BurningmanReceiver::getShare).reversed()
                    .thenComparing(BurningmanReceiver::getScriptPubKey, Arrays::compareUnsigned);

    private BurningmanSnapshots() {
    }

    /**
     * The address that takes the cap gap and the shares of excluded entries (ADR-0007 D7). Empty on
     * every network until maintainers ratify one.
     */
    public static Optional<String> getRemainderReceiver(BitcoinNetwork network) {
        return Optional.empty();
    }

    /**
     * SHA-256 over the domain, the height (u32), the entry count (u16) and per raw entry in hash
     * order the address length (u8), the UTF-8 address and the IEEE-754 bits of the share, all big
     * endian. Empty if the list cannot be encoded.
     */
    public static Optional<byte[]> computeHash(int height, List<BurningmanData> entries) {
        if (height <= 0 || entries.size() > 0xffff) {
            return Optional.empty();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(utf8(HASH_DOMAIN));
        out.writeBytes(ByteBuffer.allocate(Integer.BYTES).putInt(height).array());
        out.writeBytes(ByteBuffer.allocate(Short.BYTES).putShort((short) entries.size()).array());
        for (BurningmanData entry : sortedForHash(entries)) {
            byte[] address = utf8(entry.getReceiverAddress());
            if (address.length > 0xff) {
                return Optional.empty();
            }
            out.write(address.length);
            out.writeBytes(address);
            out.writeBytes(ByteBuffer.allocate(Double.BYTES).putDouble(entry.getCappedBurnAmountShare()).array());
        }
        return Optional.of(sha256(out.toByteArray()));
    }

    public static Optional<BurningmanSnapshot> toUsableSnapshot(AuthorizedBurningmanListByBlock list,
                                                                BitcoinNetwork network,
                                                                long now) {
        return toUsableSnapshot(list.getBlockHeight(),
                list.getBurningmanDataList(),
                list.getPublishDate(),
                now,
                network,
                getRemainderReceiver(network),
                MIN_INCLUDED_SHARE_SUM);
    }

    static Optional<BurningmanSnapshot> toUsableSnapshot(int height,
                                                         List<BurningmanData> entries,
                                                         long publishDate,
                                                         long now,
                                                         BitcoinNetwork network,
                                                         Optional<String> remainderReceiver,
                                                         double minIncludedShareSum) {
        if (entries.isEmpty()) {
            return unusable(height, "it has no entries");
        }
        boolean hasInvalidShare = entries.stream()
                .mapToDouble(BurningmanData::getCappedBurnAmountShare)
                .anyMatch(share -> !Double.isFinite(share) || share < 0);
        if (hasInvalidShare) {
            return unusable(height, "a share is NaN, infinite or negative");
        }
        if (!isWithinAgeBound(publishDate, now)) {
            return unusable(height, "its publish date is unknown or older than the maximum age");
        }
        Optional<byte[]> hash = computeHash(height, entries);
        if (hash.isEmpty()) {
            return unusable(height, "it cannot be encoded for the snapshot hash");
        }

        // Merge in hash order so the floating-point sums do not depend on the published order.
        Map<String, String> addressByScript = new LinkedHashMap<>();
        Map<String, Double> shareByScript = new HashMap<>();
        Map<String, byte[]> scriptByKey = new HashMap<>();
        int numExcluded = 0;
        for (BurningmanData entry : sortedForHash(entries)) {
            double share = entry.getCappedBurnAmountShare();
            if (share == 0) {
                continue;
            }
            Optional<byte[]> scriptPubKey = decodeAllowed(entry.getReceiverAddress(), network);
            if (scriptPubKey.isEmpty()) {
                numExcluded++;
                continue;
            }
            String key = HexFormat.of().formatHex(scriptPubKey.get());
            addressByScript.putIfAbsent(key, entry.getReceiverAddress());
            shareByScript.merge(key, share, Double::sum);
            scriptByKey.putIfAbsent(key, scriptPubKey.get());
        }
        if (numExcluded > 0) {
            String hashHex = HexFormat.of().formatHex(hash.get());
            warnOnce("excluded:" + height + ":" + hashHex,
                    "Excluding {} burningman entries at height {} whose address is not an allowed type for {}",
                    numExcluded, height, network);
        }
        List<BurningmanReceiver> receivers = new ArrayList<>();
        long weightSum = 0;
        for (Map.Entry<String, String> entry : addressByScript.entrySet()) {
            double share = shareByScript.get(entry.getKey());
            int weight = toWeight(share);
            weightSum += weight;
            receivers.add(new BurningmanReceiver(entry.getValue(), scriptByKey.get(entry.getKey()), share, weight));
        }
        if (weightSum > WEIGHT_SCALE) {
            return unusable(height, "its weights sum to more than " + WEIGHT_SCALE);
        }
        if (remainderReceiver.isPresent() && weightSum < WEIGHT_SCALE) {
            Optional<byte[]> scriptPubKey = decodeAllowed(remainderReceiver.get(), network);
            if (scriptPubKey.isEmpty()) {
                return unusable(height, "the remainder receiver is not an allowed address for " + network);
            }
            int gap = (int) (WEIGHT_SCALE - weightSum);
            receivers = addRemainder(receivers, remainderReceiver.get(), scriptPubKey.get(), gap);
            weightSum = WEIGHT_SCALE;
        }
        if (receivers.isEmpty() || weightSum == 0 || weightSum < Math.ceil(minIncludedShareSum * WEIGHT_SCALE)) {
            return unusable(height, "its usable weights sum to " + weightSum + ", below the bound");
        }
        receivers.sort(COMPUTATION_ORDER);
        return Optional.of(new BurningmanSnapshot(height, hash.get(), receivers));
    }

    /**
     * The usable snapshot of each height. A height with two authorized lists whose hashes differ is
     * unusable (ADR-0007 D4 conflict rule); the same set in another order has the same hash.
     * Production code uses the bounded {@link #findNewestUsableSnapshotsByHeight}; tests compare it
     * with this full lookup.
     */
    @VisibleForTesting
    static NavigableMap<Integer, BurningmanSnapshot> findUsableSnapshotsByHeight(
            Collection<AuthorizedBurningmanListByBlock> lists,
            BitcoinNetwork network,
            long now) {
        return findNewestUsableSnapshotsByHeight(lists, network, now, Integer.MAX_VALUE);
    }

    /**
     * The usable snapshots of the newest heights, at most maxHeights of them, by the rules of
     * {@link #findUsableSnapshotsByHeight}. The oracle keeps lists for 100 days and a take request
     * reaches this lookup, so heights are visited newest first until enough are usable, and a height
     * without a copy inside the age bound is skipped before any hash or address is computed.
     */
    public static NavigableMap<Integer, BurningmanSnapshot> findNewestUsableSnapshotsByHeight(
            Collection<AuthorizedBurningmanListByBlock> lists,
            BitcoinNetwork network,
            long now,
            int maxHeights) {
        TreeMap<Integer, List<AuthorizedBurningmanListByBlock>> listsByHeight = new TreeMap<>();
        for (AuthorizedBurningmanListByBlock list : lists) {
            listsByHeight.computeIfAbsent(list.getBlockHeight(), height -> new ArrayList<>()).add(list);
        }
        NavigableMap<Integer, BurningmanSnapshot> usable = new TreeMap<>();
        for (Map.Entry<Integer, List<AuthorizedBurningmanListByBlock>> entry : listsByHeight.descendingMap().entrySet()) {
            if (usable.size() >= maxHeights) {
                break;
            }
            int height = entry.getKey();
            List<AuthorizedBurningmanListByBlock> copies = entry.getValue();
            // Lists with one hash have the same entries, so any copy inside the age bound gives the same
            // snapshot; the copies differ only in publish date.
            Optional<AuthorizedBurningmanListByBlock> recentCopy = copies.stream()
                    .filter(list -> isWithinAgeBound(list.getPublishDate(), now))
                    .findAny();
            if (recentCopy.isEmpty()) {
                continue;
            }
            Set<String> hashes = new HashSet<>();
            for (AuthorizedBurningmanListByBlock list : copies) {
                hashes.add(computeHash(height, list.getBurningmanDataList()).map(HexFormat.of()::formatHex).orElse(""));
            }
            if (hashes.size() > 1) {
                warnOnce("conflict:" + height + ":" + hashes.size(),
                        "Burningman lists at height {} have different hashes; the height is unusable", height);
                continue;
            }
            toUsableSnapshot(recentCopy.get(), network, now).ifPresent(snapshot -> usable.put(height, snapshot));
        }
        return usable;
    }

    /**
     * The maker's acceptance rule (ADR-0007 D5): it holds a usable snapshot at the taker's height
     * with the same hash, and that height is one of its two newest usable heights.
     */
    public static Optional<BurningmanSnapshot> findAcceptable(NavigableMap<Integer, BurningmanSnapshot> usable,
                                                              int height,
                                                              byte[] hash) {
        return usable.descendingMap().values().stream()
                .limit(NUM_ACCEPTED_HEIGHTS)
                .filter(snapshot -> snapshot.hasReference(height, hash))
                .findFirst();
    }

    public static Optional<byte[]> decodeAllowed(String address, BitcoinNetwork network) {
        return BitcoinAddressDecoder.decode(address, network)
                .filter(scriptPubKey -> BitcoinScriptType.classify(scriptPubKey).isPresent());
    }

    private static boolean isWithinAgeBound(long publishDate, long now) {
        return publishDate > 0 && now - publishDate <= MAX_SNAPSHOT_AGE_MS;
    }

    static int toWeight(double share) {
        return (int) Math.floor(share * WEIGHT_SCALE);
    }

    static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static List<BurningmanReceiver> addRemainder(List<BurningmanReceiver> receivers,
                                                         String address,
                                                         byte[] scriptPubKey,
                                                         int gap) {
        List<BurningmanReceiver> result = new ArrayList<>();
        boolean merged = false;
        for (BurningmanReceiver receiver : receivers) {
            if (Arrays.equals(receiver.getScriptPubKey(), scriptPubKey)) {
                result.add(new BurningmanReceiver(receiver.getAddress(), scriptPubKey,
                        receiver.getShare() + (double) gap / WEIGHT_SCALE, receiver.getWeight() + gap));
                merged = true;
            } else {
                result.add(receiver);
            }
        }
        if (!merged) {
            result.add(new BurningmanReceiver(address, scriptPubKey, (double) gap / WEIGHT_SCALE, gap));
        }
        return result;
    }

    private static List<BurningmanData> sortedForHash(List<BurningmanData> entries) {
        List<BurningmanData> sorted = new ArrayList<>(entries);
        sorted.sort(HASH_ORDER);
        return sorted;
    }

    private static Optional<BurningmanSnapshot> unusable(int height, String reason) {
        warnOnce("unusable:" + height + ":" + reason, "Burningman list at height {} is unusable: {}", height, reason);
        return Optional.empty();
    }

    private static void warnOnce(String problem, String format, Object... args) {
        if (isFirstReport(problem)) {
            log.warn(format, args);
        } else {
            log.debug(format, args);
        }
    }

    @VisibleForTesting
    static boolean isFirstReport(String problem) {
        return REPORTED_PROBLEMS.add(problem);
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
