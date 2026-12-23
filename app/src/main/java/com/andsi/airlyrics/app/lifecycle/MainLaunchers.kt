package com.andsi.airlyrics.app.lifecycle

import android.net.Uri
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.andsi.airlyrics.lyrics.importer.LyricsFormatCatalog

internal class MainLaunchers(
    activity: AppCompatActivity,
    private val onLyricsFileResult: (Uri?) -> Unit,
    private val onFloatingFontFileResult: (Uri?) -> Unit,
    private val onLyricsDirectorySelected: (Uri) -> Unit,
    private val onNotificationPermissionResult: (Boolean) -> Unit,
    private val onBatchLyricsFilesResult: (List<Uri>) -> Unit = {},
    private val onBatchLyricsExportResult: (Uri?) -> Unit = {},
    private val onBluetoothPermissionResult: (Boolean) -> Unit = {}
) {
    private val lyricsDocumentMimeTypes = LyricsFormatCatalog.pickerMimeTypes()

    private val lyricsFileLauncher =
        activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            onLyricsFileResult(uri)
        }

    private val floatingFontMimeTypes = arrayOf(
        "font/ttf",
        "font/otf",
        "font/collection",
        "application/x-font-ttc",
        "font/sfnt",
        "application/font-sfnt",
        "application/x-font-ttf",
        "application/x-font-truetype",
        "application/x-font-otf",
        "application/x-font-opentype",
        "application/vnd.ms-opentype",
        "application/octet-stream"
    )

    private val floatingFontFileLauncher =
        activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            onFloatingFontFileResult(uri)
        }

    private val lyricsDirectoryLauncher =
        activity.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) onLyricsDirectorySelected(uri)
        }

    private val notificationPermissionLauncher =
        activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            onNotificationPermissionResult(granted)
        }

    private val batchLyricsFilesLauncher =
        activity.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            onBatchLyricsFilesResult(uris)
        }

    private val batchLyricsExportLauncher =
        activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            onBatchLyricsExportResult(uri)
        }

    fun selectBatchLyricsExportDestination() {
        batchLyricsExportLauncher.launch("AirLyrics-${System.currentTimeMillis()}.zip")
    }

    fun selectBatchLyricsFiles() {
        batchLyricsFilesLauncher.launch(lyricsDocumentMimeTypes)
    }

    fun selectLyricsFile() {
        lyricsFileLauncher.launch(lyricsDocumentMimeTypes)
    }

    fun selectFloatingFontFile() {
        floatingFontFileLauncher.launch(floatingFontMimeTypes)
    }

    fun selectLyricsDirectory() {
        lyricsDirectoryLauncher.launch(null)
    }

    fun requestNotificationPermission(permission: String) {
        notificationPermissionLauncher.launch(permission)
    }

    private val bluetoothPermissionLauncher =
        activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            onBluetoothPermissionResult(granted)
        }

    fun requestBluetoothAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            bluetoothPermissionLauncher.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
        }
    }
}
