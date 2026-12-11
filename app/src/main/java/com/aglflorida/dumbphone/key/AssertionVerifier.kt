package com.aglflorida.dumbphone.key

import com.yubico.yubikit.fido.Cbor
import com.yubico.yubikit.fido.Cose
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.Signature

sealed interface Verification {
    data class Ok(val signCount: Long) : Verification
    data class Failed(val reason: String) : Verification
}

object AssertionVerifier {
    private const val FLAG_USER_PRESENT = 0x01
    private const val FLAG_USER_VERIFIED = 0x04
    private const val HEADER_LENGTH = 37 // rpIdHash(32) + flags(1) + signCount(4)

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun verify(
        rpId: String,
        credential: Credential,
        clientDataHash: ByteArray,
        authData: ByteArray,
        signature: ByteArray,
        requireUserVerification: Boolean,
    ): Verification {
        if (authData.size < HEADER_LENGTH) return Verification.Failed("authenticator data too short")
        if (!authData.copyOfRange(0, 32).contentEquals(sha256(rpId.toByteArray()))) {
            return Verification.Failed("wrong relying party")
        }
        val flags = authData[32].toInt()
        if (flags and FLAG_USER_PRESENT == 0) return Verification.Failed("user presence missing")
        if (requireUserVerification && flags and FLAG_USER_VERIFIED == 0) {
            return Verification.Failed("key PIN not verified")
        }
        val signatureValid = runCatching {
            @Suppress("UNCHECKED_CAST")
            val cose = Cbor.decode(credential.cosePublicKey) as Map<Int, Any>
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(Cose.getPublicKey(cose))
                update(authData)
                update(clientDataHash)
                verify(signature)
            }
        }.getOrDefault(false)
        if (!signatureValid) return Verification.Failed("bad signature")

        val count = ByteBuffer.wrap(authData, 33, 4).int.toLong() and 0xffffffffL
        // Keys without a counter always report 0. Otherwise it must strictly increase.
        if ((count != 0L || credential.signCount != 0L) && count <= credential.signCount) {
            return Verification.Failed("signature counter went backward (possible cloned key)")
        }
        return Verification.Ok(count)
    }
}
