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

import lombok.Getter;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The seller's receipt confirmation in a late stage, or without current chain data, which the caller did not
 * acknowledge as exactly that stage (MuSigSellerReleaseTiming). The release is not refused for good: the caller asks
 * the user again with the current stage (seller-release-cutoff.md).
 */
@Getter
public class MuSigLateReleaseException extends IllegalStateException {
    // The assessment which the gate used, so that the caller asks with its stage and its blocks
    private final MuSigSellerReleaseTiming.Assessment assessment;

    public MuSigLateReleaseException(MuSigSellerReleaseTiming.Assessment assessment, String message) {
        super(message);
        // The caller asks with the stage of the refusal, and only these stages have a late dialog
        checkArgument(assessment.stage().needsAcknowledgement(), "Stage %s needs no acknowledgement",
                assessment.stage());
        this.assessment = assessment;
    }

    public MuSigSellerReleaseTiming.Stage getStage() {
        return assessment.stage();
    }
}
