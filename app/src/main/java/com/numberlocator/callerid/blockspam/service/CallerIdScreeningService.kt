package com.numberlocator.callerid.blockspam.service

import android.os.Build
import android.provider.Settings
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.Connection
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.domain.model.CallRecord
import com.numberlocator.callerid.blockspam.domain.model.CallRecordType
import com.numberlocator.callerid.blockspam.domain.model.CallerVerificationStatus
import java.util.UUID

/**
 * Screens incoming calls purely offline using CallScreeningEvaluator, STIR/SHAKEN, CNAP, and Regex rules.
 */
class CallerIdScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        if (callDetails.callDirection != Call.Details.DIRECTION_INCOMING) {
            respondToCall(callDetails, CallResponse.Builder().build())
            return
        }

        val rawNumber = callDetails.handle?.schemeSpecificPart.orEmpty()
        val cnapName = callDetails.callerDisplayName
        val verificationStatus = extractVerificationStatus(callDetails)

        val repo = CallerIdApplication.get().repository
        val decision = repo.evaluateIncomingCall(
            rawNumber = rawNumber,
            cnapDisplayName = cnapName,
            verificationStatus = verificationStatus
        )

        if (decision.shouldBlock) {
            CallStateCoordinator.markCallScreenedBlocked(rawNumber)
            repo.recordCallEvent(
                CallRecord(
                    id = UUID.randomUUID().toString(),
                    rawNumber = rawNumber,
                    displayName = decision.identity.displayName,
                    callType = CallRecordType.BLOCKED,
                    timestampMs = System.currentTimeMillis(),
                    durationSeconds = 0,
                    isSpam = true,
                    note = decision.reason.orEmpty()
                )
            )
            val currentSettings = repo.settings.value
            val responseBuilder = CallResponse.Builder()
            if (currentSettings.blockSilenceOnly) {
                responseBuilder
                    .setDisallowCall(false)
                    .setRejectCall(false)
                    .setSilenceCall(true)
                    .setSkipNotification(false)
            } else {
                responseBuilder
                    .setDisallowCall(true)
                    .setRejectCall(true)
                    .setSkipNotification(true)
            }
            respondToCall(callDetails, responseBuilder.build())
            if (currentSettings.notifyBlockedCalls) {
                CallNotificationHelper.showBlockedCallNotification(
                    context = this,
                    rawNumber = rawNumber,
                    displayName = decision.identity.displayName,
                    reason = decision.reason.orEmpty()
                )
            }
            return
        }

        respondToCall(callDetails, CallResponse.Builder().build())

        val settings = repo.settings.value
        if (settings.overlayEnabled &&
            !settings.privateModeEnabled &&
            !repo.isIncognito(rawNumber) &&
            !CallStateCoordinator.isInCallServiceBound() &&
            Settings.canDrawOverlays(this)
        ) {
            CallerIdOverlayService.show(
                context = this,
                rawNumber = rawNumber,
                cnapDisplayName = cnapName,
                verificationStatus = verificationStatus
            )
        }
    }

    private fun extractVerificationStatus(details: Call.Details): CallerVerificationStatus {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return CallerVerificationStatus.UNKNOWN
        }
        return when (details.callerNumberVerificationStatus) {
            Connection.VERIFICATION_STATUS_PASSED -> CallerVerificationStatus.VERIFIED_PASS
            Connection.VERIFICATION_STATUS_FAILED -> CallerVerificationStatus.VERIFIED_FAIL
            Connection.VERIFICATION_STATUS_NOT_VERIFIED -> CallerVerificationStatus.NOT_VERIFIED
            else -> CallerVerificationStatus.UNKNOWN
        }
    }
}
