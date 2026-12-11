package com.aglflorida.dumbphone.key

import com.yubico.yubikit.fido.Cbor
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssertionVerifierTest {
    private val rpId = "dumbphone.local"
    private val keys = newKeys()
    private val hash = AssertionVerifier.sha256("challenge".toByteArray())

    private fun newKeys(): KeyPair = KeyPairGenerator.getInstance("EC")
        .apply { initialize(ECGenParameterSpec("secp256r1")) }
        .generateKeyPair()

    private fun BigInteger.to32Bytes(): ByteArray {
        val raw = toByteArray().takeLast(32).toByteArray()
        return ByteArray(32 - raw.size) + raw
    }

    private fun credential(signCount: Long = 0): Credential {
        val point = (keys.public as ECPublicKey).w
        val cose = mapOf(
            1 to 2, 3 to -7, -1 to 1,
            -2 to point.affineX.to32Bytes(), -3 to point.affineY.to32Bytes(),
        )
        return Credential(byteArrayOf(1), Cbor.encode(cose), "test", signCount)
    }

    private fun authData(flags: Int = 0x01, count: Int = 5, rp: String = rpId): ByteArray =
        AssertionVerifier.sha256(rp.toByteArray()) + flags.toByte() +
            ByteBuffer.allocate(4).putInt(count).array()

    private fun sign(data: ByteArray, with: KeyPair = keys, clientHash: ByteArray = hash): ByteArray =
        Signature.getInstance("SHA256withECDSA").run {
            initSign(with.private)
            update(data + clientHash)
            sign()
        }

    private fun verify(
        data: ByteArray = authData(),
        signature: ByteArray = sign(data),
        stored: Long = 0,
        requireUv: Boolean = false,
    ) = AssertionVerifier.verify(rpId, credential(stored), hash, data, signature, requireUv)

    private fun assertFails(result: Verification) = assertTrue("$result", result is Verification.Failed)

    @Test fun acceptsValidAssertion() = assertEquals(Verification.Ok(5), verify())

    @Test fun rejectsSignatureFromUnenrolledKey() =
        assertFails(verify(signature = sign(authData(), with = newKeys())))

    @Test fun rejectsReplayAgainstFreshChallenge() = assertFails(
        verify(signature = sign(authData(), clientHash = AssertionVerifier.sha256("old".toByteArray())))
    )

    @Test fun rejectsOtherRelyingParty() = assertFails(verify(data = authData(rp = "evil.example")))

    @Test fun rejectsMissingUserPresence() = assertFails(verify(data = authData(flags = 0)))

    @Test fun requiresUserVerificationOnlyInPinMode() {
        assertFails(verify(requireUv = true))
        assertEquals(Verification.Ok(5), verify(data = authData(flags = 0x05), requireUv = true))
    }

    @Test fun rejectsCounterThatDoesNotIncrease() {
        assertFails(verify(stored = 5))
        assertFails(verify(stored = 9))
        assertFails(verify(data = authData(count = 0), stored = 9))
    }

    @Test fun acceptsKeysWithoutCounter() =
        assertEquals(Verification.Ok(0), verify(data = authData(count = 0)))

    @Test fun rejectsTruncatedData() = assertFails(verify(data = ByteArray(10)))
}
