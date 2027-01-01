package com.vox.stt.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalView
import com.vox.stt.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vox.stt.EngineState
import com.vox.stt.VoxViewModel
import com.vox.stt.audio.AudioEngine
import com.vox.stt.data.AppConfig
import com.vox.stt.data.LanguageCatalog
import com.vox.stt.data.ModelCatalog
import com.vox.stt.data.TranscriptionItem
import com.vox.stt.data.WhisperModelSpec
import com.vox.stt.overlay.VoxAccessibilityService
import com.vox.stt.overlay.VoxOverlayService
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoxScreen(
    viewModel: VoxViewModel,
    hasAudioPermission: Boolean,
    onRequestPermission: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var showSettingsSheet by remember { mutableStateOf(false) }
    var showLanguageSheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showFloatingMicGuide by remember { mutableStateOf(false) }

    var hasOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    val hasA11y by VoxAccessibilityService.isRunningFlow.collectAsStateWithLifecycle()
    var a11yEnabledInSettings by remember { mutableStateOf(VoxAccessibilityService.isEnabledInSettings(context)) }
    var bubblePinned by remember { mutableStateOf(VoxOverlayService.isPinnedAlways) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlay = Settings.canDrawOverlays(context)
                a11yEnabledInSettings = VoxAccessibilityService.isEnabledInSettings(context)
                bubblePinned = VoxOverlayService.isPinnedAlways
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.toastMessage) {
        val msg = state.toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeToast()
    }

    val activeModel = remember(state.settings.selectedModelId) {
        ModelCatalog.byId(state.settings.selectedModelId)
    }
    val activeLang = remember(state.settings.languageCode) {
        LanguageCatalog.byCode(state.settings.languageCode)
    }
    val colors = MaterialTheme.colorScheme
    val engineMode = state.settings.engineMode

    if (!state.settings.onboardingDone) {
        OnboardingScreen(
            viewModel = viewModel,
            onComplete = {
                showFloatingMicGuide = true
                viewModel.completeOnboarding()
            }
        )
        return
    }

    Scaffold(
        containerColor = colors.background,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            // ==================== iOS × TELEGRAM COMPACT HEADER ====================
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.sp
                        ),
                        maxLines = 1,
                        softWrap = false,
                        color = colors.onSurface
                    )
                    StatusBadge(engineState = state.engineState)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Quick Settings gear
                    HeaderCircleButton(
                        icon = Icons.Rounded.PictureInPictureAlt,
                        contentDescription = "Floating Mic",
                        active = bubblePinned,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            if (!Settings.canDrawOverlays(context)) {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                )
                            } else if (bubblePinned) {
                                bubblePinned = false
                                context.startService(
                                    Intent(context, VoxOverlayService::class.java).apply {
                                        action = VoxOverlayService.ACTION_HIDE_ALL
                                    }
                                )
                                viewModel.showToast(
                                    if (VoxAccessibilityService.isRunning) {
                                        context.getString(R.string.toast_auto_mode)
                                    } else {
                                        context.getString(R.string.toast_mic_hidden)
                                    }
                                )
                            } else {
                                bubblePinned = true
                                context.startForegroundService(
                                    Intent(context, VoxOverlayService::class.java).apply {
                                        action = VoxOverlayService.ACTION_SHOW_ALWAYS
                                    }
                                )
                                viewModel.showToast(context.getString(R.string.toast_mic_pinned))
                            }
                        }
                    )
                    HeaderCircleButton(
                        icon = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        active = false,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            showSettingsSheet = true
                        }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // ==================== iOS SEGMENTED ENGINE SWITCHER ====================
            // Switch directly between Live, Offline (TinyFA / Whisper), and Cloud with ONE tap!
            EngineSegmentedControl(
                activeMode = engineMode,
                offlineShortName = activeModel.shortName,
                hasCloudKey = state.settings.geminiApiKey.isNotBlank() || state.settings.groqApiKey.isNotBlank(),
                onSelectMode = { target ->
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    when (target) {
                        "cloud" -> {
                            val mode = if (state.settings.groqApiKey.isNotBlank()) "groq" else "gemini"
                            viewModel.setEngineMode(mode)
                        }
                        else -> viewModel.setEngineMode(target)
                    }
                }
            )

            // Actionable Auto-Mic banner (only shown when Accessibility isn't enabled yet)
            AnimatedVisibility(visible = !hasOverlay || !hasA11y) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable {
                            if (!hasOverlay) {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                )
                            } else {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }
                        },
                    shape = RoundedCornerShape(16.dp),
                    color = colors.primaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.PictureInPictureAlt,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = when {
                                !hasOverlay -> stringResource(R.string.banner_allow_overlay)
                                a11yEnabledInSettings && !hasA11y -> stringResource(R.string.banner_a11y_stopped)
                                else -> stringResource(R.string.banner_enable_a11y)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.onPrimaryContainer.copy(alpha = 0.7f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // One-time post-onboarding guide explaining that the floating mic is active
            AnimatedVisibility(visible = showFloatingMicGuide && hasOverlay && hasA11y) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surfaceContainerLow,
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        Color(0xFF34D399).copy(alpha = 0.5f)
                    )
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF34D399))
                            )
                            Text(
                                text = stringResource(R.string.guide_floating_title),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.onSurface
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.guide_floating_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = {
                                    if (!bubblePinned && Settings.canDrawOverlays(context)) {
                                        bubblePinned = true
                                        context.startForegroundService(
                                            Intent(context, VoxOverlayService::class.java).apply {
                                                action = VoxOverlayService.ACTION_SHOW_ALWAYS
                                            }
                                        )
                                        viewModel.showToast(context.getString(R.string.toast_mic_pinned_drag))
                                    }
                                }
                            ) {
                                Text(stringResource(R.string.guide_show_mic_now), color = colors.primary)
                            }
                            Surface(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { showFloatingMicGuide = false },
                                shape = CircleShape,
                                color = colors.primary
                            ) {
                                Text(
                                    text = stringResource(R.string.guide_got_it),
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.onPrimary
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ==================== HERO TRANSCRIPT & RECENT BUBBLES CANVAS ====================
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(colors.surfaceContainerLow)
                    .border(1.dp, colors.outlineVariant, RoundedCornerShape(24.dp))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                ) {
                    // Subtle telemetry header row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        when {
                            state.engineState == EngineState.RECORDING -> {
                                RecordingTimerBadge(viewModel = viewModel)
                            }
                            state.engineState == EngineState.TRANSCRIBING -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.primary
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.finishing),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.primary
                                    )
                                }
                            }
                            state.lastMetrics != null && state.transcript.isNotEmpty() -> {
                                val m = state.lastMetrics!!
                                val dur = String.format(Locale.US, "%.1fs", m.audioDurationSec)
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.tertiaryContainer)
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Rounded.Speed,
                                        contentDescription = null,
                                        tint = colors.onTertiaryContainer,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = "$dur · ${m.inferenceTimeMs}ms",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onTertiaryContainer
                                    )
                                }
                            }
                            else -> {
                                Text(
                                    text = if (engineMode == "whisper") {
                                        "${activeModel.displayName} · ${activeModel.badge}"
                                    } else {
                                        state.statusMessage
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (state.transcript.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    viewModel.clearTranscript()
                                },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Clear",
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    // Body: Active transcript OR Live wave OR Telegram-style recent history preview
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        when {
                            state.transcript.isNotEmpty() -> {
                                val scrollState = rememberScrollState()
                                LaunchedEffect(state.transcript, state.engineState) {
                                    if (state.engineState == EngineState.RECORDING) {
                                        scrollState.animateScrollTo(scrollState.maxValue)
                                    }
                                }
                                val textStyle = MaterialTheme.typography.headlineSmall.copy(
                                    fontSize = 22.sp,
                                    lineHeight = 36.sp,
                                    fontWeight = FontWeight.Normal,
                                    textDirection = TextDirection.Content,
                                    color = if (state.isPreviewText) {
                                        colors.onSurface.copy(alpha = 0.68f)
                                    } else {
                                        colors.onSurface
                                    }
                                )
                                if (state.engineState == EngineState.RECORDING || state.engineState == EngineState.TRANSCRIBING) {
                                    SelectionContainer {
                                        Text(
                                            text = state.transcript,
                                            style = textStyle,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .verticalScroll(scrollState)
                                        )
                                    }
                                } else {
                                    BasicTextField(
                                        value = state.transcript,
                                        onValueChange = { viewModel.updateTranscript(it) },
                                        textStyle = textStyle,
                                        cursorBrush = SolidColor(colors.primary),
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(scrollState)
                                    )
                                }
                            }
                            state.engineState == EngineState.RECORDING -> {
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    LiveWaveformCanvas(
                                        readWaveform = viewModel::readWaveform,
                                        activeColor = colors.primary,
                                        idleColor = colors.surfaceContainerHighest,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(84.dp)
                                            .padding(horizontal = 8.dp)
                                    )
                                    Spacer(Modifier.height(16.dp))
                                    Text(
                                        text = stringResource(R.string.listening),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.onSurfaceVariant
                                    )
                                }
                            }
                            state.engineState == EngineState.NO_MODEL -> {
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(
                                        Icons.Rounded.Download,
                                        contentDescription = null,
                                        tint = colors.primary,
                                        modifier = Modifier.size(34.dp)
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Text(
                                        text = stringResource(R.string.download_model_to_start),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.onSurface
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Surface(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable { showSettingsSheet = true },
                                        shape = CircleShape,
                                        color = colors.primary
                                    ) {
                                        Text(
                                            text = stringResource(R.string.browse_models),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = colors.onPrimary,
                                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                                        )
                                    }
                                }
                            }
                            state.history.isNotEmpty() -> {
                                // Show recent dictations as sleek Telegram chat bubbles right on home!
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = stringResource(R.string.recent),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.onSurfaceVariant
                                        )
                                        if (engineMode == "whisper") {
                                            Row(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(colors.tertiaryContainer)
                                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    Icons.Rounded.VerifiedUser,
                                                    contentDescription = null,
                                                    tint = colors.onTertiaryContainer,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                                Text(
                                                    text = stringResource(R.string.privacy_offline_badge),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.onTertiaryContainer
                                                )
                                            }
                                        }
                                    }
                                    LazyColumn(
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                        items(state.history.take(4), key = { it.id }) { item ->
                                            RecentBubbleCard(
                                                item = item,
                                                onTap = { viewModel.selectHistoryItem(item) },
                                                onCopy = { viewModel.copyTextToClipboard(item.text) }
                                            )
                                        }
                                    }
                                }
                            }
                            else -> {
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(CircleShape)
                                            .background(colors.primaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Rounded.GraphicEq,
                                            contentDescription = null,
                                            tint = colors.primary,
                                            modifier = Modifier.size(30.dp)
                                        )
                                    }
                                    Spacer(Modifier.height(16.dp))
                                    Text(
                                        text = stringResource(R.string.tap_mic_to_speak),
                                        style = MaterialTheme.typography.titleLarge,
                                        color = colors.onSurface
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = when (engineMode) {
                                            "live" -> stringResource(R.string.hint_live)
                                            "gemini" -> stringResource(R.string.hint_gemini)
                                            "groq" -> stringResource(R.string.hint_groq)
                                            else -> stringResource(R.string.hint_on_device, activeModel.displayName)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant
                                    )
                                    if (engineMode == "whisper") {
                                        Spacer(Modifier.height(12.dp))
                                        Row(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(colors.tertiaryContainer)
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.VerifiedUser,
                                                contentDescription = null,
                                                tint = colors.onTertiaryContainer,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                text = stringResource(R.string.privacy_offline_badge),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onTertiaryContainer
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Bottom waveform bar when live preview text is streaming
                    if (state.engineState == EngineState.RECORDING && state.transcript.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        LiveWaveformCanvas(
                            readWaveform = viewModel::readWaveform,
                            activeColor = colors.primary,
                            idleColor = colors.surfaceContainerHighest,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(34.dp)
                        )
                    }

                    // Inline Telegram × iOS action bar when transcript is ready
                    AnimatedVisibility(
                        visible = state.transcript.isNotEmpty() && state.engineState != EngineState.RECORDING,
                        enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.96f),
                        exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.96f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ActionPillButton(
                                icon = Icons.Rounded.ContentCopy,
                                label = stringResource(R.string.action_copy),
                                primary = true,
                                modifier = Modifier.weight(1.1f),
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    viewModel.copyTextToClipboard(state.transcript)
                                }
                            )
                            ActionPillButton(
                                icon = Icons.Rounded.Mic,
                                label = stringResource(R.string.action_continue),
                                primary = false,
                                modifier = Modifier.weight(1.1f),
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    if (!hasAudioPermission) {
                                        onRequestPermission()
                                    } else {
                                        viewModel.toggleRecording(append = true)
                                    }
                                }
                            )
                            Surface(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, state.transcript)
                                        }
                                        context.startActivity(
                                            Intent.createChooser(shareIntent, context.getString(R.string.action_share))
                                        )
                                    },
                                shape = CircleShape,
                                color = colors.surfaceContainerHigh
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.Share,
                                        contentDescription = stringResource(R.string.action_share),
                                        tint = colors.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                            Surface(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        viewModel.clearTranscript()
                                    },
                                shape = CircleShape,
                                color = colors.surfaceContainerHigh
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.Add,
                                        contentDescription = stringResource(R.string.action_new),
                                        tint = colors.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // ==================== NOTHING × TELEGRAM VOICE DOCK ====================
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(36.dp))
                        .background(colors.surfaceContainerLow)
                        .border(1.dp, colors.outlineVariant, RoundedCornerShape(36.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        // Left: Language quick pill (tap to open full list)
                        Surface(
                            modifier = Modifier
                                .height(48.dp)
                                .width(64.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    showLanguageSheet = true
                                },
                            shape = RoundedCornerShape(24.dp),
                            color = colors.surfaceContainerHigh
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = activeLang.shortLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.onSurface,
                                    maxLines = 1
                                )
                            }
                        }

                        // Center: Iconic Telegram #2AABEE Morphing Record Button
                        TelegramRecordButton(
                            engineState = state.engineState,
                            amplitudeProvider = viewModel::currentAmplitude,
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                if (!hasAudioPermission) {
                                    onRequestPermission()
                                } else {
                                    viewModel.toggleRecording()
                                }
                            }
                        )

                        // Right: History button with subtle count dot
                        Surface(
                            modifier = Modifier
                                .height(48.dp)
                                .width(64.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    showHistorySheet = true
                                },
                            shape = RoundedCornerShape(24.dp),
                            color = colors.surfaceContainerHigh
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.History,
                                    contentDescription = "History",
                                    tint = colors.onSurface,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // ==================== BUTTER-SMOOTH iOS × TELEGRAM SHEETS ====================
    if (showSettingsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSettingsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            containerColor = colors.background,
            scrimColor = Color.Black.copy(alpha = 0.45f),
            dragHandle = { IosSheetHandle() }
        ) {
            SettingsSheetContent(
                viewModel = viewModel,
                onClose = { showSettingsSheet = false }
            )
        }
    }

    if (showLanguageSheet) {
        ModalBottomSheet(
            onDismissRequest = { showLanguageSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            containerColor = colors.background,
            scrimColor = Color.Black.copy(alpha = 0.45f),
            dragHandle = { IosSheetHandle() }
        ) {
            LanguageSheetContent(
                selectedCode = state.settings.languageCode,
                onSelect = {
                    viewModel.selectLanguage(it)
                    showLanguageSheet = false
                }
            )
        }
    }

    if (showHistorySheet) {
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            containerColor = colors.background,
            scrimColor = Color.Black.copy(alpha = 0.45f),
            dragHandle = { IosSheetHandle() }
        ) {
            HistorySheetContent(
                items = state.history,
                onSelect = {
                    viewModel.selectHistoryItem(it)
                    showHistorySheet = false
                },
                onCopy = { viewModel.copyTextToClipboard(it.text) },
                onDelete = { viewModel.deleteHistoryItem(it.id) },
                onClearAll = { viewModel.clearHistory() }
            )
        }
    }
}

