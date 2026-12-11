package com.aglflorida.dumbphone.key

/** An enrolled security key. Holds only public data. */
class Credential(
    val id: ByteArray,
    val cosePublicKey: ByteArray,
    val label: String,
    val signCount: Long,
) {
    fun withSignCount(count: Long) = Credential(id, cosePublicKey, label, count)
}
