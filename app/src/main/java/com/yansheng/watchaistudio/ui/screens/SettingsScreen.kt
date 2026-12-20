package com.yansheng.watchaistudio.ui.screens

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ListSubHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.RadioButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import com.yansheng.watchaistudio.BuildConfig
import com.yansheng.watchaistudio.data.MemoryProfile
import com.yansheng.watchaistudio.ui.WatchAiStudioViewModel

private data class ProxyPreset(
    val title: String,
    val url: String
)

private val PROXY_PRESETS = listOf(
    ProxyPreset(title = "HTTP 7890", url = "http://127.0.0.1:7890"),
    ProxyPreset(title = "HTTP 7891", url = "http://127.0.0.1:7891"),
    ProxyPreset(title = "SOCKS5 7890", url = "socks5://127.0.0.1:7890")
)

private val PORT_PRESETS = listOf(2048, 2049, 8048)

@Composable
fun SettingsScreen(
    viewModel: WatchAiStudioViewModel,
    onOpenAbout: () -> Unit
) {
    val settings by viewModel.settings.collectAsState()
    val runtime by viewModel.runtime.collectAsState()
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    var showApiKey by remember { mutableStateOf(false) }

    ScreenScaffold(
        scrollState = listState,
        contentPadding = PaddingValues(top = 48.dp, bottom = 56.dp, start = 12.dp, end = 12.dp)
    ) { contentPadding ->
        TransformingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item {
                ListHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("代理与内存")
                }
            }

            // 内存档位
            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("内存档位", color = MaterialTheme.colorScheme.primary)
                }
            }

            items(MemoryProfile.entries) { profile ->
                RadioButton(
                    selected = settings.memoryProfile == profile,
                    onSelect = { viewModel.setMemoryProfile(profile) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = { Text("${profile.displayName} ${profile.hardFuseMb}MB") },
                    secondaryLabel = {
                        Text("Go ${profile.goMemLimitMb}M · WAA ${profile.waaHeapMb}M")
                    }
                )
            }

            // 上游代理
            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("上游代理", color = MaterialTheme.colorScheme.primary)
                }
            }

            item {
                SwitchButton(
                    checked = settings.proxyEnabled,
                    onCheckedChange = { viewModel.setProxyEnabled(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = { Text("启用上游代理") },
                    secondaryLabel = {
                        Text(if (settings.proxyEnabled) settings.proxyUrl else "已关闭 · 仅直连")
                    }
                )
            }

            if (settings.proxyEnabled) {
                items(PROXY_PRESETS) { preset ->
                    RadioButton(
                        selected = settings.proxyUrl.equals(preset.url, ignoreCase = true),
                        onSelect = { viewModel.setProxyUrl(preset.url) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        label = { Text(preset.title) },
                        secondaryLabel = { Text(preset.url.substringAfter("://")) }
                    )
                }
            }

            // 服务端口
            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("服务端口", color = MaterialTheme.colorScheme.primary)
                }
            }

            items(PORT_PRESETS) { port ->
                RadioButton(
                    selected = settings.listenPort == port,
                    onSelect = { viewModel.setListenPort(port) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = { Text(":$port${if (port == 2048) " (默认)" else ""}") },
                    secondaryLabel = { Text("仅监听 127.0.0.1") }
                )
            }

            // API 密钥
            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("API 密钥", color = MaterialTheme.colorScheme.primary)
                }
            }

            item {
                val hasKey = settings.apiKey.isNotBlank()
                Card(
                    onClick = {
                        if (hasKey) {
                            showApiKey = !showApiKey
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    colors = CardDefaults.cardColors(
                        containerColor = if (hasKey) {
                            MaterialTheme.colorScheme.surfaceContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        }
                    )
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "当前密钥",
                                style = MaterialTheme.typography.bodyExtraSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                            if (hasKey) {
                                Icon(
                                    imageVector = if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showApiKey) "隐藏密钥" else "显示密钥",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Text(
                            text = when {
                                !hasKey -> "未启用"
                                showApiKey -> settings.apiKey
                                else -> maskApiKey(settings.apiKey)
                            },
                            modifier = if (hasKey && showApiKey) {
                                Modifier
                                    .fillMaxWidth()
                                    .basicMarquee(iterations = Int.MAX_VALUE)
                            } else {
                                Modifier.fillMaxWidth()
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = if (hasKey) FontFamily.Monospace else FontFamily.Default,
                            color = if (hasKey) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1
                        )
                    }
                }
            }

            item {
                FilledTonalButton(
                    onClick = {
                        viewModel.generateRandomApiKey()
                        showApiKey = false
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Rounded.Key, contentDescription = null) },
                    label = { Text("生成随机密钥") }
                )
            }

            if (settings.apiKey.isNotBlank()) {
                item {
                    Button(
                        onClick = {
                            showApiKey = false
                            viewModel.clearApiKey()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        ),
                        icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null) },
                        label = { Text("清除密钥") }
                    )
                }
            }

            // 稳定性
            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("稳定性", color = MaterialTheme.colorScheme.primary)
                }
            }

            item {
                SwitchButton(
                    checked = settings.autoRestartOnCrash,
                    onCheckedChange = { viewModel.setAutoRestartOnCrash(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = { Text("崩溃自动重启") },
                    secondaryLabel = { Text("内核异常退出时拉起") }
                )
            }

            item {
                FilledTonalButton(
                    onClick = { viewModel.restartService() },
                    enabled = !runtime.isStarting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Rounded.RestartAlt, contentDescription = null) },
                    label = { Text("立即重启服务") },
                    secondaryLabel = { Text("使最新设置立即生效") }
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
                    secondaryLabel = { Text("v${BuildConfig.VERSION_NAME} · 协议与声明") }
                )
            }
        }
    }
}

private fun maskApiKey(apiKey: String): String {
    val trimmed = apiKey.trim()
    if (trimmed.isEmpty()) return "未启用"
    return when {
        trimmed.startsWith("sk-watch-") -> "sk-watch-••••"
        trimmed.length > 8 -> "${trimmed.take(4)}••••"
        else -> "••••"
    }
}
