package com.aglflorida.dumbphone.key

import android.app.Activity
import android.os.Handler
import android.os.Looper
import com.yubico.yubikit.android.YubiKitManager
import com.yubico.yubikit.android.transport.nfc.NfcConfiguration
import com.yubico.yubikit.android.transport.nfc.NfcNotAvailable
import com.yubico.yubikit.android.transport.usb.UsbConfiguration
import com.yubico.yubikit.core.YubiKeyDevice
import com.yubico.yubikit.core.fido.CtapException
import com.yubico.yubikit.core.fido.FidoConnection
import com.yubico.yubikit.core.smartcard.SmartCardConnection
import com.yubico.yubikit.fido.Cbor
import com.yubico.yubikit.fido.Cose
import com.yubico.yubikit.fido.ctap.ClientPin
import com.yubico.yubikit.fido.ctap.Ctap2Session
import com.yubico.yubikit.fido.ctap.PinUvAuthProtocol
import com.yubico.yubikit.fido.ctap.PinUvAuthProtocolV1
import com.yubico.yubikit.fido.ctap.PinUvAuthProtocolV2
import com.yubico.yubikit.fido.webauthn.AuthenticatorData
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.Executors

/** Speaks CTAP2 to a security key over NFC or USB. */
class KeyAuthenticator(private val activity: Activity, private val store: CredentialStore) {
    private val yubiKit = YubiKitManager(activity.applicationContext)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** Identifies the current request, so a cancelled one can't deliver a late result. */
    @Volatile private var generation = 0

    /** Waits for a key, then creates a new credential on it. */
    fun enroll(label: String, pin: CharArray?, onResult: (Result<Credential>) -> Unit) =
        awaitKey(onResult) { makeCredential(it, label, pin) }

    /** Waits for a key, then requires a valid assertion from an enrolled credential. */
    fun authenticate(pin: CharArray?, requirePin: Boolean, onResult: (Result<Credential>) -> Unit) =
        awaitKey(onResult) { getAssertion(it, pin, requirePin) }

    fun cancel() {
        generation++
        yubiKit.stopUsbDiscovery()
        runCatching { yubiKit.stopNfcDiscovery(activity) }
    }

    private fun <T> awaitKey(onResult: (Result<T>) -> Unit, operation: (Ctap2Session) -> T) {
        cancel()
        val request = generation
        var claimed = false
        val onDevice = { device: YubiKeyDevice ->
            worker.execute {
                if (request != generation || claimed) return@execute
                claimed = true
                val result = runCatching { open(device).use(operation) }
                    .recoverCatching { throw IllegalStateException(describe(it), it) }
                main.post {
                    if (request == generation) {
                        cancel()
                        onResult(result)
                    }
                }
            }
        }
        yubiKit.startUsbDiscovery(UsbConfiguration()) { onDevice(it) }
        try {
            yubiKit.startNfcDiscovery(NfcConfiguration().timeout(10_000), activity) { onDevice(it) }
        } catch (_: NfcNotAvailable) {
            // USB still works; the UI tells the parent when NFC is off.
        }
    }

    private fun open(device: YubiKeyDevice): Ctap2Session =
        if (device.supportsConnection(FidoConnection::class.java)) {
            Ctap2Session(device.openConnection(FidoConnection::class.java))
        } else {
            Ctap2Session(device.openConnection(SmartCardConnection::class.java))
        }

