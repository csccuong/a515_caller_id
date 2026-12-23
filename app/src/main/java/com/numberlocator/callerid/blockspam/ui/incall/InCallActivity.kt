package com.numberlocator.callerid.blockspam.ui.incall

import android.app.KeyguardManager
import android.content.Context
import android.os.Bundle
import android.os.PowerManager
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.databinding.ActivityInCallBinding
import com.numberlocator.callerid.blockspam.domain.model.ActiveCallSnapshot
import com.numberlocator.callerid.blockspam.domain.model.ActiveCallState
import com.numberlocator.callerid.blockspam.domain.model.AudioRouteOption
import com.numberlocator.callerid.blockspam.domain.model.CallerVerificationStatus
import com.numberlocator.callerid.blockspam.service.CallStateCoordinator
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import com.numberlocator.callerid.blockspam.util.LocaleHelper
import com.numberlocator.callerid.blockspam.util.LocalizedLabels.localizedLabel
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Full-screen Incoming & Active In-Call UI styled after CallApp's incoming_call_layout.xml.
 */
class InCallActivity : AppCompatActivity() {

    private lateinit var binding: ActivityInCallBinding
    private var keypadVisible = false
    private var proximityWakeLock: PowerManager.WakeLock? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(this, null)

        binding = ActivityInCallBinding.inflate(layoutInflater)
        setContentView(binding.root)

