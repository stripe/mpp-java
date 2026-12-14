package com.stripe.mpp.methods.tempo;

import com.stripe.mpp.error.VerificationFailedException;
import org.bouncycastle.jcajce.provider.digest.Keccak;
import org.bouncycastle.util.encoders.DecoderException;
import org.bouncycastle.util.encoders.Hex;

final class TempoTransactionHash {
    private TempoTransactionHash() {}

    static String fromSignedTransaction(String rawTx) {
        if (rawTx == null || !rawTx.startsWith("0x") || rawTx.length() <= 2) {
            throw new VerificationFailedException("invalid signed transaction");
        }

        byte[] encoded;
        try {
            encoded = Hex.decodeStrict(rawTx, 2, rawTx.length() - 2);
        } catch (DecoderException e) {
            throw new VerificationFailedException("invalid signed transaction");
        }

        normalizeTempoSignature(encoded);
        return "0x" + Hex.toHexString(new Keccak.Digest256().digest(encoded));
    }

    // A Tempo node hashes the canonical RLP. In a signed 0x76 envelope, the
    // last field is the sender signature; a bare secp256k1 signature hashes
    // with recovery ID 27/28 even when the submitted bytes use parity 0/1.
    private static void normalizeTempoSignature(byte[] encoded) {
        if (encoded.length < 2 || encoded[0] != 0x76) return;
        int listPrefix = Byte.toUnsignedInt(encoded[1]);
        if (listPrefix < 0xc0 || rlpEnd(encoded, 1) != encoded.length) return;

        int field = 2 + Math.max(0, listPrefix - 0xf7);
        while (field < encoded.length) {
            int end = rlpEnd(encoded, field);
            if (end < 0) return;
            if (end == encoded.length && end - field == 67
                && Byte.toUnsignedInt(encoded[field]) == 0xb8 && encoded[field + 1] == 65) {
                int parity = encoded[end - 1];
                if (parity == 0 || parity == 1) encoded[end - 1] = (byte) (parity + 27);
            }
            field = end;
        }
    }

    // Return the end of one RLP item without decoding or descending into its payload.
    private static int rlpEnd(byte[] encoded, int start) {
        int prefix = Byte.toUnsignedInt(encoded[start]);
        if (prefix < 0x80) return start + 1;

        int payload = start + 1;
        long length = prefix - (prefix < 0xc0 ? 0x80 : 0xc0);
        if (length > 55) {
            int lengthBytes = (int) length - 55;
            if (lengthBytes > 4 || lengthBytes > encoded.length - payload) return -1;
            length = 0;
            for (int i = 0; i < lengthBytes; i++) {
                length = (length << 8) | Byte.toUnsignedInt(encoded[payload++]);
            }
        }
        return length <= encoded.length - payload ? payload + (int) length : -1;
    }
}
