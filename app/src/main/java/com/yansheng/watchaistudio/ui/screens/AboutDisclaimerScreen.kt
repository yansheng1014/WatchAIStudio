package com.yansheng.watchaistudio.ui.screens

import android.os.Build
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ListSubHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import com.yansheng.watchaistudio.BuildConfig

/**
 * 标准 Wear OS Material 3「关于应用」主页。
 */
@Composable
fun AboutScreen(
    onOpenLicense: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenDisclaimer: () -> Unit,
    onBack: () -> Unit
) {
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"

    ScreenScaffold(
        scrollState = listState,
        contentPadding = PaddingValues(top = 48.dp, bottom = 94.dp, start = 14.dp, end = 14.dp),
        edgeButton = {
            EdgeButton(onClick = onBack) {
                Text("返回")
            }
        }
    ) { contentPadding ->
        TransformingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "关于应用",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "WatchAIStudio",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item {
                Card(
                    onClick = {},
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AboutInfoRow(label = "设备名称", value = "${Build.MANUFACTURER} ${Build.MODEL}")
                        AboutInfoRow(label = "架构与系统", value = "Android ${Build.VERSION.RELEASE} · $primaryAbi")
                        AboutInfoRow(label = "作者", value = "yansheng1014")
                        AboutInfoRow(label = "开源协议", value = "MIT License")
                    }
                }
            }

            item {
                FilledTonalButton(
                    onClick = onOpenLicense,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Rounded.Code, contentDescription = null) },
                    label = { Text("开源许可") }
                )
            }

            item {
                FilledTonalButton(
                    onClick = onOpenPrivacy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Rounded.Policy, contentDescription = null) },
                    label = { Text("隐私声明") }
                )
            }

            item {
                FilledTonalButton(
                    onClick = onOpenDisclaimer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Rounded.Gavel, contentDescription = null) },
                    label = { Text("使用声明") }
                )
            }
        }
    }
}

@Composable
private fun AboutInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyExtraSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 8.dp)
        )
    }
}

/**
 * 独立协议阅读页（开源许可 / 隐私声明 / 使用声明）。
 */
@Composable
fun LegalDocScreen(
    docType: String,
    onBack: () -> Unit
) {
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()

    val title = when (docType) {
        "license" -> "开源许可"
        "privacy" -> "隐私声明"
        else -> "使用声明"
    }

    val paragraphs = when (docType) {
        "license" -> listOf(
            "WatchAIStudio — MIT License\nCopyright (c) yansheng1014",
            "上游核心致谢：Mag1cFall/AIStudio2API",
            "AndroidX Wear Compose Material 3 — Apache 2.0",
            "Kotlinx Coroutines / Serialization — Apache 2.0",
            "NanoHTTPD — BSD 3-Clause License",
            "ZXing Core — Apache 2.0",
            "包名：${BuildConfig.APPLICATION_ID}\n版本：v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        )
        "privacy" -> listOf(
            "1. 纯本机存储：所有导入的账户 Cookie JSON 仅保存于手表应用私有目录（文件权限 0600），不上传至任何第三方服务器。",
            "2. 仅本地回环：API 服务固定监听 127.0.0.1，不会暴露到公网或局域网。",
            "3. 临时导入保护：局域网扫码导入仅在打开页面时启用，强制 4 位一次性 PIN 校验，离开页面或超时 5 分钟自动关闭。",
            "4. 零遥测：不集成任何统计、广告、崩溃上报或行为追踪 SDK。"
        )
        else -> listOf(
            "1. 本地运行：本软件在手表本机启动 AIStudio2API 兼容服务，不内置任何账户或节点。",
            "2. 配合代理：访问上游接口需配合手表端本地代理（如 WatchMeta 127.0.0.1:7890）使用。",
            "3. 合规使用：请严格遵守当地法律法规与相关平台服务条款，严禁用于任何违规用途。",
            "4. 风险自担：本软件按「现状」提供，因自行导入账户或第三方代理产生的风险由用户自行承担。"
        )
    }

    ScreenScaffold(
        scrollState = listState,
        contentPadding = PaddingValues(top = 48.dp, bottom = 94.dp, start = 18.dp, end = 18.dp),
        edgeButton = {
            EdgeButton(onClick = onBack) {
                Text("返回")
            }
        }
    ) { contentPadding ->
        TransformingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                ListHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text(title, color = MaterialTheme.colorScheme.primary)
                }
            }

            paragraphs.forEach { text ->
                item {
                    Text(
                        text = text,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * 首次启动使用声明与免责协议页。
 */
@Composable
fun FirstLaunchDisclaimerScreen(onAccept: () -> Unit) {
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()

    ScreenScaffold(
        scrollState = listState,
        contentPadding = PaddingValues(top = 48.dp, bottom = 94.dp, start = 18.dp, end = 18.dp),
        edgeButton = {
            EdgeButton(onClick = onAccept) {
                Text("同意并继续")
            }
        }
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
                    Text("使用声明")
                }
            }

            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("服务与合规", color = MaterialTheme.colorScheme.primary)
                }
            }

            item {
                Text(
                    text = "1. 本软件在手表本地运行，仅提供本地回环服务（127.0.0.1），不内置账户或代理。\n" +
                        "2. 使用前需自行配合本地代理（如 WatchMeta）与合法账户。\n" +
                        "3. 请遵守当地法律法规及相关服务条款，责任由用户自担。",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("隐私承诺", color = MaterialTheme.colorScheme.secondary)
                }
            }

            item {
                Text(
                    text = "所有 Cookie 凭据仅存本机私有目录（0600），不收集、不上传任何数据，无遥测与统计。",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            item {
                Text(
                    text = "点击下方按钮即表示已阅读并同意",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyExtraSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
