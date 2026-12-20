package com.yansheng.watchaistudio.tile

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material.ChipColors
import androidx.wear.protolayout.material.CompactChip
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import androidx.wear.protolayout.material.layouts.PrimaryLayout
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.yansheng.watchaistudio.core.WatchAiStudioStateHolder
import com.yansheng.watchaistudio.service.AiStudioForegroundService

/**
 * Wear OS Material 卡片风格原生磁贴（参考 WatchMeta ProxyTileService）：
 * - 顶部：WatchAIStudio 标题
 * - 中部：运行状态徽章 + RSS/模型数 + 本机监听地址（点击打开主界面）
 * - 底部：一键启动 / 停止服务胶囊按钮
 */
class AiStudioTileService : TileService() {

    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest
    ): ListenableFuture<TileBuilders.Tile> {
        val clickedId = requestParams.currentState.lastClickableId
        if (clickedId == CLICK_ID_TOGGLE) {
            val current = WatchAiStudioStateHolder.runtime.value
            if (current.isRunning || current.isStarting) {
                AiStudioForegroundService.stopService(applicationContext)
            } else {
                AiStudioForegroundService.startService(applicationContext)
            }
        }

        val snap = WatchAiStudioStateHolder.runtime.value
        val active = snap.isRunning || snap.isStarting

        val statusText = when {
            snap.isStarting -> "● 正在启动..."
            snap.isRunning && snap.healthy -> "● 服务就绪"
            snap.isRunning -> "● 运行探活中"
            !snap.errorMessage.isNullOrBlank() -> "✕ 异常已停止"
            else -> "○ 服务已停止"
        }
        val statusColor = when {
            snap.isRunning && snap.healthy -> 0xFF5BE49B.toInt()
            snap.isStarting || snap.isRunning -> 0xFF7CD6FF.toInt()
            !snap.errorMessage.isNullOrBlank() -> 0xFFFFB4AB.toInt()
            else -> 0xFF94A3B8.toInt()
        }

        val primaryLine = if (active) {
            val mem = if (snap.rssMb > 0) "${snap.rssMb}MB" else "--"
            "$mem · ${snap.modelCount} 模型"
        } else {
            "${snap.accountCount} 个账户"
        }
        val metaLine = if (snap.listenAddr.isNotBlank()) {
            snap.listenAddr
        } else {
            "127.0.0.1:2048"
        }

        val toggleClickable = ModifiersBuilders.Clickable.Builder()
            .setId(CLICK_ID_TOGGLE)
            .setOnClick(ActionBuilders.LoadAction.Builder().build())
            .build()

        val openAppClickable = ModifiersBuilders.Clickable.Builder()
            .setId(CLICK_ID_OPEN_APP)
            .setOnClick(
                ActionBuilders.LaunchAction.Builder()
                    .setAndroidActivity(
                        ActionBuilders.AndroidActivity.Builder()
                            .setPackageName(packageName)
                            .setClassName("$packageName.MainActivity")
                            .build()
                    )
                    .build()
            )
            .build()

        val statusCard = LayoutElementBuilders.Box.Builder()
            .setWidth(expand())
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(openAppClickable)
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(argb(if (active) 0xFF122330.toInt() else 0xFF18202C.toInt()))
                            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(18f)).build())
                            .build()
                    )
                    .setBorder(
                        ModifiersBuilders.Border.Builder()
                            .setWidth(dp(1f))
                            .setColor(argb(if (active) 0xFF28556B.toInt() else 0xFF2A3442.toInt()))
                            .build()
                    )
                    .setPadding(
                        ModifiersBuilders.Padding.Builder()
                            .setStart(dp(12f))
                            .setEnd(dp(12f))
                            .setTop(dp(10f))
                            .setBottom(dp(10f))
                            .build()
                    )
                    .build()
            )
            .addContent(
                LayoutElementBuilders.Column.Builder()
                    .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                    .addContent(
                        Text.Builder(this, statusText)
                            .setTypography(Typography.TYPOGRAPHY_CAPTION1)
                            .setColor(argb(statusColor))
                            .setMaxLines(1)
                            .build()
                    )
                    .addContent(
                        LayoutElementBuilders.Spacer.Builder()
                            .setHeight(dp(3f))
                            .build()
                    )
                    .addContent(
                        Text.Builder(this, primaryLine)
                            .setTypography(Typography.TYPOGRAPHY_TITLE3)
                            .setColor(argb(0xFFF1F5F9.toInt()))
                            .setMaxLines(1)
                            .build()
                    )
                    .addContent(
                        LayoutElementBuilders.Spacer.Builder()
                            .setHeight(dp(2f))
                            .build()
                    )
                    .addContent(
                        Text.Builder(this, metaLine)
                            .setTypography(Typography.TYPOGRAPHY_CAPTION2)
                            .setColor(argb(0xFF94A3B8.toInt()))
                            .setMaxLines(1)
                            .build()
                    )
                    .build()
            )
            .build()

        val primaryChip = CompactChip.Builder(
            this,
            if (active) "停止服务" else "启动服务",
            toggleClickable,
            requestParams.deviceConfiguration
        )
            .setChipColors(
                ChipColors(
                    argb(if (active) 0xFF5C1D1D.toInt() else 0xFF004C6A.toInt()),
                    argb(if (active) 0xFFFFDAD6.toInt() else 0xFFC4E7FF.toInt())
                )
            )
            .build()

        val layout = PrimaryLayout.Builder(requestParams.deviceConfiguration)
            .setPrimaryLabelTextContent(
                Text.Builder(this, "WatchAIStudio")
                    .setTypography(Typography.TYPOGRAPHY_CAPTION1)
                    .setColor(argb(0xFF7CD6FF.toInt()))
                    .build()
            )
            .setContent(statusCard)
            .setPrimaryChipContent(primaryChip)
            .build()

        val timeline = TimelineBuilders.Timeline.Builder()
            .addTimelineEntry(
                TimelineBuilders.TimelineEntry.Builder()
                    .setLayout(LayoutElementBuilders.Layout.Builder().setRoot(layout).build())
                    .build()
            )
            .build()

        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setFreshnessIntervalMillis(30_000L)
            .setTileTimeline(timeline)
            .build()

        return Futures.immediateFuture(tile)
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest
    ): ListenableFuture<ResourceBuilders.Resources> {
        return Futures.immediateFuture(
            ResourceBuilders.Resources.Builder()
                .setVersion(RESOURCES_VERSION)
                .build()
        )
    }

    companion object {
        private const val RESOURCES_VERSION = "1"
        private const val CLICK_ID_TOGGLE = "toggle_service"
        private const val CLICK_ID_OPEN_APP = "open_app"
    }
}
