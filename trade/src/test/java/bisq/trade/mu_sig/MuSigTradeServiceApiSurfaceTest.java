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

import bisq.bonded_roles.release.AppType;
import bisq.trade.ServiceProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

/**
 * The trade service changes its protocols, its buffers of early messages, its timers and its watches only under its
 * locks and the monitors of the protocols. A public getter of one of them would let any other code change them without
 * the lock, so no new one may be added. Tests of the package reach the members through package-private methods.
 * <p>
 * Some public methods hand out live objects and are pinned as they are: {@code findProtocol} and
 * {@code takerCreatesProtocol} a protocol, which has a monitor of its own, and {@code getTradeById},
 * {@code getPersistableStore} and {@code getPersistence} the trades and the store, which the application observes and
 * writes.
 */
class MuSigTradeServiceApiSurfaceTest {
    private static final List<String> GUARDED_FIELDS = List.of(
            "tradeProtocolById",
            "pendingTradeMessages",
            "pendingMessagesLock",
            "tradeCreationLock",
            "tradeRestrictionsLock",
            "settingChangeRedactionLock",
            "accountDataRedactionPassLock",
            "closeTradeTimeoutSchedulerByTradeId",
            "stepRetryByTradeId",
            "depositObservationByTradeId",
            "depositConfirmationOverdueSchedulerByTradeId",
            "snapshotStatusCheckRequestDateByTradeId",
            "tipReceiptByTradeId",
            "tradeStatePinByTradeId",
            "setupAdmissionDateByTradeId",
            "makersAccountPayloadResentTradeIds",
            "makersAccountPayloadSentAtConfirmationTradeIds",
            "takersDepositMessageCopiesByTradeId",
            "muSigMediationCustomPayoutService",
            "muSigTradeDisputeService");

    // The public methods with their return and parameter types. The identity check below sees only the members which
    // exist when the service is created, and not a view of one; so a new public method needs an edit of this list, which
    // a review sees. A member which initialize creates, such as the task lanes or the setup release, must not get a
    // getter
    private static final List<String> PUBLIC_METHODS = List.of(
            "void acceptMediationResult(MuSigTrade)",
            "void armKeptStepRetryIfNone(MuSigTrade)",
            "MuSigSellerReleaseTiming$Assessment assessSellerRelease(MuSigTrade)",
            "void cancelKeptStep(MuSigTrade)",
            "boolean closeTrade(MuSigTrade, UserProfile, UserProfile)",
            "boolean devShortcutsAllowed()",
            "Optional<BitcoinNetwork> findDaemonNetwork()",
            "Optional<MuSigHeldPeerMessages> findHeldPeerMessages(MuSigTrade)",
            "Optional<Account<? extends PaymentMethod<?>, ?>> findMyAccount(MuSigTrade)",
            "Optional<MuSigTrade> findOpenTrade(String)",
            "Optional<MuSigProtocol> findProtocol(String)",
            "Optional<TradeRestrictedException> findTradeRestriction()",
            "ReadOnlyObservableSet<MuSigClosedTrade> getClosedTrades()",
            "long getMinimumRedirectReserveOfANewTake()",
            "MuSigDaemonInfoProvider getMuSigDaemonInfoProvider()",
            "MuSigTraderArbitrationService getMuSigTraderArbitrationService()",
            "MuSigTraderMediationService getMuSigTraderMediationService()",
            "MusigGrpc$MusigStub getMusigAsyncStub()",
            "MusigGrpc$MusigBlockingStub getMusigBlockingStub()",
            "MusigGrpcClient getMusigGrpcClient()",
            "int getNumCompletedTradesWithPeer(String)",
            "MuSigTradeStore getPersistableStore()",
            "Persistence<MuSigTradeStore> getPersistence()",
            "ObservableHashMap<String, MuSigTrade> getTradeById()",
            "Collection<MuSigTrade> getTrades()",
            "CompletableFuture<Boolean> initialize()",
            "boolean isMyProfileBanned(MuSigTrade)",
            "boolean isNewTradesAllowed()",
            "boolean isSenderBanned(NetworkId)",
            "boolean isStepKept(MuSigTrade, Class<? extends MuSigTradeEvent>)",
            "boolean isTradeRestricted()",
            "void maybeAddPeerToContactList(String, String)",
            "void onMakersAccountPayloadSentAtConfirmation(String)",
            "void onMessage(EnvelopePayloadMessage)",
            "void onPersistedApplied(MuSigTradeStore)",
            "void onSpendableBalanceChanged(Optional<Long>)",
            "void onStepKept(MuSigTrade, MuSigDaemonProblem)",
            "void onWalletSyncedChanged(boolean, boolean)",
            "void paymentInitiated(MuSigTrade)",
            "void paymentReceiptConfirmed(MuSigTrade, MuSigSellerReleaseTiming$Stage)",
            "void persistBeforeDepositPublish(MuSigTrade, MuSigStepGuard)",
            "void persistDepositSigningMarker(MuSigTrade, MuSigStepGuard)",
            "void persistDepositSigningMarker(MuSigTrade, MuSigStepGuard, Runnable)",
            "MuSigTradeStore prunePersisted(MuSigTradeStore)",
            "void publishOwnWarningTx(MuSigTrade)",
            "CompletableFuture<Boolean> rejectMediationResult(MuSigTrade)",
            "CompletableFuture<Boolean> rejectMediationResultAndRequestArbitration(MuSigTrade)",
            "void removeTrade(MuSigTrade)",
            "Optional<MuSigDaemonTradeStatus> requestDaemonTradeStatus(String)",
            "void requestMediation(MuSigTrade)",
            "void requestTradeStatusCheck(MuSigTrade)",
            "CompletableFuture<Void> rereadClosureOfClosedTrade(MuSigTrade)",
            "void resumeTrades(String)",
            "void setNewDaemonInstanceHandler(Runnable)",
            "void setNewTradesAllowed(boolean)",
            "CompletableFuture<Boolean> shutdown()",
            "void startCloseTradeTimeout(MuSigTrade, MuSigTradeEvent)",
            "void stopCloseTradeTimeout(MuSigTrade)",
            "void takeOffer(MuSigTrade)",
            "MuSigProtocol takerCreatesProtocol(Identity, MuSigOffer, Monetary, Monetary, PaymentMethodSpec<?>, "
                    + "AccountPayload<?>, Optional<UserProfile>, Optional<UserProfile>, PriceSpec, long)",
            "void verifyDepositNotReclaimed(MuSigTrade, MuSigStepGuard)",
            "void verifyOfferCanBePublished(MuSigOffer)",
            "void verifyWalletSyncedForSetup(MuSigTrade)",
            "boolean wasOfferAlreadyTaken(MuSigOffer, NetworkId)");

