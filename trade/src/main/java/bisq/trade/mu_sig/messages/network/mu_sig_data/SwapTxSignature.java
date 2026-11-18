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

package bisq.trade.mu_sig.messages.network.mu_sig_data;

import bisq.common.proto.NetworkProto;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.trade.mu_sig.messages.grpc.SwapTxSignatureResponse;
import com.google.protobuf.ByteString;

import java.util.Arrays;

/**
 * The seller's release of its key share for the buyer's output (message F). musigd no longer returns a Swap Tx with
 * it, so field 1 of the proto is reserved.
 */
public final class SwapTxSignature implements NetworkProto {
    /**
     * @throws IllegalArgumentException if the response holds no key share, which musigd returns only on the release
     */
    public static SwapTxSignature from(SwapTxSignatureResponse swapTxSignatureResponse) {
        byte[] peerOutputPrvKeyShare = swapTxSignatureResponse.getPeerOutputPrvKeyShare()
                .orElseThrow(() -> new IllegalArgumentException("The SignSwapTx response holds no key share"));
        return new SwapTxSignature(peerOutputPrvKeyShare.clone());
    }

    private final byte[] peerOutputPrvKeyShare;

    private SwapTxSignature(byte[] peerOutputPrvKeyShare) {
        this.peerOutputPrvKeyShare = peerOutputPrvKeyShare;

        verify();
    }

    // A private key share (musigd Scalar): 32 bytes, not zero, below the group order (SR-24)
    @Override
    public void verify() {
        Secp256k1Encodings.checkScalar(peerOutputPrvKeyShare, "peerOutputPrvKeyShare");
    }

    public byte[] getPeerOutputPrvKeyShare() {
        return peerOutputPrvKeyShare.clone();
    }

    @Override
    public bisq.trade.protobuf.SwapTxSignature.Builder getBuilder(boolean serializeForHash) {
        return bisq.trade.protobuf.SwapTxSignature.newBuilder()
                .setPeerOutputPrvKeyShare(ByteString.copyFrom(peerOutputPrvKeyShare));
    }

    @Override
    public bisq.trade.protobuf.SwapTxSignature toProto(boolean serializeForHash) {
        return unsafeToProto(serializeForHash);
    }

    public static SwapTxSignature fromProto(bisq.trade.protobuf.SwapTxSignature proto)
            throws UnresolvableProtobufException {
        try {
            return new SwapTxSignature(proto.getPeerOutputPrvKeyShare().toByteArray());
        } catch (RuntimeException e) {
            throw new UnresolvableProtobufException(e);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof SwapTxSignature that)) return false;

        return Arrays.equals(peerOutputPrvKeyShare, that.peerOutputPrvKeyShare);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(peerOutputPrvKeyShare);
    }
}
