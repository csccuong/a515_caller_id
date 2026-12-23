package com.numberlocator.callerid.blockspam.util

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.ContactsContract
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.widget.Toast
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.numberlocator.callerid.blockspam.R

data class MessagingAppTarget(
    val packageName: String,
    val label: String
)

object CallActionHelper {

    private val toneGeneratorLock = Any()
    private var sharedToneGenerator: ToneGenerator? = null

    fun placeCall(context: Context, rawNumber: String, phoneAccountHandle: PhoneAccountHandle? = null) {
        val cleaned = rawNumber.trim()
        if (cleaned.isEmpty()) return

        val telUri = Uri.parse("tel:${Uri.encode(cleaned)}")
        val hasCallPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED
        val hasPhoneStatePerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        if (hasCallPerm && phoneAccountHandle == null && hasPhoneStatePerm && context is Activity) {
            val tm = context.getSystemService(TelecomManager::class.java)
            val accounts = runCatching { tm?.callCapablePhoneAccounts.orEmpty() }.getOrDefault(emptyList())
            if (accounts.size > 1 && tm != null && !context.isFinishing && !context.isDestroyed) {
                val labels = accounts.mapIndexed { idx, handle ->
                    val label = runCatching { tm.getPhoneAccount(handle)?.label?.toString() }.getOrNull()
                    if (!label.isNullOrBlank()) label else "SIM ${idx + 1}"
                }.toTypedArray()

                MaterialAlertDialogBuilder(context)
                    .setTitle(context.getString(R.string.action_choose_sim_title, cleaned))
                    .setItems(labels) { _, which ->
                        placeDirectWithHandle(context, telUri, accounts[which])
                    }
                    .setNegativeButton(R.string.action_cancel, null)
                    .show()
                return
            }
        }

        if (phoneAccountHandle != null && hasCallPerm) {
            placeDirectWithHandle(context, telUri, phoneAccountHandle)
            return
        }

        if (hasCallPerm) {
            val callIntent = Intent(Intent.ACTION_CALL, telUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(callIntent) }.isSuccess) return
        }