@Composable
private fun IosSheetHandle() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(38.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
        )
    }
}

@Composable
private fun HeaderCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = if (active) colors.primaryContainer else colors.surfaceContainerLow
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (active) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun StatusBadge(engineState: EngineState) {
    val colors = MaterialTheme.colorScheme
    val (dotColor, label) = when (engineState) {
        EngineState.READY -> Color(0xFF34D399) to stringResource(R.string.status_ready)
        EngineState.RECORDING -> colors.error to stringResource(R.string.status_recording)
        EngineState.LOADING_MODEL -> colors.primary to stringResource(R.string.status_loading)
        EngineState.TRANSCRIBING -> colors.primary to stringResource(R.string.status_working)
        EngineState.NO_MODEL -> colors.onSurfaceVariant to stringResource(R.string.status_setup)
        EngineState.ERROR -> colors.error to stringResource(R.string.status_error)
        EngineState.IDLE -> colors.onSurfaceVariant to stringResource(R.string.status_idle)
    }
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.surfaceContainerLow)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )
    }
}

/** iOS-style sleek segmented control for instant 1-tap engine switching. */
@Composable
private fun EngineSegmentedControl(
    activeMode: String,
    offlineShortName: String,
    hasCloudKey: Boolean,
    onSelectMode: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val selectedTab = when (activeMode) {
        "live" -> "live"
        "gemini", "groq" -> "cloud"
        else -> "whisper"
    }
    val liveLabel = stringResource(R.string.engine_live)
    val cloudLabel = stringResource(R.string.engine_cloud)
    val segments = remember(offlineShortName, hasCloudKey, liveLabel, cloudLabel) {
        buildList {
            add("live" to liveLabel)
            add("whisper" to offlineShortName)
            if (hasCloudKey) add("cloud" to cloudLabel)
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            segments.forEach { (id, label) ->
                val selected = selectedTab == id
                val bg by animateColorAsState(
                    if (selected) colors.surfaceContainerHigh else Color.Transparent,
                    animationSpec = tween(160),
                    label = "segBg"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(bg)
                        .clickable { onSelectMode(id) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) colors.primary else colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentBubbleCard(
    item: TranscriptionItem,
    onTap: () -> Unit,
    onCopy: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onTap),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.text,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        textDirection = TextDirection.Content
                    ),
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "${timeFmt.format(Date(item.timestampMs))} · ${item.inferenceTimeMs}ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = onCopy,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    Icons.Rounded.ContentCopy,
                    contentDescription = "Copy",
                    tint = colors.primary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun ActionPillButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(22.dp),
        color = if (primary) colors.primary else colors.surfaceContainerHigh
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (primary) colors.onPrimary else colors.onSurface,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (primary) colors.onPrimary else colors.onSurface
            )
        }
    }
}