    private fun makeCredential(session: Ctap2Session, label: String, pin: CharArray?): Credential {
        val clientDataHash = AssertionVerifier.sha256(randomBytes(32))
        val auth = pin?.let { pinAuth(session, it, ClientPin.PIN_PERMISSION_MC, clientDataHash) }
        val response = session.makeCredential(
            clientDataHash,
            mapOf("id" to store.rpId, "name" to "Dumbphone"),
            mapOf("id" to randomBytes(16), "name" to label, "displayName" to label),
            listOf(mapOf("type" to "public-key", "alg" to ES256)),
            // The key refuses if it already holds one of these, so one key can't count twice.
            store.all().map(::descriptor).ifEmpty { null },
            null,
            mapOf("rk" to false),
            auth?.param,
            auth?.protocol,
            null,
            null,
        )
        val data = AuthenticatorData.parseFrom(ByteBuffer.wrap(response.authenticatorData))
        check(data.rpIdHash.contentEquals(AssertionVerifier.sha256(store.rpId.toByteArray()))) {
            "wrong relying party"
        }
        check(data.isUp) { "user presence missing" }
        val attested = checkNotNull(data.attestedCredentialData) { "key returned no credential" }
        check(Cose.getAlgorithm(attested.cosePublicKey) == ES256) { "key did not use ES256" }
        return Credential(
            id = attested.credentialId,
            cosePublicKey = Cbor.encode(attested.cosePublicKey),
            label = label,
            signCount = data.signCount.toLong() and 0xffffffffL,
        ).also(store::save)
    }

    private fun getAssertion(session: Ctap2Session, pin: CharArray?, requirePin: Boolean): Credential {
        val enrolled = store.all()
        check(enrolled.isNotEmpty()) { "no keys enrolled" }
        check(!requirePin || pin != null) { "key PIN required" }
        val clientDataHash = AssertionVerifier.sha256(randomBytes(32))
        val auth = pin?.let { pinAuth(session, it, ClientPin.PIN_PERMISSION_GA, clientDataHash) }
        val assertion = session.getAssertions(
            store.rpId,
            clientDataHash,
            enrolled.map(::descriptor),
            null,
            null, // user presence is required by default
            auth?.param,
            auth?.protocol,
            null,
        ).first()
        // Keys may omit the credential when the allow list has exactly one entry.
        val id = assertion.credential?.get("id") as ByteArray?
        val credential = checkNotNull(
            if (id == null) enrolled.singleOrNull() else enrolled.find { it.id.contentEquals(id) }
        ) { "unknown credential" }
        val verification = AssertionVerifier.verify(
            store.rpId,
            credential,
            clientDataHash,
            assertion.authenticatorData,
            assertion.signature,
            requirePin,
        )
        return when (verification) {
            is Verification.Ok -> credential.withSignCount(verification.signCount).also(store::save)
            is Verification.Failed -> error(verification.reason)
        }
    }

    private class PinAuth(val param: ByteArray, val protocol: Int)

    private fun pinAuth(session: Ctap2Session, pin: CharArray, permission: Int, hash: ByteArray): PinAuth {
        val protocol: PinUvAuthProtocol =
            if (2 in session.cachedInfo.pinUvAuthProtocols) PinUvAuthProtocolV2() else PinUvAuthProtocolV1()
        val token = ClientPin(session, protocol).getPinToken(pin, permission, store.rpId)
        return PinAuth(protocol.authenticate(token, hash), protocol.version)
    }

    private fun descriptor(credential: Credential) =
        mapOf("type" to "public-key", "id" to credential.id)

    private fun randomBytes(size: Int) = ByteArray(size).also(SecureRandom()::nextBytes)

    private fun describe(error: Throwable): String = when ((error as? CtapException)?.ctapError) {
        CtapException.ERR_NO_CREDENTIALS -> "This key is not enrolled."
        CtapException.ERR_CREDENTIAL_EXCLUDED -> "This key is already enrolled."
        CtapException.ERR_PIN_INVALID -> "Wrong key PIN."
        CtapException.ERR_PIN_BLOCKED, CtapException.ERR_PIN_AUTH_BLOCKED ->
            "Key PIN is blocked. Remove the key and try again, or use another key."
        CtapException.ERR_PIN_NOT_SET -> "This key has no PIN set."
        CtapException.ERR_PUAT_REQUIRED -> "This key requires its PIN."
        else -> error.message ?: error.javaClass.simpleName
    }

    private companion object {
        const val ES256 = -7
    }
}