        val dialIntent = Intent(Intent.ACTION_DIAL, telUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(dialIntent) }
            .onFailure {
                Toast.makeText(context, R.string.action_call_err, Toast.LENGTH_SHORT).show()
            }
    }

    private fun placeDirectWithHandle(context: Context, telUri: Uri, handle: PhoneAccountHandle) {
        val tm = context.getSystemService(TelecomManager::class.java)
        val extras = Bundle().apply {
            putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
        }
        val placedViaTelecom = tm != null && ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED && runCatching {
            tm.placeCall(telUri, extras)
        }.isSuccess
        if (placedViaTelecom) return

        val callIntent = Intent(Intent.ACTION_CALL, telUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
        }
        runCatching { context.startActivity(callIntent) }
            .onFailure {
                Toast.makeText(context, R.string.action_call_sim_err, Toast.LENGTH_SHORT).show()
            }
    }

    fun openSmsComposer(context: Context, rawNumber: String, body: String = "") {
        val cleaned = rawNumber.trim()
        if (cleaned.isEmpty()) return
        val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(cleaned)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (body.isNotBlank()) {
                putExtra("sms_body", body)
            }
        }
        runCatching { context.startActivity(smsIntent) }
            .onFailure {
                Toast.makeText(context, R.string.action_no_sms_app, Toast.LENGTH_SHORT).show()
            }
    }

    fun copyToClipboard(context: Context, label: String, text: String) {
        if (text.isBlank()) return
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, context.getString(R.string.action_copied_toast, text), Toast.LENGTH_SHORT).show()
    }

    fun shareContactNumber(context: Context, displayName: String, rawNumber: String) {
        val shareText = if (displayName.isNotBlank() && displayName != rawNumber) {
            "$displayName: $rawNumber"
        } else {
            rawNumber
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        val chooser = Intent.createChooser(intent, context.getString(R.string.action_share_chooser_title)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(chooser) }
    }

    fun openCreateOrEditContact(context: Context, rawNumber: String, displayName: String = "") {
        val cleaned = rawNumber.trim()
        if (cleaned.isEmpty()) return
        val intent = Intent(ContactsContract.Intents.SHOW_OR_CREATE_CONTACT, Uri.parse("tel:$cleaned")).apply {
            if (displayName.isNotBlank() && displayName != cleaned) {
                putExtra(ContactsContract.Intents.Insert.NAME, displayName)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching { context.startActivity(intent) }.isSuccess
        if (!launched) {
            val fallback = Intent(Intent.ACTION_INSERT_OR_EDIT).apply {
                type = ContactsContract.Contacts.CONTENT_ITEM_TYPE
                putExtra(ContactsContract.Intents.Insert.PHONE, cleaned)
                if (displayName.isNotBlank() && displayName != cleaned) {
                    putExtra(ContactsContract.Intents.Insert.NAME, displayName)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(fallback) }
        }
    }

    fun getInstalledMessagingApps(context: Context): List<MessagingAppTarget> {
        val candidates = listOf(
            MessagingAppTarget("com.zing.zalo", "Zalo"),
            MessagingAppTarget("com.whatsapp", "WhatsApp"),
            MessagingAppTarget("org.telegram.messenger", "Telegram"),
            MessagingAppTarget("com.viber.voip", "Viber")
        )
        val pm = context.packageManager
        return candidates.filter { pm.getLaunchIntentForPackage(it.packageName) != null }
    }

    fun openMessagingApp(context: Context, target: MessagingAppTarget, rawNumber: String, normalizedE164: String) {
        val numberForUrl = normalizedE164.ifBlank { rawNumber }.filter { it.isDigit() }
        if (target.packageName == "com.whatsapp" && numberForUrl.length >= 8) {
            val waIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$numberForUrl")).apply {
                setPackage("com.whatsapp")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(waIntent) }.isSuccess) return
        }

        val launch = context.packageManager.getLaunchIntentForPackage(target.packageName)
        if (launch != null) {
            copyToClipboard(context, context.getString(R.string.label_phone), rawNumber)
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(launch) }
            Toast.makeText(context, context.getString(R.string.action_copied_for_app, target.label), Toast.LENGTH_SHORT).show()
        }
    }

    fun playKeyFeedback(context: Context, digitChar: Char, playTone: Boolean, vibrate: Boolean) {
        if (playTone) {
            val tone = when (digitChar) {
                '0' -> ToneGenerator.TONE_DTMF_0
                '1' -> ToneGenerator.TONE_DTMF_1
                '2' -> ToneGenerator.TONE_DTMF_2
                '3' -> ToneGenerator.TONE_DTMF_3
                '4' -> ToneGenerator.TONE_DTMF_4
                '5' -> ToneGenerator.TONE_DTMF_5
                '6' -> ToneGenerator.TONE_DTMF_6
                '7' -> ToneGenerator.TONE_DTMF_7
                '8' -> ToneGenerator.TONE_DTMF_8
                '9' -> ToneGenerator.TONE_DTMF_9
                '*' -> ToneGenerator.TONE_DTMF_S
                '#' -> ToneGenerator.TONE_DTMF_P
                else -> -1
            }
            if (tone >= 0) {
                runCatching {
                    synchronized(toneGeneratorLock) {
                        if (sharedToneGenerator == null) {
                            sharedToneGenerator = ToneGenerator(AudioManager.STREAM_DTMF, 65)
                        }
                        sharedToneGenerator?.startTone(tone, 110)
                    }
                }
            }
        }
        if (vibrate) {
            runCatching {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.getSystemService(VibratorManager::class.java)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Vibrator::class.java)
                }
                vibrator?.vibrate(VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
    }
}
