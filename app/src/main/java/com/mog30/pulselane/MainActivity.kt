package com.mog30.pulselane

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.mog30.pulselane.data.editor.EditorProjectJson
import com.mog30.pulselane.data.importer.ImportFileTypeDetector
import com.mog30.pulselane.ui.editor.LevelEditorScreen
import com.mog30.pulselane.ui.gameplay.GameplayScreen
import com.mog30.pulselane.ui.library.LibraryScreen
import com.mog30.pulselane.ui.result.ResultScreen
import com.mog30.pulselane.ui.settings.SettingsScreen
import com.mog30.pulselane.ui.state.AppRoute
import com.mog30.pulselane.ui.state.PulseLaneAppController
import com.mog30.pulselane.ui.theme.PulseLaneTheme

class MainActivity : ComponentActivity() {

    private lateinit var appController: PulseLaneAppController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configureDisplayAndWindow()

        appController = PulseLaneAppController.create(applicationContext)
        handleIncomingIntent(intent)

        setContent {
            PulseLaneTheme {
                PulseLaneRoot(
                    controller = appController,
                    contentResolver = contentResolver,
                    onPickDocument = { uri ->
                        val req = ImportFileTypeDetector.buildRequest(contentResolver, uri)
                        appController.importRequest(contentResolver, req)
                    },
                    onConfirmExit = { finish() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersiveStickyMode()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::appController.isInitialized) {
            appController.dispose()
        }
    }

    private fun configureDisplayAndWindow() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersiveStickyMode()
        requestHighestRefreshRate()
    }

    private fun applyImmersiveStickyMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    @Suppress("DEPRECATION")
    private fun requestHighestRefreshRate() {
        val currentDisplay: Display? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            windowManager.defaultDisplay
        }
        val bestMode = currentDisplay
            ?.supportedModes
            ?.maxByOrNull { it.refreshRate }
            ?: return

        val attrs = window.attributes
        if (attrs.preferredDisplayModeId != bestMode.modeId) {
            attrs.preferredDisplayModeId = bestMode.modeId
            window.attributes = attrs
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        val req = ImportFileTypeDetector.buildRequest(contentResolver, uri)
        appController.importRequest(contentResolver, req)
    }
}

@Composable
private fun PulseLaneRoot(
    controller: PulseLaneAppController,
    contentResolver: android.content.ContentResolver,
    onPickDocument: (android.net.Uri) -> Unit,
    onConfirmExit: () -> Unit,
) {
    val state by controller.uiState.collectAsState()
    var showExitDialog by remember { mutableStateOf(false) }
    var pendingMediaProjectId by remember { mutableStateOf<String?>(null) }
    var pendingExportProject by remember { mutableStateOf<EditorProjectJson?>(null) }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            onPickDocument(uri)
        }
    }

    val pickCoverLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val projId = pendingMediaProjectId
        if (uri != null && projId != null) {
            controller.importEditorCover(contentResolver, projId, uri)
        }
    }

    val pickBgmLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val projId = pendingMediaProjectId
        if (uri != null && projId != null) {
            val name = ImportFileTypeDetector.resolveDisplayName(contentResolver, uri)
            controller.importEditorBgm(contentResolver, projId, uri, name)
        }
    }

    val exportUscLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val proj = pendingExportProject
        if (uri != null && proj != null) {
            controller.exportEditorProjectToUsc(contentResolver, proj, uri)
        }
    }

    val launchImportPicker = {
        openDocumentLauncher.launch(
            arrayOf(
                "application/octet-stream",
                "application/zip",
                "application/json",
                "text/plain",
                "*/*",
            ),
        )
    }

    when (val route = state.route) {
        AppRoute.Library -> {
            BackHandler { showExitDialog = true }
            LibraryScreen(
                state = state,
                onSelectLevel = controller::selectLevel,
                onSearchChange = controller::setSearchQuery,
                onSortChange = controller::setSortOrder,
                onToggleRatingMode = controller::toggleRatingMode,
                onPlayLevel = controller::openGameplay,
                onDeleteLevel = controller::deleteLevel,
                onCreateLevel = { controller.openEditor(null) },
                onEditLevel = { controller.openEditor(it) },
                onRequestImport = launchImportPicker,
                onOpenSettings = controller::openSettings,
                onDismissBanner = controller::dismissBanner,
            )
        }
        is AppRoute.Gameplay -> {
            val level = state.levels.firstOrNull { it.id == route.levelId }
            if (level == null) {
                controller.navigateToLibrary()
            } else {
                GameplayScreen(
                    level = level,
                    autoPlay = route.autoPlay,
                    appState = state,
                    storageManager = controller.storageManager,
                    onFinished = controller::recordPlayResultAndShow,
                    onExitToLibrary = controller::navigateToLibrary,
                )
            }
        }
        is AppRoute.Result -> {
            ResultScreen(
                summary = route.summary,
                palette = state.activePalette,
                effectQuality = state.settings.uiEffectQuality,
                onRetry = { controller.openGameplay(route.summary.levelId, route.summary.autoPlay) },
                onBackToLibrary = controller::navigateToLibrary,
            )
        }
        AppRoute.Settings -> {
            SettingsScreen(
                state = state,
                onUpdateSettings = controller::updateSettings,
                onRequestImport = launchImportPicker,
                onBack = controller::navigateToLibrary,
            )
        }
        is AppRoute.Editor -> {
            LevelEditorScreen(
                initialProject = route.project,
                externalCoverPath = state.editorCoverPath,
                externalBgmPath = state.editorBgmPath,
                statusBanner = state.statusBanner,
                onPickCover = { projectId ->
                    pendingMediaProjectId = projectId
                    pickCoverLauncher.launch(arrayOf("image/*"))
                },
                onPickBgm = { projectId ->
                    pendingMediaProjectId = projectId
                    pickBgmLauncher.launch(arrayOf("audio/*"))
                },
                onExportUsc = { project ->
                    pendingExportProject = project
                    val safeName = project.title.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "chart" }
                    exportUscLauncher.launch("$safeName.usc")
                },
                onSave = { project ->
                    controller.saveEditorProject(project).map { }
                },
                onTestPlay = controller::saveEditorProjectAndTestPlay,
                onDismissBanner = controller::dismissBanner,
                onBack = controller::navigateToLibrary,
            )
        }
    }

    if (showExitDialog) {
        AlertDialog(
            onDismissRequest = { showExitDialog = false },
            title = { Text("Exit PulseLane?") },
            text = { Text("Back navigation is guarded to prevent accidental exits.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showExitDialog = false
                        onConfirmExit()
                    },
                ) {
                    Text("Exit")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExitDialog = false }) {
                    Text("Stay")
                }
            },
        )
    }
}
