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

import bisq.burningman.mu_sig.BurningmanReceiver;
import bisq.burningman.mu_sig.BurningmanSnapshots;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.trade.protobuf.ReceiverAddressAndAmount;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// The bisq-musig ADR-0007 D6 and D7 rules of computeReceivers: cap, total order, named constants, bound.
class DelayedPayoutTxReceiverRulesTest {
    private static final String P2SH = "2N2x2bA28AsLZZEHss4SjFoyToQV5YYZsJM";
    private static final int REDIRECT_BASE_WEIGHT = 444;
    private static final int MAX_STANDARD_WEIGHT = 40_000;

    // INV-0007-04: 230 equal-share P2TR receivers with ample funds give exactly 229, and the
    // dropped one is the last in computation order.
    @Test
    void capKeepsTheFirst229InComputationOrder() {
        List<BurningmanReceiver> receivers = IntStream.range(0, 230)
                .mapToObj(i -> BurningmanReceiver.create(p2tr(i), BitcoinNetwork.REGTEST, 1.0 / 230))
                .collect(Collectors.toCollection(ArrayList::new));
        List<ReceiverAddressAndAmount> result = DelayedPayoutTxReceiverService.computeReceivers(receivers,
                1_000_000_000_000L, 2_500, DelayedPayoutTxReceiverService.MAX_REDIRECT_RECEIVERS, 0);
        assertThat(result).hasSize(229);
        List<BurningmanReceiver> ordered = new ArrayList<>(receivers);
        ordered.sort(BurningmanSnapshots.COMPUTATION_ORDER);
        assertThat(result).extracting(ReceiverAddressAndAmount::getAddress)
                .containsExactlyElementsOf(ordered.subList(0, 229).stream().map(BurningmanReceiver::getAddress).toList());
        // 229 P2TR outputs stay within the standard weight (39,832 wu with the RedirectTx base).
        assertThat(redirectWeight(Collections.nCopies(229, 34))).isEqualTo(39_832);
    }

    // Literal weights from BIP-141 (4 x (8 value bytes + 1 length byte + script)), independent of the helper:
    // P2WPKH 22, P2SH 23, P2PKH 25, P2WSH and P2TR 34 script bytes. The receiver at index 251 also pays
    // the output count growing from 1 to 3 bytes (8 wu).
    @Test
    void outputWeightsMatchTheLiteralWeightsOfEachScriptType() {
        int nonReceiverOutputs = DelayedPayoutTxReceiverService.NON_RECEIVER_OUTPUTS;
        assertThat(DelayedPayoutTxReceiverService.outputWeight(22, 0, nonReceiverOutputs)).isEqualTo(124);
        assertThat(DelayedPayoutTxReceiverService.outputWeight(23, 0, nonReceiverOutputs)).isEqualTo(128);
        assertThat(DelayedPayoutTxReceiverService.outputWeight(25, 0, nonReceiverOutputs)).isEqualTo(136);
        assertThat(DelayedPayoutTxReceiverService.outputWeight(34, 0, nonReceiverOutputs)).isEqualTo(172);
        assertThat(DelayedPayoutTxReceiverService.outputWeight(22, 251, nonReceiverOutputs)).isEqualTo(132);
        assertThat(DelayedPayoutTxReceiverService.outputWeight(22, 252, nonReceiverOutputs)).isEqualTo(124);

        List<Integer> mixed = new ArrayList<>(Collections.nCopies(100, 22));
        mixed.addAll(Collections.nCopies(129, 34));
        // 444 + 100 x 124 + 129 x 172
        assertThat(redirectWeight(mixed)).isEqualTo(35_032);
    }