    @Test
    void thePublicMethodsOfTheServiceAreThePinnedOnes() {
        List<String> current = publicInstanceMethods().stream()
                .sorted(Comparator.comparing(Method::getName).thenComparing(MuSigTradeServiceApiSurfaceTest::signature))
                .map(MuSigTradeServiceApiSurfaceTest::signature)
                .toList();

        assertThat(current).as("The public methods of MuSigTradeService. A new one must not expose a lock, a "
                        + "buffer, a lane, a timer or the protocols of the service; add it here with its caller")
                .containsExactlyElementsOf(PUBLIC_METHODS);
    }

    @Test
    void noPublicMethodReturnsTheProtocolsTheBuffersTheLocksOrTheTimersOfTheService(@TempDir Path dataDir)
            throws Exception {
        MuSigTradeService service = new MuSigTradeService(new MuSigTradeService.Config(dataDir.resolve("cookie")),
                mock(ServiceProvider.class, RETURNS_DEEP_STUBS), AppType.DESKTOP);
        List<Object> guarded = new ArrayList<>();
        for (String name : GUARDED_FIELDS) {
            Field field = MuSigTradeService.class.getDeclaredField(name);
            field.setAccessible(true);
            guarded.add(field.get(service));
        }
        assertThat(guarded).doesNotContainNull();

        List<String> exposing = new ArrayList<>();
        for (Method method : publicInstanceMethods()) {
            // The executors are created at the start, so their type is checked instead of their identity
            if (Executor.class.isAssignableFrom(method.getReturnType())) {
                exposing.add(method.getName());
                continue;
            }
            if (method.getParameterCount() != 0 || !isGetter(method)) {
                continue;
            }
            Object returned = method.invoke(service);
            if (guarded.stream().anyMatch(value -> value == returned)) {
                exposing.add(method.getName());
            }
        }

        assertThat(exposing).as("public methods which expose a guarded member").isEmpty();
    }

    private static List<Method> publicInstanceMethods() {
        return Arrays.stream(MuSigTradeService.class.getMethods())
                .filter(method -> method.getDeclaringClass() == MuSigTradeService.class)
                .filter(method -> !Modifier.isStatic(method.getModifiers()))
                // The bridge methods of the generic interfaces repeat a method of the class
                .filter(method -> !method.isBridge() && !method.isSynthetic())
                .toList();
    }

    private static String signature(Method method) {
        return simpleName(method.getGenericReturnType()) + " " + method.getName() + "("
                + Arrays.stream(method.getGenericParameterTypes())
                .map(MuSigTradeServiceApiSurfaceTest::simpleName)
                .collect(Collectors.joining(", ")) + ")";
    }

    // The type with its type arguments and without the packages
    private static String simpleName(Type type) {
        return type.getTypeName().replaceAll("\\b(?:[a-z][a-z0-9_]*\\.)+", "");
    }

    private static boolean isGetter(Method method) {
        return method.getReturnType() != void.class
                && (method.getName().startsWith("get") || method.getName().startsWith("is"));
    }
}
