package com.yansheng.watchaistudio.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import com.yansheng.watchaistudio.BuildConfig
import com.yansheng.watchaistudio.ui.WatchAiStudioViewModel
import java.util.Locale

private enum class CoreVisualState {
    STOPPED, STARTING, RUNNING, ERROR
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    viewModel: WatchAiStudioViewModel,
    onOpenModels: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenAbout: () -> Unit
) {
    val runtime by viewModel.runtime.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val accounts by viewModel.accounts.collectAsState()
    val logs by viewModel.logs.collectAsState()
    val isProbing by viewModel.isProbing.collectAsState()

    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val haptic = LocalHapticFeedback.current

    val visualState = when {
        runtime.isStarting -> CoreVisualState.STARTING
        runtime.isRunning -> CoreVisualState.RUNNING
        !runtime.errorMessage.isNullOrBlank() -> CoreVisualState.ERROR
        else -> CoreVisualState.STOPPED
    }

    val hardFuseMb = settings.memoryProfile.hardFuseMb.coerceAtLeast(1)
    val rawMemRatio = (runtime.rssMb.toFloat() / hardFuseMb.toFloat()).coerceIn(0f, 1f)
    val animatedMemRatio by animateFloatAsState(
        targetValue = if (runtime.isRunning) rawMemRatio else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "memRatio"
    )
    val targetMemColor = when {
        rawMemRatio > 0.85f -> MaterialTheme.colorScheme.error
        rawMemRatio >= 0.65f -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    val animatedMemColor by animateColorAsState(
        targetValue = targetMemColor,
        animationSpec = tween(durationMillis = 360),
        label = "memColor"
    )

    val listenAddress = "http://127.0.0.1:${settings.listenPort}"

    ScreenScaffold(
        scrollState = listState,
        contentPadding = PaddingValues(top = 34.dp, bottom = 52.dp, start = 14.dp, end = 14.dp)
    ) { contentPadding ->
        TransformingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 主控核心区：居中圆形开关 + 状态过渡动画
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    PowerControlOrb(
                        state = visualState,
                        onClick = {
                            if (!runtime.isStarting) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.toggleService()
                            }
                        }
                    )

                    Spacer(Modifier.height(10.dp))

                    AnimatedContent(
                        targetState = visualState,
                        transitionSpec = {
                            (fadeIn(tween(220)) + scaleIn(initialScale = 0.92f, animationSpec = tween(220)))
                                .togetherWith(fadeOut(tween(160)))
                        },
                        label = "statusLabel"
                    ) { target ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            val (label, color) = when (target) {
                                CoreVisualState.RUNNING -> "运行中" to MaterialTheme.colorScheme.secondary
                                CoreVisualState.STARTING -> "启动中" to MaterialTheme.colorScheme.primary
                                CoreVisualState.ERROR -> "启动异常" to MaterialTheme.colorScheme.error
                                CoreVisualState.STOPPED -> "已停止" to MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Text(
                                text = label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = color,
                                maxLines = 1
                            )
                            val subText = when (target) {
                                CoreVisualState.RUNNING -> {
                                    if (runtime.uptimeSec > 0L) "已运行 ${formatUptime(runtime.uptimeSec)}"
                                    else "轻点圆钮停止"
                                }
                                CoreVisualState.STARTING -> "正在加载本地内核"
                                CoreVisualState.ERROR -> runtime.errorMessage.orEmpty()
                                CoreVisualState.STOPPED -> "轻点圆钮启动"
                            }
                            Text(
                                text = subText,
                                style = MaterialTheme.typography.bodyExtraSmall,
                                color = if (target == CoreVisualState.ERROR) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // 精炼核心仪表卡片：监听地址、平滑内存水位、账户/模型数（运行中可点按探活）
            item {
                Card(
                    onClick = {
                        if (runtime.isRunning && !isProbing) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.probeHealthNow()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val inlineError = runtime.errorMessage?.takeIf { runtime.isRunning && it.isNotBlank() }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .combinedClickable(
                                    onClick = {
                                        if (runtime.isRunning && !isProbing) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            viewModel.probeHealthNow()
                                        }
                                    },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        viewModel.copyToClipboard("api_url", listenAddress, "已复制接口地址")
                                    }
                                ),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = listenAddress,
                                    modifier = Modifier
                                        .weight(1f)
                                        .basicMarquee(iterations = Int.MAX_VALUE),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                                val (badgeText, badgeColor) = when {
                                    isProbing -> "探活中" to MaterialTheme.colorScheme.primary
                                    runtime.isRunning && runtime.healthy -> "就绪" to MaterialTheme.colorScheme.secondary
                                    accounts.isEmpty() -> "待导入" to MaterialTheme.colorScheme.tertiary
                                    runtime.isRunning || runtime.isStarting || runtime.generationState == "STARTING" ->
                                        "拉取中" to MaterialTheme.colorScheme.tertiary
                                    else -> "本机" to MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Text(
                                    text = badgeText,
                                    style = MaterialTheme.typography.bodyExtraSmall,
                                    color = badgeColor,
                                    maxLines = 1
                                )
                            }

                            Text(
                                text = "长按复制 · 不鉴权 Key 随便填",
                                style = MaterialTheme.typography.bodyExtraSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            if (inlineError != null) {
                                Text(
                                    text = inlineError,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .basicMarquee(iterations = Int.MAX_VALUE),
                                    style = MaterialTheme.typography.bodyExtraSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 1
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "RSS 内存",
                                    style = MaterialTheme.typography.bodyExtraSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "${runtime.rssMb} / $hardFuseMb MB",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (runtime.isRunning) animatedMemColor else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(animatedMemRatio.coerceIn(0f, 1f))
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(animatedMemColor)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            MetricMini(label = "峰值", value = "${runtime.peakRssMb}M")
                            MetricMini(label = "账户", value = "${maxOf(runtime.accountCount, accounts.size)}")
                            MetricMini(label = "模型", value = "${runtime.modelCount}")
                        }
                    }
                }
            }

            // 原生 Wear M3 胶囊入口
            item {
                FilledTonalButton(
                    onClick = onOpenModels,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
                    label = { Text("模型列表") },
                    secondaryLabel = {
                        Text(
                            text = if (runtime.modelCount > 0) "已拉取 ${runtime.modelCount} 个" else "查看可用模型",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }

            item {
                FilledTonalButton(
                    onClick = onOpenAccounts,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Rounded.AccountCircle, contentDescription = null) },
                    label = { Text("账户管理") },
                    secondaryLabel = {
                        Text(
                            text = if (accounts.isEmpty()) "扫码安全导入" else "已导入 ${accounts.size} 个账户",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }

            item {
                FilledTonalButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                    label = { Text("代理与内存") },
                    secondaryLabel = {
                        val proxyTag = if (settings.proxyEnabled) "代理开" else "直连"
                        Text(
                            text = "${settings.memoryProfile.displayName} ${settings.memoryProfile.hardFuseMb}M · $proxyTag",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }

            item {
                FilledTonalButton(
                    onClick = onOpenLogs,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Rounded.Terminal, contentDescription = null) },
                    label = { Text("运行日志") },
                    secondaryLabel = {
                        Text(
                            text = if (logs.isEmpty()) "实时脱敏输出" else "共 ${logs.size} 行",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }

            item {
                FilledTonalButton(
                    onClick = onOpenAbout,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Rounded.Info, contentDescription = null) },
                    label = { Text("关于应用") },
                    secondaryLabel = { Text("v${BuildConfig.VERSION_NAME}") }
                )
            }
        }
    }
}

@Composable
private fun PowerControlOrb(
    state: CoreVisualState,
    onClick: () -> Unit
) {
    val containerColor by animateColorAsState(
        targetValue = when (state) {
            CoreVisualState.RUNNING -> MaterialTheme.colorScheme.secondaryContainer
            CoreVisualState.STARTING -> MaterialTheme.colorScheme.primaryContainer
            CoreVisualState.ERROR -> MaterialTheme.colorScheme.errorContainer
            CoreVisualState.STOPPED -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(durationMillis = 320),
        label = "orbContainer"
    )
    val contentColor by animateColorAsState(
        targetValue = when (state) {
            CoreVisualState.RUNNING -> MaterialTheme.colorScheme.secondary
            CoreVisualState.STARTING -> MaterialTheme.colorScheme.primary
            CoreVisualState.ERROR -> MaterialTheme.colorScheme.error
            CoreVisualState.STOPPED -> MaterialTheme.colorScheme.primary
        },
        animationSpec = tween(durationMillis = 320),
        label = "orbContent"
    )
    val orbScale by animateFloatAsState(
        targetValue = when (state) {
            CoreVisualState.RUNNING -> 1.03f
            CoreVisualState.STARTING -> 0.96f
            else -> 1.0f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "orbScale"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "breathingHalo")
    val haloScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "haloScale"
    )
    val haloAlpha by infiniteTransition.animateFloat(
        initialValue = 0.22f,
        targetValue = 0.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "haloAlpha"
    )

    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier.size(90.dp),
        contentAlignment = Alignment.Center
    ) {
        if (state == CoreVisualState.RUNNING) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .scale(haloScale)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondary.copy(alpha = haloAlpha))
            )
        }

        if (state == CoreVisualState.STARTING) {
            CircularProgressIndicator(
                modifier = Modifier.size(84.dp),
                colors = ProgressIndicatorDefaults.colors(
                    indicatorColor = MaterialTheme.colorScheme.primary,
                    trackColor = Color.Transparent
                )
            )
        }

        Box(
            modifier = Modifier
                .size(68.dp)
                .scale(orbScale)
                .clip(CircleShape)
                .background(containerColor)
                .clickable(
                    enabled = state != CoreVisualState.STARTING,
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = state == CoreVisualState.RUNNING,
                transitionSpec = {
                    (fadeIn(tween(200)) + scaleIn(initialScale = 0.8f, animationSpec = tween(200)))
                        .togetherWith(fadeOut(tween(140)))
                },
                label = "orbIcon"
            ) { running ->
                Icon(
                    imageVector = if (running) Icons.Rounded.Stop else Icons.Rounded.PowerSettingsNew,
                    contentDescription = if (running) "停止服务" else "启动服务",
                    tint = contentColor,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
    }
}

@Composable
private fun MetricMini(label: String, value: String) {
    Text(
        text = "$label $value",
        style = MaterialTheme.typography.bodyExtraSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1
    )
}

private fun formatUptime(totalSec: Long): String {
    val sec = totalSec.coerceAtLeast(0L)
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}
