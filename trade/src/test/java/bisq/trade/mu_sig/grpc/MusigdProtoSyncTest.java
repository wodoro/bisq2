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

package bisq.trade.mu_sig.grpc;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The bisq2 copies of the musigd protos are the bisq-musig files of one pinned commit (ADR-0009 D5, INV-0009-20).
 * The test removes the documented bisq2 edits from each copy and compares the SHA-256 of the result with the hash of
 * the upstream file at {@link #MUSIG_COMMIT}. It needs no bisq-musig checkout and no network.
 * <p>
 * To resync: copy the upstream files of a new commit, apply the edits listed here, and update {@link #MUSIG_COMMIT}
 * and the hashes (sha256sum of `git show <commit>:rpc/src/main/proto/<file>`). The rule is in
 * docs/specifications/trade/mu-sig/musigd-client.md.
 */
class MusigdProtoSyncTest {
    // The head of the bisq-musig MuSig completion pull request (API 1.1: the 60 s limit of a new custom
    // payout signature and the status "unsettled"). Its protos are those of the pin before it, 33ee8f8, whose
    // protos differ from those of its own predecessor in comments only.
    static final String MUSIG_COMMIT = "8cb2c8e191542ae3f5a78636362c91882426974e";

    private static final String LICENSE_HEADER = """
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

            """;

    /**
     * An edit bisq2 makes to an upstream file, as the text bisq2 has and the upstream text it replaces.
     */
    private record Edit(String bisq2, String upstream, String reason) {
    }

    private static final List<Edit> RPC_PROTO_EDITS = List.of(
            new Edit(LICENSE_HEADER, "", "bisq2 files carry the license header"),
            new Edit("package musigrpc;\noption java_package = \"bisq.trade.protobuf\";\noption java_multiple_files = true;\n",
                    "package musigrpc;\n",
                    "bisq2 generates the classes into the trade module's protobuf package"),
            new Edit("  reserved 1;\n  reserved \"swapTx\";\n",
                    "  //bytes swapTx = 1; // removed\n",
                    "v2.1.15 persists SwapTxSignatureResponse with field 1; a removed field keeps its number and name as"
                            + " reserved (docs/dev/backward-compatibility.md). Upstream should do the same."));

    private static final List<Edit> WALLET_PROTO_EDITS = List.of(
            new Edit("`ReceiveAddressStore`: local", "`ReceiveAddressStore` \u2014 local",
                    "bisq2 files are ASCII only"));

    @Test
    void rpcProtoIsTheUpstreamFileOfThePinnedCommit() throws IOException {
        assertThat(upstreamHash(Path.of("src/main/proto/rpc.proto"), RPC_PROTO_EDITS))
                .isEqualTo("c11a41184718c9b76b21a78c51a9c1733cce37b2e278d31f706dce31da7c4d9b");
    }

    @Test
    void walletProtoIsTheUpstreamBmpWalletProtoOfThePinnedCommit() throws IOException {
        assertThat(upstreamHash(Path.of("../wallet/src/main/proto/wallet.proto"), WALLET_PROTO_EDITS))
                .isEqualTo("d657f03a4fd51038f60efb2e9b9a850b16a4c710d0c192112ccbc4870d7e4a76");
    }

    @Test
    void daemonProtoIsByteIdenticalToTheUpstreamFileOfThePinnedCommit() throws IOException {
        assertThat(upstreamHash(Path.of("../wallet/src/main/proto/daemon.proto"), List.of()))
                .isEqualTo("918ee256a23c23af4579908aa6ae8a984ccea994b33bf242671f32c672b548cc");
    }

    // The hashes are the pins; the commit id names them for a reader. A resync which updates one and not the other, or
    // not the specification, fails here.
    @Test
    void thePinnedCommitIsTheOneTheSpecificationNames() throws IOException {
        Path specification = Path.of("../docs/specifications/trade/mu-sig/musigd-client.md");
        assertThat(specification).as("run from the trade module directory").isRegularFile();

        assertThat(MUSIG_COMMIT).matches("[0-9a-f]{40}");
        assertThat(Files.readString(specification, StandardCharsets.UTF_8))
                .contains("`" + MUSIG_COMMIT + "`");
    }

    @Test
    void anEditThatIsNotInTheCopyFailsTheCheck() {
        Edit missing = new Edit("not in the file", "x", "test");
        assertThatThrownBy(() -> undo("some proto text", List.of(missing))).isInstanceOf(AssertionError.class);
        Edit twice = new Edit("a", "b", "test");
        assertThatThrownBy(() -> undo("a a", List.of(twice))).isInstanceOf(AssertionError.class);
    }

    private static String upstreamHash(Path bisq2Copy, List<Edit> edits) throws IOException {
        assertThat(bisq2Copy).as("run from the trade module directory").isRegularFile();
        // A checkout with core.autocrlf turns LF into CRLF; the upstream files and the pinned hashes use LF
        String text = Files.readString(bisq2Copy, StandardCharsets.UTF_8).replace("\r\n", "\n");
        return sha256(undo(text, edits));
    }

    // Each edit must occur exactly once, so a copy without the documented edit, or with it twice, fails
    private static String undo(String text, List<Edit> edits) {
        String result = text;
        for (Edit edit : edits) {
            int first = result.indexOf(edit.bisq2());
            assertThat(first).as("bisq2 edit present: %s", edit.reason()).isNotNegative();
            assertThat(result.indexOf(edit.bisq2(), first + 1)).as("bisq2 edit once: %s", edit.reason()).isNegative();
            result = result.substring(0, first) + edit.upstream() + result.substring(first + edit.bisq2().length());
        }
        return result;
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
