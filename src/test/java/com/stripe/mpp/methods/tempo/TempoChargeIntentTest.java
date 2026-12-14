package com.stripe.mpp.methods.tempo;

import com.stripe.mpp.ChallengeEcho;
import com.stripe.mpp.Credential;
import com.stripe.mpp.Receipt;
import com.stripe.mpp.error.VerificationFailedException;
import com.stripe.mpp.store.MemoryStore;
import com.stripe.mpp.store.Store;
import org.bouncycastle.util.encoders.Hex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.web3j.crypto.Hash;
import org.web3j.rlp.RlpEncoder;
import org.web3j.rlp.RlpList;
import org.web3j.rlp.RlpString;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TempoChargeIntentTest {

    static final String RPC_URL = "https://rpc.example.com";

    static final String TOKEN_CONTRACT = TempoDefaults.TESTNET_PATH_USD;
    static final String SENDER    = "0x1234567890123456789012345678901234567890";
    static final String RECIPIENT = "0xabcdef1234567890abcdef1234567890abcdef12";
    static final long   AMOUNT_ATOMIC = 1_000_000L;
    static final int     CHAIN_ID = TempoDefaults.TESTNET_CHAIN_ID;
    static final String RAW_TX = "0xdeadbeef";
    static final String HASH_DEADBEEF = "0x" + "1".repeat(64);
    static final String HASH_BAD = "0x" + "2".repeat(64);
    static final String HASH_TX = "0x" + "3".repeat(64);
    static final String HASH_PUSH = "0x" + "4".repeat(64);
    static final String HASH_UNRELATED = "0x" + "5".repeat(64);
    static final String HASH_SHARED = "0x" + "6".repeat(64);
    static final String HASH_STOLEN = "0x" + "7".repeat(64);

    static final Map<String, Object> REQUEST = Map.of(
        "amount", String.valueOf(AMOUNT_ATOMIC),
        "currency", TOKEN_CONTRACT,
        "recipient", RECIPIENT
    );

    static final Map<String, Object> REQUEST_WITH_CHAIN = Map.of(
        "amount", String.valueOf(AMOUNT_ATOMIC),
        "currency", TOKEN_CONTRACT,
        "recipient", RECIPIENT,
        "methodDetails", Map.of("chainId", CHAIN_ID)
    );

    static final ChallengeEcho ECHO = new ChallengeEcho(
        "chal-id", "api.example.com", "tempo", "charge", "e30", "2099-01-01T00:00:00Z", null, null
    );

    static final String BOUND_MEMO = Attribution.encode(ECHO.realm(), ECHO.id());

    static Credential txCredential(String rawTx) {
        return txCredential(rawTx, null);
    }

    static Credential txCredential(String rawTx, String source) {
        return new Credential(ECHO, Map.of("type", "transaction", "signature", rawTx), source);
    }

    static Credential hashCredential(String txHash) {
        return hashCredential(txHash, null);
    }

    static Credential hashCredential(String txHash, String source) {
        return new Credential(ECHO, Map.of("type", "hash", "hash", txHash), source);
    }

    static String didPkh(int chainId, String address) {
        return "did:pkh:eip155:" + chainId + ":" + address;
    }

    /** Bound TransferWithMemo log matching REQUEST and ECHO. */
    static Map<String, Object> successReceipt() {
        return receiptWithMemoLog(TOKEN_CONTRACT, SENDER, RECIPIENT, AMOUNT_ATOMIC, BOUND_MEMO);
    }

    static Map<String, Object> receiptWithLog(String contract, String from, String to, long amount) {
        return receiptWithTopics(
            contract, from, to, amount,
            List.of(TempoChargeIntent.TRANSFER_TOPIC, topic(from), topic(to)),
            from
        );
    }

    static Map<String, Object> receiptWithMemoLog(
        String contract, String from, String to, long amount, String memo
    ) {
        return receiptWithTopics(
            contract, from, to, amount,
            List.of(TempoChargeIntent.TRANSFER_WITH_MEMO_TOPIC, topic(from), topic(to), memo),
            from
        );
    }

    static Map<String, Object> receiptWithTopics(
        String contract, String from, String to, long amount, List<String> topics, String receiptFrom
    ) {
        String amountData = "0x" + String.format("%064x", amount);
        return Map.of(
            "status", "0x1",
            "from", receiptFrom,
            "logs", List.of(Map.of(
                "address", contract,
                "topics", topics,
                "data", amountData
            ))
        );
    }

    static String topic(String address) {
        return "0x000000000000000000000000" + address.substring(2);
    }

    static class StubRpc extends TempoRpc {
        private final String txHashOnSend;
        private final Map<String, Object> receipt;
        private final int nullReceiptsBeforeResult;
        private int receiptCalls = 0;
        private int sendCalls = 0;

        StubRpc(String txHashOnSend, Map<String, Object> receipt, int nullReceiptsBeforeResult) {
            this.txHashOnSend = txHashOnSend;
            this.receipt = receipt;
            this.nullReceiptsBeforeResult = nullReceiptsBeforeResult;
        }

        @Override String sendRawTransaction(String rpcUrl, String rawTx) {
            sendCalls++;
            return txHashOnSend;
        }

        @Override Map<String, Object> getTransactionReceipt(String rpcUrl, String txHash) {
            if (receiptCalls++ < nullReceiptsBeforeResult || receipt == null) return null;
            return withHash(receipt, txHash);
        }
    }

    static TempoChargeIntent intent(TempoRpc rpc) {
        return new TempoChargeIntent(RPC_URL, 5, 0, rpc);
    }

    static TempoChargeIntent intent(TempoRpc rpc, Store store) {
        return new TempoChargeIntent(RPC_URL, 5, 0, rpc, store);
    }

    static Map<String, Object> withHash(Map<String, Object> receipt, String hash) {
        Map<String, Object> result = new HashMap<>(receipt);
        result.put("transactionHash", hash);
        return result;
    }

    // Use a serialized envelope with nested calls and a 65-byte sender signature.
    static String tempoEnvelope(int recoveryId) {
        byte[] signature = new byte[65];
        signature[64] = (byte) recoveryId;
        return "0x76" + Hex.toHexString(RlpEncoder.encode(new RlpList(
            RlpString.create(CHAIN_ID), RlpString.create(1), RlpString.create(1), RlpString.create(100_000),
            new RlpList(new RlpList(RlpString.create(RECIPIENT), RlpString.create(0), RlpString.create("memo"))),
            new RlpList(), RlpString.create(0), RlpString.create(0), RlpString.create(""),
            RlpString.create(""), RlpString.create(""), RlpString.create(""), new RlpList(),
            RlpString.create(signature)
        )));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void recoversConfirmedTransactionByCanonicalHashWithoutRebroadcasting(int parity) {
        String rawTx = tempoEnvelope(parity);
        String canonicalTx = tempoEnvelope(parity + 27);
        String expectedHash = Hash.sha3(canonicalTx);
        assertThat(expectedHash).isNotEqualTo(Hash.sha3(rawTx));
        List<String> submissions = new ArrayList<>();
        List<String> lookups = new ArrayList<>();
        Store store = new MemoryStore();
        TempoRpc rpc = new TempoRpc() {
            @Override String sendRawTransaction(String url, String tx) {
                submissions.add(tx);
                throw new VerificationFailedException("broadcast reply unavailable");
            }

            @Override Map<String, Object> getTransactionReceipt(String url, String hash) {
                lookups.add(hash);
                assertThat(hash).isEqualTo(expectedHash);
                return withHash(successReceipt(), expectedHash);
            }
        };

        assertThat(intent(rpc, store).verify(txCredential(rawTx), REQUEST).reference()).isEqualTo(expectedHash);
        assertThatThrownBy(() -> intent(rpc, store).verify(txCredential(canonicalTx), REQUEST))
            .isInstanceOf(VerificationFailedException.class).hasMessageContaining("already used");
        assertThatThrownBy(() -> intent(rpc, store).verify(hashCredential(expectedHash), REQUEST))
            .isInstanceOf(VerificationFailedException.class).hasMessageContaining("already used");
        assertThat(submissions).containsExactly(rawTx);
        assertThat(lookups).containsOnly(expectedHash);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void keepsOriginalBroadcastErrorAndChecksOnlyReceiptOnRetry(boolean lookupFails) {
        String expectedHash = Hash.sha3(RAW_TX);
        VerificationFailedException broadcastError = new VerificationFailedException("broadcast reply unavailable");
        VerificationFailedException lookupError = new VerificationFailedException("receipt lookup unavailable");
        List<String> submissions = new ArrayList<>();
        List<String> lookups = new ArrayList<>();
        Store store = new MemoryStore();
        TempoRpc rpc = new TempoRpc() {
            @Override String sendRawTransaction(String url, String tx) {
                submissions.add(tx);
                throw broadcastError;
            }

            @Override Map<String, Object> getTransactionReceipt(String url, String hash) {
                lookups.add(hash);
                assertThat(hash).isEqualTo(expectedHash);
                if (lookups.size() == 1) {
                    if (lookupFails) throw lookupError;
                    return null;
                }
                return withHash(successReceipt(), expectedHash);
            }
        };

        TempoChargeIntent first = new TempoChargeIntent(RPC_URL, 1, 0, rpc, store);
        assertThatThrownBy(() -> first.verify(txCredential(RAW_TX), REQUEST)).isSameAs(broadcastError);
        if (lookupFails) assertThat(broadcastError.getSuppressed()).containsExactly(lookupError);

        assertThat(intent(rpc, store).verify(txCredential(RAW_TX), REQUEST).reference()).isEqualTo(expectedHash);
        assertThat(submissions).containsExactly(RAW_TX);
        assertThat(lookups).containsExactly(expectedHash, expectedHash);
    }

    @ParameterizedTest
    @CsvSource({
        "missing-hash, receipt hash",
        "wrong-hash, receipt hash",
        "reverted, transaction reverted",
        "wrong-transfer, Transfer",
        "wrong-memo, memo is not bound"
    })
    void recoveryRequiresMatchingSuccessfulChallengeBoundReceipt(String outcome, String message) {
        String expectedHash = Hash.sha3(RAW_TX);
        Map<String, Object> receipt = withHash(successReceipt(), expectedHash);
        switch (outcome) {
            case "missing-hash": receipt.remove("transactionHash"); break;
            case "wrong-hash": receipt.put("transactionHash", HASH_BAD); break;
            case "reverted": receipt.put("status", "0x0"); break;
            case "wrong-transfer": receipt.put("logs", List.of()); break;
            case "wrong-memo":
                receipt.put("logs", receiptWithMemoLog(TOKEN_CONTRACT, SENDER, RECIPIENT, AMOUNT_ATOMIC,
                    Attribution.encode(ECHO.realm(), "another-challenge")).get("logs"));
                break;
            default: throw new AssertionError(outcome);
        }

        Store store = new MemoryStore();
        TempoRpc rpc = new TempoRpc() {
            @Override String sendRawTransaction(String url, String tx) {
                throw new VerificationFailedException("broadcast reply unavailable");
            }

            @Override Map<String, Object> getTransactionReceipt(String url, String hash) {
                assertThat(hash).isEqualTo(expectedHash);
                return receipt;
            }
        };
        assertThatThrownBy(() -> intent(rpc, store).verify(txCredential(RAW_TX), REQUEST))
            .isInstanceOf(VerificationFailedException.class).hasMessageContaining(message);

        // Rejected receipts don't consume the claim used for a verified payment.
        assertThat(intent(new StubRpc(null, successReceipt(), 0), store)
            .verify(hashCredential(expectedHash), REQUEST).reference()).isEqualTo(expectedHash);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0x", "0x123", "0xwat", "deadbeef"})
    void malformedSignedTransactionIsRejectedBeforeBroadcast(String rawTx) {
        StubRpc rpc = new StubRpc(HASH_DEADBEEF, successReceipt(), 0);
        assertThatThrownBy(() -> intent(rpc).verify(txCredential(rawTx), REQUEST))
            .isInstanceOf(VerificationFailedException.class).hasMessageContaining("invalid signed transaction");
        assertThat(rpc.sendCalls).isZero();
        assertThat(rpc.receiptCalls).isZero();
    }

    @Test
    void pullPaymentBroadcastsAndReturnsReceipt() {
        StubRpc rpc = new StubRpc(HASH_DEADBEEF, successReceipt(), 0);
        Receipt receipt = intent(rpc).verify(txCredential(RAW_TX), REQUEST);

        assertThat(receipt.status()).isEqualTo("success");
        assertThat(receipt.reference()).isEqualTo(HASH_DEADBEEF);
        assertThat(receipt.method()).isEqualTo("tempo");
    }

    @ParameterizedTest
    @ValueSource(strings = {SENDER, RECIPIENT})
    void transactionAcceptsSourceMatchingTransferSender(String receiptSender) {
        Map<String, Object> receipt = new HashMap<>(successReceipt());
        receipt.put("from", receiptSender);

        Receipt result = intent(new StubRpc(HASH_DEADBEEF, receipt, 0))
            .verify(txCredential(RAW_TX, didPkh(CHAIN_ID, SENDER)), REQUEST_WITH_CHAIN);

        assertThat(result.reference()).isEqualTo(HASH_DEADBEEF);
    }

    @Test
    void transactionRejectsSourceDifferingFromTransferSender() {
        assertThatThrownBy(() -> intent(new StubRpc(HASH_DEADBEEF, successReceipt(), 0))
            .verify(txCredential(RAW_TX, didPkh(CHAIN_ID, RECIPIENT)), REQUEST_WITH_CHAIN))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("Transfer");
    }

    @Test
    void transactionRejectsInvalidSourceBeforeBroadcast() {
        StubRpc rpc = new StubRpc(HASH_DEADBEEF, successReceipt(), 0) {
            @Override String sendRawTransaction(String rpcUrl, String rawTx) {
                throw new AssertionError("invalid source must not be broadcast");
            }
        };
        for (String source : List.of("not-a-did", didPkh(1, SENDER))) {
            assertThatThrownBy(() -> intent(rpc)
                .verify(txCredential(RAW_TX, source), REQUEST_WITH_CHAIN))
                .isInstanceOf(VerificationFailedException.class);
        }
    }

    @Test
    void pullPaymentWaitsForReceiptToMine() {
        StubRpc rpc = new StubRpc(HASH_DEADBEEF, successReceipt(), 2);
        Receipt receipt = intent(rpc).verify(txCredential(RAW_TX), REQUEST);

        assertThat(receipt.reference()).isEqualTo(HASH_DEADBEEF);
    }

    @Test
    void pullRejectsMalformedHashReturnedByRpc() {
        StubRpc rpc = new StubRpc("0x1234", successReceipt(), 0);

        assertThatThrownBy(() -> intent(rpc).verify(txCredential(RAW_TX), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("invalid transaction hash");
        assertThat(rpc.receiptCalls).isZero();
    }

    @Test
    void revertedTransactionThrows() {
        StubRpc rpc = new StubRpc(HASH_BAD, Map.of("status", "0x0"), 0);

        assertThatThrownBy(() -> intent(rpc).verify(txCredential(RAW_TX), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("reverted");
    }

    @Test
    void receiptTimeoutThrows() {
        StubRpc rpc = new StubRpc(HASH_TX, null, Integer.MAX_VALUE);

        assertThatThrownBy(() -> intent(rpc).verify(txCredential(RAW_TX), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("timeout");
    }

    @Test
    void pushPaymentVerifiesExistingHash() {
        StubRpc rpc = new StubRpc(null, successReceipt(), 0);
        Receipt receipt = intent(rpc).verify(hashCredential(HASH_PUSH), REQUEST);

        assertThat(receipt.reference()).isEqualTo(HASH_PUSH);
    }

    @Test
    void replayedHashIsRejectedAcrossIntentsSharingAStore() {
        Store store = new MemoryStore();

        Receipt first = intent(new StubRpc(null, successReceipt(), 0), store)
            .verify(hashCredential(HASH_PUSH), REQUEST);
        assertThat(first.reference()).isEqualTo(HASH_PUSH);

        assertThatThrownBy(() -> intent(new StubRpc(null, successReceipt(), 0), store)
            .verify(hashCredential(HASH_PUSH), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("already used");
    }

    @Test
    void hashAliasesCannotClaimTheSamePaymentTwice() {
        Store store = new MemoryStore();
        String upper = "0x" + "A".repeat(64);
        String lower = "0x" + "a".repeat(64);

        Receipt first = intent(new StubRpc(null, successReceipt(), 0), store)
            .verify(hashCredential(upper), REQUEST);
        assertThat(first.reference()).isEqualTo(lower);

        assertThatThrownBy(() -> intent(new StubRpc(null, successReceipt(), 0), store)
            .verify(hashCredential(lower), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("already used");

        // The RPC could resolve this alias to the same receipt. Reject it before asking the node.
        StubRpc noLookup = new StubRpc(null, successReceipt(), 0) {
            @Override Map<String, Object> getTransactionReceipt(String rpcUrl, String txHash) {
                throw new AssertionError("unprefixed hash must not reach the RPC");
            }
        };
        assertThatThrownBy(() -> intent(noLookup, store)
            .verify(hashCredential(lower.substring(2)), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("invalid transaction hash");
    }

    @Test
    void malformedHashCannotReachRpcOrConsumeClaim() {
        Store store = new MemoryStore();
        StubRpc noLookup = new StubRpc(null, successReceipt(), 0) {
            @Override Map<String, Object> getTransactionReceipt(String rpcUrl, String txHash) {
                throw new AssertionError("malformed hash must not reach the RPC");
            }
        };

        for (String malformed : List.of("0x1234", "0x" + "g".repeat(64), HASH_PUSH.substring(2))) {
            assertThatThrownBy(() -> intent(noLookup, store)
                .verify(hashCredential(malformed), REQUEST))
                .isInstanceOf(VerificationFailedException.class)
                .hasMessageContaining("invalid transaction hash");
        }
        assertThat(intent(new StubRpc(null, successReceipt(), 0), store)
            .verify(hashCredential(HASH_PUSH), REQUEST).reference()).isEqualTo(HASH_PUSH);
    }

    @Test
    void nonMatchingHashDoesNotConsumeReplayClaim() {
        Store store = new MemoryStore();
        Map<String, Object> nonMatchingReceipt = Map.of(
            "status", "0x1", "from", SENDER, "logs", List.of()
        );

        assertThatThrownBy(() -> intent(new StubRpc(null, nonMatchingReceipt, 0), store)
            .verify(hashCredential(HASH_UNRELATED), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("Transfer");

        Receipt receipt = intent(new StubRpc(null, successReceipt(), 0), store)
            .verify(hashCredential(HASH_UNRELATED), REQUEST);
        assertThat(receipt.reference()).isEqualTo(HASH_UNRELATED);
    }

    @Test
    void pullHashCannotBeReplayedAsPush() {
        Store store = new MemoryStore();

        Receipt first = intent(new StubRpc(HASH_SHARED, successReceipt(), 0), store)
            .verify(txCredential(RAW_TX), REQUEST);
        assertThat(first.reference()).isEqualTo(HASH_SHARED);

        assertThatThrownBy(() -> intent(new StubRpc(null, successReceipt(), 0), store)
            .verify(hashCredential(HASH_SHARED), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("already used");
    }

    @Test
    void unknownPayloadTypeThrows() {
        Credential bad = new Credential(ECHO, Map.of("type", "proof", "proof", "0xsig"), null);

        assertThatThrownBy(() -> intent(new StubRpc(null, null, 0)).verify(bad, REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("unrecognized payload type");
    }

    @Test
    void missingPayloadThrows() {
        Credential bad = new Credential(ECHO, "not-a-map", null);

        assertThatThrownBy(() -> intent(new StubRpc(null, null, 0)).verify(bad, REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("missing or invalid payload");
    }

    @Test
    void wrongTokenContractThrows() {
        String otherContract = "0xdeaddeaddeaddeaddeaddeaddeaddeaddeaddead";
        StubRpc rpc = new StubRpc(HASH_TX, receiptWithLog(otherContract, SENDER, RECIPIENT, AMOUNT_ATOMIC), 0);

        assertThatThrownBy(() -> intent(rpc).verify(txCredential(RAW_TX), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("Transfer");
    }

    @Test
    void wrongRecipientThrows() {
        String otherRecipient = "0x9999999999999999999999999999999999999999";
        StubRpc rpc = new StubRpc(HASH_TX, receiptWithLog(TOKEN_CONTRACT, SENDER, otherRecipient, AMOUNT_ATOMIC), 0);

        assertThatThrownBy(() -> intent(rpc).verify(txCredential(RAW_TX), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("Transfer");
    }

    @Test
    void wrongAmountThrows() {
        StubRpc rpc = new StubRpc(HASH_TX, receiptWithLog(TOKEN_CONTRACT, SENDER, RECIPIENT, AMOUNT_ATOMIC - 1), 0);

        assertThatThrownBy(() -> intent(rpc).verify(txCredential(RAW_TX), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("Transfer");
    }

    @Test
    void wrongSenderThrows() {
        Map<String, Object> tampered = new HashMap<>(successReceipt());
        tampered.put("from", RECIPIENT);
        StubRpc rpc = new StubRpc(HASH_TX, tampered, 0);

        assertThatThrownBy(() -> intent(rpc).verify(txCredential(RAW_TX), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("Transfer");
    }

    @Test
    void noLogsThrows() {
        Map<String, Object> receipt = Map.of("status", "0x1", "from", SENDER, "logs", List.of());
        StubRpc rpc = new StubRpc(HASH_TX, receipt, 0);

        assertThatThrownBy(() -> intent(rpc).verify(txCredential(RAW_TX), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("Transfer");
    }

    @Test
    void pushRejectsPlainTransferWithoutChallengeBoundMemo() {
        StubRpc rpc = new StubRpc(null, receiptWithLog(TOKEN_CONTRACT, SENDER, RECIPIENT, AMOUNT_ATOMIC), 0);

        assertThatThrownBy(() -> intent(rpc).verify(hashCredential(HASH_STOLEN), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("memo is not bound to this challenge");
    }

    @Test
    void pushRejectsMemoBoundToADifferentChallenge() {
        String stolenMemo = Attribution.encode(ECHO.realm(), "other-challenge");
        StubRpc rpc = new StubRpc(null,
            receiptWithMemoLog(TOKEN_CONTRACT, SENDER, RECIPIENT, AMOUNT_ATOMIC, stolenMemo), 0);

        assertThatThrownBy(() -> intent(rpc).verify(hashCredential(HASH_STOLEN), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("memo is not bound to this challenge");
    }

    @Test
    void pushRejectsMemoBoundToADifferentRealm() {
        String stolenMemo = Attribution.encode("other.example.com", ECHO.id());
        StubRpc rpc = new StubRpc(null,
            receiptWithMemoLog(TOKEN_CONTRACT, SENDER, RECIPIENT, AMOUNT_ATOMIC, stolenMemo), 0);

        assertThatThrownBy(() -> intent(rpc).verify(hashCredential(HASH_STOLEN), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("memo is not bound to this challenge");
    }

    @Test
    void pushRejectsArbitraryNonMppMemo() {
        String arbitrary = "0x" + String.format("%064x", 42);
        StubRpc rpc = new StubRpc(null,
            receiptWithMemoLog(TOKEN_CONTRACT, SENDER, RECIPIENT, AMOUNT_ATOMIC, arbitrary), 0);

        assertThatThrownBy(() -> intent(rpc).verify(hashCredential(HASH_PUSH), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("memo is not bound to this challenge");
    }

    @Test
    void unboundMemoDoesNotConsumeReplayClaim() {
        Store store = new MemoryStore();
        StubRpc plain = new StubRpc(null, receiptWithLog(TOKEN_CONTRACT, SENDER, RECIPIENT, AMOUNT_ATOMIC), 0);

        assertThatThrownBy(() -> intent(plain, store).verify(hashCredential(HASH_UNRELATED), REQUEST))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("memo is not bound");

        Receipt receipt = intent(new StubRpc(null, successReceipt(), 0), store)
            .verify(hashCredential(HASH_UNRELATED), REQUEST);
        assertThat(receipt.reference()).isEqualTo(HASH_UNRELATED);
    }

    @Test
    void pushAcceptsChallengeBoundMemoAlongsideAPlainTransfer() {
        String senderTopic = topic(SENDER);
        String recipientTopic = topic(RECIPIENT);
        String amountData = "0x" + String.format("%064x", AMOUNT_ATOMIC);
        Map<String, Object> receipt = Map.of(
            "status", "0x1",
            "from", SENDER,
            "logs", List.of(
                Map.of(
                    "address", TOKEN_CONTRACT,
                    "topics", List.of(TempoChargeIntent.TRANSFER_TOPIC, senderTopic, recipientTopic),
                    "data", amountData
                ),
                Map.of(
                    "address", TOKEN_CONTRACT,
                    "topics", List.of(TempoChargeIntent.TRANSFER_WITH_MEMO_TOPIC,
                        senderTopic, recipientTopic, BOUND_MEMO),
                    "data", amountData
                )
            )
        );
        Receipt result = intent(new StubRpc(null, receipt, 0)).verify(hashCredential(HASH_PUSH), REQUEST);
        assertThat(result.status()).isEqualTo("success");
    }

    @ParameterizedTest
    @CsvSource({
        "hash, false, false", "hash, false, true",
        "hash, true, false", "hash, true, true",
        "transaction, false, false", "transaction, false, true",
        "transaction, true, false", "transaction, true, true"
    })
    void explicitMemoIsRejectedBeforeRpc(String type, boolean nested, boolean declaredPayer) {
        String merchantMemo = "0x" + "ab".repeat(32);
        Map<String, Object> request = new HashMap<>(REQUEST);
        if (nested) {
            request.put("methodDetails", Map.of("chainId", CHAIN_ID, "memo", merchantMemo));
        } else {
            request.put("memo", merchantMemo);
        }
        Credential credential = new Credential(ECHO,
            "hash".equals(type) ? Map.of("type", type, "hash", HASH_STOLEN)
                : Map.of("type", type, "signature", RAW_TX),
            declaredPayer ? didPkh(CHAIN_ID, SENDER) : null);
        StubRpc rpc = new StubRpc(HASH_STOLEN,
            receiptWithMemoLog(TOKEN_CONTRACT, SENDER, RECIPIENT, AMOUNT_ATOMIC, merchantMemo), 0);
        Store store = new MemoryStore();

        assertThatThrownBy(() -> intent(rpc, store).verify(credential, request))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("explicit memos are not supported");
        assertThat(rpc.sendCalls).isZero();
        assertThat(rpc.receiptCalls).isZero();
        assertThat(store.tryClaim("tempo:hash:" + HASH_STOLEN)).isTrue();
    }

    @Test
    void contractAddressMatchIsCaseInsensitive() {
        Map<String, Object> receipt = receiptWithMemoLog(
            TOKEN_CONTRACT.toUpperCase(), SENDER, RECIPIENT, AMOUNT_ATOMIC, BOUND_MEMO);
        StubRpc rpc = new StubRpc(HASH_TX, receipt, 0);

        Receipt result = intent(rpc).verify(txCredential(RAW_TX), REQUEST);
        assertThat(result.status()).isEqualTo("success");
    }

    @Test
    void parseCredentialSourceAbsentIsNull() {
        assertThat(TempoChargeIntent.parseCredentialSource(null, CHAIN_ID)).isNull();
        assertThat(TempoChargeIntent.parseCredentialSource("", CHAIN_ID)).isNull();
    }

    @Test
    void parseCredentialSourceValidReturnsAddress() {
        assertThat(TempoChargeIntent.parseCredentialSource(didPkh(CHAIN_ID, SENDER), CHAIN_ID))
            .isEqualTo(SENDER);
    }

    @Test
    void parseCredentialSourceChainMismatchRejected() {
        assertThatThrownBy(() ->
            TempoChargeIntent.parseCredentialSource(didPkh(1, SENDER), CHAIN_ID))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("Credential source is invalid");
    }

    @Test
    void parseCredentialSourceAcceptsStringChainId() {
        assertThat(TempoChargeIntent.parseCredentialSource(didPkh(CHAIN_ID, SENDER), String.valueOf(CHAIN_ID)))
            .isEqualTo(SENDER);
    }

    @Test
    void parseCredentialSourceRejectsNonNumericChainId() {
        assertThatThrownBy(() ->
            TempoChargeIntent.parseCredentialSource(didPkh(CHAIN_ID, SENDER), "not-a-number"))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("Credential source is invalid");
    }

    @Test
    void parseCredentialSourceRejectsMalformedVariants() {
        List<String> malformed = List.of(
            "not-a-valid-did",
            "did:pkh:solana:" + CHAIN_ID + ":" + SENDER,
            "did:pkh:eip155:04217:" + SENDER,
            "did:pkh:eip155:not-a-number:" + SENDER,
            "did:pkh:eip155:" + CHAIN_ID + ":extra:" + SENDER,
            "did:pkh:eip155:" + CHAIN_ID + ":not-an-address"
        );
        for (String source : malformed) {
            assertThatThrownBy(() -> TempoChargeIntent.parseCredentialSource(source, CHAIN_ID))
                .as("case: %s", source)
                .isInstanceOf(VerificationFailedException.class)
                .hasMessageContaining("Credential source is invalid");
        }
    }

    @Test
    void hashAcceptsSourceMatchingTransferSender() {
        Map<String, Object> receipt = receiptWithMemoLog(
            TOKEN_CONTRACT, SENDER, RECIPIENT, AMOUNT_ATOMIC, BOUND_MEMO);
        Receipt result = intent(new StubRpc(null, receipt, 0))
            .verify(hashCredential(HASH_PUSH, didPkh(CHAIN_ID, SENDER)), REQUEST_WITH_CHAIN);
        assertThat(result.reference()).isEqualTo(HASH_PUSH);
    }

    @Test
    void hashAcceptsSourceWhenReceiptSenderDiffers() {
        Map<String, Object> receipt = new HashMap<>(receiptWithMemoLog(
            TOKEN_CONTRACT, SENDER, RECIPIENT, AMOUNT_ATOMIC, BOUND_MEMO));
        receipt.put("from", RECIPIENT);

        Receipt result = intent(new StubRpc(null, receipt, 0))
            .verify(hashCredential(HASH_PUSH, didPkh(CHAIN_ID, SENDER)), REQUEST_WITH_CHAIN);
        assertThat(result.reference()).isEqualTo(HASH_PUSH);
    }

    @Test
    void hashRejectsSourceDifferingFromTransferSender() {
        Map<String, Object> receipt = receiptWithMemoLog(
            TOKEN_CONTRACT, RECIPIENT, RECIPIENT, AMOUNT_ATOMIC, BOUND_MEMO);

        assertThatThrownBy(() -> intent(new StubRpc(null, receipt, 0))
            .verify(hashCredential(HASH_PUSH, didPkh(CHAIN_ID, SENDER)), REQUEST_WITH_CHAIN))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("Transfer");
    }

    @Test
    void malformedSourceDoesNotConsumeReplayClaim() {
        Store store = new MemoryStore();

        assertThatThrownBy(() -> intent(new StubRpc(null, successReceipt(), 0), store)
            .verify(hashCredential(HASH_PUSH, "not-a-did"), REQUEST_WITH_CHAIN))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("Credential source is invalid");

        Receipt receipt = intent(new StubRpc(null, successReceipt(), 0), store)
            .verify(hashCredential(HASH_PUSH), REQUEST);
        assertThat(receipt.reference()).isEqualTo(HASH_PUSH);
    }

    @Test
    void wrongChainSourceDoesNotConsumeReplayClaim() {
        Store store = new MemoryStore();

        assertThatThrownBy(() -> intent(new StubRpc(null, successReceipt(), 0), store)
            .verify(hashCredential(HASH_PUSH, didPkh(1, SENDER)), REQUEST_WITH_CHAIN))
            .isInstanceOf(VerificationFailedException.class)
            .hasMessageContaining("Credential source is invalid");

        Receipt receipt = intent(new StubRpc(null, successReceipt(), 0), store)
            .verify(hashCredential(HASH_PUSH), REQUEST);
        assertThat(receipt.reference()).isEqualTo(HASH_PUSH);
    }
}
