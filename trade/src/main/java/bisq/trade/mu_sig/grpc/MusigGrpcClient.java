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

import bisq.common.application.Service;
import bisq.trade.protobuf.MusigGrpc;
import bisq.wallet.musigd.MusigdCallDeadlines;
import bisq.wallet.musigd.MusigdChannel;
import com.google.common.annotations.VisibleForTesting;
import io.grpc.Channel;
import io.grpc.ClientInterceptors;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

@Slf4j
public class MusigGrpcClient implements Service {
    // The streams which deliver until their owner cancels them. Every other call gets the deadline of
    // MusigdCallDeadlines; PublishDepositTx is read for its first message only, so the deadline bounds that wait.
    @VisibleForTesting
    static final Set<String> LONG_LIVED_STREAMS = Set.of(
            MusigGrpc.getSubscribeTradeChainStatusMethod().getFullMethodName(),
            MusigGrpc.getSubscribeTxConfirmationStatusMethod().getFullMethodName());

    private final Path cookieFile;
    private MusigdChannel channel;
    @Getter
    private MusigGrpc.MusigBlockingStub blockingStub;
    @Getter
    private MusigGrpc.MusigStub asyncStub;

    public MusigGrpcClient(Path cookieFile) {
        this.cookieFile = cookieFile;
    }


    /* --------------------------------------------------------------------- */
    // Service
    /* --------------------------------------------------------------------- */

    public CompletableFuture<Boolean> initialize() {
        // Every call carries the cookie's token and goes to 127.0.0.1 only; the stubs follow daemon restarts
        channel = MusigdChannel.forCookieFile(cookieFile);

        try {
            Channel tradeChannel = withCallDeadlines(channel);
            blockingStub = MusigGrpc.newBlockingStub(tradeChannel);
            asyncStub = MusigGrpc.newStub(tradeChannel);
        } catch (Exception e) {
            log.error("Initializing grpc client failed", e);
            dispose();
            throw e;
        }

        return CompletableFuture.completedFuture(true);
    }

    @VisibleForTesting
    static Channel withCallDeadlines(Channel channel) {
        return ClientInterceptors.intercept(channel,
                new MusigdCallDeadlines(MusigdCallDeadlines.DEFAULT_CALL_DEADLINE, LONG_LIVED_STREAMS));
    }

    public CompletableFuture<Boolean> shutdown() {
        log.info("shutdown");
        dispose();
        return CompletableFuture.completedFuture(true);
    }

    private void dispose() {
        if (channel != null) {
            channel.shutdown();
            channel = null;
        }
        blockingStub = null;
        asyncStub = null;
    }
}
