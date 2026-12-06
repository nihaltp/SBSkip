package com.nihaltp.sbskip.navigation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.nihaltp.sbskip.ui.history.DownloadedHistoryScreen
import com.nihaltp.sbskip.ui.main.MainScreen
import com.nihaltp.sbskip.ui.main.MainViewModel
import com.nihaltp.sbskip.ui.onboarding.OnboardingScreen
import com.nihaltp.sbskip.ui.settings.NotificationSettingsScreen
import com.nihaltp.sbskip.ui.settings.SettingsScreen
import com.nihaltp.sbskip.ui.settings.YtDlpSettingsScreen

@Composable
fun AppNavGraph(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    shareEvent: ShareIntentEvent? = null,
    onboardingCompleted: Boolean = false,
) {
    val viewModel: MainViewModel = hiltViewModel()

    LaunchedEffect(shareEvent?.token) {
        shareEvent?.let(viewModel::handleSharedText)
    }

    val uiState by viewModel.uiState.collectAsState()

    NavHost(
        navController = navController,
        startDestination = if (onboardingCompleted) Destination.Home.route else Destination.Onboarding.route,
        modifier = modifier,
    ) {
        composable(Destination.Onboarding.route) {
            OnboardingScreen(
                onExit = {
                    navController.navigate(Destination.Home.route) {
                        popUpTo(Destination.Onboarding.route) { inclusive = true }
                    }
                },
            )
        }
        composable(Destination.Home.route) {
            MainScreen(
                uiState = uiState,
                onUrlChange = viewModel::onUrlChanged,
                onFileSelected = viewModel::onFileSelected,
                onClearSelectedFile = viewModel::clearSelectedFile,
                onSubmit = viewModel::queueCurrentItem,
                onAutoDetectPending = viewModel::autoDetectAndClean,
                onCancelPending = viewModel::cancelPendingDownload,
                onConfirmPending = viewModel::confirmDetectedFile,
                onStartManualPickForPending = viewModel::startManualPickForPendingDownload,
                onConvertVideoToAudioChange = viewModel::onConvertVideoToAudioChanged,
                onDeleteOriginalVideoChange = viewModel::onDeleteOriginalVideoChanged,
                onOpenSettings = { navController.navigate(Destination.Settings.route) },
                onOpenDownloadedVideos = { navController.navigate(Destination.DownloadedVideos.route) },
                onRemoveQueueItem = viewModel::removeQueueItem,
                onUndoRemoveQueueItem = viewModel::undoRemoveQueueItem,
                onDownloadQueueItem = viewModel::downloadQueueItemViaNewPipe,
                onDismissToast = viewModel::dismissToast,
                onRetryQueueItem = { id, bypass -> viewModel.retryQueueItem(id, bypass) },
                onRetryAllFailed = viewModel::retryAllFailedItems,
                onProceedAnyway = viewModel::proceedWithMismatch,
                onCancelMismatchDialog = viewModel::dismissDurationMismatchDialog,
                onFindFile = viewModel::findFileForUrl,
                onCancelConflictDialog = viewModel::cancelConflictDialog,
                onReplaceConflict = viewModel::proceedConflictReplace,
                onRenameConflict = viewModel::proceedConflictRename,
                onDismissWatchlistPrompt = viewModel::dismissWatchlistPromptDialog,
                onCustomCategoriesChanged = viewModel::onCustomCategoriesChanged,
                onDismissPermissionRevokedDialog = viewModel::dismissPermissionRevokedDialog,
                onSearchNow = viewModel::triggerAutoDetectNow,
                onSkipPlaylistVideo = viewModel::skipPlaylistVideo,
                onDownloadPlaylistVideo = { viewModel.downloadPlaylistVideo() },
                onCancelPlaylistDownload = viewModel::cancelPlaylistDownload,
                onPlaylistConvertVideoToAudioChanged = viewModel::setPlaylistConvertVideoToAudio,
                onPlaylistDeleteOriginalVideoChanged = viewModel::setPlaylistDeleteOriginalVideo,
                onPlaylistExpandedChanged = viewModel::setPlaylistExpanded,
                onProceedDuplicateDownload = viewModel::proceedDuplicateDownload,
                onSkipDuplicateDownload = viewModel::skipDuplicateDownload,
                onPlaylistDuplicateConfirm = viewModel::confirmPlaylistDuplicates,
                onPlaylistDuplicateDismiss = viewModel::dismissPlaylistDuplicates,
                onStartPlaylistDownload = viewModel::startPlaylistDownload,
            )
        }

        composable(Destination.Settings.route) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onNavigateToLicenses = { navController.navigate(Destination.Licenses.route) },
                onNavigateToLogs = { navController.navigate(Destination.Logs.route) },
                onNavigateToDownloadedVideos = {
                    navController.navigate(Destination.DownloadedVideos.route)
                },
                onNavigateToNotificationSettings = { navController.navigate(Destination.NotificationSettings.route) },
                onNavigateToYtDlpSettings = { navController.navigate(Destination.YtDlpSettings.route) },
            )
        }

        composable(Destination.DownloadedVideos.route) {
            DownloadedHistoryScreen(
                onNavigateBack = { navController.popBackStack() },
            )
        }

        composable(Destination.NotificationSettings.route) {
            NotificationSettingsScreen(
                onBack = { navController.popBackStack() },
            )
        }

        composable(Destination.YtDlpSettings.route) {
            YtDlpSettingsScreen(
                onBack = { navController.popBackStack() },
            )
        }

        composable(Destination.Licenses.route) {
            androidx.compose.material3.Scaffold(
                topBar = {
                    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
                    androidx.compose.material3.TopAppBar(
                        title = {
                            androidx.compose.material3.Text(
                                androidx.compose.ui.res.stringResource(com.nihaltp.sbskip.R.string.licenses_title),
                            )
                        },
                        navigationIcon = {
                            androidx.compose.material3.IconButton(onClick = { navController.popBackStack() }) {
                                androidx.compose.material3.Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = androidx.compose.ui.res.stringResource(com.nihaltp.sbskip.R.string.back),
                                )
                            }
                        },
                    )
                },
            ) { paddingValues ->
                com.mikepenz.aboutlibraries.ui.compose.m3.LibrariesContainer(
                    modifier = Modifier.fillMaxSize().padding(paddingValues),
                )
            }
        }

        composable(Destination.Logs.route) {
            com.nihaltp.sbskip.ui.settings.RawLogsScreen(
                onNavigateBack = { navController.popBackStack() },
            )
        }
    }
}
