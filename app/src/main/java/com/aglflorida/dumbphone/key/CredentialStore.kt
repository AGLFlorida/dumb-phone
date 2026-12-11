package com.aglflorida.dumbphone.key

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

class CredentialStore(context: Context) {
    private val prefs = context.getSharedPreferences("credentials", Context.MODE_PRIVATE)

    val rpId = "dumbphone.local"

    var requireKeyPin: Boolean
        get() = prefs.getBoolean("requireKeyPin", false)
        set(value) { prefs.edit().putBoolean("requireKeyPin", value).commit() }

    fun all(): List<Credential> {
        val array = JSONArray(prefs.getString("credentials", "[]"))
        return (0 until array.length()).map {
            val o = array.getJSONObject(it)
            Credential(
                id = decode(o.getString("id")),
                cosePublicKey = decode(o.getString("key")),
                label = o.getString("label"),
                signCount = o.getLong("count"),
            )
        }
    }

    /** Adds the credential, replacing any with the same ID. */
    fun save(credential: Credential) =
        write(all().filterNot { it.id.contentEquals(credential.id) } + credential)

    /** Refuses to remove the last key, which would make the phone impossible to unlock. */
    fun remove(id: ByteArray): Boolean {
        val remaining = all().filterNot { it.id.contentEquals(id) }
        if (remaining.isEmpty()) return false
        write(remaining)
        return true
    }

    /** Most recent first. */
    fun failures(): List<String> =
        prefs.getString("failures", "")!!.lines().filter { it.isNotEmpty() }

    fun logFailure(entry: String) {
        val log = (listOf(entry.replace('\n', ' ')) + failures()).take(20)
        prefs.edit().putString("failures", log.joinToString("\n")).commit()
    }

    fun clear() { prefs.edit().clear().commit() }

    private fun write(credentials: List<Credential>) {
        val array = JSONArray()
        credentials.forEach {
            array.put(
                JSONObject()
                    .put("id", encode(it.id))
                    .put("key", encode(it.cosePublicKey))
                    .put("label", it.label)
                    .put("count", it.signCount)
            )
        }
        prefs.edit().putString("credentials", array.toString()).commit()
    }

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decode(text: String) = Base64.decode(text, Base64.NO_WRAP)

    companion object {
        const val KEYS_REQUIRED_TO_LOCK = 2
    }
}
