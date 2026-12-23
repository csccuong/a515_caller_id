package com.numberlocator.callerid.blockspam.service

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.OutcomeReceiver
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.CallEndpointException
import android.telecom.Connection
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.ads.AdsManager
import com.numberlocator.callerid.blockspam.data.repository.CallerDataRepository
import com.numberlocator.callerid.blockspam.domain.model.ActiveCallSnapshot
import com.numberlocator.callerid.blockspam.domain.model.ActiveCallState
import com.numberlocator.callerid.blockspam.domain.model.AudioRouteOption
import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.domain.model.CallRecordType
import com.numberlocator.callerid.blockspam.domain.model.CallerIdentity
import com.numberlocator.callerid.blockspam.domain.model.CallerVerificationStatus
import com.numberlocator.callerid.blockspam.domain.phone.PhoneNormalizer
import com.numberlocator.callerid.blockspam.ui.incall.InCallActivity
import com.numberlocator.callerid.blockspam.ui.postcall.PostCallActivity
import com.numberlocator.callerid.blockspam.util.PermissionHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

/**
 * Coordinates call lifecycle across CallScreeningService, InCallService,
 * PhoneStateReceiver fallback, CallerIdOverlayService, InCallActivity, and PostCallActivity.
 */
object CallStateCoordinator {

    private data class CallMetadata(
        val rawNumber: String,
        val isIncoming: Boolean,
        val identity: CallerIdentity,
        val simSlotLabel: String?,
        var connectedAtMs: Long? = null
    )

    private lateinit var appContext: Context
    private lateinit var repository: CallerDataRepository

    private val mainHandler = Handler(Looper.getMainLooper())
    private var inCallService: CallerIdInCallService? = null
    private var primaryCall: Call? = null
    private val trackedCalls = mutableListOf<Call>()
    private val callCallbacks = mutableMapOf<Call, Call.Callback>()
    private val callMetaMap = mutableMapOf<Call, CallMetadata>()

    private var currentEndpoint: CallEndpoint? = null
    private var availableEndpoints: List<CallEndpoint> = emptyList()

    private var textToSpeech: TextToSpeech? = null
    private var ttsReady: Boolean = false
    private var lastAnnouncedCall: Call? = null

    private var lastScreenedBlockedNumber: String? = null
    private var lastScreenedBlockedAtMs: Long = 0L

    private var lastReceiverState: String? = null
    private var lastReceiverNumber: String? = null
    private var receiverCallConnectedAtMs: Long? = null
    private var lastPostCallHandledAtMs: Long = 0L

    private val _activeCall = MutableStateFlow<ActiveCallSnapshot?>(null)
    val activeCall: StateFlow<ActiveCallSnapshot?> = _activeCall.asStateFlow()

    fun initialize(context: Context, repo: CallerDataRepository) {
        appContext = context.applicationContext
        repository = repo
    }

    fun attachInCallService(service: CallerIdInCallService?) {
        inCallService = service
        if (service == null) {
            currentEndpoint = null
            availableEndpoints = emptyList()
        }
    }

    fun isInCallServiceBound(): Boolean = inCallService != null

    fun markCallScreenedBlocked(rawNumber: String) {
        lastScreenedBlockedNumber = rawNumber
        lastScreenedBlockedAtMs = System.currentTimeMillis()
    }

    private fun wasRecentlyBlockedByScreening(rawNumber: String): Boolean {
        val prev = lastScreenedBlockedNumber ?: return false
        if (System.currentTimeMillis() - lastScreenedBlockedAtMs > 8_000L) return false
        val s = repository.settings.value
        return PhoneNormalizer.isSameNumber(prev, rawNumber, s.defaultCountryCode, s.defaultRegionCode) ||
            (PhoneNormalizer.isPrivateOrHidden(prev) && PhoneNormalizer.isPrivateOrHidden(rawNumber))
    }

    fun openInCallScreenIfActive() {
        if (_activeCall.value != null) {
            CallerIdOverlayService.dismiss(appContext)
            launchInCallScreen()
        }
    }