    // INV-0007-04: purity, cap, weight, minimum amounts, total cost and order invariance.
    @Test
    void randomSnapshotsSatisfyTheReceiverInvariants() {
        Random random = new Random(42);
        int checked = 0;
        for (int run = 0; run < 200; run++) {
            int n = 1 + random.nextInt(run < 20 ? 999 : 40);
            List<BurningmanReceiver> receivers = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                receivers.add(BurningmanReceiver.create(randomAddress(random, run * 1000 + i), BitcoinNetwork.REGTEST,
                        (1 + random.nextInt(10_000)) / 1_000_000d));
            }
            long feeRate = 250 + random.nextInt(250 * 200);
            long availableMsat = (10_000 + (long) random.nextInt(50_000_000)) * 1000;
            List<ReceiverAddressAndAmount> result;
            try {
                result = DelayedPayoutTxReceiverService.computeReceivers(receivers, availableMsat, feeRate,
                        DelayedPayoutTxReceiverService.MAX_REDIRECT_RECEIVERS, 0);
            } catch (IllegalArgumentException e) {
                continue;
            }
            assertThat(result.size()).isBetween(1, DelayedPayoutTxReceiverService.MAX_REDIRECT_RECEIVERS);
            Map<String, Integer> scriptLengthByAddress = new HashMap<>();
            receivers.forEach(r -> scriptLengthByAddress.put(r.getAddress(), r.getScriptPubKey().length));
            List<Integer> lengths = result.stream().map(r -> scriptLengthByAddress.get(r.getAddress())).toList();
            assertThat(redirectWeight(lengths)).isLessThanOrEqualTo(MAX_STANDARD_WEIGHT);
            long minOutput = DelayedPayoutTxReceiverService.minOutputAmount(feeRate);
            assertThat(result).allSatisfy(r -> assertThat(r.getAmount()).isGreaterThanOrEqualTo(minOutput));
            long costMsat = IntStream.range(0, result.size())
                    .mapToLong(i -> DelayedPayoutTxReceiverService.outputCostMsat(lengths.get(i), i, feeRate)
                            + result.get(i).getAmount() * 1000)
                    .sum();
            assertThat(availableMsat - costMsat).isBetween(0L, 999L);

            List<BurningmanReceiver> shuffled = new ArrayList<>(receivers);
            Collections.shuffle(shuffled, random);
            assertThat(DelayedPayoutTxReceiverService.computeReceivers(shuffled, availableMsat, feeRate,
                    DelayedPayoutTxReceiverService.MAX_REDIRECT_RECEIVERS, 0)).isEqualTo(result);
            checked++;
        }
        assertThat(checked).isGreaterThan(100);
    }

    // INV-0007-06: the CompactSize step is paid once, by the receiver that makes the output count 253.
    @Test
    void outputCountStepIsPaidOnceAt252Receivers() {
        int p2sh = 23;
        assertThat(DelayedPayoutTxReceiverService.MAX_ONE_BYTE_COMPACT_SIZE).isEqualTo(252);
        assertThat(DelayedPayoutTxReceiverService.NON_RECEIVER_OUTPUTS).isEqualTo(1);
        for (int count : new int[]{251, 252, 253}) {
            long expectedWeight = (long) count * 4 * (p2sh + 9) + (count + 1 > 252 ? 8 : 0);
            long cost = IntStream.range(0, count)
                    .mapToLong(i -> DelayedPayoutTxReceiverService.outputCostMsat(p2sh, i, 250))
                    .sum();
            assertThat(cost).isEqualTo(250 * expectedWeight);
        }
    }

    @Test
    void secondNonReceiverOutputMovesTheStepTo251Receivers() {
        assertThat(DelayedPayoutTxReceiverService.outputWeight(23, 249, 2)).isEqualTo(4 * 32);
        assertThat(DelayedPayoutTxReceiverService.outputWeight(23, 250, 2)).isEqualTo(4 * 34);
        assertThat(DelayedPayoutTxReceiverService.outputWeight(23, 250, 1)).isEqualTo(4 * 32);
        assertThat(DelayedPayoutTxReceiverService.outputWeight(23, 251, 1)).isEqualTo(4 * 34);
    }

    // INV-0007-17: refusal below the bound, and no receiver above share / bound.
    @Test
    void includedSharesBelowTheBoundAreRefused() {
        // Two equal P2TR shares where only one fits (the HEAD oneFilteredNormally vector).
        List<BurningmanReceiver> receivers = List.of(
                BurningmanReceiver.create("bcrt1p88h9s6lq8jw3ehdlljp7sa85kwpp9lvyrl077twvjnackk4lxt0sffnlrk", BitcoinNetwork.REGTEST, 0.5),
                BurningmanReceiver.create("bcrt1phhl8d90r9haqwtvw2cv4ryjl8tlnqrv48nhpy7yyks5du6mr66xq5nlwhz", BitcoinNetwork.REGTEST, 0.5));
        assertThatThrownBy(() -> DelayedPayoutTxReceiverService.computeReceivers(receivers, 3_344_008, 3_907))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("below the bound");
        assertThat(DelayedPayoutTxReceiverService.computeReceivers(receivers, 3_344_008, 3_907, 229, 0.5)).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.5, 0.9})
    void noReceiverGetsMoreThanItsShareDividedByTheBound(double bound) {
        Random random = new Random(Double.hashCode(bound));
        int checked = 0;
        for (int run = 0; run < 200; run++) {
            int n = 1 + random.nextInt(30);
            List<BurningmanReceiver> receivers = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                receivers.add(BurningmanReceiver.create(randomAddress(random, run * 100 + i), BitcoinNetwork.REGTEST,
                        1.0 / n));
            }
            long feeRate = 250 + random.nextInt(250 * 100);
            long availableMsat = (5_000 + (long) random.nextInt(2_000_000)) * 1000;
            List<ReceiverAddressAndAmount> result;
            try {
                result = DelayedPayoutTxReceiverService.computeReceivers(receivers, availableMsat, feeRate, 229, bound);
            } catch (IllegalArgumentException e) {
                continue;
            }
            long minOutput = DelayedPayoutTxReceiverService.minOutputAmount(feeRate);
            double availableSats = availableMsat / 1000d;
            assertThat(result).allSatisfy(r -> assertThat((double) r.getAmount())
                    .isLessThanOrEqualTo(Math.max(minOutput, (1.0 / n) * availableSats / bound + 1)));
            checked++;
        }
        assertThat(checked).isGreaterThan(20);
    }

    private static long redirectWeight(List<Integer> scriptPubKeyLengths) {
        return REDIRECT_BASE_WEIGHT + IntStream.range(0, scriptPubKeyLengths.size())
                .mapToLong(i -> DelayedPayoutTxReceiverService.outputWeight(scriptPubKeyLengths.get(i), i,
                        DelayedPayoutTxReceiverService.NON_RECEIVER_OUTPUTS))
                .sum();
    }

    private static String randomAddress(Random random, int seed) {
        return switch (random.nextInt(4)) {
            case 0 -> p2tr(seed);
            case 1 -> segwitAddress(0, program(seed, 20));
            case 2 -> segwitAddress(0, program(seed, 32));
            default -> P2SH;
        };
    }

    private static String p2tr(int seed) {
        return segwitAddress(1, program(seed, 32));
    }

    private static byte[] program(int seed, int length) {
        byte[] program = new byte[length];
        new Random(seed).nextBytes(program);
        return program;
    }

    // Minimal BIP 173 / BIP 350 encoder for the regtest hrp, for test data only.
    private static String segwitAddress(int version, byte[] program) {
        String charset = "qpzry9x8gf2tvdw0s3jn54khce6mua7l";
        String hrp = "bcrt";
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(version);
        int accumulator = 0;
        int bits = 0;
        for (byte b : program) {
            accumulator = (accumulator << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                bits -= 5;
                data.write((accumulator >> bits) & 31);
            }
        }
        if (bits > 0) {
            data.write((accumulator << (5 - bits)) & 31);
        }
        byte[] values = data.toByteArray();
        int[] expanded = new int[hrp.length() * 2 + 1 + values.length + 6];
        int index = 0;
        for (char c : hrp.toCharArray()) {
            expanded[index++] = c >> 5;
        }
        expanded[index++] = 0;
        for (char c : hrp.toCharArray()) {
            expanded[index++] = c & 31;
        }
        for (byte v : values) {
            expanded[index++] = v;
        }
        int constant = version == 0 ? 1 : 0x2bc830a3;
        int polymod = polymod(expanded) ^ constant;
        StringBuilder address = new StringBuilder(hrp).append('1');
        for (byte v : values) {
            address.append(charset.charAt(v));
        }
        for (int i = 0; i < 6; i++) {
            address.append(charset.charAt((polymod >> (5 * (5 - i))) & 31));
        }
        return address.toString();
    }

    private static int polymod(int[] values) {
        int[] generator = {0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3};
        int checksum = 1;
        for (int value : values) {
            int top = checksum >>> 25;
            checksum = ((checksum & 0x1ffffff) << 5) ^ value;
            for (int i = 0; i < 5; i++) {
                if (((top >>> i) & 1) != 0) {
                    checksum ^= generator[i];
                }
            }
        }
        return checksum;
    }
}
