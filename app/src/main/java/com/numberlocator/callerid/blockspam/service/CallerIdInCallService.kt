package com.numberlocator.callerid.blockspam.service

import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.InCallService

/**
 * Handles active call UI when the app holds ROLE_DIALER.
 */
class CallerIdInCallService : InCallService() {

    override fun onBind(intent: Intent?): IBinder? {
        CallStateCoordinator.attachInCallService(this)
        return super.onBind(intent)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        CallStateCoordinator.attachInCallService(null)
        return super.onUnbind(intent)
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        CallStateCoordinator.onTelecomCallAdded(call)
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        CallStateCoordinator.onTelecomCallRemoved(call)
    }

    @Suppress("DEPRECATION")
    @Deprecated("Required for API 29-33 CallAudioState support")
    override fun onCallAudioStateChanged(audioState: CallAudioState) {
        super.onCallAudioStateChanged(audioState)
        CallStateCoordinator.onAudioStateChanged(audioState)
    }

    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
        super.onCallEndpointChanged(callEndpoint)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            CallStateCoordinator.onEndpointChanged(callEndpoint)
        }
    }

    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) {
        super.onAvailableCallEndpointsChanged(availableEndpoints)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            CallStateCoordinator.onAvailableEndpointsChanged(availableEndpoints)
        }
    }

    override fun onMuteStateChanged(isMuted: Boolean) {
        super.onMuteStateChanged(isMuted)
        CallStateCoordinator.onMuteChanged(isMuted)
    }
}