        initProximityWakeLock()
        setupControls()
        observeCallState()
    }

    override fun onResume() {
        super.onResume()
        CallStateCoordinator.activeCall.value?.let { updateProximityLock(it) }
    }

    override fun onPause() {
        releaseProximityLock()
        super.onPause()
    }

    override fun onDestroy() {
        releaseProximityLock()
        super.onDestroy()
    }

    private fun initProximityWakeLock() {
        val powerManager = getSystemService(PowerManager::class.java) ?: return
        if (powerManager.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
            proximityWakeLock = powerManager.newWakeLock(
                PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                "CallerId:InCallProximity"
            ).apply {
                setReferenceCounted(false)
            }
        }
    }

    private fun updateProximityLock(snapshot: ActiveCallSnapshot) {
        val lock = proximityWakeLock ?: return
        val shouldHoldProximity = snapshot.state in setOf(
            ActiveCallState.ACTIVE,
            ActiveCallState.DIALING,
            ActiveCallState.CONNECTING
        ) && snapshot.audioRoute == AudioRouteOption.EARPIECE && !keypadVisible

        runCatching {
            if (shouldHoldProximity && !lock.isHeld) {
                lock.acquire(60 * 60 * 1000L)
            } else if (!shouldHoldProximity && lock.isHeld) {
                lock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
            }
        }
    }

    private fun releaseProximityLock() {
        runCatching {
            proximityWakeLock?.let { lock ->
                if (lock.isHeld) lock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
            }
        }
    }

    private fun setupControls() {
        binding.btnAnswerCall.setOnClickListener {
            CallStateCoordinator.answerCall()
        }
        binding.btnRejectCall.setOnClickListener {
            CallStateCoordinator.rejectOrHangupCall()
        }
        binding.btnEndActiveCall.setOnClickListener {
            CallStateCoordinator.rejectOrHangupCall()
        }
        binding.btnRejectWithSms.setOnClickListener {
            showQuickSmsRejectPicker()
        }
        binding.btnMute.setOnClickListener {
            CallStateCoordinator.toggleMute()
        }
        binding.btnHold.setOnClickListener {
            CallStateCoordinator.toggleHold()
        }
        binding.btnSwapCalls.setOnClickListener {
            handleSwapOrMergeClick()
        }
        binding.tvSecondaryCallBanner.setOnClickListener {
            handleSwapOrMergeClick()
        }
        binding.btnSpeaker.setOnClickListener {
            val snapshot = CallStateCoordinator.activeCall.value
            val routes = snapshot?.availableAudioRoutes.orEmpty()
            if (routes.size > 2) {
                showAudioRoutePicker(routes, snapshot?.audioRoute ?: AudioRouteOption.EARPIECE)
            } else {
                CallStateCoordinator.toggleSpeaker()
            }
        }
        binding.btnKeypad.setOnClickListener {
            keypadVisible = !keypadVisible
            binding.dtmfKeypad.visibility = if (keypadVisible) View.VISIBLE else View.GONE
            binding.btnKeypad.setImageResource(
                if (keypadVisible) R.drawable.ic_incall_kaypad_c else R.drawable.ic_incall_kaypad
            )
            CallStateCoordinator.activeCall.value?.let { updateProximityLock(it) }
        }

        val dtmfMap = listOf(
            binding.key0 to '0', binding.key1 to '1', binding.key2 to '2',
            binding.key3 to '3', binding.key4 to '4', binding.key5 to '5',
            binding.key6 to '6', binding.key7 to '7', binding.key8 to '8',
            binding.key9 to '9', binding.keyStar to '*', binding.keyHash to '#'
        )
        dtmfMap.forEach { (button, digit) ->
            button.setOnClickListener {
                val s = CallerIdApplication.get().repository.settings.value
                CallActionHelper.playKeyFeedback(this, digit, s.dialPadTones, s.dialPadVibrate)
                CallStateCoordinator.sendDtmf(digit)
            }
        }
    }

    private fun showQuickSmsRejectPicker() {
        val snapshot = CallStateCoordinator.activeCall.value ?: return
        val number = snapshot.rawNumber
        val templates = CallerIdApplication.get().repository.settings.value.quickSmsTemplates
        val options = (templates + getString(R.string.incall_sms_custom)).toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.incall_sms_reject_title)
            .setItems(options) { _, which ->
                if (which < templates.size) {
                    val text = templates[which]
                    CallStateCoordinator.rejectOrHangupCall(text)
                    if (number.isNotBlank()) {
                        CallActionHelper.openSmsComposer(this, number, text)
                    }
                } else {
                    CallStateCoordinator.rejectOrHangupCall()
                    if (number.isNotBlank()) {
                        CallActionHelper.openSmsComposer(this, number)
                    }
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showAudioRoutePicker(routes: List<AudioRouteOption>, current: AudioRouteOption) {
        val labels = routes.map { route ->
            val label = route.localizedLabel(this)
            if (route == current) getString(R.string.incall_audio_active, label) else label
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.incall_audio_route_title)
            .setItems(labels) { _, which ->
                CallStateCoordinator.setAudioRoute(routes[which])
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun handleSwapOrMergeClick() {
        val snapshot = CallStateCoordinator.activeCall.value ?: return
        if (snapshot.canMergeCalls) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.incall_multi_call_title)
                .setItems(
                    arrayOf(
                        getString(R.string.incall_multi_swap),
                        getString(R.string.incall_multi_merge)
                    )
                ) { _, which ->
                    if (which == 0) CallStateCoordinator.swapCalls() else CallStateCoordinator.mergeCalls()
                }
                .show()
        } else {
            CallStateCoordinator.swapCalls()
        }
    }

    private fun observeCallState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    CallStateCoordinator.activeCall.collect { snapshot ->
                        if (snapshot == null || snapshot.state == ActiveCallState.DISCONNECTED) {
                            releaseProximityLock()
                            finish()
                            return@collect
                        }
                        renderSnapshot(snapshot)
                        updateProximityLock(snapshot)
                    }
                }
                launch {
                    while (isActive) {
                        val snapshot = CallStateCoordinator.activeCall.value
                        if (snapshot != null && snapshot.state == ActiveCallState.ACTIVE) {
                            val connectedAt = snapshot.connectedAtMs ?: snapshot.startedAtMs
                            val elapsedSec = ((System.currentTimeMillis() - connectedAt) / 1000L).coerceAtLeast(0L)
                            binding.tvCallStatus.text = formatDuration(elapsedSec)
                        }
                        delay(500L)
                    }
                }
            }
        }
    }

    private fun renderSnapshot(snapshot: ActiveCallSnapshot) {
        val id = snapshot.callerIdentity
        val isSpamOrBlocked = id.isSpam || id.isBlocked

        binding.tvInCallName.text = id.displayName
        binding.tvInCallNumber.text = snapshot.rawNumber.ifBlank { getString(R.string.private_number) }
        binding.tvInCallAvatar.text = id.displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "?"

        if (!snapshot.simSlotLabel.isNullOrBlank()) {
            binding.tvSimBadge.visibility = View.VISIBLE
            binding.tvSimBadge.text = snapshot.simSlotLabel
        } else {
            binding.tvSimBadge.visibility = View.GONE
        }

        if (!snapshot.secondaryCallLabel.isNullOrBlank()) {
            binding.tvSecondaryCallBanner.visibility = View.VISIBLE
            binding.tvSecondaryCallBanner.text = getString(R.string.incall_secondary_tap, snapshot.secondaryCallLabel)
        } else {
            binding.tvSecondaryCallBanner.visibility = View.GONE
        }
        binding.swapContainer.visibility = if (snapshot.canSwapCalls) View.VISIBLE else View.GONE

        binding.inCallRoot.setBackgroundResource(
            if (isSpamOrBlocked) R.drawable.bg_incall_spam_gradient else R.drawable.bg_incall_gradient
        )
        binding.tvInCallAvatar.backgroundTintList = ContextCompat.getColorStateList(
            this,
            if (isSpamOrBlocked) R.color.callapp_spam_red else R.color.callapp_primary_blue
        )

        val primaryTextColor = ContextCompat.getColor(
            this,
            if (isSpamOrBlocked) R.color.white else R.color.callapp_dark_slate
        )
        val secondaryTextColor = ContextCompat.getColor(
            this,
            if (isSpamOrBlocked) R.color.white else R.color.callapp_muted_text
        )
        binding.tvInCallName.setTextColor(primaryTextColor)
        binding.tvInCallNumber.setTextColor(secondaryTextColor)
        binding.tvCallStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (isSpamOrBlocked) R.color.white else R.color.callapp_primary_dark
            )
        )
        binding.tvMuteLabel.setTextColor(primaryTextColor)
        binding.tvSpeakerLabel.setTextColor(primaryTextColor)
        binding.tvHoldLabel.setTextColor(primaryTextColor)
        binding.tvKeypadLabel.setTextColor(primaryTextColor)
        binding.tvSwapLabel.setTextColor(primaryTextColor)
        binding.tvRejectLabel.setTextColor(primaryTextColor)
        binding.tvSmsLabel.setTextColor(primaryTextColor)
        binding.tvAnswerLabel.setTextColor(primaryTextColor)

        if (isSpamOrBlocked) {
            binding.tvInCallBadge.text = getString(R.string.detail_badge_spam, id.spamScore)
            binding.tvInCallBadge.setTextColor(ContextCompat.getColor(this, R.color.incoming_gradient_top_spam))
            binding.spamIndicationRow.visibility = View.VISIBLE
            binding.tvSpamIndication.text = id.heuristicSignals.firstOrNull() ?: id.subtitle
        } else {
            val verifiedSuffix = if (id.verificationStatus == CallerVerificationStatus.VERIFIED_PASS) {
                getString(R.string.incall_verified_suffix)
            } else ""
            binding.tvInCallBadge.text = "${id.lookupSource.localizedLabel(this)}$verifiedSuffix • ${id.subtitle}"
            binding.tvInCallBadge.setTextColor(ContextCompat.getColor(this, R.color.callapp_primary_blue))
            binding.spamIndicationRow.visibility = View.GONE
        }

        val isRinging = snapshot.state == ActiveCallState.RINGING
        binding.ringingActionsRow.visibility = if (isRinging) View.VISIBLE else View.GONE
        binding.activeControlsRow.visibility = if (isRinging) View.GONE else View.VISIBLE
        binding.activeHangupRow.visibility = if (isRinging) View.GONE else View.VISIBLE

        if (snapshot.state != ActiveCallState.ACTIVE) {
            binding.tvCallStatus.text = when (snapshot.state) {
                ActiveCallState.RINGING -> getString(R.string.call_type_incoming)
                ActiveCallState.DIALING -> getString(R.string.incall_status_dialing)
                ActiveCallState.CONNECTING -> getString(R.string.incall_status_connecting)
                ActiveCallState.HOLDING -> getString(R.string.incall_status_holding)
                ActiveCallState.DISCONNECTED -> getString(R.string.incall_status_ended)
                ActiveCallState.ACTIVE -> "00:00"
            }
        }

        binding.btnMute.setImageResource(
            if (snapshot.isMuted) R.drawable.ic_incall_mic_on else R.drawable.ic_incall_mic
        )
        binding.tvMuteLabel.text = getString(if (snapshot.isMuted) R.string.incall_muted else R.string.incall_mute)

        binding.btnSpeaker.setImageResource(
            if (snapshot.audioRoute != AudioRouteOption.EARPIECE) {
                R.drawable.ic_incall_speaker_on
            } else {
                R.drawable.ic_incall_speaker
            }
        )
        binding.tvSpeakerLabel.text = snapshot.audioRoute.localizedLabel(this)

        binding.btnHold.setImageResource(
            if (snapshot.isHolding) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause
        )
        binding.tvHoldLabel.text = getString(if (snapshot.isHolding) R.string.incall_resume else R.string.incall_hold)
    }

    private fun formatDuration(totalSeconds: Long): String {
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%02d:%02d".format(minutes, seconds)
    }
}
