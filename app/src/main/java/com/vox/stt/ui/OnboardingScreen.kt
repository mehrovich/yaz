package com.vox.stt.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vox.stt.R
import com.vox.stt.VoxViewModel
import com.vox.stt.data.ModelCatalog
import com.vox.stt.overlay.VoxAccessibilityService

/**
 * 2-step Nothing OS × Telegram onboarding flow:
 * - Step 1: Guided permissions checklist (Mic, Notifications, Overlay, Battery, Auto Floating Mic).
 * - Step 2: Highlighted Telegram TinyASR Persian offline model download.
 */
@Composable
fun OnboardingScreen(
    viewModel: VoxViewModel,
    onComplete: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var step by remember { mutableIntStateOf(0) }

    fun checkMic() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    fun checkNotif() = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    fun checkOverlay() = Settings.canDrawOverlays(ctx)
    fun checkBattery() = ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true
    fun checkA11y() = VoxAccessibilityService.isRunning

    var hasMic by remember { mutableStateOf(checkMic()) }
    var hasNotif by remember { mutableStateOf(checkNotif()) }
    var hasOverlay by remember { mutableStateOf(checkOverlay()) }
    var hasBattery by remember { mutableStateOf(checkBattery()) }
    var hasA11y by remember { mutableStateOf(checkA11y()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasMic = checkMic()
                hasNotif = checkNotif()
                hasOverlay = checkOverlay()
                hasBattery = checkBattery()
                hasA11y = checkA11y()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasMic = it }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasNotif = it }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colors.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            // Minimal step progress dots (no Skip so required permissions are always completed)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(2) { idx ->
                        Box(
                            modifier = Modifier
                                .width(if (idx == step) 24.dp else 8.dp)
                                .height(6.dp)
                                .clip(CircleShape)
                                .background(if (idx == step) colors.primary else colors.outlineVariant)
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            if (step == 0) {
                val requiresNotif = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                val pendingCount = listOf(
                    hasMic,
                    !requiresNotif || hasNotif,
                    hasOverlay,
                    hasBattery
                ).count { !it }
                val allPermissionsGranted = pendingCount == 0

                Text(
                    text = stringResource(R.string.onboarding_setup_title),
                    style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.onSurface
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.onboarding_setup_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )

                Spacer(Modifier.height(20.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PermissionGuideRow(
                        icon = Icons.Rounded.Mic,
                        title = stringResource(R.string.perm_mic_title),
                        guide = stringResource(R.string.perm_mic_guide),
                        granted = hasMic,
                        onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                    )
                    if (requiresNotif) {
                        PermissionGuideRow(
                            icon = Icons.Rounded.Notifications,
                            title = stringResource(R.string.perm_notif_title),
                            guide = stringResource(R.string.perm_notif_guide),
                            granted = hasNotif,
                            onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                        )
                    }
                    PermissionGuideRow(
                        icon = Icons.Rounded.PictureInPictureAlt,
                        title = stringResource(R.string.perm_overlay_title),
                        guide = stringResource(R.string.perm_overlay_guide),
                        granted = hasOverlay,
                        onClick = {
                            ctx.startActivity(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                            )
                        }
                    )
                    PermissionGuideRow(
                        icon = Icons.Rounded.BatteryChargingFull,
                        title = stringResource(R.string.perm_battery_title),
                        guide = stringResource(R.string.perm_battery_guide),
                        granted = hasBattery,
                        onClick = {
                            runCatching {
                                ctx.startActivity(
                                    Intent(
                                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        Uri.parse("package:${ctx.packageName}")
                                    )
                                )
                            }
                        }
                    )
                    if (VoxAccessibilityService.isXiaomiFamily()) {
                        PermissionGuideRow(
                            icon = Icons.Rounded.BatteryChargingFull,
                            title = stringResource(R.string.perm_autostart_title),
                            guide = stringResource(R.string.perm_autostart_guide),
                            granted = false,
                            onClick = { VoxAccessibilityService.openAutoStartSettings(ctx) }
                        )
                    }
                    PermissionGuideRow(
                        icon = Icons.Rounded.TouchApp,
                        title = stringResource(R.string.perm_a11y_title),
                        guide = stringResource(R.string.perm_a11y_guide),
                        granted = hasA11y,
                        onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    )
                    if (!hasA11y && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(colors.primaryContainer.copy(alpha = 0.55f))
                                .border(
                                    width = 1.dp,
                                    color = colors.primary.copy(alpha = 0.25f),
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .clickable {
                                    ctx.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:${ctx.packageName}")
                                        )
                                    )
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.perm_restricted_title),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.onPrimaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colors.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.perm_restricted_guide),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .clickable(enabled = allPermissionsGranted) { step = 1 },
                    shape = RoundedCornerShape(26.dp),
                    color = if (allPermissionsGranted) colors.primary else colors.surfaceContainerHigh
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = when {
                                allPermissionsGranted -> stringResource(R.string.onboarding_continue)
                                pendingCount == 1 -> stringResource(R.string.onboarding_enable_more_one, pendingCount)
                                else -> stringResource(R.string.onboarding_enable_more_other, pendingCount)
                            },
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (allPermissionsGranted) colors.onPrimary else colors.onSurfaceVariant
                        )
                    }
                }
            } else {
                val downloadableModels = remember { ModelCatalog.models.filter { it.baseUrl.isNotBlank() } }
                val recommendedModel = remember(downloadableModels) {
                    downloadableModels.firstOrNull { it.id == "tinyasr-fa" } ?: downloadableModels.first()
                }
                val otherModels = remember(downloadableModels, recommendedModel) {
                    downloadableModels.filter { it.id != recommendedModel.id }
                }
                val hasAnyModelInstalled = downloadableModels.any { it.id in state.installedModels }
                val isDownloading = state.downloadState != null

                Text(
                    text = stringResource(R.string.onboarding_models_title),
                    style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.onSurface
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.onboarding_models_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )

                Spacer(Modifier.height(18.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val recInstalled = recommendedModel.id in state.installedModels
                    val recDl = state.downloadState?.takeIf { it.modelId == recommendedModel.id }

                    // Highlighted Recommended Telegram Model Card
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(colors.surfaceContainerLow)
                            .border(
                                width = 1.5.dp,
                                color = if (recInstalled) Color(0xFF34D399).copy(alpha = 0.65f) else colors.primary,
                                shape = RoundedCornerShape(20.dp)
                            )
                            .clickable(enabled = !recInstalled && !isDownloading) {
                                viewModel.downloadModel(recommendedModel)
                            }
                            .padding(18.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (recInstalled) Color(0xFF34D399) else colors.primary)
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = if (recInstalled) {
                                        stringResource(R.string.onboarding_installed_recommended)
                                    } else {
                                        stringResource(R.string.onboarding_recommended_badge, recommendedModel.badge)
                                    },
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (recInstalled) Color(0xFF0A1F18) else colors.onPrimary,
                                    letterSpacing = 0.sp
                                )
                            }
                            if (recInstalled) {
                                Icon(Icons.Rounded.Check, null, tint = Color(0xFF34D399), modifier = Modifier.size(22.dp))
                            } else if (recDl == null) {
                                Icon(Icons.Rounded.Download, null, tint = colors.primary, modifier = Modifier.size(22.dp))
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(recommendedModel.displayName, style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
                        Spacer(Modifier.height(4.dp))
                        Text(recommendedModel.description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)

                        if (recDl != null) {
                            Spacer(Modifier.height(12.dp))
                            LinearProgressIndicator(
                                progress = { recDl.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape),
                                color = colors.primary,
                                trackColor = colors.surfaceContainerHigh
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(recDl.statusText, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        }
                    }

                    // All other downloadable models
                    otherModels.forEach { spec ->
                        val installed = spec.id in state.installedModels
                        val dl = state.downloadState?.takeIf { it.modelId == spec.id }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(colors.surfaceContainerLow)
                                .border(
                                    width = 1.dp,
                                    color = if (installed) Color(0xFF34D399).copy(alpha = 0.45f) else colors.outlineVariant,
                                    shape = RoundedCornerShape(18.dp)
                                )
                                .clickable(enabled = !installed && !isDownloading) {
                                    viewModel.downloadModel(spec)
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            spec.displayName,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.onSurface
                                        )
                                        Text(
                                            "${spec.approxSizeMb} MB",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.onSurfaceVariant
                                        )
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        spec.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                if (installed) {
                                    Icon(Icons.Rounded.Check, null, tint = Color(0xFF34D399), modifier = Modifier.size(20.dp))
                                } else if (dl == null) {
                                    Icon(Icons.Rounded.Download, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                }
                            }
                            if (dl != null) {
                                Spacer(Modifier.height(10.dp))
                                LinearProgressIndicator(
                                    progress = { dl.progress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(CircleShape),
                                    color = colors.primary,
                                    trackColor = colors.surfaceContainerHigh
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(dl.statusText, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .clickable(enabled = hasAnyModelInstalled) { onComplete() },
                    shape = RoundedCornerShape(26.dp),
                    color = if (hasAnyModelInstalled) colors.primary else colors.surfaceContainerHigh
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = when {
                                hasAnyModelInstalled -> stringResource(R.string.onboarding_start)
                                isDownloading -> stringResource(R.string.onboarding_downloading)
                                else -> stringResource(R.string.onboarding_download_required)
                            },
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (hasAnyModelInstalled) colors.onPrimary else colors.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionGuideRow(
    icon: ImageVector,
    title: String,
    guide: String,
    granted: Boolean,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surfaceContainerLow)
            .border(
                width = 1.dp,
                color = if (granted) Color(0xFF34D399).copy(alpha = 0.45f) else colors.outlineVariant,
                shape = RoundedCornerShape(18.dp)
            )
            .clickable(enabled = !granted, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (granted) Color(0xFF142922) else colors.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (granted) Icons.Rounded.Check else icon,
                contentDescription = null,
                tint = if (granted) Color(0xFF34D399) else colors.primary,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            Spacer(Modifier.height(2.dp))
            Text(guide, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (!granted) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}
