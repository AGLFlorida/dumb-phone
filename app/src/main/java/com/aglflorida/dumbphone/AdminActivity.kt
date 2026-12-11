package com.aglflorida.dumbphone

import android.app.Activity
import android.app.AlertDialog
import android.nfc.NfcAdapter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.aglflorida.dumbphone.key.Credential
import com.aglflorida.dumbphone.key.CredentialStore
import com.aglflorida.dumbphone.key.KeyAuthenticator
import com.aglflorida.dumbphone.policy.PolicyManager
import java.text.DateFormat
import java.util.Date

/**
 * Parent UI. Before the first lockdown it shows setup; afterwards it shows only the unlock
 * button until a security key assertion verifies.
 */
class AdminActivity : Activity() {
    private lateinit var policy: PolicyManager
    private lateinit var credentials: CredentialStore
    private lateinit var authenticator: KeyAuthenticator
    private lateinit var content: LinearLayout
    private var dialog: AlertDialog? = null
    private var countdown: TextView? = null

    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            countdown?.let {
                if (Lockdown.session.isActive) {
                    val seconds = Lockdown.session.remainingMillis / 1000
                    it.text = getString(R.string.unlocked_for, seconds / 60, seconds % 60)
                    handler.postDelayed(this, 1000)
                } else {
                    Lockdown.endSession(this@AdminActivity)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        policy = PolicyManager(this)
        credentials = CredentialStore(this)
        authenticator = KeyAuthenticator(this, credentials)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(content)
        })
    }

    override fun onResume() {
        super.onResume()
        Lockdown.onSessionEnded = {
            authenticator.cancel()
            dialog?.dismiss()
            render()
        }
        render()
    }

    override fun onPause() {
        Lockdown.onSessionEnded = null
        handler.removeCallbacks(tick)
        super.onPause()
    }

    // Not onPause: the USB permission prompt pauses the activity while we wait for the key.
    override fun onStop() {
        authenticator.cancel()
        dialog?.dismiss()
        super.onStop()
    }

    private fun render() {
        content.removeAllViews()
        handler.removeCallbacks(tick)
        countdown = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        when {
            !policy.isDeviceOwner -> text(getString(R.string.not_device_owner, packageName))
            !policy.store.lockdownEnabled -> renderSetup()
            Lockdown.session.isActive -> renderSession()
            else -> renderLocked()
        }
    }

    private fun renderSetup() {
        text("Setup")
        val keys = credentials.all()
        text("Enrolled keys: ${keys.joinToString { it.label }.ifEmpty { "none" }}")
        nfcWarning()
        button("Enroll a security key") { enroll() }
        keys.takeIf { it.isNotEmpty() }?.let { button("Remove a key") { removeKey() } }
        text("Sign into the parent's Google account before applying the lockdown.")
        button("Review apps to be hidden") { editAllowlist() }
        button("Apply lockdown") {
            if (credentials.all().size < CredentialStore.KEYS_REQUIRED_TO_LOCK) {
                message("Enroll ${CredentialStore.KEYS_REQUIRED_TO_LOCK} security keys first.")
            } else {
                confirm("Apply lockdown? USB debugging stays open until you block it.") {
                    policy.lock()
                    render()
                }
            }
        }
    }

    private fun renderLocked() {
        nfcWarning()
        button("Unlock with security key") {
            withKey { Lockdown.openSession(this) }
        }
    }

    private fun renderSession() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        countdown = text("")
        handler.post(tick)
        button("Lock now") { Lockdown.endSession(this) }
        if (!policy.store.blockDebugging) {
            button("Block USB debugging (final setup step)") {
                confirm("Block USB debugging whenever the phone is locked?") {
                    policy.store.blockDebugging = true
                    message("Takes effect when you lock.")
                    render()
                }
            }
        }
        button("Pause lockdown") {
            policy.pause()
            message("All restrictions lifted and apps restored until the session ends.")
        }
        button("Unhide an app") { unhideApp() }
        button("Edit allowlist") { editAllowlist() }
        button("Enable USB debugging for this session") {
            policy.allowAdb()
            message("Now turn on USB debugging in Settings. It is blocked again when the session ends.")
        }
        button("Enroll a security key") { enroll() }
        button("Remove a key") { removeKey() }
        button(if (credentials.requireKeyPin) "Stop requiring key PIN" else "Require key PIN") {
            toggleKeyPin()
        }
        button("Release device owner") { release() }
        val failures = credentials.failures()
        if (failures.isNotEmpty()) text("Recent failed attempts:\n" + failures.joinToString("\n"))
    }

    private fun enroll() {
        val label = EditText(this).apply { hint = "Label, e.g. Dad key 1" }
        val pin = pinField("Key PIN (blank if the key has none)")
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label)
            addView(pin)
        }
        show(
            AlertDialog.Builder(this)
                .setTitle("Enroll a security key")
                .setView(form)
                .setPositiveButton("Continue") { _, _ ->
                    val name = label.text.toString().trim().ifEmpty { "Key ${credentials.all().size + 1}" }
                    waitForKey()
                    authenticator.enroll(name, pin.chars()) { result ->
                        dialog?.dismiss()
                        render()
                        result.fold(
                            { message("Enrolled ${it.label}.") },
                            { message(it.message ?: "Enrollment failed.") },
                        )
                    }
                }
                .setNegativeButton("Cancel", null)
        )
    }

    /** Runs [onSuccess] only after a verified assertion, prompting for the PIN if required. */
    private fun withKey(requirePin: Boolean = credentials.requireKeyPin, onSuccess: (Credential) -> Unit) {
        fun start(pin: CharArray?) {
            waitForKey()
            authenticator.authenticate(pin, requirePin) { result ->
                dialog?.dismiss()
                result.fold(
                    {
                        onSuccess(it)
                        render()
                    },
                    {
                        val time = DateFormat.getDateTimeInstance().format(Date())
                        credentials.logFailure("$time: ${it.message}")
                        message(it.message ?: "Unlock failed.")
                    },
                )
            }
        }
        if (!requirePin) return start(null)
        val pin = pinField("Key PIN")
        show(
            AlertDialog.Builder(this)
                .setTitle("Enter the key's PIN")
                .setView(pin)
                .setPositiveButton("Continue") { _, _ -> start(pin.chars()) }
                .setNegativeButton("Cancel", null)
        )
    }

    private fun toggleKeyPin() {
        if (credentials.requireKeyPin) {
            credentials.requireKeyPin = false
            render()
            return
        }
        confirm("Every enrolled key needs a PIN set, or it will no longer unlock. Verify one now.") {
            // Proving a PIN works before requiring it avoids locking the parent out.
            withKey(requirePin = true) {
                if (Lockdown.session.isActive) credentials.requireKeyPin = true
            }
        }
    }

    private fun removeKey() {
        val keys = credentials.all()
        show(
            AlertDialog.Builder(this)
                .setTitle("Remove which key?")
                .setItems(keys.map { it.label }.toTypedArray()) { _, index ->
                    confirm("Remove ${keys[index].label}?") {
                        if (!credentials.remove(keys[index].id)) message("Can't remove the only key.")
                        else render()
                    }
                }
                .setNegativeButton("Cancel", null)
        )
    }

    private fun unhideApp() {
        val hidden = policy.store.hidden.sortedBy(::appName)
        show(
            AlertDialog.Builder(this)
                .setTitle("Unhide until the session ends")
                .setItems(hidden.map(::appName).toTypedArray()) { _, index -> policy.unhide(hidden[index]) }
                .setNegativeButton("Cancel", null)
        )
    }

    /** Checked apps are allowed. Lists what would be hidden plus the parent's earlier additions. */
    private fun editAllowlist() {
        val extra = policy.store.extraAllowed
        val apps = (policy.computeHideList() + extra).sortedBy(::appName)
        val checked = BooleanArray(apps.size) { apps[it] in extra }
        show(
            AlertDialog.Builder(this)
                .setTitle("Hidden apps (check to allow)")
                .setMultiChoiceItems(apps.map(::appName).toTypedArray(), checked) { _, index, value ->
                    checked[index] = value
                }
                .setPositiveButton("Save") { _, _ ->
                    policy.store.extraAllowed = apps.filterIndexed { i, _ -> checked[i] }.toSet()
                    message("Saved. Browsers stay hidden even if checked.")
                }
                .setNegativeButton("Cancel", null)
        )
    }

    private fun release() {
        confirm("Release device owner? This removes the whole lockdown. Tap your key again to confirm.") {
            withKey {
                if (Lockdown.session.isActive) {
                    policy.release()
                    credentials.clear()
                    Lockdown.endSession(this)
                }
            }
        }
    }

    private fun appName(packageName: String): String {
        val label = runCatching {
            val info = packageManager.getApplicationInfo(
                packageName, android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES
            )
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(packageName)
        return "$label ($packageName)"
    }

    private fun nfcWarning() {
        val nfc = NfcAdapter.getDefaultAdapter(this)
        if (nfc != null && !nfc.isEnabled) {
            text("NFC is off. Turn it on from Quick Settings, or plug the key into USB-C.")
        }
    }

    private fun waitForKey() = show(
        AlertDialog.Builder(this)
            .setTitle("Security key")
            .setMessage("Hold the key against the back of the phone, or plug it into USB-C and touch it.")
            .setNegativeButton("Cancel") { _, _ -> authenticator.cancel() }
            .setCancelable(false)
    )

    private fun confirm(question: String, onYes: () -> Unit) = show(
        AlertDialog.Builder(this)
            .setMessage(question)
            .setPositiveButton("Yes") { _, _ -> onYes() }
            .setNegativeButton("Cancel", null)
    )

    private fun message(text: String) = show(
        AlertDialog.Builder(this).setMessage(text).setPositiveButton("OK", null)
    )

    private fun show(builder: AlertDialog.Builder) {
        dialog?.dismiss()
        dialog = builder.show()
    }

    private fun pinField(hintText: String) = EditText(this).apply {
        hint = hintText
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    private fun EditText.chars(): CharArray? = text.toString().takeIf { it.isNotEmpty() }?.toCharArray()

    private fun text(value: String) = TextView(this).apply {
        text = value
        textSize = 18f
        content.addView(this)
    }

    private fun button(label: String, onClick: () -> Unit) {
        content.addView(Button(this).apply {
            text = label
            setOnClickListener { onClick() }
        })
    }
}
