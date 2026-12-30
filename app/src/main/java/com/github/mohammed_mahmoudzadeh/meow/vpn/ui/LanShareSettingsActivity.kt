package com.github.mohammed_mahmoudzadeh.meow.vpn.ui

import com.github.mohammed_mahmoudzadeh.meow.vpn.R
import android.animation.ObjectAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnLayout
import com.github.mohammed_mahmoudzadeh.meow.vpn.net.LanShareManager
import com.github.mohammed_mahmoudzadeh.meow.vpn.prefs.ServerPreferences
import com.github.mohammed_mahmoudzadeh.meow.vpn.service.MeowVpnService
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch

/** Keeps the content a comfortable width on tablets, foldables and landscape. */
private const val MAX_CONTENT_WIDTH_DP = 560

class LanShareSettingsActivity : AppCompatActivity() {

    private enum class State { OFF, WAITING, ACTIVE, APPLYING }

    private lateinit var prefs: ServerPreferences
    private lateinit var switchLanShare: MaterialSwitch
    private lateinit var switchAuth: MaterialSwitch
    private lateinit var cardAuth: View
    private lateinit var statusDot: View
    private lateinit var textStatus: TextView
    private lateinit var textHint: TextView
    private lateinit var textFooter: TextView
    private lateinit var cardInfo: View
    private lateinit var buttonCopyLink: View
    private lateinit var textAddress: TextView
    private lateinit var textUsername: TextView
    private lateinit var textPassword: TextView
    private lateinit var credentialViews: List<View>

