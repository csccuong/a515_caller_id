package com.numberlocator.callerid.blockspam.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.databinding.ViewCallerOverlayBinding
import com.numberlocator.callerid.blockspam.domain.model.CallerIdentity
import com.numberlocator.callerid.blockspam.domain.model.CallerVerificationStatus
import com.numberlocator.callerid.blockspam.ui.main.MainActivity
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import com.numberlocator.callerid.blockspam.util.LocaleHelper
import com.numberlocator.callerid.blockspam.util.LocalizedLabels.localizedLabel

/**
 * Displays a draggable floating Caller ID overlay during incoming calls (with Answer/Decline/SMS/Block)
 * and transitions into a compact During-Call card while on an active call on the stock dialer.
 */
class CallerIdOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var overlayBinding: ViewCallerOverlayBinding? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISMISS -> {
                removeOverlay()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SHOW, ACTION_SHOW_DURING_CALL -> {
                if (!Settings.canDrawOverlays(this)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startOverlayForeground()
                val rawNumber = intent.getStringExtra(EXTRA_NUMBER).orEmpty()
                val cnap = intent.getStringExtra(EXTRA_CNAP)
                val verificationName = intent.getStringExtra(EXTRA_VERIFICATION)
                val isDuringCall = intent.action == ACTION_SHOW_DURING_CALL
                val verificationStatus = runCatching {
                    CallerVerificationStatus.valueOf(verificationName.orEmpty())
                }.getOrDefault(CallerVerificationStatus.UNKNOWN)

                val repo = CallerIdApplication.get().repository
                val identity = repo.lookupCaller(
                    rawNumber = rawNumber,
                    cnapDisplayName = cnap,
                    verificationStatus = verificationStatus
                )
                val savedNote = repo.getCallerNote(rawNumber)
                showOrUpdateOverlay(identity, savedNote, isDuringCall)
            }
        }
        return START_NOT_STICKY
    }

    private fun startOverlayForeground() {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(
            this,
            CallerIdApplication.CHANNEL_CALLER_ID_OVERLAY
        )
            .setSmallIcon(R.drawable.ic_caller_shield)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.overlay_notification_text))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showOrUpdateOverlay(
        identity: CallerIdentity,
        savedNote: String,
        isDuringCall: Boolean
    ) {
        val wm = windowManager ?: (getSystemService(WINDOW_SERVICE) as WindowManager).also {
            windowManager = it
        }

        if (overlayBinding == null) {
            val binding = ViewCallerOverlayBinding.inflate(LayoutInflater.from(this))
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = 140
            }

            setupDragHandle(binding.overlayHeaderBar, params, wm)
            wm.addView(binding.root, params)
            overlayBinding = binding
            layoutParams = params
        }

        val binding = overlayBinding ?: return
        binding.tvOverlayName.text = identity.displayName
        binding.tvOverlayNumber.text = identity.rawNumber.ifBlank { getString(R.string.private_number) }
        binding.tvOverlaySubtitle.text = if (isDuringCall) {
            getString(R.string.overlay_during_call, identity.subtitle)
        } else {
            identity.subtitle
        }
        binding.tvOverlaySource.text = identity.lookupSource.localizedLabel(this)
        binding.tvOverlayAvatar.text = identity.displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "?"

        if (savedNote.isNotBlank()) {
            binding.tvOverlaySavedNote.visibility = View.VISIBLE
            binding.tvOverlaySavedNote.text = getString(R.string.overlay_saved_note, savedNote)
        } else {
            binding.tvOverlaySavedNote.visibility = View.GONE
        }

        val isWarning = identity.isSpam || identity.isBlocked
        binding.overlayHeaderBar.setBackgroundResource(
            if (isWarning) R.drawable.bg_callapp_overlay_header_spam else R.drawable.bg_callapp_overlay_header
        )
        binding.tvOverlayAvatar.backgroundTintList = ContextCompat.getColorStateList(
            this,
            if (isWarning) R.color.callapp_spam_red else R.color.callapp_primary_blue
        )
        binding.tvSpamBadge.visibility = if (identity.isSpam) View.VISIBLE else View.GONE
        binding.tvSpamBadge.text = getString(R.string.spam_score_badge, identity.spamScore)

        val canAnswerDirect = !isDuringCall && (
            CallStateCoordinator.isInCallServiceBound() || hasAnswerPermission()
            )
        binding.btnOverlayAnswer.visibility = if (canAnswerDirect) View.VISIBLE else View.GONE

        val canEndDirect = CallStateCoordinator.isInCallServiceBound() || hasAnswerPermission()
        binding.btnOverlayDecline.visibility = if (canEndDirect) View.VISIBLE else View.GONE
        binding.btnOverlayDecline.text = getString(if (isDuringCall) R.string.overlay_hang_up else R.string.incall_decline)

        binding.btnOverlaySmsOrDetail.text = getString(if (isDuringCall) R.string.overlay_detail_note else R.string.action_sms)

        binding.btnOverlayClose.setOnClickListener {
            removeOverlay()
            stopSelf()
        }

        binding.overlayHeaderBar.setOnClickListener {
            if (CallStateCoordinator.isInCallServiceBound() && CallStateCoordinator.activeCall.value != null) {
                CallStateCoordinator.openInCallScreenIfActive()
            } else if (identity.rawNumber.isNotBlank()) {
                openDetailInMainActivity(identity.rawNumber)
            }
            if (isDuringCall) {
                removeOverlay()
                stopSelf()
            }
        }

        binding.btnOverlayAnswer.setOnClickListener {
            answerCurrentCall()
            removeOverlay()
            stopSelf()
        }

        binding.btnOverlayDecline.setOnClickListener {
            endOrRejectCurrentCall()
            removeOverlay()
            stopSelf()
        }

        binding.btnOverlaySmsOrDetail.setOnClickListener {
            if (isDuringCall) {
                if (identity.rawNumber.isNotBlank()) {
                    openDetailInMainActivity(identity.rawNumber)
                }
            } else {
                val quickText = CallerIdApplication.get().repository.settings.value
                    .quickSmsTemplates.firstOrNull()
                    ?: getString(R.string.overlay_default_busy_sms)
                endOrRejectCurrentCall(quickText)
                if (identity.rawNumber.isNotBlank()) {
                    CallActionHelper.openSmsComposer(this, identity.rawNumber, quickText)
                }
            }
            removeOverlay()
            stopSelf()
        }

        binding.btnOverlayBlock.setOnClickListener {
            CallerIdApplication.get().repository.blockNumber(identity.rawNumber, identity.displayName)
            CallerIdApplication.get().repository.reportSpam(
                identity.rawNumber,
                identity.displayName,
                identity.category ?: getString(R.string.overlay_report_category)
            )
            endOrRejectCurrentCall()
            Toast.makeText(this, R.string.blocked_and_reported_toast, Toast.LENGTH_SHORT).show()
            removeOverlay()
            stopSelf()
        }
    }

    private fun openDetailInMainActivity(rawNumber: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(MainActivity.EXTRA_OPEN_CALLER_DETAIL, rawNumber)
        }
        runCatching { startActivity(intent) }
    }

    private fun hasAnswerPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS) ==
            PackageManager.PERMISSION_GRANTED
    }

    @Suppress("DEPRECATION")
    private fun answerCurrentCall() {
        if (CallStateCoordinator.isInCallServiceBound() && CallStateCoordinator.activeCall.value != null) {
            CallStateCoordinator.answerCall()
            CallStateCoordinator.openInCallScreenIfActive()
            return
        }
        if (hasAnswerPermission()) {
            runCatching {
                getSystemService(TelecomManager::class.java)?.acceptRingingCall()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun endOrRejectCurrentCall(smsReason: String? = null) {
        if (CallStateCoordinator.isInCallServiceBound() && CallStateCoordinator.activeCall.value != null) {
            CallStateCoordinator.rejectOrHangupCall(smsReason)
            return
        }
        if (hasAnswerPermission()) {
            runCatching {
                getSystemService(TelecomManager::class.java)?.endCall()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragHandle(
        view: View,
        params: WindowManager.LayoutParams,
        wm: WindowManager
    ) {
        var initialY = 0
        var initialTouchY = 0f
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialY = params.y
                    initialTouchY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    runCatching { wm.updateViewLayout(view, params) }
                    true
                }
                else -> false
            }
        }
    }

    private fun removeOverlay() {
        val root = overlayBinding?.root ?: return
        runCatching { windowManager?.removeView(root) }
        overlayBinding = null
        layoutParams = null
    }

    override fun onDestroy() {
        removeOverlay()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_SHOW = "com.numberlocator.callerid.blockspam.ACTION_SHOW_OVERLAY"
        private const val ACTION_SHOW_DURING_CALL = "com.numberlocator.callerid.blockspam.ACTION_SHOW_DURING_CALL_OVERLAY"
        private const val ACTION_DISMISS = "com.numberlocator.callerid.blockspam.ACTION_DISMISS_OVERLAY"
        private const val EXTRA_NUMBER = "extra_number"
        private const val EXTRA_CNAP = "extra_cnap"
        private const val EXTRA_VERIFICATION = "extra_verification"
        private const val NOTIFICATION_ID = 4102

        fun show(
            context: Context,
            rawNumber: String,
            cnapDisplayName: String? = null,
            verificationStatus: CallerVerificationStatus = CallerVerificationStatus.UNKNOWN
        ) {
            val intent = Intent(context, CallerIdOverlayService::class.java).apply {
                action = ACTION_SHOW
                putExtra(EXTRA_NUMBER, rawNumber)
                putExtra(EXTRA_CNAP, cnapDisplayName)
                putExtra(EXTRA_VERIFICATION, verificationStatus.name)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun showDuringCall(
            context: Context,
            rawNumber: String,
            cnapDisplayName: String? = null,
            verificationStatus: CallerVerificationStatus = CallerVerificationStatus.UNKNOWN
        ) {
            val intent = Intent(context, CallerIdOverlayService::class.java).apply {
                action = ACTION_SHOW_DURING_CALL
                putExtra(EXTRA_NUMBER, rawNumber)
                putExtra(EXTRA_CNAP, cnapDisplayName)
                putExtra(EXTRA_VERIFICATION, verificationStatus.name)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun dismiss(context: Context) {
            runCatching {
                context.stopService(Intent(context, CallerIdOverlayService::class.java))
            }
        }
    }
}
