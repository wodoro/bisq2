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

package bisq.trade.mu_sig.messages.network.handler.maker;

import bisq.account.payment_method.PaymentMethod;
import bisq.account.payment_method.PaymentMethodSpec;
import bisq.account.payment_method.PaymentMethodSpecUtil;
import bisq.account.payment_method.fiat.FiatPaymentMethod;
import bisq.account.payment_method.fiat.FiatPaymentRail;
import bisq.account.payment_method.stable_coin.StableCoinPaymentMethod;
import bisq.account.payment_method.stable_coin.StableCoinPaymentMethodSpec;
import bisq.account.payment_method.stable_coin.StableCoinPaymentRail;
import bisq.burningman.mu_sig.BurningmanSnapshot;
import bisq.burningman.mu_sig.MuSigBurningmanSnapshotService;
import bisq.common.application.DevMode;
import bisq.common.bitcoin.BitcoinNetwork;
import bisq.common.market.Market;
import bisq.common.monetary.Coin;
import bisq.common.monetary.Fiat;
import bisq.common.monetary.PriceQuote;
import bisq.common.monetary.TradeAmount;
import bisq.common.monetary.TradeAmountRange;
import bisq.common.mu_sig.MuSigDaemonInfo;
import bisq.common.mu_sig.MuSigReleasePhase;
import bisq.common.network.AddressByTransportTypeMap;
import bisq.common.network.ClearnetAddress;
import bisq.common.network.TransportType;
import bisq.common.proto.UnresolvableProtobufException;
import bisq.contract.ContractService;
import bisq.contract.ContractSignatureData;
import bisq.contract.mu_sig.MuSigContract;
import bisq.contract.TradeId;
import bisq.network.identity.NetworkId;
import bisq.offer.Direction;
import bisq.offer.amount.spec.BaseSideFixedAmountSpec;
import bisq.offer.amount.spec.BaseSideRangeAmountSpec;
import bisq.offer.mu_sig.MuSigOffer;
import bisq.offer.mu_sig.MuSigTakerFunding;
import bisq.offer.mu_sig.MyMuSigOffersService;
import bisq.offer.mu_sig.use_case.create_offer.amount.AmountStepViolation;
import bisq.offer.mu_sig.use_case.take_offer.TakeOfferUseCase;
import bisq.offer.options.AccountOption;
import bisq.offer.options.OfferOptionUtil;
import bisq.offer.price.spec.FixPriceSpec;
import bisq.security.keys.KeyGeneration;
import bisq.security.keys.PubKey;
import bisq.trade.exceptions.TradeProtocolException;
import bisq.trade.exceptions.TradeProtocolFailure;
import bisq.trade.mu_sig.protocol.MuSigStepFailurePolicy;
import bisq.trade.mu_sig.DelayedPayoutTxReceiverService;
import bisq.trade.mu_sig.MuSigFeeRateNegotiation;
import bisq.trade.mu_sig.MuSigRedirectReserve;
import bisq.trade.mu_sig.MuSigTestKeys;
import bisq.trade.mu_sig.MuSigTestTrades;
import bisq.trade.mu_sig.messages.network.SetupTradeMessage_A;
import bisq.trade.mu_sig.messages.network.mu_sig_data.PubKeyShares;
import bisq.trade.mu_sig.protocol.MuSigProtocol;
import bisq.user.profile.UserProfile;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static bisq.common.validation.NetworkDataValidation.TWO_HOURS;
import static bisq.trade.TestLogs.loggedEvents;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MuSigTakeOfferRequestValidatorTest {
    private static final KeyPair TAKER_KEY_PAIR = KeyGeneration.generateDefaultEcKeyPair();
    private static final NetworkId OFFER_MAKER_NETWORK_ID = createNetworkId("offer-maker", 9997, null);
    private static final NetworkId TAKER_NETWORK_ID = createNetworkId("taker", 9999, TAKER_KEY_PAIR);
    private static final NetworkId OTHER_NETWORK_ID = createNetworkId("other", 9996, null);

    private final ContractService contractService = new ContractService(null);
    private final bisq.bonded_roles.market_price.MarketPriceService marketPriceService =
            org.mockito.Mockito.mock(bisq.bonded_roles.market_price.MarketPriceService.class);
    private final bisq.settings.SettingsService settingsService =
            org.mockito.Mockito.mock(bisq.settings.SettingsService.class);
    private final bisq.trade.mu_sig.mediation.MuSigTraderMediationService mediationService =
            org.mockito.Mockito.mock(bisq.trade.mu_sig.mediation.MuSigTraderMediationService.class);
    private final bisq.trade.mu_sig.arbitration.MuSigTraderArbitrationService arbitrationService =
            org.mockito.Mockito.mock(bisq.trade.mu_sig.arbitration.MuSigTraderArbitrationService.class);

    private final UserProfile mediatorProfile = org.mockito.Mockito.mock(UserProfile.class);
    private final UserProfile arbitratorProfile = org.mockito.Mockito.mock(UserProfile.class);

    @org.junit.jupiter.api.BeforeEach
    void setUpEconomicsMocks() {
        org.mockito.Mockito.when(mediatorProfile.getNetworkId()).thenReturn(createNetworkId("mediator", 9990, null));
        org.mockito.Mockito.when(mediatorProfile.getUserName()).thenReturn("mediator");
        org.mockito.Mockito.when(arbitratorProfile.getNetworkId()).thenReturn(createNetworkId("arbitrator", 9989, null));
        org.mockito.Mockito.when(arbitratorProfile.getUserName()).thenReturn("arbitrator");
        org.mockito.Mockito.when(settingsService.getMaxTradePriceDeviation())
                .thenReturn(new bisq.common.observable.Observable<>(0.05));
        // A fresh BTC/USD market price for the absolute USD limit conversions and for resolving
        // market-price offers; findMarketPrice carries the timestamp the freshness check reads.
        bisq.bonded_roles.market_price.MarketPrice freshPrice =
                org.mockito.Mockito.mock(bisq.bonded_roles.market_price.MarketPrice.class);
        org.mockito.Mockito.when(freshPrice.isValidDate()).thenReturn(true);
        org.mockito.Mockito.when(freshPrice.getPriceQuote()).thenReturn(PriceQuote.fromFiatPrice(50_000, "USD"));
        org.mockito.Mockito.when(marketPriceService.findMarketPrice(org.mockito.ArgumentMatchers.any()))
                .thenReturn(Optional.of(freshPrice));
        org.mockito.Mockito.when(mediationService.selectMediator(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(Optional.of(mediatorProfile));
        org.mockito.Mockito.when(arbitrationService.selectArbitrator(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any()))
                .thenReturn(Optional.of(arbitratorProfile));
    }

    @Test
    void validRequestPasses() throws GeneralSecurityException, UnresolvableProtobufException {
        MuSigContract contract = createContract();
        SetupTradeMessage_A message = createMessage(contract, TAKER_NETWORK_ID, sign(contract, TAKER_KEY_PAIR));

        assertThatCode(() -> MuSigTakeOfferRequestValidator.validateIdentity(contractService, message))
                .doesNotThrowAnyException();
    }

    // INV-0007-09: a take request of another MuSigProtocol.VERSION is refused before any trade exists.
    @Test
    void takeRequestOfAnotherProtocolVersionIsRejected() throws GeneralSecurityException, UnresolvableProtobufException {
        MuSigContract contract = createContract();
        String tradeId = TradeId.create(contract.getOffer().getId(), contract.getTaker().getNetworkId().getId(),
                contract.getTakeOfferDate());
        ContractSignatureData signature = sign(contract, TAKER_KEY_PAIR);
        SetupTradeMessage_A current = createMessage(contract, TAKER_NETWORK_ID, OFFER_MAKER_NETWORK_ID, signature, tradeId);
        assertThatCode(() -> MuSigTakeOfferRequestValidator.validateProtocolVersion(current)).doesNotThrowAnyException();

        for (String version : List.of("1.0.0", "2.0.1", "")) {
            SetupTradeMessage_A other = createMessage(contract, TAKER_NETWORK_ID, OFFER_MAKER_NETWORK_ID, signature,
                    tradeId, version);
            assertThatThrownBy(() -> MuSigTakeOfferRequestValidator.validateProtocolVersion(other))
                    .isInstanceOf(TradeProtocolException.class)
                    .satisfies(e -> org.assertj.core.api.Assertions.assertThat(
                                    ((TradeProtocolException) e).getTradeProtocolFailure())
                            .isEqualTo(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH));
        }
    }

    // INV-0008-14 (maker part): the signed contract version must be this node's version, whatever the unsigned
    // message version says.
    @Test
    void takeRequestWhoseContractPinsAnotherVersionIsRejected() throws GeneralSecurityException, UnresolvableProtobufException {
        MuSigContract contract = contractOfVersion("3.0.0");
        String tradeId = TradeId.create(contract.getOffer().getId(), contract.getTaker().getNetworkId().getId(),
                contract.getTakeOfferDate());
        SetupTradeMessage_A message = createMessage(contract, TAKER_NETWORK_ID, OFFER_MAKER_NETWORK_ID,
                sign(contract, TAKER_KEY_PAIR), tradeId, MuSigProtocol.VERSION);

        assertThatThrownBy(() -> MuSigTakeOfferRequestValidator.validateProtocolVersion(message))
                .isInstanceOf(TradeProtocolException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(
                                ((TradeProtocolException) e).getTradeProtocolFailure())
                        .isEqualTo(TradeProtocolFailure.PROTOCOL_VERSION_MISMATCH));
    }

    // INV-0007-03 (validator part): the maker keeps its own copy of an accepted snapshot and refuses
    // an unknown reference with the retryable reason.
    @Test
    void takersSnapshotIsAcceptedOnlyIfTheMakerHoldsIt() {
        MuSigBurningmanSnapshotService snapshotService = MuSigTestTrades.regtestSnapshotService();
        MuSigContract withFixture = MuSigTestTrades.createTrade(1_000_000, 0.25, Direction.SELL, true).getContract();
        assertThat(MuSigTakeOfferRequestValidator.validateBurningmanSnapshot(snapshotService, withFixture))
                .isEqualTo(MuSigTestTrades.SNAPSHOT);

        MuSigContract unknown = createContract();
        assertThatThrownBy(() -> MuSigTakeOfferRequestValidator.validateBurningmanSnapshot(snapshotService, unknown))
                .isInstanceOf(TradeProtocolException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(
                                ((TradeProtocolException) e).getTradeProtocolFailure())
                        .isEqualTo(TradeProtocolFailure.BURNINGMAN_SNAPSHOT_NOT_ACCEPTED));
    }

    @Test
    void senderNotMatchingContractTakerIsRejected() throws GeneralSecurityException, UnresolvableProtobufException {
        MuSigContract contract = createContract();
        SetupTradeMessage_A message = createMessage(contract, OTHER_NETWORK_ID, sign(contract, TAKER_KEY_PAIR));

        assertRejected(message);
    }

    @Test
    void signatureFromForeignKeyIsRejected() throws GeneralSecurityException, UnresolvableProtobufException {
        MuSigContract contract = createContract();
        KeyPair attackerKeyPair = KeyGeneration.generateDefaultEcKeyPair();
        // The signature is internally consistent - hash and key match the signature - but the
        // key is not the taker's; without the binding check the maker would accept it.
        SetupTradeMessage_A message = createMessage(contract, TAKER_NETWORK_ID, sign(contract, attackerKeyPair));

        assertRejected(message);
    }

    @Test
    void tamperedSignatureIsRejected() throws GeneralSecurityException, UnresolvableProtobufException {
        MuSigContract contract = createContract();
        ContractSignatureData signatureData = sign(contract, TAKER_KEY_PAIR);
        byte[] tamperedSignature = signatureData.getSignature().clone();
        // Flip a bit in the middle of the signature bits, not the DER framing: the verifier
        // must return false on a well-formed but incorrect signature, not merely throw on a
        // malformed encoding.
        tamperedSignature[tamperedSignature.length / 2] ^= 0x01;
        ContractSignatureData tampered = new ContractSignatureData(signatureData.getContractHash(),
                tamperedSignature,
                signatureData.getPublicKey());
        SetupTradeMessage_A message = createMessage(contract, TAKER_NETWORK_ID, tampered);

        assertRejected(message);
    }

    @Test
    void receiverNotMatchingOfferMakerIsRejected() throws GeneralSecurityException, UnresolvableProtobufException {
        MuSigContract contract = createContract();
        SetupTradeMessage_A message = createMessage(contract, TAKER_NETWORK_ID, OTHER_NETWORK_ID,
                sign(contract, TAKER_KEY_PAIR),
                TradeId.create(contract.getOffer().getId(),
                        contract.getTaker().getNetworkId().getId(),
                        contract.getTakeOfferDate()));

        assertRejected(message);
    }

    @Test
    void tradeIdNotDerivedFromContractIsRejected() throws GeneralSecurityException, UnresolvableProtobufException {
        MuSigContract contract = createContract();
        // The contract itself is validly signed; only the claimed trade id differs from the id
        // the maker derives, which would otherwise persist a failed trade per crafted message.
        SetupTradeMessage_A message = createMessage(contract, TAKER_NETWORK_ID, OFFER_MAKER_NETWORK_ID,
                sign(contract, TAKER_KEY_PAIR), "crafted-trade-id");

        assertRejected(message);
    }

    @Test
    void activatedOwnOfferPasses() throws GeneralSecurityException, UnresolvableProtobufException {
        MuSigContract contract = createContract();
        SetupTradeMessage_A message = createMessage(contract, TAKER_NETWORK_ID, sign(contract, TAKER_KEY_PAIR));
        MyMuSigOffersService myOffers = org.mockito.Mockito.mock(MyMuSigOffersService.class);
        MuSigOffer claimedOffer = MuSigOffer.fromProto(contract.getOffer().toProto(false));
        org.mockito.Mockito.when(myOffers.claimActivatedOffer("test-id"))
                .thenReturn(Optional.of(claimedOffer));

        assertThat(MuSigTakeOfferRequestValidator.validateOffer(myOffers, message))
                .isSameAs(claimedOffer);
    }

    @Test
    void unknownOrDeactivatedOfferIsRejected() throws GeneralSecurityException, UnresolvableProtobufException {
        MuSigContract contract = createContract();
        SetupTradeMessage_A message = createMessage(contract, TAKER_NETWORK_ID, sign(contract, TAKER_KEY_PAIR));
        // claimActivatedOffer covers both cases: an unknown offer and a retained-but-deactivated
        // offer are equally absent from the activated set.
        MyMuSigOffersService myOffers = org.mockito.Mockito.mock(MyMuSigOffersService.class);
        org.mockito.Mockito.when(myOffers.claimActivatedOffer("test-id")).thenReturn(Optional.empty());

        assertOfferRejected(myOffers, message);
    }

    @Test
    void embeddedOfferDifferingFromOwnOfferIsRejected() throws GeneralSecurityException, UnresolvableProtobufException {
        MuSigContract contract = createContract();
        SetupTradeMessage_A message = createMessage(contract, TAKER_NETWORK_ID, sign(contract, TAKER_KEY_PAIR));
        // Same id, different terms: the taker altered the embedded offer while keeping the id
        // of a genuine activated offer.
        MuSigOffer myRealOffer = createOffer(new BaseSideFixedAmountSpec(999_999L));
        MyMuSigOffersService myOffers = org.mockito.Mockito.mock(MyMuSigOffersService.class);
        org.mockito.Mockito.when(myOffers.claimActivatedOffer("test-id"))
                .thenReturn(Optional.of(myRealOffer));

        assertOfferRejected(myOffers, message);
    }

    @Test
    void contractWithForgedProtocolTypeIsRejected() throws GeneralSecurityException, UnresolvableProtobufException {
        // Contract.verify checks only the date, so a taker can serialize a MuSigContract that
        // declares BISQ_EASY; MuSigContract.fromProto keeps the forged value. The maker must not
        // double-sign it. The wire mutation is reproduced by round-tripping through proto.
        MuSigContract genuine = createContract();
        bisq.contract.protobuf.Contract forgedProto = genuine.toProto(false).toBuilder()
                .setTradeProtocolType(bisq.account.protocol_type.TradeProtocolType.BISQ_EASY.toProtoEnum())
                .build();
        MuSigContract forged = MuSigContract.fromProto(forgedProto);
        SetupTradeMessage_A message = createMessage(forged, TAKER_NETWORK_ID, sign(genuine, TAKER_KEY_PAIR));
        MyMuSigOffersService myOffers = org.mockito.Mockito.mock(MyMuSigOffersService.class);
        org.mockito.Mockito.when(myOffers.claimActivatedOffer("test-id"))
                .thenReturn(Optional.of(forged.getOffer()));

        assertOfferRejected(myOffers, message);
    }

    @Test
    void contractWithForgedTakerRoleIsRejected() throws GeneralSecurityException, UnresolvableProtobufException {
        // A taker can serialize its own Party with role MAKER; verification never checks it.
        MuSigContract genuine = createContract();
        bisq.contract.protobuf.Contract proto = genuine.toProto(false);
        bisq.contract.protobuf.Contract forgedProto = proto.toBuilder()
                .setTwoPartyContract(proto.getTwoPartyContract().toBuilder()
                        .setTaker(proto.getTwoPartyContract().getTaker().toBuilder()
                                .setRole(bisq.contract.protobuf.Role.ROLE_MAKER)))
                .build();
        MuSigContract forged = MuSigContract.fromProto(forgedProto);
        SetupTradeMessage_A message = createMessage(forged, TAKER_NETWORK_ID, sign(genuine, TAKER_KEY_PAIR));
        MyMuSigOffersService myOffers = org.mockito.Mockito.mock(MyMuSigOffersService.class);
        org.mockito.Mockito.when(myOffers.claimActivatedOffer("test-id"))
                .thenReturn(Optional.of(forged.getOffer()));

        assertOfferRejected(myOffers, message);
    }

    @Test
    void embeddedOfferWithAForgedCurrencyNameIsRejected()
            throws GeneralSecurityException, UnresolvableProtobufException {
        // Market.equals excludes the currency names, but they are part of the contract hash (not
        // @ExcludeForHash). Starting from the maker's own offer, the taker forges only the base
        // currency name; equals still passes (names excluded, same date and economic fields),
        // yet the maker would co-sign a contract committing to the forged name. The
        // serialize-for-hash comparison rejects it.
        MuSigOffer makersOffer = createOffer(new BaseSideFixedAmountSpec(2_000_000L));
        bisq.offer.protobuf.Offer forgedProto = makersOffer.toProto(false).toBuilder()
                .setMarket(makersOffer.toProto(false).getMarket().toBuilder().setBaseCurrencyName("Forged"))
                .build();
        MuSigOffer forged = MuSigOffer.fromProto(forgedProto);
        MuSigContract contract = createContract(forged, 2_000_000L, 10_000_000L, forged.getPriceSpec(),
                Optional.empty(), Optional.empty());
        SetupTradeMessage_A message = createMessage(contract, TAKER_NETWORK_ID, sign(contract, TAKER_KEY_PAIR));
        MyMuSigOffersService myOffers = org.mockito.Mockito.mock(MyMuSigOffersService.class);
        org.mockito.Mockito.when(myOffers.claimActivatedOffer("test-id")).thenReturn(Optional.of(makersOffer));

        assertOfferRejected(myOffers, message);
    }

    // INV-0008-14 (maker part): the offer's tradeProtocolVersion is excluded from equals and from the hash
    // (@ExcludeForHash), but the contract pins it (field 11). The maker compares the pinned version with its own offer.
    @Test
    void embeddedOfferDifferingOnlyInTradeProtocolVersionIsRejected()
            throws GeneralSecurityException, UnresolvableProtobufException {
        MuSigOffer makersOffer = createOffer(new BaseSideFixedAmountSpec(2_000_000L));
        bisq.offer.protobuf.Offer otherVersionProto = makersOffer.toProto(false).toBuilder()
                .setTradeProtocolVersion("9.9.9")
                .build();
        MuSigOffer otherVersion = MuSigOffer.fromProto(otherVersionProto);
        MuSigContract contract = createContract(otherVersion, 2_000_000L, 10_000_000L,
                otherVersion.getPriceSpec(), Optional.empty(), Optional.empty());
        SetupTradeMessage_A message = createMessage(contract, TAKER_NETWORK_ID, sign(contract, TAKER_KEY_PAIR));
        MyMuSigOffersService myOffers = org.mockito.Mockito.mock(MyMuSigOffersService.class);
        org.mockito.Mockito.when(myOffers.claimActivatedOffer("test-id")).thenReturn(Optional.of(makersOffer));

        assertThat(contract.getTradeProtocolVersion()).isEqualTo("9.9.9");
        assertOfferRejected(myOffers, message);
    }

    @Test
    void unknownTakerProfileIsRejected() throws GeneralSecurityException, UnresolvableProtobufException {
        MuSigContract contract = createContract();
        SetupTradeMessage_A message = createMessage(contract, TAKER_NETWORK_ID, sign(contract, TAKER_KEY_PAIR));
        bisq.user.profile.UserProfileService userProfileService =
                org.mockito.Mockito.mock(bisq.user.profile.UserProfileService.class);
        org.mockito.Mockito.when(userProfileService.findUserProfile(org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> MuSigTakeOfferRequestValidator.validateTakerProfileKnown(userProfileService, message))
                .isInstanceOf(TradeProtocolException.class);
    }

    @Test
    void missingAccountPayloadCommitmentIsRejected() throws UnresolvableProtobufException {
        // An ABSENT commitment survives deserialization because Party.verify validates the
        // hash only when present; the case is built through the actual wire path by clearing
        // the field from a valid contract's proto. Dev mode isolates the commitment check from
        // the dispute-agent presence check, which would otherwise also reject this contract.
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L));
        MuSigContract valid = createContract(offer, 2_000_000L, 10_000_000L, offer.getPriceSpec(),
                Optional.empty(), Optional.empty());
        bisq.contract.protobuf.Contract proto = valid.toProto(false);
        bisq.contract.protobuf.Contract mutated = proto.toBuilder()
                .setTwoPartyContract(proto.getTwoPartyContract().toBuilder()
                        .setTaker(proto.getTwoPartyContract().getTaker().toBuilder()
                                .clearSaltedAccountPayloadHash()))
                .build();
        MuSigContract contract = MuSigContract.fromProto(mutated);

        assertEconomicsRejected(contract, TradeProtocolFailure.OFFER_NOT_AVAILABLE, MuSigReleasePhase.DEV, true);
    }

    /* ------------------------------------------------------------------ */
    // Economics
    /* ------------------------------------------------------------------ */

    @Test
    void consistentEconomicsPass() {
        // 0.02 BTC at $50,000 fixed: quote 1,000 USD; base pinned by the fixed spec.
        MuSigContract contract = fiatContract(2_000_000L, 10_000_000L);
        assertEconomicsAccepted(contract);
    }

    @Test
    void nonPositiveAmountsAreRejected() {
        // A contract with an amount which is not positive cannot be created or parsed (Contract.verify()). So a take
        // offer request with such a contract fails at parsing and does not reach the validator.
        assertThatThrownBy(() -> fiatContract(2_000_000L, -1L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> fiatContract(0L, 10_000_000L)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void priceSpecDifferingFromOfferIsRejected() {
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L));
        MuSigContract contract = createContract(offer, 2_000_000L, 10_000_000L,
                new FixPriceSpec(PriceQuote.fromFiatPrice(45_000, "USD")),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));
        assertEconomicsRejected(contract, TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    @Test
    void baseAmountOffTheFixedSpecIsRejected() {
        // The base side is pinned exactly by the offer's fixed amount spec.
        assertEconomicsRejected(fiatContract(1_900_000L, 10_000_000L), TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    @Test
    void wholeFiatRoundingAtBaseRangeBoundsIsAccepted() {
        PriceQuote price = PriceQuote.fromFiatPrice(50_131, "USD");
        MuSigOffer offer = createOffer(new BaseSideRangeAmountSpec(1_000_000L, 2_000_000L), price);

        long roundedMinQuote = price.toQuoteSideMonetary(Coin.asBtcFromValue(1_000_000L)).round(0).getValue();
        long derivedMinBase = price.toBaseSideMonetary(Fiat.fromValue(roundedMinQuote, "USD")).getValue();
        long roundedMaxQuote = price.toQuoteSideMonetary(Coin.asBtcFromValue(2_000_000L)).round(0).getValue();
        long derivedMaxBase = price.toBaseSideMonetary(Fiat.fromValue(roundedMaxQuote, "USD")).getValue();

        assertThat(derivedMinBase).isEqualTo(999_382L);
        assertThat(derivedMaxBase).isEqualTo(2_000_758L);
        assertEconomicsAccepted(createContract(offer, derivedMinBase, roundedMinQuote, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile)));
        assertEconomicsAccepted(createContract(offer, derivedMaxBase, roundedMaxQuote, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile)));
    }

    @Test
    void wholeFiatRoundingAtBaseFixedAmountIsAccepted() {
        PriceQuote price = PriceQuote.fromFiatPrice(50_131, "USD");
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L), price);
        long roundedQuote = price.toQuoteSideMonetary(Coin.asBtcFromValue(2_000_000L)).round(0).getValue();
        long derivedBase = price.toBaseSideMonetary(Fiat.fromValue(roundedQuote, "USD")).getValue();

        assertThat(derivedBase).isEqualTo(2_000_758L);
        assertEconomicsAccepted(createContract(offer, derivedBase, roundedQuote, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile)));
    }

    @Test
    void baseRangeAmountBeyondWholeFiatRoundingIsRejected() {
        PriceQuote price = PriceQuote.fromFiatPrice(50_131, "USD");
        MuSigOffer offer = createOffer(new BaseSideRangeAmountSpec(1_000_000L, 2_000_000L), price);
        long outsideBase = 2_002_000L;
        long roundedQuote = price.toQuoteSideMonetary(Coin.asBtcFromValue(outsideBase)).round(0).getValue();
        MuSigContract contract = createContract(offer, outsideBase, roundedQuote, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));

        assertEconomicsRejected(contract, TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    @Test
    void baseAmountOutsideSpecWithoutWholeFiatQuoteIsRejected() {
        PriceQuote price = PriceQuote.fromFiatPrice(50_131, "USD");
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L), price);
        long outsideBase = 2_000_001L;
        long unroundedQuote = price.toQuoteSideMonetary(Coin.asBtcFromValue(outsideBase)).getValue();
        MuSigContract contract = createContract(offer, outsideBase, unroundedQuote, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));

        assertThat(unroundedQuote % Fiat.fromFaceValue(1, "USD").getValue()).isNotZero();
        assertEconomicsRejected(contract, TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    @Test
    void quoteAmountBeyondPriceToleranceIsRejected() {
        // Maker gives the quote side (maker buys BTC): a quote 10% above the resolved price is
        // adverse and beyond the 5% tolerance; 4% above is tolerated.
        assertEconomicsRejected(fiatContract(2_000_000L, 11_000_000L), TradeProtocolFailure.PRICE_DEVIATION);
        assertEconomicsAccepted(fiatContract(2_000_000L, 10_400_000L));
    }

    @Test
    void altcoinOfferRejectsABitcoinAmountAboveTheTolerance() {
        // Offer.direction is the Bitcoin-side direction on every market: on XMR/BTC, BUY means the
        // maker buys Bitcoin (the quote) and gives XMR. The price bound is symmetric, so the
        // direction does not decide which bound applies; this case checks the upper bound. 4 XMR at
        // 0.005 BTC/XMR: expected quote 2,000,000 sats, 5% tolerance -> upper bound 2,100,000.
        assertEconomicsRejected(altcoinContract(Direction.BUY, 4_000_000_000_000L, 2_300_000L),
                TradeProtocolFailure.PRICE_DEVIATION);
        assertEconomicsAccepted(altcoinContract(Direction.BUY, 4_000_000_000_000L, 2_050_000L));
    }

    @Test
    void altcoinOfferRejectsABitcoinAmountBelowTheTolerance() {
        // On XMR/BTC, SELL means the maker sells Bitcoin and receives XMR. This case checks the
        // lower bound of the same symmetric price bound. Expected quote 2,000,000 sats, 5%
        // tolerance -> lower bound 1,900,000.
        assertEconomicsRejected(altcoinContract(Direction.SELL, 4_000_000_000_000L, 1_700_000L),
                TradeProtocolFailure.PRICE_DEVIATION);
        assertEconomicsAccepted(altcoinContract(Direction.SELL, 4_000_000_000_000L, 1_950_000L));
    }

    @Test
    void paymentSpecNotOfferedIsRejected() {
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L));
        PaymentMethodSpec<?> foreignSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.WISE), "USD");
        MuSigContract contract = new MuSigContract(offer.getDate(),
                offer,
                TAKER_NETWORK_ID,
                2_000_000L,
                10_000_000L,
                foreignSpec,
                new byte[20],
                Optional.of(mediatorProfile),
                Optional.of(arbitratorProfile),
                offer.getPriceSpec(),
                0,
                1,
                new byte[32]);
        assertEconomicsRejected(contract, TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    // INV-0008-04 and INV-0008-07: the maker applies the same offer policy as create and take.
    @ParameterizedTest
    @ValueSource(doubles = {0.01, 0.2499, 0.25005, 0.5001})
    void depositFractionOutsideThePhaseRangeIsRejected(double fraction) {
        assertEconomicsRejected(contractWithDeposit(fraction), TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.25, 0.3333, 0.5})
    void depositFractionInsideThePhaseRangeIsAccepted(double fraction) {
        assertEconomicsAccepted(contractWithDeposit(fraction));
    }

    private MuSigContract contractWithDeposit(double fraction) {
        long baseSats = 2_000_000L;
        PriceQuote price = PriceQuote.fromFiatPrice(50_000, "USD");
        Market market = new Market("BTC", "USD", "Bitcoin", "US Dollar");
        PaymentMethodSpec<?> paymentMethodSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ACH_TRANSFER), "USD");
        MuSigOffer offer = new MuSigOffer("test-id", OFFER_MAKER_NETWORK_ID, Direction.BUY, market,
                new BaseSideFixedAmountSpec(baseSats), new FixPriceSpec(price),
                List.of(paymentMethodSpec.getPaymentMethod()),
                List.of(new bisq.offer.options.CollateralOption(fraction, fraction)), "1.0.0");
        return createContract(offer, baseSats, 10_000_000L, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));
    }

    @Test
    void overSupplyBitcoinAmountIsRejected() {
        // A Bitcoin-side amount above the total supply is rejected before the USD conversion, even
        // when the quote is consistent with the price (so the two-sided tolerance passes first).
        long baseSats = 2_100_000_000_000_001L; // MAX_BITCOIN_SUPPLY_SATS + 1
        PriceQuote price = PriceQuote.fromFiatPrice(50_000, "USD");
        long consistentQuote = price.toQuoteSideMonetary(Coin.asBtcFromValue(baseSats)).getValue();
        Market market = new Market("BTC", "USD", "Bitcoin", "US Dollar");
        PaymentMethodSpec<?> paymentMethodSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ACH_TRANSFER), "USD");
        MuSigOffer offer = new MuSigOffer("test-id", OFFER_MAKER_NETWORK_ID, Direction.BUY, market,
                new BaseSideFixedAmountSpec(baseSats), new FixPriceSpec(price),
                List.of(paymentMethodSpec.getPaymentMethod()), List.of(new bisq.offer.options.CollateralOption(0.25, 0.25)), "1.0.0");
        MuSigContract contract = createContract(offer, baseSats, consistentQuote, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));

        assertEconomicsRejected(contract, TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    @Test
    void favorableFiatAmountBeyondToleranceIsRejected() {
        // A one-sided tolerance would let an unboundedly favorable side through, defeating the rail
        // cap: a BTC/USD SELL maker receives the USD side, so a taker could inflate the quote far
        // above the Bitcoin value; the rail check - valued on the 0.1 BTC = $5,000 - passes its
        // $5,000 ACH cap, and the maker would co-sign a $100,000 ACH contract. Two-sided tolerance
        // rejects the inflated quote (20x, far beyond the 5% band).
        Market market = new Market("BTC", "USD", "Bitcoin", "US Dollar");
        PaymentMethodSpec<?> paymentMethodSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ACH_TRANSFER), "USD");
        MuSigOffer offer = new MuSigOffer("test-id", OFFER_MAKER_NETWORK_ID, Direction.SELL, market,
                new BaseSideFixedAmountSpec(10_000_000L), new FixPriceSpec(PriceQuote.fromFiatPrice(50_000, "USD")),
                List.of(paymentMethodSpec.getPaymentMethod()), List.of(new bisq.offer.options.CollateralOption(0.25, 0.25)), "1.0.0");
        // base 0.1 BTC, quote 1,000,000,000 = $100,000 (expected $5,000).
        MuSigContract contract = createContract(offer, 10_000_000L, 1_000_000_000L, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));

        assertEconomicsRejected(contract, TradeProtocolFailure.PRICE_DEVIATION);
    }

    @Test
    void takeDateEarlierThanTheClockSkewWindowIsRejected() {
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L));
        MuSigContract contract = new MuSigContract(offer.getDate() - TWO_HOURS - 1,
                offer,
                TAKER_NETWORK_ID,
                2_000_000L,
                10_000_000L,
                offer.getQuoteSidePaymentMethodSpecs().get(0),
                new byte[20],
                Optional.of(mediatorProfile),
                Optional.of(arbitratorProfile),
                offer.getPriceSpec(),
                0,
                1,
                new byte[32]);

        assertEconomicsRejected(contract, TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    @Test
    void takeDateWithinTheClockSkewWindowIsAccepted() {
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L));
        MuSigContract contract = new MuSigContract(offer.getDate() - TWO_HOURS + 1,
                offer,
                TAKER_NETWORK_ID,
                2_000_000L,
                10_000_000L,
                offer.getQuoteSidePaymentMethodSpecs().get(0),
                new byte[20],
                Optional.of(mediatorProfile),
                Optional.of(arbitratorProfile),
                offer.getPriceSpec(),
                0,
                1,
                new byte[32]);

        assertEconomicsAccepted(contract);
    }

    // mu-sig-pending-setups.md rule 6: a request whose take offer date is SETUP_TTL or more before the maker's clock
    // would start a setup which rule 5 ends at once, so the maker rejects it as an expired setup before any trade
    @Test
    void takeDateOfTheSetupTtlAgoIsRejectedAsAnExpiredSetupAndOneMillisecondLaterIsAccepted() {
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L));
        MuSigContract contract = contractWithTakeOfferDate(offer, offer.getDate());
        long setupTtl = MuSigStepFailurePolicy.SETUP_TTL.toMillis();

        assertThatThrownBy(() -> MuSigTakeOfferRequestValidator.validateEconomics(marketPriceService,
                settingsService, mediationService, arbitrationService, economicsMessage(contract),
                MuSigReleasePhase.DEV, false, contract.getTakeOfferDate() + setupTtl))
                .isInstanceOf(TradeProtocolException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(
                                ((TradeProtocolException) e).getTradeProtocolFailure())
                        .isEqualTo(TradeProtocolFailure.SETUP_EXPIRED));
        assertThatCode(() -> MuSigTakeOfferRequestValidator.validateEconomics(marketPriceService,
                settingsService, mediationService, arbitrationService, economicsMessage(contract),
                MuSigReleasePhase.DEV, false, contract.getTakeOfferDate() + setupTtl - 1))
                .doesNotThrowAnyException();
    }

    // The upper bound of the take offer date stays with Contract.verify: a date close to 2 h after the maker's clock
    // passes the economics
    @Test
    void takeDateCloseToTwoHoursAheadOfTheMakersClockIsAccepted() {
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L));
        MuSigContract contract = contractWithTakeOfferDate(offer, offer.getDate() + TWO_HOURS - 1000);

        assertThatCode(() -> MuSigTakeOfferRequestValidator.validateEconomics(marketPriceService,
                settingsService, mediationService, arbitrationService, economicsMessage(contract),
                MuSigReleasePhase.DEV, false, offer.getDate()))
                .doesNotThrowAnyException();
    }

    private MuSigContract contractWithTakeOfferDate(MuSigOffer offer, long takeOfferDate) {
        return new MuSigContract(takeOfferDate,
                offer,
                TAKER_NETWORK_ID,
                2_000_000L,
                10_000_000L,
                offer.getQuoteSidePaymentMethodSpecs().get(0),
                new byte[20],
                Optional.of(mediatorProfile),
                Optional.of(arbitratorProfile),
                offer.getPriceSpec(),
                0,
                1,
                new byte[32]);
    }

    @Test
    void staleBtcUsdPriceIsRejected() {
        // A fixed-price offer passes the tolerance check, but the absolute USD limits are valued
        // with the BTC/USD market price. A >12h-stale quote (kept after a failed refresh) must be
        // rejected rather than trusted.
        bisq.bonded_roles.market_price.MarketPrice stalePrice =
                org.mockito.Mockito.mock(bisq.bonded_roles.market_price.MarketPrice.class);
        org.mockito.Mockito.when(stalePrice.isValidDate()).thenReturn(false);
        org.mockito.Mockito.when(stalePrice.getPriceQuote()).thenReturn(PriceQuote.fromFiatPrice(50_000, "USD"));
        org.mockito.Mockito.when(marketPriceService.findMarketPrice(org.mockito.ArgumentMatchers.any()))
                .thenReturn(Optional.of(stalePrice));

        assertEconomicsRejected(fiatContract(2_000_000L, 10_000_000L), TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    @Test
    void staleMarketPriceOfferIsRejected() {
        // A market-price offer resolves against the live market price; a stale quote for its own
        // market must be rejected before the amounts are validated against an outdated price.
        bisq.bonded_roles.market_price.MarketPrice stalePrice =
                org.mockito.Mockito.mock(bisq.bonded_roles.market_price.MarketPrice.class);
        org.mockito.Mockito.when(stalePrice.isValidDate()).thenReturn(false);
        org.mockito.Mockito.when(stalePrice.getPriceQuote()).thenReturn(PriceQuote.fromFiatPrice(50_000, "USD"));
        org.mockito.Mockito.when(marketPriceService.findMarketPrice(org.mockito.ArgumentMatchers.any()))
                .thenReturn(Optional.of(stalePrice));
        Market market = new Market("BTC", "USD", "Bitcoin", "US Dollar");
        PaymentMethodSpec<?> nonBtcPaymentMethodSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ACH_TRANSFER), "USD");
        MuSigOffer offer = new MuSigOffer("test-id",
                OFFER_MAKER_NETWORK_ID,
                Direction.SELL,
                market,
                new BaseSideFixedAmountSpec(2_000_000L),
                new bisq.offer.price.spec.MarketPriceSpec(),
                List.of(nonBtcPaymentMethodSpec.getPaymentMethod()),
                List.of(new bisq.offer.options.CollateralOption(0.25, 0.25)),
                "1.0.0");
        MuSigContract contract = createContract(offer, 2_000_000L, 10_000_000L, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));

        assertEconomicsRejected(contract, TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    @Test
    void zeroValuedResolvedPriceIsRejected() {
        // Nothing upstream rejects a zero price. For a market-price offer whose fresh quote is
        // zero, the cross-multiplication denominator would be zero and the tolerance check would
        // fail open, accepting any amount. The BTC/USD price stays fresh and non-zero so the USD
        // limits do not reject first - only the non-positive guard catches it.
        Market xmrBtc = new Market("XMR", "BTC", "Monero", "Bitcoin");
        bisq.bonded_roles.market_price.MarketPrice zeroPrice =
                org.mockito.Mockito.mock(bisq.bonded_roles.market_price.MarketPrice.class);
        org.mockito.Mockito.when(zeroPrice.isValidDate()).thenReturn(true);
        org.mockito.Mockito.when(zeroPrice.getPriceQuote()).thenReturn(PriceQuote.fromPrice(0L, "XMR", "BTC"));
        org.mockito.Mockito.when(marketPriceService.findMarketPrice(xmrBtc)).thenReturn(Optional.of(zeroPrice));
        PaymentMethodSpec<?> cryptoSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(
                bisq.account.payment_method.crypto.CryptoPaymentMethod.fromCustomName("XMR", "XMR"), "XMR");
        MuSigOffer offer = new MuSigOffer("test-id",
                OFFER_MAKER_NETWORK_ID,
                Direction.SELL,
                xmrBtc,
                new bisq.offer.amount.spec.QuoteSideFixedAmountSpec(100_000L),
                new bisq.offer.price.spec.MarketPriceSpec(),
                List.of(cryptoSpec.getPaymentMethod()),
                List.of(new bisq.offer.options.CollateralOption(0.25, 0.25)),
                "1.0.0");
        MuSigContract contract = createContract(offer, 5_000_000_000_000L, 100_000L, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));

        assertEconomicsRejected(contract, TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    @Test
    void marketPriceOfferReadsASingleFreshnessSnapshot() {
        // The freshness check and the validated quote must come from ONE MarketPrice lookup - a
        // second lookup could pass freshness on a different object than the quote came from (the
        // map is replaced concurrently). Verify the market-based path reads the offer market's
        // price exactly once.
        Market xmrBtc = new Market("XMR", "BTC", "Monero", "Bitcoin");
        bisq.bonded_roles.market_price.MarketPrice freshXmrPrice =
                org.mockito.Mockito.mock(bisq.bonded_roles.market_price.MarketPrice.class);
        org.mockito.Mockito.when(freshXmrPrice.isValidDate()).thenReturn(true);
        org.mockito.Mockito.when(freshXmrPrice.getPriceQuote()).thenReturn(PriceQuote.fromPrice(0.005, "XMR", "BTC"));
        org.mockito.Mockito.when(marketPriceService.findMarketPrice(xmrBtc)).thenReturn(Optional.of(freshXmrPrice));
        PaymentMethodSpec<?> cryptoSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(
                bisq.account.payment_method.crypto.CryptoPaymentMethod.fromCustomName("XMR", "XMR"), "XMR");
        MuSigOffer offer = new MuSigOffer("test-id",
                OFFER_MAKER_NETWORK_ID,
                Direction.SELL,
                xmrBtc,
                new BaseSideFixedAmountSpec(4_000_000_000_000L),
                new bisq.offer.price.spec.MarketPriceSpec(),
                List.of(cryptoSpec.getPaymentMethod()),
                List.of(new bisq.offer.options.CollateralOption(0.25, 0.25)),
                "1.0.0");
        // 4 XMR at 0.005 BTC/XMR = 2,000,000 sats, exactly the expected quote.
        MuSigContract contract = createContract(offer, 4_000_000_000_000L, 2_000_000L, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));
        assertEconomicsAccepted(contract);

        org.mockito.Mockito.verify(marketPriceService, org.mockito.Mockito.times(1)).findMarketPrice(xmrBtc);
    }

    @Test
    void quotePinnedAmountThatWouldWrapThePriceConversionIsRejected() {
        // XMR/BTC BUY offer (the maker buys XMR and receives it, so too little XMR is adverse),
        // quote (BTC) side pinned at 0.1 BTC (10,000,000 sats). At an extreme resolved price of
        // 1 sat/XMR the expected base amount is 10^7 * 10^12 = 10^19, which overflows a long and
        // wraps negative in PriceQuote.toBaseSideMonetary. The wrapped value makes the tolerance
        // comparison "2 < negative" pass a 2-piconero base against a 10^19 expectation; the exact
        // BigDecimal comparison rejects it.
        // The base amount is 2 piconero, because the price of the contract amounts must fit into a long
        // (Contract.verify()): 10^7 * 10^12 / 2 = 5 * 10^18. A contract with 1 piconero cannot be created.
        Market market = new Market("XMR", "BTC", "Monero", "Bitcoin");
        PaymentMethodSpec<?> cryptoSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(
                bisq.account.payment_method.crypto.CryptoPaymentMethod.fromCustomName("XMR", "XMR"), "XMR");
        MuSigOffer offer = new MuSigOffer("test-id",
                OFFER_MAKER_NETWORK_ID,
                Direction.BUY,
                market,
                new bisq.offer.amount.spec.QuoteSideFixedAmountSpec(10_000_000L),
                new FixPriceSpec(PriceQuote.fromPrice(1L, "XMR", "BTC")),
                List.of(cryptoSpec.getPaymentMethod()),
                List.of(new bisq.offer.options.CollateralOption(0.25, 0.25)),
                "1.0.0");
        MuSigContract contract = createContract(offer, 2L, 10_000_000L, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));

        assertEconomicsRejected(contract, TradeProtocolFailure.PRICE_DEVIATION);
        assertThatThrownBy(() -> createContract(offer, 1L, 10_000_000L, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void quotePinnedAmountJustOverTheExactToleranceIsRejected() {
        // XMR/BTC SELL (the maker sells XMR and gives it, so too much XMR is adverse), quote (BTC)
        // side pinned at 1,000,000 sats, price 7 sats/XMR, 5% tolerance. Exact expected base =
        // 1,000,000 * 10^12 / 7 piconero; the exact 5% upper bound is exactly 150,000,000,000,000,000
        // piconero. A base 20 piconero above it must be rejected - a rounded (DECIMAL64) bound would
        // widen to 150,000,000,000,000,045 and wrongly accept it.
        Market market = new Market("XMR", "BTC", "Monero", "Bitcoin");
        PaymentMethodSpec<?> cryptoSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(
                bisq.account.payment_method.crypto.CryptoPaymentMethod.fromCustomName("XMR", "XMR"), "XMR");
        MuSigOffer offer = new MuSigOffer("test-id",
                OFFER_MAKER_NETWORK_ID,
                Direction.SELL,
                market,
                new bisq.offer.amount.spec.QuoteSideFixedAmountSpec(1_000_000L),
                new FixPriceSpec(PriceQuote.fromPrice(7L, "XMR", "BTC")),
                List.of(cryptoSpec.getPaymentMethod()),
                List.of(new bisq.offer.options.CollateralOption(0.25, 0.25)),
                "1.0.0");
        MuSigContract overLimit = createContract(offer, 150_000_000_000_000_020L, 1_000_000L,
                offer.getPriceSpec(), Optional.of(mediatorProfile), Optional.of(arbitratorProfile));
        assertEconomicsRejected(overLimit, TradeProtocolFailure.PRICE_DEVIATION);

        // Exactly at the bound is within tolerance and accepted.
        MuSigContract atLimit = createContract(offer, 150_000_000_000_000_000L, 1_000_000L,
                offer.getPriceSpec(), Optional.of(mediatorProfile), Optional.of(arbitratorProfile));
        assertEconomicsAccepted(atLimit);
    }

    @Test
    void amountBeyondTheRailLimitIsRejected() {
        // 0.18 BTC at $50,000 is $9,000; ACH transfer's chargeback tier caps at $5,000.
        assertEconomicsRejected(fiatContract(18_000_000L, 90_000_000L, new BaseSideFixedAmountSpec(18_000_000L)),
                TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    @Test
    void amountBelowTheAbsoluteMinimumIsRejected() {
        // $5 on the quote side (and 0.0001 BTC at $50,000 is $5 as well), below the $10 absolute minimum.
        assertEconomicsRejected(fiatContract(10_000L, 50_000L, new BaseSideFixedAmountSpec(10_000L)),
                TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    @Test
    void usdAmountAtTheAbsoluteMinimumIsAcceptedDespiteBitcoinSideRounding() {
        // 10 USD at 111,393.92375 USD/BTC is 8,977.16 sats; the taker rounds to 8,977 sats, which
        // converts back to 9.9998 USD. The 10 USD obligation is what the minimum bounds.
        PriceQuote price = PriceQuote.fromFiatPrice(111_393.92375, "USD");
        stubFreshBtcUsdPrice(price);
        MuSigOffer offer = createOffer(new bisq.offer.amount.spec.QuoteSideFixedAmountSpec(100_000L), price);
        long derivedBase = price.toBaseSideMonetary(Fiat.fromValue(100_000L, "USD")).getValue();

        assertThat(derivedBase).isEqualTo(8_977L);
        assertThat(price.toQuoteSideMonetary(Coin.asBtcFromValue(derivedBase)).getValue()).isLessThan(100_000L);
        assertEconomicsAccepted(createContract(offer, derivedBase, 100_000L, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile)));
    }

    @Test
    void usdObligationBelowTheAbsoluteMinimumIsRejected() {
        // 9.99 USD is below the minimum on the quote side. The Bitcoin side is 9,000 sats, worth
        // 10.03 USD and within the price tolerance, so a Bitcoin-side basis would have accepted it.
        PriceQuote price = PriceQuote.fromFiatPrice(111_393.92375, "USD");
        stubFreshBtcUsdPrice(price);
        MuSigOffer offer = createOffer(new bisq.offer.amount.spec.QuoteSideFixedAmountSpec(99_900L), price);

        assertThat(price.toQuoteSideMonetary(Coin.asBtcFromValue(9_000L)).getValue()).isGreaterThan(100_000L);
        assertEconomicsRejected(createContract(offer, 9_000L, 99_900L, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile)), TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    @Test
    void nonPositiveBtcUsdPriceIsRejectedInsteadOfDisablingTheBitcoinSideCap() {
        // A fresh BTC/USD quote of zero values the Bitcoin side at 0 USD. The rail cap must not
        // then fall back to the fiat obligation alone: 10 BTC against a 5,000 USD ACH obligation
        // would pass. Such a quote is not a usable rate and is rejected outright.
        PriceQuote offerPrice = PriceQuote.fromFiatPrice(500, "USD");
        stubFreshBtcUsdPrice(PriceQuote.fromFiatPrice(0, "USD"));
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(1_000_000_000L), offerPrice);

        assertEconomicsRejected(createContract(offer, 1_000_000_000L, 50_000_000L, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile)), TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    // INV-0008-07: the maker caps at the phase maximum times the rail factor and accepts the boundary.
    @Test
    void betaCapsAtTheBetaRailLimit() {
        // ACH carries the factor 0.5: 500 USD in BETA. 0.01 BTC at $50,000 is exactly 500 USD.
        assertEconomicsAccepted(fiatContract(1_000_000L, 5_000_000L, new BaseSideFixedAmountSpec(1_000_000L)),
                MuSigReleasePhase.BETA);
        // 0.01002 BTC is 501 USD.
        assertEconomicsRejected(fiatContract(1_002_000L, 5_010_000L, new BaseSideFixedAmountSpec(1_002_000L)),
                TradeProtocolFailure.OFFER_NOT_AVAILABLE, MuSigReleasePhase.BETA);
    }

    @Test
    void gaCapsAtTheGaRailLimit() {
        // 5,000 USD in GA for ACH; the 501 USD take refused in BETA passes.
        assertEconomicsAccepted(fiatContract(10_000_000L, 50_000_000L, new BaseSideFixedAmountSpec(10_000_000L)),
                MuSigReleasePhase.GA);
        assertEconomicsAccepted(fiatContract(1_002_000L, 5_010_000L, new BaseSideFixedAmountSpec(1_002_000L)),
                MuSigReleasePhase.GA);
        assertEconomicsRejected(fiatContract(10_002_000L, 50_010_000L, new BaseSideFixedAmountSpec(10_002_000L)),
                TradeProtocolFailure.OFFER_NOT_AVAILABLE, MuSigReleasePhase.GA);
    }

    // INV-0008-07: the maker validator refuses a market that is not BTC/fiat in BETA and in GA, like the create and
    // the take flow; only DEV accepts it.
    @Test
    void betaAndGaRefuseAMarketThatIsNotBtcFiat() {
        MuSigContract xmrContract = altcoinContract(Direction.BUY, 4_000_000_000_000L, 2_050_000L);
        assertEconomicsAccepted(xmrContract, MuSigReleasePhase.DEV);
        assertEconomicsRejected(xmrContract, TradeProtocolFailure.OFFER_NOT_AVAILABLE, MuSigReleasePhase.GA);
        assertEconomicsRejected(xmrContract, TradeProtocolFailure.OFFER_NOT_AVAILABLE, MuSigReleasePhase.BETA);
    }

    // Rule 1 of payment-methods.md: a build without the rule could have published the maker's own offer, and a taker
    // of such a build could take it while the network still keeps it
    // The two contracts are built by the same helpers with the same arguments and differ only in the rail, so the
    // refusal can only come from the rule. The failure enum is the same for every refusal, so the rule text in the
    // warning tells the rule from any other refusal.
    @Test
    void anOfferWithAPaymentMethodOfAnotherCurrencyIsRefused() {
        assertEconomicsAccepted(contractOfOfferWithRail(FiatPaymentRail.ACH_TRANSFER));

        Logger validatorLogger = (Logger) LoggerFactory.getLogger(MuSigTakeOfferRequestValidator.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        validatorLogger.addAppender(appender);
        try {
            assertEconomicsRejected(contractOfOfferWithRail(FiatPaymentRail.SEPA),
                    TradeProtocolFailure.OFFER_NOT_AVAILABLE);
        } finally {
            validatorLogger.detachAppender(appender);
            appender.stop();
        }

        assertThat(loggedEvents(appender)).extracting(ILoggingEvent::getFormattedMessage)
                .singleElement()
                .asString()
                .contains("does not support the currency of its side of the market");
    }

    private MuSigContract contractOfOfferWithRail(FiatPaymentRail paymentRail) {
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L),
                PriceQuote.fromFiatPrice(50_000, "USD"),
                paymentRail);
        return createContract(offer, 2_000_000L, 10_000_000L, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));
    }

    // Rule 15 of trigger-price.md. The offer sells Bitcoin in BTC/USD, so its trigger price of 60,000 USD is met below
    // 60,000 USD.
    @Test
    void aTakeIsRefusedWhileAFreshMarketPriceMeetsTheTriggerPrice() {
        MuSigOffer offer = triggerPriceOffer(new bisq.offer.price.spec.MarketPriceSpec());
        Logger validatorLogger = (Logger) LoggerFactory.getLogger(MuSigTakeOfferRequestValidator.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        validatorLogger.addAppender(appender);
        try {
            assertTriggerRefused(offer, Optional.of(TRIGGER_PRICE), marketPriceMinutesOld(59_999, 0));
        } finally {
            validatorLogger.detachAppender(appender);
            appender.stop();
        }

        // The offer id only: the trigger price is the private strategy of the maker. A met trigger price stays a warning
        assertThat(loggedEvents(appender)).singleElement()
                .satisfies(event -> assertThat(event.getLevel()).isEqualTo(Level.WARN));
        assertThat(loggedEvents(appender)).extracting(ILoggingEvent::getFormattedMessage)
                .singleElement()
                .asString()
                .contains("trigger price of the offer is met")
                .contains("offerId=trigger-offer")
                .doesNotContain("60000")
                .doesNotContain("59999");
    }

    @Test
    void aTakeIsAcceptedWhileAFreshMarketPriceDoesNotMeetTheTriggerPrice() {
        MuSigOffer offer = triggerPriceOffer(new bisq.offer.price.spec.MarketPriceSpec());

        assertTriggerAccepted(offer, Optional.of(TRIGGER_PRICE), marketPriceMinutesOld(60_000, 0));
        // After a recovery of the market
        assertTriggerAccepted(offer, Optional.of(TRIGGER_PRICE), marketPriceMinutesOld(61_000, 4));
    }

    // Fail closed: the evaluator acts only on a fresh price, so a take is not accepted on an older or missing one. The
    // refusal repeats for every take while the price feed is down, so it is logged at info, not as a warning
    @Test
    void aTakeOfAnOfferWithATriggerPriceIsRefusedWithoutAFreshMarketPrice() {
        MuSigOffer offer = triggerPriceOffer(new bisq.offer.price.spec.MarketPriceSpec());
        Logger validatorLogger = (Logger) LoggerFactory.getLogger(MuSigTakeOfferRequestValidator.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        validatorLogger.addAppender(appender);
        try {
            assertTriggerRefused(offer, Optional.of(TRIGGER_PRICE), marketPriceMinutesOld(59_000, 60));
            assertTriggerRefused(offer, Optional.of(TRIGGER_PRICE), marketPriceMinutesOld(61_000, 60));
            assertTriggerRefused(offer, Optional.of(TRIGGER_PRICE), Optional.empty());
            assertTriggerRefused(offer, Optional.of(TRIGGER_PRICE), Optional.of(new bisq.bonded_roles.market_price.MarketPrice(
                    PriceQuote.fromPrice(0, offer.getMarket()), System.currentTimeMillis(),
                    org.mockito.Mockito.mock(bisq.bonded_roles.market_price.MarketPriceProviderInfo.class))));
        } finally {
            validatorLogger.detachAppender(appender);
            appender.stop();
        }

        assertThat(loggedEvents(appender))
                .hasSize(4)
                .allSatisfy(event -> {
                    assertThat(event.getLevel()).isEqualTo(Level.INFO);
                    assertThat(event.getFormattedMessage()).contains("no fresh market price");
                });
    }

    // An offer without a trigger price keeps the 12 hour tolerance of the market price
    @Test
    void aTakeOfAnOfferWithoutATriggerPriceIsNotAffected() {
        MuSigOffer offer = triggerPriceOffer(new bisq.offer.price.spec.MarketPriceSpec());

        assertTriggerAccepted(offer, Optional.empty(), marketPriceMinutesOld(59_000, 60));
        assertTriggerAccepted(offer, Optional.empty(), Optional.empty());
    }

    // Rule 3 of trigger-price.md: the raw market price decides, not the price of the offer after its markup
    @Test
    void theRawMarketPriceAndNotThePriceAfterTheMarkupDecides() {
        // At 59,000 USD the offer price is 61,950 USD, above the trigger price; the market price is below it
        MuSigOffer offer = triggerPriceOffer(new bisq.offer.price.spec.FloatPriceSpec(0.05));

        assertTriggerRefused(offer, Optional.of(TRIGGER_PRICE), marketPriceMinutesOld(59_000, 0));
    }

    // Rule 4 of trigger-price.md: a quote which the rule refuses is "not decided", never "not met", so the take is
    // refused (fail closed) and the log names the offer id only
    @Test
    void aTakeIsRefusedWhenTheTriggerPriceCannotBeEvaluated() {
        MuSigOffer offer = triggerPriceOffer(new bisq.offer.price.spec.MarketPriceSpec());
        Logger validatorLogger = (Logger) LoggerFactory.getLogger(MuSigTakeOfferRequestValidator.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        validatorLogger.addAppender(appender);
        try {
            // A trigger price of another market than the offer
            assertTriggerRefused(offer, Optional.of(PriceQuote.fromFiatPrice(60_000, "EUR")),
                    marketPriceMinutesOld(61_000, 0));
            // A market price of another market than the offer
            assertTriggerRefused(offer, Optional.of(TRIGGER_PRICE), Optional.of(new bisq.bonded_roles.market_price.MarketPrice(
                    PriceQuote.fromFiatPrice(61_000, "EUR"), System.currentTimeMillis(),
                    org.mockito.Mockito.mock(bisq.bonded_roles.market_price.MarketPriceProviderInfo.class))));
        } finally {
            validatorLogger.detachAppender(appender);
            appender.stop();
        }

        assertThat(loggedEvents(appender)).extracting(ILoggingEvent::getFormattedMessage)
                .hasSize(2)
                .allSatisfy(message -> assertThat(message)
                        .contains("trigger price of the offer cannot be evaluated")
                        .contains("offerId=trigger-offer")
                        .doesNotContain("60000")
                        .doesNotContain("61000"));
    }

    // Rule 1 of trigger-price.md: an offer which buys Bitcoin in BTC/USD is met above its trigger price only
    @Test
    void aTakeOfABuyingOfferIsRefusedAboveItsTriggerPriceOnly() {
        MuSigOffer offer = triggerPriceOffer(Direction.BUY, new bisq.offer.price.spec.MarketPriceSpec());

        assertTriggerRefused(offer, Optional.of(TRIGGER_PRICE), marketPriceMinutesOld(60_001, 0));
        assertTriggerAccepted(offer, Optional.of(TRIGGER_PRICE), marketPriceMinutesOld(60_000, 0));
        assertTriggerAccepted(offer, Optional.of(TRIGGER_PRICE), marketPriceMinutesOld(59_000, 0));
    }

    // Rule 1 of trigger-price.md: the stored direction decides, which is the one of the Bitcoin side. An offer which sells
    // Bitcoin in XMR/BTC shows buying XMR and is met above its trigger price only.
    @Test
    void aTakeInXmrBtcIsRefusedOnTheBitcoinSide() {
        Market xmrBtc = new Market("XMR", "BTC", "Monero", "Bitcoin");
        MuSigOffer offer = new MuSigOffer("trigger-offer",
                OFFER_MAKER_NETWORK_ID,
                Direction.SELL,
                xmrBtc,
                new BaseSideFixedAmountSpec(1_000_000L),
                new bisq.offer.price.spec.MarketPriceSpec(),
                List.of(bisq.account.payment_method.crypto.CryptoPaymentMethod.fromCustomName("XMR", "XMR")),
                List.of(new bisq.offer.options.CollateralOption(0.25, 0.25)),
                MuSigProtocol.VERSION);
        Optional<PriceQuote> trigger = Optional.of(PriceQuote.fromAltCoinPrice(0.003, "XMR"));

        assertTriggerRefused(offer, trigger, marketPrice(PriceQuote.fromAltCoinPrice(0.0031, "XMR"), 0));
        assertTriggerAccepted(offer, trigger, marketPrice(PriceQuote.fromAltCoinPrice(0.003, "XMR"), 0));
        assertTriggerAccepted(offer, trigger, marketPrice(PriceQuote.fromAltCoinPrice(0.0029, "XMR"), 0));
    }

    private static final PriceQuote TRIGGER_PRICE = PriceQuote.fromFiatPrice(60_000, "USD");

    private static MuSigOffer triggerPriceOffer(bisq.offer.price.spec.PriceSpec priceSpec) {
        return triggerPriceOffer(Direction.SELL, priceSpec);
    }

    private static MuSigOffer triggerPriceOffer(Direction direction, bisq.offer.price.spec.PriceSpec priceSpec) {
        return new MuSigOffer("trigger-offer",
                OFFER_MAKER_NETWORK_ID,
                direction,
                new Market("BTC", "USD", "Bitcoin", "US Dollar"),
                new BaseSideFixedAmountSpec(1_000_000L),
                priceSpec,
                List.of(FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ZELLE)),
                List.of(new bisq.offer.options.CollateralOption(0.25, 0.25)),
                MuSigProtocol.VERSION);
    }

    private static Optional<bisq.bonded_roles.market_price.MarketPrice> marketPriceMinutesOld(long usd, long minutes) {
        return marketPrice(PriceQuote.fromFiatPrice(usd, "USD"), minutes);
    }

    private static Optional<bisq.bonded_roles.market_price.MarketPrice> marketPrice(PriceQuote quote, long minutes) {
        return Optional.of(new bisq.bonded_roles.market_price.MarketPrice(quote,
                System.currentTimeMillis() - java.util.concurrent.TimeUnit.MINUTES.toMillis(minutes),
                org.mockito.Mockito.mock(bisq.bonded_roles.market_price.MarketPriceProviderInfo.class)));
    }

    private static void assertTriggerRefused(MuSigOffer offer,
                                             Optional<PriceQuote> triggerPrice,
                                             Optional<bisq.bonded_roles.market_price.MarketPrice> marketPrice) {
        assertThatThrownBy(() -> validateTriggerNotMet(offer, triggerPrice, marketPrice))
                .isInstanceOfSatisfying(TradeProtocolException.class, e -> assertThat(e.getTradeProtocolFailure())
                        .isEqualTo(TradeProtocolFailure.OFFER_NOT_AVAILABLE));
    }

    private static void assertTriggerAccepted(MuSigOffer offer,
                                              Optional<PriceQuote> triggerPrice,
                                              Optional<bisq.bonded_roles.market_price.MarketPrice> marketPrice) {
        assertThatCode(() -> validateTriggerNotMet(offer, triggerPrice, marketPrice)).doesNotThrowAnyException();
    }

    private static void validateTriggerNotMet(MuSigOffer offer,
                                              Optional<PriceQuote> triggerPrice,
                                              Optional<bisq.bonded_roles.market_price.MarketPrice> marketPrice) {
        MyMuSigOffersService myOffers = org.mockito.Mockito.mock(MyMuSigOffersService.class);
        org.mockito.Mockito.when(myOffers.findTriggerPrice(offer.getId())).thenReturn(triggerPrice);
        bisq.bonded_roles.market_price.MarketPriceService prices =
                org.mockito.Mockito.mock(bisq.bonded_roles.market_price.MarketPriceService.class);
        org.mockito.Mockito.when(prices.findMarketPrice(offer.getMarket())).thenReturn(marketPrice);
        MuSigTakeOfferRequestValidator.validateTriggerNotMet(prices, myOffers, offer);
    }

    // Rule 3 of payment-method-amount-step.md: the fiat amount of a HalCash trade is a multiple of 10 EUR
    @Test
    void aHalCashTakeWhoseEuroAmountIsNotAMultipleOfTenIsRefused() {
        Logger validatorLogger = (Logger) LoggerFactory.getLogger(MuSigTakeOfferRequestValidator.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        validatorLogger.addAppender(appender);
        try {
            assertEconomicsRejected(contractOfEuroOffer(FiatPaymentRail.HAL_CASH, 1015), TradeProtocolFailure.OFFER_NOT_AVAILABLE);
        } finally {
            validatorLogger.detachAppender(appender);
            appender.stop();
        }

        // The offer id and the amount, no payment data
        assertThat(loggedEvents(appender)).extracting(ILoggingEvent::getFormattedMessage)
                .singleElement()
                .asString()
                .contains("not a multiple of the amount step")
                .contains("offerId=euro-offer")
                .contains("quoteSideAmount=10150000");
    }

    @Test
    void aHalCashTakeWhoseEuroAmountIsAMultipleOfTenIsAccepted() {
        assertEconomicsAccepted(contractOfEuroOffer(FiatPaymentRail.HAL_CASH, 1020));
        assertEconomicsAccepted(contractOfEuroOffer(FiatPaymentRail.HAL_CASH, 1000));
    }

    @Test
    void aSepaTakeNeedsNoMultipleOfTen() {
        assertEconomicsAccepted(contractOfEuroOffer(FiatPaymentRail.SEPA, 1015));
    }

    // Rules 4 and 5 of payment-method-amount-step.md: the amounts which the take flow offers for HalCash are accepted
    // by the maker, also at the narrowed bounds, whose BTC side is derived at a price with a remainder in satoshis
    @Test
    void theNarrowedBoundsAndASnappedAmountOfTheTakeFlowPassTheMakerValidation() {
        boolean wasDevMode = DevMode.isDevMode();
        DevMode.setDevMode(true);
        try {
            Market btcEur = new Market("BTC", "EUR", "Bitcoin", "Euro");
            PaymentMethod<?> halCash = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.HAL_CASH);
            PriceQuote fixedPrice = PriceQuote.fromFiatPrice(49_123, "EUR");
            AccountOption accountOption = new AccountOption(halCash,
                    OfferOptionUtil.createdSaltedAccountId("halcash-account", "halcash-offer"),
                    Optional.empty(), List.of(), Optional.empty(), List.of(), new byte[20]);
            // 0.0003 to 0.0019 BTC is about 14.74 to 93.33 EUR
            MuSigOffer offer = new MuSigOffer("halcash-offer",
                    OFFER_MAKER_NETWORK_ID,
                    Direction.BUY,
                    btcEur,
                    new BaseSideRangeAmountSpec(30_000L, 190_000L),
                    new FixPriceSpec(fixedPrice),
                    List.of(halCash),
                    List.of(new bisq.offer.options.CollateralOption(0.25, 0.25), accountOption),
                    MuSigProtocol.VERSION);
            TakeOfferUseCase takeOfferUseCase = takeOfferUseCaseWithAnAccountFor(halCash, btcEur, fixedPrice);
            takeOfferUseCase.initialize(offer);

            TradeAmountRange limits = takeOfferUseCase.getAmountService().getTradeAmountLimits();
            assertThat(limits.getMin().getQuoteSideAmount()).isEqualTo(Fiat.fromFaceValue(20, "EUR"));
            assertThat(limits.getMax().getQuoteSideAmount()).isEqualTo(Fiat.fromFaceValue(90, "EUR"));
            takeOfferUseCase.setFixTradeAmountFromInputAmount(Fiat.fromFaceValue(37, "EUR"));
            TradeAmount snapped = takeOfferUseCase.getAmountService().getFixTradeAmount();
            assertThat(snapped.getQuoteSideAmount()).isEqualTo(Fiat.fromFaceValue(40, "EUR"));

            for (TradeAmount tradeAmount : List.of(limits.getMin(), limits.getMax(), snapped)) {
                assertEconomicsAccepted(createContract(offer,
                        tradeAmount.getBaseSideAmount().getValue(),
                        tradeAmount.getQuoteSideAmount().getValue(),
                        offer.getPriceSpec(),
                        Optional.of(mediatorProfile),
                        Optional.of(arbitratorProfile)));
            }
        } finally {
            DevMode.setDevMode(wasDevMode);
        }
    }

    // Rules 3 and 10 of payment-method-amount-step.md: the range is the narrowest one of the create flow at a price at
    // which 10 EUR are no whole satoshis, about 22.11 to 32.11 EUR, and it holds one multiple
    @Test
    void theMultipleOfTheNarrowestRangeOfTheCreateFlowPassesTheMakerValidation() {
        boolean wasDevMode = DevMode.isDevMode();
        DevMode.setDevMode(true);
        try {
            Market btcEur = new Market("BTC", "EUR", "Bitcoin", "Euro");
            PaymentMethod<?> halCash = FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.HAL_CASH);
            PriceQuote fixedPrice = PriceQuote.fromFiatPrice(49_123, "EUR");
            FixPriceSpec priceSpec = new FixPriceSpec(fixedPrice);
            assertThat(findStepViolation(btcEur, new BaseSideRangeAmountSpec(45_000L, 65_356L), priceSpec)).isPresent();
            BaseSideRangeAmountSpec amountSpec = new BaseSideRangeAmountSpec(45_000L, 65_357L);
            assertThat(findStepViolation(btcEur, amountSpec, priceSpec)).isEmpty();
            AccountOption accountOption = new AccountOption(halCash,
                    OfferOptionUtil.createdSaltedAccountId("halcash-account", "halcash-offer"),
                    Optional.empty(), List.of(), Optional.empty(), List.of(), new byte[20]);
            MuSigOffer offer = new MuSigOffer("halcash-offer",
                    OFFER_MAKER_NETWORK_ID,
                    Direction.BUY,
                    btcEur,
                    amountSpec,
                    priceSpec,
                    List.of(halCash),
                    List.of(new bisq.offer.options.CollateralOption(0.25, 0.25), accountOption),
                    MuSigProtocol.VERSION);
            TakeOfferUseCase takeOfferUseCase = takeOfferUseCaseWithAnAccountFor(halCash, btcEur, fixedPrice);
            takeOfferUseCase.initialize(offer);

            TradeAmount tradeAmount = takeOfferUseCase.getAmountService().getFixTradeAmount();
            assertThat(tradeAmount.getQuoteSideAmount()).isEqualTo(Fiat.fromFaceValue(30, "EUR"));
            assertEconomicsAccepted(createContract(offer,
                    tradeAmount.getBaseSideAmount().getValue(),
                    tradeAmount.getQuoteSideAmount().getValue(),
                    priceSpec,
                    Optional.of(mediatorProfile),
                    Optional.of(arbitratorProfile)));
        } finally {
            DevMode.setDevMode(wasDevMode);
        }
    }

    private static Optional<AmountStepViolation> findStepViolation(Market market,
                                                                   BaseSideRangeAmountSpec amountSpec,
                                                                   FixPriceSpec priceSpec) {
        return AmountStepViolation.find(market, amountSpec, priceSpec, Optional.empty(),
                List.of(FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.HAL_CASH)));
    }

    // The taker side of the round trip, with its own market prices: 100,000 USD and the fixed price of the offer
    private static TakeOfferUseCase takeOfferUseCaseWithAnAccountFor(PaymentMethod<?> paymentMethod,
                                                                     Market market,
                                                                     PriceQuote marketPriceQuote) {
        bisq.bonded_roles.market_price.MarketPriceService takerMarketPriceService =
                org.mockito.Mockito.mock(bisq.bonded_roles.market_price.MarketPriceService.class);
        stubTakerMarketPrice(takerMarketPriceService, bisq.common.market.MarketRepository.getUSDBitcoinMarket(),
                PriceQuote.fromFiatPrice(100_000, "USD"));
        stubTakerMarketPrice(takerMarketPriceService, market, marketPriceQuote);
        org.mockito.Mockito.when(takerMarketPriceService.getMarketPriceByCurrencyMap())
                .thenReturn(new bisq.common.observable.map.ObservableHashMap<>());
        bisq.account.accounts.Account<?, ?> account = org.mockito.Mockito.mock(bisq.account.accounts.Account.class);
        org.mockito.Mockito.doReturn(paymentMethod).when(account).getPaymentMethod();
        bisq.account.AccountService accountService = org.mockito.Mockito.mock(bisq.account.AccountService.class);
        org.mockito.Mockito.doReturn(List.of(account)).when(accountService).findAccountsForMarket(market);
        return new TakeOfferUseCase(takerMarketPriceService,
                org.mockito.Mockito.mock(bisq.identity.IdentityService.class),
                org.mockito.Mockito.mock(bisq.settings.SettingsService.class, org.mockito.Mockito.RETURNS_DEEP_STUBS),
                accountService);
    }

    private static void stubTakerMarketPrice(bisq.bonded_roles.market_price.MarketPriceService takerMarketPriceService,
                                             Market market,
                                             PriceQuote quote) {
        bisq.bonded_roles.market_price.MarketPrice marketPrice =
                org.mockito.Mockito.mock(bisq.bonded_roles.market_price.MarketPrice.class);
        org.mockito.Mockito.when(marketPrice.isValidDate()).thenReturn(true);
        org.mockito.Mockito.when(marketPrice.getPriceQuote()).thenReturn(quote);
        org.mockito.Mockito.when(takerMarketPriceService.findMarketPrice(market)).thenReturn(Optional.of(marketPrice));
        org.mockito.Mockito.when(takerMarketPriceService.findMarketPriceQuote(market)).thenReturn(Optional.of(quote));
    }

    // 0.01 to 0.05 BTC at a fixed price of 50,000 EUR; the BTC amount follows the EUR amount at that price
    private MuSigContract contractOfEuroOffer(FiatPaymentRail paymentRail, long euros) {
        Market btcEur = new Market("BTC", "EUR", "Bitcoin", "Euro");
        PaymentMethodSpec<?> spec = PaymentMethodSpecUtil.createPaymentMethodSpec(
                FiatPaymentMethod.fromPaymentRail(paymentRail), "EUR");
        MuSigOffer offer = new MuSigOffer("euro-offer",
                OFFER_MAKER_NETWORK_ID,
                Direction.BUY,
                btcEur,
                new bisq.offer.amount.spec.BaseSideRangeAmountSpec(1_000_000L, 5_000_000L),
                new FixPriceSpec(PriceQuote.fromFiatPrice(50_000, "EUR")),
                List.of(spec.getPaymentMethod()),
                List.of(new bisq.offer.options.CollateralOption(0.25, 0.25)),
                MuSigProtocol.VERSION);
        long quoteSideAmount = bisq.common.monetary.Fiat.fromFaceValue(euros, "EUR").getValue();
        long baseSideAmount = euros * 100_000_000L / 50_000;
        return createContract(offer, baseSideAmount, quoteSideAmount, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));
    }

    // INV-0008-07 for the rail: outside DEV the taker side of a BTC/fiat offer has fiat payment methods only.
    // MuSigOffer.fromProto refuses a quote side spec of another class on a BTC/fiat market, so no network offer can
    // carry one; the guard is the policy line behind it. A spy changes only the quote side spec getter of the same
    // real offer, and the logged policy rejection pins the refusal to the guard. Rule 1 of payment-methods.md reads the
    // fields, not the getter, so it passes the spy: DEV, which skips the guard, accepts it.
    @Test
    void betaAndGaRefuseANonFiatPaymentMethodOnTheTakerSideOfABtcFiatOffer() {
        PaymentMethodSpec<?> fiatSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ACH_TRANSFER), "USD");
        PaymentMethodSpec<?> stableCoinSpec = new StableCoinPaymentMethodSpec(
                StableCoinPaymentMethod.fromPaymentRail(StableCoinPaymentRail.USDT_ERC20));
        for (MuSigReleasePhase phase : List.of(MuSigReleasePhase.BETA, MuSigReleasePhase.GA)) {
            assertEconomicsAccepted(contractOfOfferWithQuoteSideSpec(fiatSpec), phase);

            assertThat(loggedRefusals(contractOfOfferWithQuoteSideSpec(stableCoinSpec), phase))
                    .singleElement()
                    .asString()
                    .contains("rejection=PAYMENT_METHOD_NOT_SUPPORTED");
        }
        assertEconomicsAccepted(contractOfOfferWithQuoteSideSpec(stableCoinSpec), MuSigReleasePhase.DEV);
    }

    // Every policy rejection fails with OFFER_NOT_AVAILABLE and the same exception text; only the warning which reject()
    // logs names the rule: "The offer is not allowed in this release. rejection=<Rejection>" (validateEconomics).
    // A change of that log text fails these tests.
    private List<String> loggedRefusals(MuSigContract contract, MuSigReleasePhase phase) {
        Logger validatorLogger = (Logger) LoggerFactory.getLogger(MuSigTakeOfferRequestValidator.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        validatorLogger.addAppender(appender);
        try {
            assertEconomicsRejected(contract, TradeProtocolFailure.OFFER_NOT_AVAILABLE, phase);
        } finally {
            validatorLogger.detachAppender(appender);
            appender.stop();
        }
        return loggedEvents(appender).stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private MuSigContract contractOfOfferWithQuoteSideSpec(PaymentMethodSpec<?> quoteSideSpec) {
        // 0.01 BTC at 50,000 USD is 500 USD, inside the BETA limit of ACH
        MuSigOffer offer = org.mockito.Mockito.spy(createOffer(new BaseSideFixedAmountSpec(1_000_000L)));
        org.mockito.Mockito.doReturn(List.of(quoteSideSpec)).when(offer).getQuoteSidePaymentMethodSpecs();
        return createContract(offer, 1_000_000L, 5_000_000L, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));
    }

    @Test
    void betaRefusesADepositOtherThanTwentyFivePercent() {
        assertEconomicsAccepted(contractWithDeposit(0.5), MuSigReleasePhase.GA);
        assertEconomicsRejected(contractWithDeposit(0.5), TradeProtocolFailure.OFFER_NOT_AVAILABLE, MuSigReleasePhase.BETA);
    }

    private void stubFreshBtcUsdPrice(PriceQuote price) {
        bisq.bonded_roles.market_price.MarketPrice freshPrice =
                org.mockito.Mockito.mock(bisq.bonded_roles.market_price.MarketPrice.class);
        org.mockito.Mockito.when(freshPrice.isValidDate()).thenReturn(true);
        org.mockito.Mockito.when(freshPrice.getPriceQuote()).thenReturn(price);
        org.mockito.Mockito.when(marketPriceService.findMarketPrice(org.mockito.ArgumentMatchers.any()))
                .thenReturn(Optional.of(freshPrice));
    }

    @Test
    void mediatorNotMatchingOwnSelectionIsRejected() {
        MuSigContract contract = fiatContract(2_000_000L, 10_000_000L);
        UserProfile myMediator = org.mockito.Mockito.mock(UserProfile.class);
        org.mockito.Mockito.when(myMediator.getNetworkId()).thenReturn(OTHER_NETWORK_ID);
        org.mockito.Mockito.when(myMediator.getUserName()).thenReturn("other");
        org.mockito.Mockito.when(mediationService.selectMediator(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(Optional.of(myMediator));

        assertEconomicsRejected(contract, TradeProtocolFailure.MEDIATORS_NOT_MATCHING);
    }

    @Test
    void mediatorWithForgedNicknameIsRejected() {
        bisq.security.pow.ProofOfWork proofOfWork = org.mockito.Mockito.mock(bisq.security.pow.ProofOfWork.class);
        org.mockito.Mockito.when(proofOfWork.getSolution()).thenReturn(new byte[72]);
        NetworkId agentNetworkId = createNetworkId("dispute-agent", 9988, null);
        org.mockito.Mockito.when(proofOfWork.getPayload()).thenReturn(agentNetworkId.getPubKeyHash());
        UserProfile genuine = new UserProfile(0, "agent", proofOfWork, 0, agentNetworkId, "", "", "");
        UserProfile forged = new UserProfile(0, "forged", proofOfWork, 0, agentNetworkId, "", "", "");
        org.mockito.Mockito.when(mediationService.selectMediator(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(Optional.of(genuine));
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L));
        MuSigContract contract = createContract(offer, 2_000_000L, 10_000_000L, offer.getPriceSpec(),
                Optional.of(forged), Optional.of(arbitratorProfile));

        assertEconomicsRejected(contract, TradeProtocolFailure.MEDIATORS_NOT_MATCHING);
    }

    @Test
    void mediatorWithForgedAvatarVersionIsRejected() {
        // Two profiles equal in every field UserProfile.equals covers but differing in
        // avatarVersion, which equals ignores; an unsupported value breaks avatar rendering, so
        // the maker's selection and the contract's copy must also agree on it. Real profiles are
        // used (a shared proof of work) so equals actually returns true and the check falls
        // through to the avatarVersion comparison.
        bisq.security.pow.ProofOfWork proofOfWork = org.mockito.Mockito.mock(bisq.security.pow.ProofOfWork.class);
        org.mockito.Mockito.when(proofOfWork.getSolution()).thenReturn(new byte[72]);
        NetworkId agentNetworkId = createNetworkId("dispute-agent", 9988, null);
        org.mockito.Mockito.when(proofOfWork.getPayload()).thenReturn(agentNetworkId.getPubKeyHash());
        UserProfile genuine = new UserProfile(0, "agent", proofOfWork, 0, agentNetworkId, "", "", "");
        UserProfile forged = new UserProfile(0, "agent", proofOfWork, Integer.MAX_VALUE, agentNetworkId, "", "", "");
        org.mockito.Mockito.when(mediationService.selectMediator(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(Optional.of(genuine));
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L));
        MuSigContract contract = createContract(offer, 2_000_000L, 10_000_000L, offer.getPriceSpec(),
                Optional.of(forged), Optional.of(arbitratorProfile));

        assertEconomicsRejected(contract, TradeProtocolFailure.MEDIATORS_NOT_MATCHING);
    }

    @Test
    void mediatorWithForgedApplicationVersionIsRejected() {
        // applicationVersion is excluded from UserProfile.equals but is hash-relevant for a
        // version-1 profile, so the maker's selection and the contract's copy must agree on it,
        // else a taker forges a different agent profile into the co-signed contract.
        bisq.security.pow.ProofOfWork proofOfWork = org.mockito.Mockito.mock(bisq.security.pow.ProofOfWork.class);
        org.mockito.Mockito.when(proofOfWork.getSolution()).thenReturn(new byte[72]);
        NetworkId agentNetworkId = createNetworkId("dispute-agent", 9988, null);
        org.mockito.Mockito.when(proofOfWork.getPayload()).thenReturn(agentNetworkId.getPubKeyHash());
        UserProfile genuine = new UserProfile(1, "agent", proofOfWork, 0, agentNetworkId, "", "", "2.1.4");
        UserProfile forged = new UserProfile(1, "agent", proofOfWork, 0, agentNetworkId, "", "", "9.9.9");
        org.mockito.Mockito.when(mediationService.selectMediator(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(Optional.of(genuine));
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L));
        MuSigContract contract = createContract(offer, 2_000_000L, 10_000_000L, offer.getPriceSpec(),
                Optional.of(forged), Optional.of(arbitratorProfile));

        assertEconomicsRejected(contract, TradeProtocolFailure.MEDIATORS_NOT_MATCHING);
    }

    @Test
    void fiatObligationExceedingTheRailCapIsRejected() {
        // The two-sided tolerance lets the USD quote sit up to 5% above the Bitcoin value, so the
        // rail cap must be valued on the actual fiat obligation, not the Bitcoin side. 0.1 BTC at
        // $50,000 is exactly the $5,000 ACH cap on the Bitcoin side, but a +5% quote is a $5,250
        // ACH obligation above the cap.
        assertEconomicsRejected(fiatContract(10_000_000L, 52_500_000L, new BaseSideFixedAmountSpec(10_000_000L)),
                TradeProtocolFailure.OFFER_NOT_AVAILABLE);
        // The consistent $5,000 quote is at the cap and accepted.
        assertEconomicsAccepted(fiatContract(10_000_000L, 50_000_000L, new BaseSideFixedAmountSpec(10_000_000L)));
    }

    @Test
    void arbitratorNotMatchingOwnSelectionIsRejected() {
        MuSigContract contract = fiatContract(2_000_000L, 10_000_000L);
        UserProfile myArbitrator = org.mockito.Mockito.mock(UserProfile.class);
        org.mockito.Mockito.when(myArbitrator.getNetworkId()).thenReturn(OTHER_NETWORK_ID);
        org.mockito.Mockito.when(myArbitrator.getUserName()).thenReturn("other");
        org.mockito.Mockito.when(arbitrationService.selectArbitrator(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any()))
                .thenReturn(Optional.of(myArbitrator));

        assertEconomicsRejected(contract, TradeProtocolFailure.MEDIATORS_NOT_MATCHING);
    }

    @Test
    void missingDisputeAgentsAreRejectedWithoutDevShortcuts() {
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L));
        MuSigContract contract = createContract(offer, 2_000_000L, 10_000_000L, offer.getPriceSpec(),
                Optional.empty(), Optional.empty());
        org.mockito.Mockito.when(mediationService.selectMediator(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(Optional.empty());
        org.mockito.Mockito.when(arbitrationService.selectArbitrator(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any()))
                .thenReturn(Optional.empty());

        // The selections agree with the contract, but a production trade without dispute
        // agents would leave mediation and arbitration without a recipient.
        assertEconomicsRejected(contract, TradeProtocolFailure.OFFER_NOT_AVAILABLE);
    }

    @Test
    void missingDisputeAgentsAreAcceptedWithDevShortcuts() {
        assertEconomicsAccepted(contractWithoutDisputeAgents(), MuSigReleasePhase.DEV, true);
    }

    // INV-0008-11 (maker part): dev mode with a mainnet or unknown daemon gives no dev shortcuts. The regtest case
    // passes with the same contract, so the refusals come from the dispute agent rule.
    @Test
    void devModeWithAMainnetDaemonRejectsAContractWithoutDisputeAgents() {
        MuSigContract contract = contractWithoutDisputeAgents();
        boolean wasDevMode = DevMode.isDevMode();
        DevMode.setDevMode(true);
        try {
            assertThatThrownBy(() -> MuSigTakeOfferRequestValidator.validateEconomics(marketPriceService,
                    settingsService, mediationService, arbitrationService, economicsMessage(contract),
                    daemon(BitcoinNetwork.MAINNET), contract.getTakeOfferDate()))
                    .isInstanceOf(TradeProtocolException.class)
                    .satisfies(e -> assertThat(((TradeProtocolException) e).getTradeProtocolFailure())
                            .isEqualTo(TradeProtocolFailure.OFFER_NOT_AVAILABLE));
            assertThatThrownBy(() -> MuSigTakeOfferRequestValidator.validateEconomics(marketPriceService,
                    settingsService, mediationService, arbitrationService, economicsMessage(contract),
                    Optional.empty(), contract.getTakeOfferDate()))
                    .isInstanceOf(TradeProtocolException.class)
                    .satisfies(e -> assertThat(((TradeProtocolException) e).getTradeProtocolFailure())
                            .isEqualTo(TradeProtocolFailure.OFFER_NOT_AVAILABLE));
            assertThatCode(() -> MuSigTakeOfferRequestValidator.validateEconomics(marketPriceService,
                    settingsService, mediationService, arbitrationService, economicsMessage(contract),
                    daemon(BitcoinNetwork.REGTEST), contract.getTakeOfferDate()))
                    .doesNotThrowAnyException();
        } finally {
            DevMode.setDevMode(wasDevMode);
        }
    }

    private MuSigContract contractWithoutDisputeAgents() {
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(2_000_000L));
        MuSigContract contract = createContract(offer, 2_000_000L, 10_000_000L, offer.getPriceSpec(),
                Optional.empty(), Optional.empty());
        org.mockito.Mockito.when(mediationService.selectMediator(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(Optional.empty());
        org.mockito.Mockito.when(arbitrationService.selectArbitrator(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any()))
                .thenReturn(Optional.empty());
        return contract;
    }

    private static Optional<MuSigDaemonInfo> daemon(BitcoinNetwork network) {
        return Optional.of(new MuSigDaemonInfo(network, java.util.Set.of(MuSigProtocol.VERSION), true));
    }

    private MuSigContract fiatContract(long baseSideAmount, long quoteSideAmount) {
        return fiatContract(baseSideAmount, quoteSideAmount, new BaseSideFixedAmountSpec(2_000_000L));
    }

    private MuSigContract fiatContract(long baseSideAmount, long quoteSideAmount, bisq.offer.amount.spec.AmountSpec amountSpec) {
        MuSigOffer offer = createOffer(amountSpec);
        return createContract(offer, baseSideAmount, quoteSideAmount, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));
    }

    private MuSigContract altcoinContract(Direction direction, long baseSideAmount, long quoteSideAmount) {
        Market market = new Market("XMR", "BTC", "Monero", "Bitcoin");
        PaymentMethodSpec<?> cryptoSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(
                bisq.account.payment_method.crypto.CryptoPaymentMethod.fromCustomName("XMR", "XMR"), "XMR");
        MuSigOffer offer = new MuSigOffer("test-id",
                OFFER_MAKER_NETWORK_ID,
                direction,
                market,
                new BaseSideFixedAmountSpec(baseSideAmount),
                new FixPriceSpec(PriceQuote.fromPrice(0.005, "XMR", "BTC")),
                List.of(cryptoSpec.getPaymentMethod()),
                List.of(new bisq.offer.options.CollateralOption(0.25, 0.25)),
                "1.0.0");
        return createContract(offer, baseSideAmount, quoteSideAmount, offer.getPriceSpec(),
                Optional.of(mediatorProfile), Optional.of(arbitratorProfile));
    }

    private MuSigContract createContract(MuSigOffer offer,
                                         long baseSideAmount,
                                         long quoteSideAmount,
                                         bisq.offer.price.spec.PriceSpec priceSpec,
                                         Optional<UserProfile> mediator,
                                         Optional<UserProfile> arbitrator) {
        PaymentMethodSpec<?> paymentMethodSpec = offer.getMarket().isBaseCurrencyBitcoin()
                ? offer.getQuoteSidePaymentMethodSpecs().get(0)
                : offer.getBaseSidePaymentMethodSpecs().get(0);
        return new MuSigContract(offer.getDate(),
                offer,
                TAKER_NETWORK_ID,
                baseSideAmount,
                quoteSideAmount,
                paymentMethodSpec,
                new byte[20],
                mediator,
                arbitrator,
                priceSpec,
                0,
                1,
                new byte[32]);
    }

    // The fixtures use the DEV limits (GA cap, every market); phase-specific tests pass the phase.
    private void assertEconomicsAccepted(MuSigContract contract) {
        assertEconomicsAccepted(contract, MuSigReleasePhase.DEV);
    }

    private void assertEconomicsAccepted(MuSigContract contract, MuSigReleasePhase phase) {
        assertEconomicsAccepted(contract, phase, false);
    }

    private void assertEconomicsAccepted(MuSigContract contract, MuSigReleasePhase phase, boolean devShortcutsAllowed) {
        assertThatCode(() -> MuSigTakeOfferRequestValidator.validateEconomics(marketPriceService,
                settingsService, mediationService, arbitrationService, economicsMessage(contract), phase,
                devShortcutsAllowed, contract.getTakeOfferDate()))
                .doesNotThrowAnyException();
    }

    private void assertEconomicsRejected(MuSigContract contract, TradeProtocolFailure expectedFailure) {
        assertEconomicsRejected(contract, expectedFailure, MuSigReleasePhase.DEV);
    }

    private void assertEconomicsRejected(MuSigContract contract,
                                         TradeProtocolFailure expectedFailure,
                                         MuSigReleasePhase phase) {
        assertEconomicsRejected(contract, expectedFailure, phase, false);
    }

    private void assertEconomicsRejected(MuSigContract contract,
                                         TradeProtocolFailure expectedFailure,
                                         MuSigReleasePhase phase,
                                         boolean devShortcutsAllowed) {
        assertThatThrownBy(() -> MuSigTakeOfferRequestValidator.validateEconomics(marketPriceService,
                settingsService, mediationService, arbitrationService, economicsMessage(contract), phase,
                devShortcutsAllowed, contract.getTakeOfferDate()))
                .isInstanceOf(TradeProtocolException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(
                                ((TradeProtocolException) e).getTradeProtocolFailure())
                        .isEqualTo(expectedFailure));
    }

    private SetupTradeMessage_A economicsMessage(MuSigContract contract) throws UnresolvableProtobufException {
        try {
            // The economics checks never read the signature; a donor signature from the plain
            // fixture contract avoids serializing the mocked dispute-agent profiles.
            return createMessage(contract, TAKER_NETWORK_ID, sign(createContract(), TAKER_KEY_PAIR));
        } catch (GeneralSecurityException e) {
            throw new RuntimeException(e);
        }
    }

    // fee-rate-agreement.md rules 3 and 4 before any trade exists. 0.02 BTC with 500,000 sat deposits: BP + SP is
    // 3,000,000 sat, so the Warning and Claim Tx fees fit the presigned fee budget up to 116,278 sat/kwu
    @Test
    void feeRateRangesWhoseFeesFitAtTheirBottomPass() throws UnresolvableProtobufException {
        SetupTradeMessage_A message = economicsMessage(fiatContract(2_000_000L, 10_000_000L));

        assertThatCode(() -> MuSigTakeOfferRequestValidator.validateFeeRateRanges(message)).doesNotThrowAnyException();
        assertThatCode(() -> MuSigTakeOfferRequestValidator.validateFeeRateRanges(withRanges(message,
                Optional.of(new MuSigFeeRateNegotiation.Range(116_278, 200_000)),
                Optional.of(new MuSigFeeRateNegotiation.Range(116_278, 200_000)))))
                .doesNotThrowAnyException();
    }

    @Test
    void missingOrMalformedFeeRateRangesAreRejected() throws UnresolvableProtobufException {
        SetupTradeMessage_A message = economicsMessage(fiatContract(2_000_000L, 10_000_000L));
        Optional<MuSigFeeRateNegotiation.Range> valid = Optional.of(new MuSigFeeRateNegotiation.Range(1_000, 2_000));

        assertFeeRateNotAgreed(withRanges(message, Optional.empty(), valid));
        assertFeeRateNotAgreed(withRanges(message, valid, Optional.empty()));
        assertFeeRateNotAgreed(withRanges(message, Optional.of(new MuSigFeeRateNegotiation.Range(2_000, 1_000)), valid));
        assertFeeRateNotAgreed(withRanges(message, valid, Optional.of(new MuSigFeeRateNegotiation.Range(249, 2_000))));
        assertFeeRateNotAgreed(withRanges(message, valid, Optional.of(new MuSigFeeRateNegotiation.Range(1_000, 250_001))));
    }

    // The fees grow with the rate: a prepared range at whose bottom they do not fit has no rate which can agree
    @Test
    void aPreparedRangeWhoseFeesFitNoRateIsRejected() throws UnresolvableProtobufException {
        SetupTradeMessage_A message = economicsMessage(fiatContract(2_000_000L, 10_000_000L));

        assertFeeRateNotAgreed(withRanges(message,
                Optional.of(new MuSigFeeRateNegotiation.Range(1_000, 2_000)),
                Optional.of(new MuSigFeeRateNegotiation.Range(116_279, 200_000))));
    }

    // BT-55: the maker's spendable balance must cover its commitment and the Redirect reserve at the lowest prepared
    // rate of the taker's range, for the receiver bound of the trade's snapshot
    @Test
    void aMakerWhoseWalletCannotFundTheSetupRejectsTheRequestAsNotAvailable() throws UnresolvableProtobufException {
        SetupTradeMessage_A message = withRanges(economicsMessage(fiatContract(2_000_000L, 10_000_000L)),
                Optional.of(new MuSigFeeRateNegotiation.Range(1_000, 2_000)),
                Optional.of(new MuSigFeeRateNegotiation.Range(5_000, 20_000)));
        BurningmanSnapshot snapshot = MuSigTestTrades.SNAPSHOT;
        int bound = DelayedPayoutTxReceiverService.redirectReceiverBound(snapshot.getReceivers());
        MuSigContract contract = message.getContract();
        long commitment = MuSigTakerFunding.committedSats(contract.getOffer(), contract.getCheckedBtcSideAmount(), true);
        // The reserve at the bottom of the range, 4 x 5,000 sat/kwu, not at the floor or the top
        long required = commitment + MuSigRedirectReserve.amount(5_000, bound);
        assertThat(MuSigRedirectReserve.amount(5_000, bound)).isGreaterThan(MuSigRedirectReserve.minimumAmount(bound));

        MuSigOffer myOffer = contract.getOffer();
        assertThatCode(() -> MuSigTakeOfferRequestValidator.validateMakerFunds(myOffer, message, snapshot,
                Optional.of(required))).doesNotThrowAnyException();
        assertThatThrownBy(() -> MuSigTakeOfferRequestValidator.validateMakerFunds(myOffer, message, snapshot,
                Optional.of(required - 1)))
                .isInstanceOfSatisfying(TradeProtocolException.class, e -> assertThat(e.getTradeProtocolFailure())
                        .isEqualTo(TradeProtocolFailure.OFFER_NOT_AVAILABLE));
        // The commitment alone is not enough
        assertThatThrownBy(() -> MuSigTakeOfferRequestValidator.validateMakerFunds(myOffer, message, snapshot,
                Optional.of(commitment))).isInstanceOf(TradeProtocolException.class);
        // Without a reported balance musigd decides
        assertThatCode(() -> MuSigTakeOfferRequestValidator.validateMakerFunds(myOffer, message, snapshot,
                Optional.empty())).doesNotThrowAnyException();
    }

    private static void assertFeeRateNotAgreed(SetupTradeMessage_A message) {
        assertThatThrownBy(() -> MuSigTakeOfferRequestValidator.validateFeeRateRanges(message))
                .isInstanceOfSatisfying(TradeProtocolException.class, e -> assertThat(e.getTradeProtocolFailure())
                        .isEqualTo(TradeProtocolFailure.FEE_RATE_NOT_AGREED));
    }

    private static SetupTradeMessage_A withRanges(SetupTradeMessage_A message,
                                                  Optional<MuSigFeeRateNegotiation.Range> deposit,
                                                  Optional<MuSigFeeRateNegotiation.Range> prepared) {
        return new SetupTradeMessage_A(message.getId(),
                message.getTradeId(),
                message.getProtocolVersion(),
                message.getSender(),
                message.getReceiver(),
                message.getContract(),
                message.getContractSignatureData(),
                message.getPubKeyShares(),
                deposit,
                prepared);
    }

    private void assertOfferRejected(MyMuSigOffersService myOffers, SetupTradeMessage_A message) {
        assertThatThrownBy(() -> MuSigTakeOfferRequestValidator.validateOffer(myOffers, message))
                .isInstanceOf(TradeProtocolException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(
                                ((TradeProtocolException) e).getTradeProtocolFailure())
                        .isEqualTo(TradeProtocolFailure.OFFER_NOT_AVAILABLE));
    }

    private void assertRejected(SetupTradeMessage_A message) {
        assertThatThrownBy(() -> MuSigTakeOfferRequestValidator.validateIdentity(contractService, message))
                .isInstanceOf(TradeProtocolException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(
                                ((TradeProtocolException) e).getTradeProtocolFailure())
                        .isEqualTo(TradeProtocolFailure.OFFER_NOT_AVAILABLE));
    }

    private ContractSignatureData sign(MuSigContract contract, KeyPair keyPair) throws GeneralSecurityException {
        return contractService.signContract(contract, keyPair);
    }

    private static SetupTradeMessage_A createMessage(MuSigContract contract,
                                                     NetworkId sender,
                                                     ContractSignatureData contractSignatureData)
            throws UnresolvableProtobufException {
        return createMessage(contract, sender, OFFER_MAKER_NETWORK_ID, contractSignatureData,
                TradeId.create(contract.getOffer().getId(),
                        contract.getTaker().getNetworkId().getId(),
                        contract.getTakeOfferDate()));
    }

    private static SetupTradeMessage_A createMessage(MuSigContract contract,
                                                     NetworkId sender,
                                                     NetworkId receiver,
                                                     ContractSignatureData contractSignatureData,
                                                     String tradeId) throws UnresolvableProtobufException {
        return createMessage(contract, sender, receiver, contractSignatureData, tradeId, MuSigProtocol.VERSION);
    }

    private static SetupTradeMessage_A createMessage(MuSigContract contract,
                                                     NetworkId sender,
                                                     NetworkId receiver,
                                                     ContractSignatureData contractSignatureData,
                                                     String tradeId,
                                                     String protocolVersion) throws UnresolvableProtobufException {
        return new SetupTradeMessage_A("message-id",
                tradeId,
                protocolVersion,
                sender,
                receiver,
                contract,
                contractSignatureData,
                PubKeyShares.fromProto(bisq.trade.protobuf.PubKeyShares.newBuilder()
                        .setBuyerOutputPubKeyShare(com.google.protobuf.ByteString.copyFrom(compressedKey()))
                        .setSellerOutputPubKeyShare(com.google.protobuf.ByteString.copyFrom(compressedKey()))
                        .setMultisigScriptKey(com.google.protobuf.ByteString.copyFrom(MuSigTestKeys.xOnlyKey()))
                        .build()),
                Optional.of(new MuSigFeeRateNegotiation.Range(250, 450)),
                Optional.of(new MuSigFeeRateNegotiation.Range(250, 375)));
    }

    private static byte[] compressedKey() {
        return MuSigTestKeys.point();
    }

    private static MuSigContract createContract() {
        Market market = new Market("BTC", "USD", "Bitcoin", "US Dollar");
        PaymentMethodSpec<?> nonBtcPaymentMethodSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(
                FiatPaymentMethod.fromPaymentRail(FiatPaymentRail.ACH_TRANSFER),
                "USD");
        MuSigOffer offer = createOffer(new BaseSideFixedAmountSpec(111L));
        return new MuSigContract(offer.getDate(),
                offer,
                TAKER_NETWORK_ID,
                111L,
                222L,
                nonBtcPaymentMethodSpec,
                new byte[20],
                Optional.empty(),
                Optional.empty(),
                offer.getPriceSpec(),
                0,
                1,
                new byte[32]);
    }

    private static MuSigContract contractOfVersion(String version) throws UnresolvableProtobufException {
        bisq.contract.protobuf.Contract proto = createContract().toProto(false);
        return MuSigContract.fromProto(proto.toBuilder()
                .setOffer(proto.getOffer().toBuilder().setTradeProtocolVersion(version))
                .setTwoPartyContract(proto.getTwoPartyContract().toBuilder()
                        .setMuSigContract(proto.getTwoPartyContract().getMuSigContract().toBuilder()
                                .setTradeProtocolVersion(version)))
                .build());
    }

    private static MuSigOffer createOffer(bisq.offer.amount.spec.AmountSpec amountSpec) {
        return createOffer(amountSpec, PriceQuote.fromFiatPrice(50_000, "USD"));
    }

    private static MuSigOffer createOffer(bisq.offer.amount.spec.AmountSpec amountSpec, PriceQuote price) {
        return createOffer(amountSpec, price, FiatPaymentRail.ACH_TRANSFER);
    }

    private static MuSigOffer createOffer(bisq.offer.amount.spec.AmountSpec amountSpec,
                                          PriceQuote price,
                                          FiatPaymentRail paymentRail) {
        Market market = new Market("BTC", "USD", "Bitcoin", "US Dollar");
        PaymentMethodSpec<?> nonBtcPaymentMethodSpec = PaymentMethodSpecUtil.createPaymentMethodSpec(
                FiatPaymentMethod.fromPaymentRail(paymentRail),
                "USD");
        return new MuSigOffer("test-id",
                OFFER_MAKER_NETWORK_ID,
                Direction.BUY,
                market,
                amountSpec,
                new FixPriceSpec(price),
                List.of(nonBtcPaymentMethodSpec.getPaymentMethod()),
                List.of(new bisq.offer.options.CollateralOption(0.25, 0.25)),
                MuSigProtocol.VERSION);
    }

    private static NetworkId createNetworkId(String keyIdSuffix, int port, KeyPair keyPair) {
        AddressByTransportTypeMap addresses = new AddressByTransportTypeMap(Map.of(
                TransportType.CLEAR, new ClearnetAddress("127.0.0.1", port)));
        KeyPair pair = keyPair != null ? keyPair : KeyGeneration.generateDefaultEcKeyPair();
        PubKey pubKey = new PubKey(pair.getPublic(), "test-key-" + keyIdSuffix);
        return new NetworkId(addresses, pubKey);
    }
}
