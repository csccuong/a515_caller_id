package com.numberlocator.callerid.blockspam.util

import android.content.Context
import android.net.Uri
import android.widget.Toast
import com.numberlocator.callerid.blockspam.CallerIdApplication
import com.numberlocator.callerid.blockspam.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shared SAF JSON backup export/import helper used by SettingsFragment and Navigation Drawer.
 */
object BackupFileHelper {

    fun suggestedFilename(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        return "caller_id_backup_$stamp.json"
    }

    fun exportToUri(context: Context, uri: Uri?) {
        if (uri == null) return
        val json = CallerIdApplication.get().repository.exportBackupJson()
        runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                it.write(json)
            } ?: error(context.getString(R.string.backup_err_open_write))
        }.onSuccess {
            Toast.makeText(context, R.string.backup_export_ok, Toast.LENGTH_SHORT).show()
        }.onFailure { err ->
            Toast.makeText(context, context.getString(R.string.backup_export_err, err.message.orEmpty()), Toast.LENGTH_LONG).show()
        }
    }

    fun importFromUri(context: Context, uri: Uri?, onRestored: (() -> Unit)? = null) {
        if (uri == null) return
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                it.readText()
            } ?: error(context.getString(R.string.backup_err_read))
        }.getOrElse { err ->
            Toast.makeText(context, context.getString(R.string.backup_read_err, err.message.orEmpty()), Toast.LENGTH_LONG).show()
            return
        }

        val repo = CallerIdApplication.get().repository
        repo.importBackupJson(text)
            .onSuccess { summary ->
                ThemeHelper.applyTheme(repo.settings.value.themeMode)
                onRestored?.invoke()
                MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.backup_restore_title)
                    .setMessage(
                        context.getString(
                            R.string.backup_restore_summary,
                            summary.blockedNumbersImported,
                            summary.blockedRulesImported,
                            summary.spamEntriesImported,
                            summary.favoritesImported,
                            summary.speedDialsImported
                        )
                    )
                    .setPositiveButton(R.string.action_ok, null)
                    .show()
            }
            .onFailure { err ->
                Toast.makeText(context, context.getString(R.string.backup_invalid_file, err.message.orEmpty()), Toast.LENGTH_LONG).show()
            }
    }
}
