package com.numberlocator.callerid.blockspam.ui.main

import android.app.Activity
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.numberlocator.callerid.blockspam.domain.model.DeviceContact
import com.numberlocator.callerid.blockspam.domain.model.ThemeMode
import com.numberlocator.callerid.blockspam.domain.usecase.CallHistoryHelper
import com.numberlocator.callerid.blockspam.util.CallActionHelper
import com.numberlocator.callerid.blockspam.util.LocalizedLabels
import com.numberlocator.callerid.blockspam.util.LocalizedLabels.localizedLabel
import com.numberlocator.callerid.blockspam.util.ThemeHelper

object MainDialogsHelper {

    fun showInsightsDialog(context: Context) {
        val repo = CallerIdApplication.get().repository
        val stats = CallHistoryHelper.computeStats(repo.callHistory.value)
        val duration = LocalizedLabels.formatDurationSummary(context, stats.totalTalkSeconds)
        val message = context.getString(
            R.string.dialog_insights_body,
            stats.totalCalls,
            stats.incomingCount,
            stats.outgoingCount,
            stats.missedCount,
            stats.blockedCount,
            stats.spamCount,
            duration
        )

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.dialog_insights_title)
            .setMessage(message)
            .setPositiveButton(R.string.action_close, null)
            .setNeutralButton(R.string.dialog_insights_clear_btn) { _, _ ->
                MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.dialog_clear_history_title)
                    .setMessage(R.string.dialog_clear_history_msg)
                    .setPositiveButton(R.string.action_delete) { _, _ ->
                        repo.clearCallHistory()
                        Toast.makeText(context, R.string.dialog_clear_history_done, Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton(R.string.action_cancel, null)
                    .show()
            }
            .show()
    }

    fun showSpeedDialManagerDialog(activity: Activity, contacts: List<DeviceContact>? = null) {
        val app = CallerIdApplication.get()
        val repo = app.repository
        val s = repo.settings.value
        val availableContacts = contacts ?: app.contactsDataSource.loadAllContacts(
            s.defaultCountryCode,
            s.defaultRegionCode
        )
        val map = repo.speedDialMap.value
        val slots = (2..9).toList()
        val labels = slots.map { digit ->
            val entry = map[digit]
            if (entry != null) {
                activity.getString(R.string.dialog_speed_dial_slot_assigned, digit, entry.displayName, entry.rawNumber)
            } else {
                activity.getString(R.string.dialog_speed_dial_slot_empty, digit)
            }
        }.toTypedArray()

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.dialog_speed_dial_title)
            .setItems(labels) { _, which ->
                val digit = slots[which]
                val existing = map[digit]
                if (existing != null) {
                    MaterialAlertDialogBuilder(activity)
                        .setTitle(activity.getString(R.string.dialog_speed_dial_slot_title, digit, existing.displayName))
                        .setItems(
                            arrayOf(
                                activity.getString(R.string.dialog_speed_dial_call_now, existing.rawNumber),
                                activity.getString(R.string.dialog_speed_dial_change),
                                activity.getString(R.string.dialog_speed_dial_remove)
                            )
                        ) { _, opt ->
                            when (opt) {
                                0 -> CallActionHelper.placeCall(activity, existing.rawNumber)
                                1 -> promptAssignSpeedDial(activity, digit, availableContacts)
                                2 -> {
                                    repo.removeSpeedDial(digit)
                                    Toast.makeText(
                                        activity,
                                        activity.getString(R.string.dialog_speed_dial_removed, digit),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                        .show()
                } else {
                    promptAssignSpeedDial(activity, digit, availableContacts)
                }
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun promptAssignSpeedDial(activity: Activity, digit: Int, contacts: List<DeviceContact>) {
        val repo = CallerIdApplication.get().repository
        val topContacts = contacts.take(20)
        if (topContacts.isNotEmpty()) {
            val items = (
                topContacts.map { "${it.name} (${it.phoneNumber})" } +
                    activity.getString(R.string.dialog_speed_dial_manual)
                ).toTypedArray()
            MaterialAlertDialogBuilder(activity)
                .setTitle(activity.getString(R.string.dialog_speed_dial_assign_for, digit))
                .setItems(items) { _, which ->
                    if (which < topContacts.size) {
                        val c = topContacts[which]
                        repo.assignSpeedDial(digit, c.phoneNumber, c.name)
                        Toast.makeText(
                            activity,
                            activity.getString(R.string.main_speed_dial_assigned_toast, digit, c.name),
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        promptManualSpeedDialInput(activity, digit)
                    }
                }
                .show()
        } else {
            promptManualSpeedDialInput(activity, digit)
        }
    }

    private fun promptManualSpeedDialInput(context: Context, digit: Int) {
        val repo = CallerIdApplication.get().repository
        val input = EditText(context).apply {
            hint = context.getString(R.string.dialog_speed_dial_manual_hint, digit)
            inputType = InputType.TYPE_CLASS_PHONE
            setPadding(48, 32, 48, 24)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.dialog_speed_dial_manual_title, digit))
            .setView(input)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val raw = input.text?.toString()?.trim().orEmpty()
                if (raw.isNotEmpty()) {
                    val name = repo.lookupCaller(raw).displayName
                    repo.assignSpeedDial(digit, raw, name)
                    Toast.makeText(
                        context,
                        context.getString(R.string.main_speed_dial_assigned_toast, digit, raw),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    fun showThemePickerDialog(context: Context, onChanged: (() -> Unit)? = null) {
        val repo = CallerIdApplication.get().repository
        val modes = ThemeMode.entries
        val current = repo.settings.value.themeMode
        val labels = modes.map { it.localizedLabel(context) }.toTypedArray()

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.dialog_theme_title)
            .setSingleChoiceItems(labels, current.ordinal) { dialog, which ->
                val chosen = modes[which]
                repo.updateSettings { it.copy(themeMode = chosen) }
                ThemeHelper.applyTheme(chosen)
                onChanged?.invoke()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }
}