@Composable
private fun RecordingTimerBadge(viewModel: VoxViewModel) {
    val elapsedMs by viewModel.elapsedMs.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.errorContainer)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(colors.error)
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = formatDuration(elapsedMs),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = colors.onErrorContainer
        )
    }
}

@Composable
private fun LiveWaveformCanvas(
    readWaveform: (FloatArray) -> Unit,
    activeColor: Color,
    idleColor: Color,
    modifier: Modifier = Modifier
) {
    val bars = remember { FloatArray(AudioEngine.WAVEFORM_BARS) }
    var frameTick by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        while (isActive) {
            withFrameNanos { nanos ->
                readWaveform(bars)
                frameTick = nanos
            }
        }
    }

    Canvas(modifier = modifier) {
        @Suppress("UNUSED_EXPRESSION")
        frameTick

        val count = bars.size
        val gap = 4.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(3f)
        val centerY = size.height / 2f
        val minBarH = 5.dp.toPx()

        for (i in 0 until count) {
            val amp = bars[i].coerceIn(0f, 1f)
            val barH = (minBarH + amp * (size.height - minBarH)).coerceAtMost(size.height)
            val x = i * (barWidth + gap)
            val color = if (amp > 0.04f) {
                activeColor.copy(alpha = (0.45f + amp * 0.55f).coerceIn(0f, 1f))
            } else {
                idleColor
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(x, centerY - barH / 2f),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@Composable
private fun TelegramRecordButton(
    engineState: EngineState,
    amplitudeProvider: () -> Float,
    onClick: () -> Unit
) {
    val isRecording = engineState == EngineState.RECORDING
    val isBusy = engineState == EngineState.LOADING_MODEL || engineState == EngineState.TRANSCRIBING
    val colors = MaterialTheme.colorScheme

    val cornerRadius by animateDpAsState(
        targetValue = if (isRecording) 18.dp else 32.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "shapeMorph"
    )
    val bgColor by animateColorAsState(
        targetValue = if (isRecording) colors.error else colors.primary,
        animationSpec = tween(180),
        label = "btnBg"
    )

    var liveScale by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(isRecording) {
        if (!isRecording) {
            liveScale = 1f
            return@LaunchedEffect
        }
        while (isActive) {
            withFrameNanos {
                val target = 1f + amplitudeProvider() * 0.14f
                liveScale += (target - liveScale) * 0.28f
            }
        }
    }

    Box(
        modifier = Modifier
            .size(64.dp)
            .graphicsLayer {
                scaleX = liveScale
                scaleY = liveScale
            }
            .clip(RoundedCornerShape(cornerRadius))
            .background(if (isRecording) Color(0xFFD71921) else colors.primary)
            .clickable(enabled = !isBusy, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        when {
            isBusy -> CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.5.dp,
                color = if (isRecording) Color.White else colors.onPrimary
            )
            isRecording -> Icon(
                imageVector = Icons.Rounded.Stop,
                contentDescription = "Stop",
                tint = Color.White,
                modifier = Modifier.size(28.dp)
            )
            else -> Icon(
                imageVector = Icons.Rounded.Mic,
                contentDescription = "Record",
                tint = colors.onPrimary,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

// ==================== LAG-FREE iOS × TELEGRAM SETTINGS SHEET ====================

@Composable
private fun SettingsSheetContent(
    viewModel: VoxViewModel,
    onClose: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val hasOverlay = remember { Settings.canDrawOverlays(ctx) }
    val hasA11y = remember { VoxAccessibilityService.isRunning }

    // LazyColumn = ZERO synchronous measure/layout of off-screen rows -> instant 120fps open!
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 620.dp)
            .navigationBarsPadding(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "header") {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = colors.onSurface,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        // Segmented Engine Tabs (NO heavy AnimatedContent = zero lag!)
        item(key = "engine_tabs") {
            val liveTab = stringResource(R.string.engine_live)
            val offlineTab = stringResource(R.string.engine_offline)
            val tabs = remember(liveTab, offlineTab) {
                listOf("live" to liveTab, "whisper" to offlineTab, "gemini" to "Gemini", "groq" to "Groq")
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surfaceContainerLow
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    tabs.forEach { (id, label) ->
                        val selected = state.settings.engineMode == id
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(34.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (selected) colors.surfaceContainerHigh else Color.Transparent)
                                .clickable { viewModel.setEngineMode(id) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) colors.primary else colors.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Engine-specific inset grouped content
        when (state.settings.engineMode) {
            "live" -> {
                item(key = "live_info") {
                    InsetGroup {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Bolt, null, tint = colors.primary, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(stringResource(R.string.settings_live_title), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                                Text(
                                    stringResource(R.string.settings_live_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
            "gemini" -> {
                item(key = "gemini_card") {
                    var keyInput by remember(state.settings.geminiApiKey) { mutableStateOf(state.settings.geminiApiKey) }
                    InsetGroup {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.AutoAwesome, null, tint = colors.primary, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.settings_gemini_title), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                            }
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = keyInput,
                                onValueChange = { keyInput = it },
                                label = { Text("API Key (AIza…)") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = when {
                                        state.isVerifyingGemini -> stringResource(R.string.settings_verifying)
                                        state.activeGeminiModel != null -> "✓ ${state.activeGeminiModel}"
                                        state.settings.geminiApiKey.isNotBlank() -> stringResource(R.string.settings_key_saved)
                                        else -> "aistudio.google.com"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (state.activeGeminiModel != null) colors.tertiary else colors.onSurfaceVariant
                                )
                                TextButton(
                                    enabled = !state.isVerifyingGemini,
                                    onClick = { viewModel.saveGeminiApiKey(keyInput) }
                                ) {
                                    Text(stringResource(R.string.action_save), color = colors.primary)
                                }
                            }
                        }
                    }
                }
            }
            "groq" -> {
                item(key = "groq_card") {
                    var keyInput by remember(state.settings.groqApiKey) { mutableStateOf(state.settings.groqApiKey) }
                    InsetGroup {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Bolt, null, tint = colors.primary, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Groq Whisper Turbo", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                            }
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = keyInput,
                                onValueChange = { keyInput = it },
                                label = { Text("API Key (gsk_…)") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (state.settings.groqApiKey.isNotBlank()) "✓ ${stringResource(R.string.settings_key_saved)}" else "console.groq.com",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (state.settings.groqApiKey.isNotBlank()) colors.tertiary else colors.onSurfaceVariant
                                )
                                TextButton(onClick = { viewModel.saveGroqApiKey(keyInput) }) {
                                    Text(stringResource(R.string.action_save), color = colors.primary)
                                }
                            }
                        }
                    }
                }
            }
            else -> {
                item(key = "models_label") {
                    SectionLabel(stringResource(R.string.settings_section_models))
                }
                item(key = "models_group") {
                    InsetGroup {
                        ModelCatalog.models.forEachIndexed { idx, spec ->
                            if (idx > 0) {
                                HorizontalDivider(
                                    color = colors.outlineVariant.copy(alpha = 0.5f),
                                    thickness = 0.5.dp,
                                    modifier = Modifier.padding(start = 14.dp)
                                )
                            }
                            val isInstalled = spec.id in state.installedModels
                            val isSelected = state.settings.selectedModelId == spec.id
                            val dl = state.downloadState?.takeIf { it.modelId == spec.id }
                            ModelInsetRow(
                                spec = spec,
                                isInstalled = isInstalled,
                                isSelected = isSelected,
                                downloadProgress = dl?.progress,
                                downloadStatus = dl?.statusText,
                                onSelect = {
                                    if (isInstalled) {
                                        viewModel.selectModel(spec.id)
                                        onClose()
                                    }
                                },
                                onDownload = { viewModel.downloadModel(spec) },
                                onCancelDownload = { viewModel.cancelDownload() },
                                onDelete = { viewModel.deleteModel(spec) }
                            )
                        }
                    }
                }
                item(key = "threads_group") {
                    InsetGroup {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Memory, null, tint = colors.primary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.settings_cpu_threads), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(2, 4, 6, 8).forEach { count ->
                                    val selected = state.settings.numThreads == count
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(34.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) colors.primary else colors.surfaceContainerHigh)
                                            .clickable { viewModel.setThreads(count) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "$count",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (selected) colors.onPrimary else colors.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // General Settings — iOS Inset Grouped List
        item(key = "general_label") {
            SectionLabel(stringResource(R.string.settings_section_general))
        }
        item(key = "general_group") {
            InsetGroup {
                // Floating mic row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (!hasOverlay) {
                                ctx.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${ctx.packageName}")
                                    )
                                )
                            } else if (!hasA11y) {
                                ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            } else {
                                onClose()
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_floating_mic), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        Text(
                            text = if (hasOverlay && hasA11y) stringResource(R.string.settings_floating_auto) else stringResource(R.string.settings_floating_tap),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hasOverlay && hasA11y) colors.tertiary else colors.onSurfaceVariant
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                InsetDivider()

                // Unrestricted Battery row (prevents Samsung/Android from killing Auto-Mic)
                val pm = remember { ctx.getSystemService(android.os.PowerManager::class.java) }
                val ignoringBattery = remember { pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (!ignoringBattery) {
                                runCatching {
                                    ctx.startActivity(
                                        Intent(
                                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                            Uri.parse("package:${ctx.packageName}")
                                        )
                                    )
                                }
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_battery), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        Text(
                            text = if (ignoringBattery) stringResource(R.string.settings_battery_ok) else stringResource(R.string.settings_battery_tap),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ignoringBattery) colors.tertiary else colors.onSurfaceVariant
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (VoxAccessibilityService.isXiaomiFamily()) {
                    InsetDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { VoxAccessibilityService.openAutoStartSettings(ctx) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.settings_autostart), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                            Text(
                                text = stringResource(R.string.settings_autostart_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                InsetDivider()

                // Theme segmented selector inside group
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            "system" to stringResource(R.string.theme_auto),
                            "dark" to stringResource(R.string.theme_dark),
                            "light" to stringResource(R.string.theme_light)
                        ).forEach { (id, label) ->
                            val selected = state.settings.themeMode == id
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) colors.primaryContainer else colors.surfaceContainerHigh)
                                    .clickable { viewModel.setThemeMode(id) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) colors.primary else colors.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                InsetDivider()

                SettingInsetToggle(
                    title = stringResource(R.string.settings_auto_copy),
                    checked = state.settings.autoCopy,
                    onCheckedChange = { viewModel.setAutoCopy(it) }
                )

                InsetDivider()

                SettingInsetToggle(
                    title = stringResource(R.string.settings_dynamic_color),
                    checked = state.settings.useDynamicColor,
                    onCheckedChange = { viewModel.setUseDynamicColor(it) }
                )
            }
        }

        // Open-source & Updates section
        item(key = "about_label") {
            SectionLabel(stringResource(R.string.settings_section_about))
        }
        item(key = "about_group") {
            val versionName = remember {
                runCatching {
                    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1.0.0"
                }.getOrDefault("1.0.0")
            }
            InsetGroup {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            viewModel.checkForUpdates { url ->
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_check_updates), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        Text(stringResource(R.string.settings_version_fmt, versionName), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }

                InsetDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            runCatching {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppConfig.GITHUB_URL)))
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_source_code), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        Text(AppConfig.GITHUB_REPO, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }

                if (AppConfig.TELEGRAM_CHANNEL_URL.isNotBlank()) {
                    InsetDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                runCatching {
                                    ctx.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(AppConfig.TELEGRAM_CHANNEL_URL))
                                    )
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.settings_telegram_channel), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                            Text(stringResource(R.string.settings_telegram_sub), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        item(key = "bottom_space") { Spacer(Modifier.height(14.dp)) }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
            letterSpacing = 0.sp,
            fontWeight = FontWeight.SemiBold
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 10.dp, top = 4.dp)
    )
}

@Composable
private fun InsetGroup(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) { content() }
    }
}

@Composable
private fun InsetDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        thickness = 0.5.dp,
        modifier = Modifier.padding(start = 14.dp)
    )
}

@Composable
private fun SettingInsetToggle(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ModelInsetRow(
    spec: WhisperModelSpec,
    isInstalled: Boolean,
    isSelected: Boolean,
    downloadProgress: Float?,
    downloadStatus: String?,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = isInstalled, onClick = onSelect)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = spec.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (isSelected && isInstalled) colors.primary else colors.onSurface
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = "${spec.approxSizeMb} MB",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = spec.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            when {
                downloadProgress != null -> {
                    IconButton(onClick = onCancelDownload, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Close, "Cancel", tint = colors.error, modifier = Modifier.size(19.dp))
                    }
                }
                isInstalled -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isSelected) {
                            Icon(
                                Icons.Rounded.Check,
                                "Selected",
                                tint = colors.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                "Delete",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                else -> {
                    IconButton(onClick = onDownload, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.Download,
                            "Download",
                            tint = colors.primary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }
        }
        if (downloadProgress != null) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { downloadProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape),
                color = colors.primary,
                trackColor = colors.surfaceContainerHigh
            )
            if (downloadStatus != null) {
                Spacer(Modifier.height(4.dp))
                Text(downloadStatus, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun LanguageSheetContent(
    selectedCode: String,
    onSelect: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .navigationBarsPadding()
    ) {
        Text(
            text = stringResource(R.string.language_title),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = colors.onSurface,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
        )
        Spacer(Modifier.height(8.dp))
        InsetGroup {
            LanguageCatalog.languages.forEachIndexed { idx, lang ->
                if (idx > 0) InsetDivider()
                val isSelected = lang.code == selectedCode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(lang.code) }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = lang.label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (isSelected) colors.primary else colors.onSurface
                    )
                    if (isSelected) {
                        Icon(Icons.Rounded.Check, null, tint = colors.primary, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun HistorySheetContent(
    items: List<TranscriptionItem>,
    onSelect: (TranscriptionItem) -> Unit,
    onCopy: (TranscriptionItem) -> Unit,
    onDelete: (TranscriptionItem) -> Unit,
    onClearAll: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val dateFmt = remember { SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 580.dp)
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.history_title_fmt, items.size),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = colors.onSurface
            )
            if (items.isNotEmpty()) {
                TextButton(onClick = onClearAll) {
                    Text(stringResource(R.string.history_clear_all), color = colors.error)
                }
            }
        }
        Spacer(Modifier.height(8.dp))

        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(stringResource(R.string.history_empty), color = colors.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(items, key = { it.id }) { item ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onSelect(item) },
                        shape = RoundedCornerShape(16.dp),
                        color = colors.surfaceContainerLow
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = item.text,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    textDirection = TextDirection.Content
                                ),
                                color = colors.onSurface,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${dateFmt.format(Date(item.timestampMs))} · ${item.inferenceTimeMs}ms",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant
                                )
                                Row {
                                    IconButton(onClick = { onCopy(item) }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Rounded.ContentCopy, "Copy", tint = colors.primary, modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(onClick = { onDelete(item) }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Rounded.DeleteOutline, "Delete", tint = colors.onSurfaceVariant, modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60
    val sec = totalSec % 60
    return String.format(Locale.US, "%02d:%02d", min, sec)
}