    fun onTelecomCallAdded(call: Call) {
        if (call in trackedCalls) return
        trackedCalls.add(call)
        AdsManager.disableAOA()

        val rawNumber = call.details?.handle?.schemeSpecificPart.orEmpty()
        val cnapName = call.details?.callerDisplayName
        val verificationStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            when (call.details?.callerNumberVerificationStatus) {
                Connection.VERIFICATION_STATUS_PASSED -> CallerVerificationStatus.VERIFIED_PASS
                Connection.VERIFICATION_STATUS_FAILED -> CallerVerificationStatus.VERIFIED_FAIL
                Connection.VERIFICATION_STATUS_NOT_VERIFIED -> CallerVerificationStatus.NOT_VERIFIED
                else -> CallerVerificationStatus.UNKNOWN
            }
        } else {
            CallerVerificationStatus.UNKNOWN
        }

        val rawState = readTelecomState(call)
        val isIncoming = call.details?.callDirection == Call.Details.DIRECTION_INCOMING ||
            rawState == Call.STATE_RINGING
        val mappedState = mapTelecomState(rawState)
        val identity = repository.lookupCaller(
            rawNumber = rawNumber,
            cnapDisplayName = cnapName,
            verificationStatus = verificationStatus
        )
        val simLabel = resolveSimLabel(call)

        callMetaMap[call] = CallMetadata(
            rawNumber = rawNumber,
            isIncoming = isIncoming,
            identity = identity,
            simSlotLabel = simLabel,
            connectedAtMs = if (mappedState == ActiveCallState.ACTIVE) System.currentTimeMillis() else null
        )

        val callback = object : Call.Callback() {
            override fun onStateChanged(updatedCall: Call, state: Int) {
                handleTelecomStateChanged(updatedCall, state)
            }
        }
        callCallbacks[call] = callback
        call.registerCallback(callback)

        if (primaryCall == null || rawState == Call.STATE_RINGING) {
            primaryCall = call
        }

        refreshActiveSnapshot()
        if (mappedState == ActiveCallState.RINGING) {
            maybeSpeakCallerName(call, identity)
        }

        val settings = repository.settings.value
        val showFloatingWhenUnlocked = mappedState == ActiveCallState.RINGING &&
            settings.popupOverlayWhenUnlocked &&
            settings.overlayEnabled &&
            !settings.privateModeEnabled &&
            !repository.isIncognito(rawNumber) &&
            Settings.canDrawOverlays(appContext) &&
            isDeviceUnlockedAndAwake()

