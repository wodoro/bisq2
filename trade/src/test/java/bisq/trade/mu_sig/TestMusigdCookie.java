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

import bisq.musigd.protobuf.DaemonGrpc;
import bisq.musigd.protobuf.GetInfoRequest;
import bisq.musigd.protobuf.GetInfoResponse;
import bisq.musigd.protobuf.Network;
import bisq.musigd.protobuf.Readiness;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.wallet.musigd.MusigdChannel;
import com.google.protobuf.ByteString;
import io.grpc.stub.StreamObserver;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

// The cookie a test daemon on the given port would write, so that MuSigTradeService reaches the test server, and the
// GetInfo answer which the client checks before its first other call
public final class TestMusigdCookie {
    private static final byte[] INSTANCE_ID = new byte[16];

    private TestMusigdCookie() {
    }

    public static DaemonGrpc.DaemonImplBase daemon() {
        return daemon(() -> true);
    }

    // tradesAllowed is read at each GetInfo call
    public static DaemonGrpc.DaemonImplBase daemon(BooleanSupplier tradesAllowed) {
        return daemon(tradesAllowed, () -> Network.NETWORK_REGTEST);
    }

    // tradesAllowed and network are read at each GetInfo call
    public static DaemonGrpc.DaemonImplBase daemon(BooleanSupplier tradesAllowed, Supplier<Network> network) {
        return new DaemonGrpc.DaemonImplBase() {
            @Override
            public void getInfo(GetInfoRequest request, StreamObserver<GetInfoResponse> observer) {
                observer.onNext(GetInfoResponse.newBuilder()
                        .setApiMajor(1)
                        .setApiMinor(MusigdChannel.REQUIRED_API_MINOR)
                        .setNetwork(network.get())
                        .addSupportedProtocolVersions(MuSigProtocol.VERSION)
                        .setInstanceId(ByteString.copyFrom(INSTANCE_ID))
                        .setReadiness(Readiness.newBuilder().setTradeWalletConfigured(true)
                                .setTradesAllowed(tradesAllowed.getAsBoolean()))
                        .build());
                observer.onCompleted();
            }
        };
    }

    public static Path forPort(int port) {
        try {
            Path dir = Files.createTempDirectory("musigd-test");
            Path file = dir.resolve("musigd.cookie");
            Files.writeString(file, "version=1\npid=1\nport=" + port + "\ninstance-id=" + "0".repeat(32)
                    + "\ntoken=" + "1".repeat(64) + "\n", StandardCharsets.US_ASCII);
            if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
            }
            file.toFile().deleteOnExit();
            dir.toFile().deleteOnExit();
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