    private val stateListener: () -> Unit = { render() }
    private var syncingSwitches = false
    private var pulse: ObjectAnimator? = null
    private var currentAddress: String? = null
    private var currentPassword: String? = null
    private var currentLink: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_lan_share)

        prefs = ServerPreferences(this)

        switchLanShare = findViewById(R.id.switchLanShare)
        switchAuth = findViewById(R.id.switchAuth)
        cardAuth = findViewById(R.id.cardAuth)
        statusDot = findViewById(R.id.statusDot)
        textStatus = findViewById(R.id.textStatus)
        textHint = findViewById(R.id.textHint)
        textFooter = findViewById(R.id.textFooter)
        cardInfo = findViewById(R.id.cardInfo)
        buttonCopyLink = findViewById(R.id.buttonCopyLink)
        textAddress = findViewById(R.id.textAddress)
        textUsername = findViewById(R.id.textUsername)
        textPassword = findViewById(R.id.textPassword)
        credentialViews = listOf(
            findViewById(R.id.dividerUser),
            findViewById(R.id.rowUsername),
            findViewById(R.id.dividerPass),
            findViewById(R.id.rowPassword)
        )

        val content = findViewById<View>(R.id.contentRoot)
        val maxContentWidth = (MAX_CONTENT_WIDTH_DP * resources.displayMetrics.density).toInt()
        findViewById<View>(R.id.scrollRoot).doOnLayout { root ->
            val base = content.paddingLeft
            val extra = ((root.width - 2 * base - maxContentWidth) / 2).coerceAtLeast(0)
            if (extra > 0) {
                content.setPadding(base + extra, content.paddingTop, base + extra, content.paddingBottom)
            }
        }

        findViewById<View>(R.id.buttonBack).setOnClickListener { finish() }
        findViewById<View>(R.id.cardToggle).setOnClickListener { switchLanShare.toggle() }
        cardAuth.setOnClickListener { switchAuth.toggle() }

        switchLanShare.setOnCheckedChangeListener { _, isChecked ->
            if (syncingSwitches) return@setOnCheckedChangeListener
            prefs.setLanShareEnabled(isChecked)
            ensurePasswordIfNeeded()
            applyToRunningVpn()
            render()
        }
        switchAuth.setOnCheckedChangeListener { _, isChecked ->
            if (syncingSwitches) return@setOnCheckedChangeListener
            prefs.setLanShareAuthRequired(isChecked)
            ensurePasswordIfNeeded()
            applyToRunningVpn()
            render()
        }

        findViewById<View>(R.id.rowAddress).setOnClickListener {
            copy(getString(R.string.lan_label_address), currentAddress)
        }
        findViewById<View>(R.id.rowUsername).setOnClickListener {
            copy(getString(R.string.lan_label_username), LanShareManager.USERNAME)
        }
        findViewById<View>(R.id.rowPassword).setOnClickListener {
            copy(getString(R.string.lan_label_password), currentPassword, sensitive = true)
        }
        buttonCopyLink.setOnClickListener {
            copy(getString(R.string.lan_label_link), currentLink, sensitive = prefs.isLanShareAuthRequired())
        }

        render()
    }

    override fun onResume() {
        super.onResume()
        // Refresh instantly when the VPN connects/disconnects (e.g. from the Quick Settings tile).
        MeowVpnService.addStateListener(stateListener)
        render()
    }

    override fun onPause() {
        MeowVpnService.removeStateListener(stateListener)
        setPulsing(false)
        super.onPause()
    }

    private fun setPulsing(on: Boolean) {
        if (on) {
            if (pulse?.isRunning == true) return
            pulse = ObjectAnimator.ofFloat(statusDot, View.ALPHA, 1f, 0.25f).apply {
                duration = 900
                repeatMode = ObjectAnimator.REVERSE
                repeatCount = ObjectAnimator.INFINITE
                start()
            }
        } else {
            pulse?.cancel()
            pulse = null
            statusDot.alpha = 1f
        }
    }

    /** Applies the new settings to a connected VPN automatically; no manual reconnect needed. */
    private fun applyToRunningVpn() {
        if (!MeowVpnService.isRunning) return
        startService(
            Intent(this, MeowVpnService::class.java).setAction(MeowVpnService.ACTION_APPLY_LAN)
        )
    }

    /** The password is created automatically; the user never has to type one. */
    private fun ensurePasswordIfNeeded() {
        if (prefs.isLanShareEnabled() &&
            prefs.isLanShareAuthRequired() &&
            prefs.getLanSharePassword().isNullOrEmpty()
        ) {
            prefs.setLanSharePassword(LanShareManager.generatePassword())
        }
    }

    private fun render() {
        val enabled = prefs.isLanShareEnabled()
        val authRequired = prefs.isLanShareAuthRequired()
        val running = MeowVpnService.isRunning

        val needsApply = running && (
            enabled != MeowVpnService.lanShareActive ||
                (enabled && authRequired != MeowVpnService.lanShareAuthApplied)
            )

        val state = when {
            needsApply -> State.APPLYING
            running && enabled -> State.ACTIVE
            enabled -> State.WAITING
            else -> State.OFF
        }

        syncingSwitches = true
        switchLanShare.isChecked = enabled
        switchAuth.isChecked = authRequired
        syncingSwitches = false

        cardAuth.visibility = if (enabled) View.VISIBLE else View.GONE

        // Black & white only: solid = sharing, pulsing = pending, dim = off.
        val dotAttr = when (state) {
            State.ACTIVE -> com.google.android.material.R.attr.colorOnSurface
            State.WAITING, State.APPLYING -> com.google.android.material.R.attr.colorOnSurfaceVariant
            State.OFF -> com.google.android.material.R.attr.colorOutline
        }
        statusDot.backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(statusDot, dotAttr))
        setPulsing(state == State.WAITING || state == State.APPLYING)

        textStatus.setText(
            when (state) {
                State.OFF -> R.string.lan_status_off
                State.WAITING -> R.string.lan_status_waiting
                State.ACTIVE -> R.string.lan_status_active
                State.APPLYING -> R.string.lan_status_applying
            }
        )

        val showInfo = state == State.ACTIVE
        cardInfo.visibility = if (showInfo) View.VISIBLE else View.GONE
        textFooter.visibility = if (showInfo) View.VISIBLE else View.GONE
        textFooter.setText(if (authRequired) R.string.lan_footer else R.string.lan_footer_open)

        val hint = when (state) {
            State.OFF -> R.string.lan_hint_off
            State.WAITING -> R.string.lan_hint_waiting
            State.APPLYING, State.ACTIVE -> null
        }
        if (hint != null) {
            textHint.setText(hint)
            textHint.visibility = View.VISIBLE
        } else {
            textHint.visibility = View.GONE
        }

        if (showInfo) {
            val ip = LanShareManager.getLocalIpAddress(this)
            currentAddress = ip?.let { "$it:${LanShareManager.PORT}" }
            currentPassword = if (authRequired) prefs.getLanSharePassword() else null
            currentLink = currentAddress?.let { address ->
                if (authRequired && currentPassword != null) {
                    "socks5://${LanShareManager.USERNAME}:$currentPassword@$address"
                } else {
                    "socks5://$address"
                }
            }

            textAddress.text = currentAddress ?: getString(R.string.lan_address_unavailable)
            textUsername.text = LanShareManager.USERNAME
            textPassword.text = currentPassword ?: "—"

            val credentialVisibility = if (authRequired) View.VISIBLE else View.GONE
            credentialViews.forEach { it.visibility = credentialVisibility }
            buttonCopyLink.visibility = if (currentLink != null) View.VISIBLE else View.GONE
        } else {
            currentAddress = null
            currentPassword = null
            currentLink = null
            buttonCopyLink.visibility = View.GONE
        }
    }

    private fun copy(label: String, value: String?, sensitive: Boolean = false) {
        if (value.isNullOrEmpty()) return
        val clipboard = getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText(label, value)
        if (sensitive) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        clipboard.setPrimaryClip(clip)
        // Android 13+ already shows its own "copied" confirmation.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, getString(R.string.lan_copied, label), Toast.LENGTH_SHORT).show()
        }
    }
}