        if (showFloatingWhenUnlocked) {
            CallerIdOverlayService.show(
                context = appContext,
                rawNumber = rawNumber,
                cnapDisplayName = cnapName,
                verificationStatus = verificationStatus
            )
        } else {
            CallerIdOverlayService.dismiss(appContext)
            launchInCallScreen()
        }
    }

    private fun isDeviceUnlockedAndAwake(): Boolean {
        val km = appContext.getSystemService(KeyguardManager::class.java)
        val pm = appContext.getSystemService(PowerManager::class.java)
        val unlocked = km?.isKeyguardLocked == false
        val awake = pm?.isInteractive == true
        return unlocked && awake
    }

    fun onTelecomCallRemoved(call: Call) {
        if (call in trackedCalls) {
            finalizeTelecomCall(call)
        }
    }

    @Suppress("DEPRECATION")
    fun onAudioStateChanged(audioState: CallAudioState) {
        val current = _activeCall.value ?: return
        val activeRoute = when (audioState.route) {
            CallAudioState.ROUTE_SPEAKER -> AudioRouteOption.SPEAKER
            CallAudioState.ROUTE_BLUETOOTH -> AudioRouteOption.BLUETOOTH
            CallAudioState.ROUTE_WIRED_HEADSET -> AudioRouteOption.WIRED_HEADSET
            else -> AudioRouteOption.EARPIECE
        }
        val mask = audioState.supportedRouteMask
        val routes = buildList {
            add(AudioRouteOption.EARPIECE)
            if ((mask and CallAudioState.ROUTE_SPEAKER) != 0) add(AudioRouteOption.SPEAKER)
            if ((mask and CallAudioState.ROUTE_BLUETOOTH) != 0) add(AudioRouteOption.BLUETOOTH)
            if ((mask and CallAudioState.ROUTE_WIRED_HEADSET) != 0) add(AudioRouteOption.WIRED_HEADSET)
        }
        _activeCall.value = current.copy(
            isMuted = audioState.isMuted,
            isSpeakerOn = activeRoute == AudioRouteOption.SPEAKER,
            audioRoute = activeRoute,
            availableAudioRoutes = routes
        )
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun onEndpointChanged(callEndpoint: CallEndpoint) {
        currentEndpoint = callEndpoint
        val current = _activeCall.value ?: return
        val route = mapEndpointType(callEndpoint.endpointType)
        _activeCall.value = current.copy(
            audioRoute = route,
            isSpeakerOn = route == AudioRouteOption.SPEAKER
        )
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun onAvailableEndpointsChanged(endpoints: List<CallEndpoint>) {
        availableEndpoints = endpoints
        val current = _activeCall.value ?: return
        val routes = endpoints.map { mapEndpointType(it.endpointType) }.distinct()
            .ifEmpty { listOf(AudioRouteOption.EARPIECE, AudioRouteOption.SPEAKER) }
        _activeCall.value = current.copy(availableAudioRoutes = routes)
    }

    fun onMuteChanged(isMuted: Boolean) {
        val current = _activeCall.value ?: return
        _activeCall.value = current.copy(isMuted = isMuted)
    }

    fun onReceiverPhoneState(stateExtra: String?, incomingNumber: String?) {
        // Skip fallback overlay when our full InCallService owns the call UI
        if (isInCallServiceBound() && _activeCall.value != null) return

        val settings = repository.settings.value
        when (stateExtra) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                AdsManager.disableAOA()
                val incoming = incomingNumber?.trim().orEmpty()
                val wasAlreadyRinging = lastReceiverState == TelephonyManager.EXTRA_STATE_RINGING
                lastReceiverState = stateExtra
                if (!wasAlreadyRinging) {
                    receiverCallConnectedAtMs = null
                }

                // Android 9+ sends two RINGING broadcasts (one empty/null, one with number).
                if (incoming.isNotEmpty() && incoming != lastReceiverNumber) {
                    if (wasRecentlyBlockedByScreening(incoming)) {
                        return
                    }
                    lastReceiverNumber = incoming
                    val decision = repository.evaluateIncomingCall(incoming)
                    if (decision.shouldBlock) {
                        // Fallback rejection when CallScreening role is not held yet.
                        if (!PermissionHelper.isCallScreeningRoleHeld(appContext) &&
                            !settings.blockSilenceOnly &&
                            rejectRingingViaTelecomFallback()
                        ) {
                            markCallScreenedBlocked(incoming)
                            repository.recordCallEvent(
                                CallRecord(
                                    id = UUID.randomUUID().toString(),
                                    rawNumber = incoming,
                                    displayName = decision.identity.displayName,
                                    callType = CallRecordType.BLOCKED,
                                    timestampMs = System.currentTimeMillis(),
                                    durationSeconds = 0,
                                    isSpam = true,
                                    note = decision.reason.orEmpty()
                                )
                            )
                            lastPostCallHandledAtMs = System.currentTimeMillis()
                            lastReceiverNumber = null
                            if (settings.notifyBlockedCalls) {
                                CallNotificationHelper.showBlockedCallNotification(
                                    context = appContext,
                                    rawNumber = incoming,
                                    displayName = decision.identity.displayName,
                                    reason = decision.reason.orEmpty()
                                )
                            }
                            return
                        }
                    }

                    if (!decision.shouldBlock &&
                        !settings.privateModeEnabled &&
                        !repository.isIncognito(incoming) &&
                        settings.overlayEnabled &&
                        Settings.canDrawOverlays(appContext)
                    ) {
                        CallerIdOverlayService.show(appContext, incoming)
                    }
                    if (!decision.shouldBlock && !settings.privateModeEnabled) {
                        maybeSpeakCallerName(null, decision.identity)
                    }
                }
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                stopTts()
                val wasRinging = lastReceiverState == TelephonyManager.EXTRA_STATE_RINGING
                if (wasRinging) {
                    receiverCallConnectedAtMs = System.currentTimeMillis()
                    val num = lastReceiverNumber
                    if (!num.isNullOrBlank() &&
                        !settings.privateModeEnabled &&
                        !repository.isIncognito(num) &&
                        settings.overlayEnabled &&
                        Settings.canDrawOverlays(appContext)
                    ) {
                        CallerIdOverlayService.showDuringCall(appContext, num)
                    }
                }
                lastReceiverState = stateExtra
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                stopTts()
                CallerIdOverlayService.dismiss(appContext)
                if (trackedCalls.isEmpty()) {
                    AdsManager.enableAOA()
                }
                val prevNumber = lastReceiverNumber
                val prevState = lastReceiverState
                val connectedAt = receiverCallConnectedAtMs

                lastReceiverState = null
                lastReceiverNumber = null
                receiverCallConnectedAtMs = null

                var recordedDirectly = false
                if (!prevNumber.isNullOrBlank() && prevState != null) {
                    val isIncognito = repository.isIncognito(prevNumber)
                    if (!isIncognito) {
                        val durationSec = if (connectedAt != null) {
                            ((System.currentTimeMillis() - connectedAt) / 1000L).toInt().coerceAtLeast(1)
                        } else 0
                        val callType = if (connectedAt != null) CallRecordType.INCOMING else CallRecordType.MISSED
                        val identity = repository.lookupCaller(prevNumber)
                        val record = CallRecord(
                            id = UUID.randomUUID().toString(),
                            rawNumber = prevNumber,
                            displayName = identity.displayName,
                            callType = callType,
                            timestampMs = System.currentTimeMillis(),
                            durationSeconds = durationSec,
                            isSpam = identity.isSpam
                        )
                        repository.recordCallEvent(record)
                        recordedDirectly = true
                        if (callType == CallRecordType.MISSED && settings.notifyMissedCalls) {
                            CallNotificationHelper.showMissedCallNotification(appContext, record)
                        }
                        if (shouldLaunchPostCall(identity.isSavedContact)) {
                            lastPostCallHandledAtMs = System.currentTimeMillis()
                            launchPostCallScreen(record.id)
                        }
                    }
                }

                // Sync device CallLog after Android flushes it (~900ms) so OUTGOING calls and
                // number-withheld calls still appear cleanly without duplicates.
                mainHandler.postDelayed({
                    syncAfterSystemCallEnded(hadCapturedNumber = recordedDirectly)
                }, 900L)
            }
        }
    }

    private fun syncAfterSystemCallEnded(hadCapturedNumber: Boolean) {
        val added = repository.syncDeviceCallLogs()
        if (hadCapturedNumber || added <= 0) return

        val now = System.currentTimeMillis()
        if (now - lastPostCallHandledAtMs < 6_000L) return

        val latest = repository.callHistory.value.firstOrNull() ?: return
        if (now - latest.timestampMs > 25_000L) return
        if (latest.callType == CallRecordType.BLOCKED || repository.isIncognito(latest.rawNumber)) return

        val settings = repository.settings.value
        val identity = repository.lookupCaller(latest.rawNumber)
        if (latest.callType == CallRecordType.MISSED && settings.notifyMissedCalls) {
            CallNotificationHelper.showMissedCallNotification(appContext, latest)
        }
        if (shouldLaunchPostCall(identity.isSavedContact)) {
            lastPostCallHandledAtMs = now
            launchPostCallScreen(latest.id)
        }
    }

    @Suppress("DEPRECATION")
    private fun rejectRingingViaTelecomFallback(): Boolean {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.ANSWER_PHONE_CALLS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return runCatching {
            appContext.getSystemService(TelecomManager::class.java)?.endCall() ?: false
        }.getOrDefault(false)
    }

    fun answerCall() {
        stopTts()
        CallerIdOverlayService.dismiss(appContext)
        val call = primaryCall ?: return
        if (mapTelecomState(readTelecomState(call)) == ActiveCallState.RINGING) {
            call.answer(VideoProfile.STATE_AUDIO_ONLY)
            launchInCallScreen()
        }
    }

    fun rejectOrHangupCall(rejectReason: String? = null) {
        stopTts()
        CallerIdOverlayService.dismiss(appContext)
        val call = primaryCall ?: return
        if (mapTelecomState(readTelecomState(call)) == ActiveCallState.RINGING) {
            call.reject(!rejectReason.isNullOrBlank(), rejectReason)
        } else {
            call.disconnect()
        }
    }

    fun toggleMute() {
        val current = _activeCall.value ?: return
        val nextMuted = !current.isMuted
        inCallService?.setMuted(nextMuted)
        _activeCall.value = current.copy(isMuted = nextMuted)
    }

    fun toggleHold() {
        val call = primaryCall ?: return
        val state = mapTelecomState(readTelecomState(call))
        if (state == ActiveCallState.HOLDING) {
            call.unhold()
        } else if (state == ActiveCallState.ACTIVE) {
            call.hold()
        }
    }

    fun swapCalls() {
        if (trackedCalls.size < 2) return
        val current = primaryCall ?: return
        val other = trackedCalls.firstOrNull { it != current } ?: return
        val currentState = mapTelecomState(readTelecomState(current))
        val otherState = mapTelecomState(readTelecomState(other))
        if (currentState == ActiveCallState.ACTIVE) {
            current.hold()
        }
        if (otherState == ActiveCallState.HOLDING) {
            other.unhold()
        }
        primaryCall = other
        refreshActiveSnapshot()
    }

    fun mergeCalls() {
        val current = primaryCall ?: return
        val other = trackedCalls.firstOrNull { it != current } ?: return
        runCatching { current.conference(other) }
    }

    fun toggleSpeaker() {
        val current = _activeCall.value ?: return
        val target = if (current.isSpeakerOn) AudioRouteOption.EARPIECE else AudioRouteOption.SPEAKER
        setAudioRoute(target)
    }

    fun setAudioRoute(option: AudioRouteOption) {
        val service = inCallService ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val wantedType = when (option) {
                AudioRouteOption.EARPIECE -> CallEndpoint.TYPE_EARPIECE
                AudioRouteOption.SPEAKER -> CallEndpoint.TYPE_SPEAKER
                AudioRouteOption.BLUETOOTH -> CallEndpoint.TYPE_BLUETOOTH
                AudioRouteOption.WIRED_HEADSET -> CallEndpoint.TYPE_WIRED_HEADSET
            }
            val endpoint = availableEndpoints.firstOrNull { it.endpointType == wantedType }
            if (endpoint != null) {
                service.requestCallEndpointChange(
                    endpoint,
                    ContextCompat.getMainExecutor(appContext),
                    object : OutcomeReceiver<Void, CallEndpointException> {
                        override fun onResult(result: Void?) = Unit
                        override fun onError(error: CallEndpointException) = Unit
                    }
                )
            }
        } else {
            val legacyRoute = when (option) {
                AudioRouteOption.SPEAKER -> CallAudioState.ROUTE_SPEAKER
                AudioRouteOption.BLUETOOTH -> CallAudioState.ROUTE_BLUETOOTH
                AudioRouteOption.WIRED_HEADSET -> CallAudioState.ROUTE_WIRED_HEADSET
                AudioRouteOption.EARPIECE -> CallAudioState.ROUTE_WIRED_OR_EARPIECE
            }
            @Suppress("DEPRECATION")
            service.setAudioRoute(legacyRoute)
        }
        _activeCall.value = _activeCall.value?.copy(
            audioRoute = option,
            isSpeakerOn = option == AudioRouteOption.SPEAKER
        )
    }

    fun sendDtmf(digit: Char) {
        val call = primaryCall ?: return
        call.playDtmfTone(digit)
        call.stopDtmfTone()
    }

    private fun handleTelecomStateChanged(call: Call, state: Int) {
        val mapped = mapTelecomState(state)
        val meta = callMetaMap[call]
        if (meta != null && meta.connectedAtMs == null && mapped == ActiveCallState.ACTIVE) {
            meta.connectedAtMs = System.currentTimeMillis()
            stopTts()
            CallerIdOverlayService.dismiss(appContext)
            launchInCallScreen()
        }

        if (mapped == ActiveCallState.DISCONNECTED) {
            finalizeTelecomCall(call)
            return
        }

        if (primaryCall == null || mapped == ActiveCallState.RINGING) {
            primaryCall = call
        }
        refreshActiveSnapshot()
    }

    private fun finalizeTelecomCall(call: Call) {
        stopTts()
        CallerIdOverlayService.dismiss(appContext)
        val meta = callMetaMap.remove(call)
        trackedCalls.remove(call)
        val cb = callCallbacks.remove(call)
        if (cb != null) {
            runCatching { call.unregisterCallback(cb) }
        }
        if (primaryCall == call) {
            primaryCall = trackedCalls.firstOrNull()
        }

        refreshActiveSnapshot()
        if (trackedCalls.isEmpty()) {
            AdsManager.enableAOA()
        }

        if (meta != null && !repository.isIncognito(meta.rawNumber)) {
            val now = System.currentTimeMillis()
            val connectedAt = meta.connectedAtMs
            val durationSec = if (connectedAt != null) {
                ((now - connectedAt) / 1000L).toInt().coerceAtLeast(1)
            } else 0
            val type = when {
                connectedAt != null -> if (meta.isIncoming) CallRecordType.INCOMING else CallRecordType.OUTGOING
                meta.isIncoming -> CallRecordType.MISSED
                else -> CallRecordType.OUTGOING
            }
            val record = CallRecord(
                id = UUID.randomUUID().toString(),
                rawNumber = meta.rawNumber,
                displayName = meta.identity.displayName,
                callType = type,
                timestampMs = now,
                durationSeconds = durationSec,
                isSpam = meta.identity.isSpam
            )
            repository.recordCallEvent(record)
            val settings = repository.settings.value
            if (type == CallRecordType.MISSED && settings.notifyMissedCalls) {
                CallNotificationHelper.showMissedCallNotification(appContext, record)
            }
            if (trackedCalls.isEmpty() && shouldLaunchPostCall(meta.identity.isSavedContact)) {
                lastPostCallHandledAtMs = now
                launchPostCallScreen(record.id)
            }
        }
    }

    private fun shouldLaunchPostCall(isSavedContact: Boolean): Boolean {
        val s = repository.settings.value
        if (!s.postCallEnabled || s.privateModeEnabled) return false
        return if (isSavedContact) s.postCallForContacts else s.postCallForNonContacts
    }

    private fun refreshActiveSnapshot() {
        val primary = primaryCall
        if (primary == null) {
            _activeCall.value = null
            return
        }
        val meta = callMetaMap[primary] ?: return
        val mapped = mapTelecomState(readTelecomState(primary))
        val prev = _activeCall.value
        val other = trackedCalls.firstOrNull { it != primary }
        val otherMeta = other?.let { callMetaMap[it] }
        val secondaryLabel = otherMeta?.let {
            val locCtx = com.numberlocator.callerid.blockspam.util.LocaleHelper.wrapContext(appContext)
            val label = it.identity.displayName.ifBlank { it.rawNumber }
            val stateTag = if (mapTelecomState(readTelecomState(other)) == ActiveCallState.HOLDING) {
                locCtx.getString(R.string.incall_state_holding)
            } else {
                locCtx.getString(R.string.incall_state_waiting)
            }
            "$stateTag: $label"
        }

        val canMerge = other != null && (
            primary.details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true ||
                primary.conferenceableCalls.isNotEmpty()
            )

        _activeCall.value = ActiveCallSnapshot(
            state = mapped,
            rawNumber = meta.rawNumber,
            isIncoming = meta.isIncoming,
            callerIdentity = meta.identity,
            isMuted = prev?.isMuted ?: false,
            isSpeakerOn = prev?.isSpeakerOn ?: false,
            isHolding = mapped == ActiveCallState.HOLDING,
            audioRoute = prev?.audioRoute ?: AudioRouteOption.EARPIECE,
            availableAudioRoutes = prev?.availableAudioRoutes
                ?: listOf(AudioRouteOption.EARPIECE, AudioRouteOption.SPEAKER),
            secondaryCallLabel = secondaryLabel,
            canSwapCalls = other != null,
            canMergeCalls = canMerge,
            simSlotLabel = meta.simSlotLabel,
            startedAtMs = prev?.startedAtMs ?: System.currentTimeMillis(),
            connectedAtMs = meta.connectedAtMs
        )
    }

    private fun resolveSimLabel(call: Call): String? {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_PHONE_STATE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val handle = call.details?.accountHandle ?: return null
        val tm = appContext.getSystemService(TelecomManager::class.java) ?: return null
        return runCatching { tm.getPhoneAccount(handle)?.label?.toString()?.takeIf { it.isNotBlank() } }.getOrNull()
    }

    private fun readTelecomState(call: Call): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            call.details.state
        } else {
            @Suppress("DEPRECATION")
            call.state
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun mapEndpointType(type: Int): AudioRouteOption = when (type) {
        CallEndpoint.TYPE_SPEAKER -> AudioRouteOption.SPEAKER
        CallEndpoint.TYPE_BLUETOOTH -> AudioRouteOption.BLUETOOTH
        CallEndpoint.TYPE_WIRED_HEADSET -> AudioRouteOption.WIRED_HEADSET
        else -> AudioRouteOption.EARPIECE
    }

    private fun maybeSpeakCallerName(call: Call?, identity: CallerIdentity) {
        val settings = repository.settings.value
        if (!settings.speakCallerName || settings.privateModeEnabled) return
        if (call != null && lastAnnouncedCall == call) return
        lastAnnouncedCall = call

        val locCtx = com.numberlocator.callerid.blockspam.util.LocaleHelper.wrapContext(appContext)
        val spokenText = if (identity.displayName.isNotBlank() && identity.displayName != identity.rawNumber) {
            locCtx.getString(R.string.tts_incoming_from_name, identity.displayName)
        } else if (identity.rawNumber.isNotBlank()) {
            locCtx.getString(R.string.tts_incoming_from_number, identity.rawNumber)
        } else {
            locCtx.getString(R.string.tts_incoming_from_private)
        }

        if (textToSpeech == null) {
            textToSpeech = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    textToSpeech?.language = Locale.getDefault()
                    textToSpeech?.speak(spokenText, TextToSpeech.QUEUE_FLUSH, null, "caller_announce")
                }
            }
        } else if (ttsReady) {
            textToSpeech?.speak(spokenText, TextToSpeech.QUEUE_FLUSH, null, "caller_announce")
        }
    }

    private fun stopTts() {
        runCatching { textToSpeech?.stop() }
        lastAnnouncedCall = null
    }

    private fun mapTelecomState(state: Int): ActiveCallState = when (state) {
        Call.STATE_RINGING -> ActiveCallState.RINGING
        Call.STATE_DIALING, Call.STATE_SELECT_PHONE_ACCOUNT -> ActiveCallState.DIALING
        Call.STATE_CONNECTING -> ActiveCallState.CONNECTING
        Call.STATE_ACTIVE -> ActiveCallState.ACTIVE
        Call.STATE_HOLDING -> ActiveCallState.HOLDING
        Call.STATE_DISCONNECTED, Call.STATE_DISCONNECTING -> ActiveCallState.DISCONNECTED
        else -> ActiveCallState.CONNECTING
    }

    private fun launchInCallScreen() {
        val intent = Intent(appContext, InCallActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        appContext.startActivity(intent)
    }

    fun launchPostCallScreen(recordId: String) {
        val intent = Intent(appContext, PostCallActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(PostCallActivity.EXTRA_CALL_RECORD_ID, recordId)
        }
        val canLaunchFromBackground = Settings.canDrawOverlays(appContext)
        if (canLaunchFromBackground && runCatching { appContext.startActivity(intent) }.isSuccess) {
            return
        }

        val started = runCatching { appContext.startActivity(intent) }.isSuccess
        if (!started) {
            postPostCallNotificationFallback(recordId, intent)
        }
    }

    private fun postPostCallNotificationFallback(recordId: String, intent: Intent) {
        if (!CallNotificationHelper.canPostNotifications(appContext)) return
        val record = repository.callHistory.value.firstOrNull { it.id == recordId } ?: return
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            recordId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val locCtx = com.numberlocator.callerid.blockspam.util.LocaleHelper.wrapContext(appContext)
        val notification = NotificationCompat.Builder(appContext, CallerIdApplication.CHANNEL_CALL_ALERTS)
            .setSmallIcon(R.drawable.ic_caller_shield)
            .setContentTitle(record.displayName.ifBlank { record.rawNumber })
            .setContentText(locCtx.getString(R.string.notif_postcall_tap))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        appContext.getSystemService(NotificationManager::class.java)?.notify(recordId.hashCode(), notification)
    }
}
