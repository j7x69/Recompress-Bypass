package com.recompress.bypass

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 3 Tab điều hướng chính của ứng dụng v1.3.0
 */
enum class AppMainTab {
    STUDIO,
    TOOLS,
    SETTINGS
}

/**
 * Bộ lưu trữ khung nền siêu nhẹ (1 pass GPU GraphicsLayer) cho hiệu ứng Kính Mờ (Frosted Blur):
 * Không dùng shader bẻ cong chữ hay tán sắc cầu vồng, không chạy cảm biến nền,
 * hoạt động siêu mượt 120Hz và tương thích rộng.
 */
@Stable
class FrostedBackdropState(
    val layer: GraphicsLayer
) {
    var rootOriginInRoot by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberLiquidBackdropState(): FrostedBackdropState {
    val graphicsLayer = rememberGraphicsLayer()
    return remember(graphicsLayer) {
        FrostedBackdropState(graphicsLayer)
    }
}

/**
 * Ghi lại khung nền 1 lượt duy nhất để thanh Tab kính mờ phía dưới lấy mẫu làm mờ.
 */
fun Modifier.captureLiquidBackdrop(backdrop: FrostedBackdropState): Modifier = this
    .onGloballyPositioned { coords ->
        backdrop.rootOriginInRoot = coords.boundsInRoot().topLeft
    }
    .drawWithContent {
        val currentDrawScope = this
        backdrop.layer.record {
            with(currentDrawScope) {
                this@drawWithContent.drawContent()
            }
        }
        drawLayer(backdrop.layer)
    }

/**
 * Modifier vẽ mặt kính mờ thuần tuý + viền sáng góc cố định (Corner Rim Highlight):
 * - Chỉnh trực tiếp độ mờ bằng thanh trượt `blurStrength` (0.0 -> 1.0).
 * - Không bẻ chữ, không cầu vồng, không cảm biến nghiêng máy.
 * - Tương thích RenderEffect.createBlurEffect từ Android 12+ (API 31+), và tự động phủ kính mờ alpha mượt trên Android 8–11.
 */
@Composable
fun Modifier.frostedGlassBarSurface(
    backdrop: FrostedBackdropState?,
    enabled: Boolean,
    blurStrength: Float,
    cornerRadius: Dp,
    baseColor: Color,
    accentColor: Color
): Modifier {
    val clampedBlur = blurStrength.coerceIn(0f, 1f)
    val density = LocalDensity.current

    if (!enabled) {
        val shape = RoundedCornerShape(cornerRadius)
        return this
            .clip(shape)
            .background(baseColor.copy(alpha = 0.94f))
            .border(1.dp, accentColor.copy(alpha = 0.14f), shape)
    }

    val blurLayer = rememberGraphicsLayer()
    var boundsInRoot by remember { mutableStateOf(Rect.Zero) }

    // Bán kính làm mờ thực tế từ 0dp -> 28dp tuỳ theo thanh trượt độ mờ
    val blurRadiusPx = with(density) { (clampedBlur * 28f).dp.toPx() }
    val overlayAlpha = (0.28f + clampedBlur * 0.50f).coerceIn(0.24f, 0.82f)

    return this
        .onGloballyPositioned { coords ->
            boundsInRoot = coords.boundsInRoot()
        }
        .drawWithContent {
            val w = size.width
            val h = size.height
            val rr = min(cornerRadius.toPx(), min(w, h) * 0.5f)
            val clipRound = Path().apply {
                addRoundRect(RoundRect(0f, 0f, w, h, CornerRadius(rr, rr)))
            }

            clipPath(clipRound) {
                if (backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurRadiusPx > 0.8f) {
                    blurLayer.renderEffect = AndroidRenderEffect.createBlurEffect(
                        blurRadiusPx,
                        blurRadiusPx,
                        Shader.TileMode.CLAMP
                    ).asComposeRenderEffect()

                    val relX = boundsInRoot.left - backdrop.rootOriginInRoot.x
                    val relY = boundsInRoot.top - backdrop.rootOriginInRoot.y
                    blurLayer.record {
                        drawContext.canvas.save()
                        drawContext.canvas.translate(-relX, -relY)
                        drawLayer(backdrop.layer)
                        drawContext.canvas.restore()
                    }
                    drawLayer(blurLayer)
                    drawRect(color = baseColor.copy(alpha = overlayAlpha))
                } else {
                    // Android 8–11 hoặc khi kéo thanh trượt độ mờ về 0%: điều chỉnh độ đục nền mượt mà
                    val fallbackAlpha = (0.52f + clampedBlur * 0.42f).coerceIn(0.45f, 0.95f)
                    drawRect(color = baseColor.copy(alpha = fallbackAlpha))
                }
            }

            drawContent()

            // Viền sáng góc cố định (Corner Specular Rim: sáng sắc ở góc trên-trái & dưới-phải)
            if (w > 2f && h > 2f) {
                val strokePx = 1.15.dp.toPx()
                val halfStroke = strokePx * 0.5f
                drawRoundRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.42f),
                            Color.White.copy(alpha = 0.07f),
                            Color.White.copy(alpha = 0.05f),
                            accentColor.copy(alpha = 0.30f)
                        ),
                        start = Offset(0f, 0f),
                        end = Offset(w, h)
                    ),
                    topLeft = Offset(halfStroke, halfStroke),
                    size = Size(w - strokePx, h - strokePx),
                    cornerRadius = CornerRadius(
                        (rr - halfStroke).coerceAtLeast(0f),
                        (rr - halfStroke).coerceAtLeast(0f)
                    ),
                    style = Stroke(width = strokePx)
                )
            }
        }
}

private data class TabNavSpec(
    val tab: AppMainTab,
    val label: String,
    val icon: ImageVector,
    val showBadge: Boolean = false
)

/**
 * Thanh điều hướng nổi 3 Tab (`Studio · Công cụ · Cài đặt`) Kính Mờ + Viền Sáng Góc cố định:
 * - Đã bỏ hoàn toàn hiệu ứng bẻ cong chữ, tán sắc cầu vồng và cảm biến nghiêng máy.
 * - Hỗ trợ thanh trượt chỉnh độ mờ nhanh (`blurStrength`), siêu mượt 120Hz trên mọi điện thoại.
 * - 1 bộ xử lý chạm `awaitEachGesture` ăn nhạy 100% mọi Tab + kéo trượt viên thuốc êm ái.
 */
@Composable
fun LiquidBottomTabBar(
    currentTab: AppMainTab,
    onSelectTab: (AppMainTab) -> Unit,
    backdrop: FrostedBackdropState?,
    liquidEnabled: Boolean,
    blurStrength: Float,
    hasUpdateBadge: Boolean,
    studioLabel: String,
    toolsLabel: String,
    settingsLabel: String,
    modifier: Modifier = Modifier
) {
    val appColors = LocalAppColors.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    val currentOnSelectTab by rememberUpdatedState(onSelectTab)
    val currentActiveTab by rememberUpdatedState(currentTab)

    val tabs = remember(studioLabel, toolsLabel, settingsLabel, hasUpdateBadge) {
        listOf(
            TabNavSpec(AppMainTab.STUDIO, studioLabel, Icons.Default.AutoAwesome),
            TabNavSpec(AppMainTab.TOOLS, toolsLabel, Icons.Default.Build),
            TabNavSpec(AppMainTab.SETTINGS, settingsLabel, Icons.Default.Tune, showBadge = hasUpdateBadge)
        )
    }

    val selectedIndex = tabs.indexOfFirst { it.tab == currentTab }.coerceAtLeast(0)

    var isInteracting by remember { mutableStateOf(false) }
    var pointerFraction by remember { mutableFloatStateOf(selectedIndex.toFloat()) }

    LaunchedEffect(selectedIndex, isInteracting) {
        if (!isInteracting) {
            pointerFraction = selectedIndex.toFloat()
        }
    }

    val animatedFraction by animateFloatAsState(
        targetValue = if (isInteracting) pointerFraction else selectedIndex.toFloat(),
        animationSpec = spring(
            dampingRatio = 0.78f,
            stiffness = 470f
        ),
        label = "pillSlideFraction"
    )

    val pillScaleY by animateFloatAsState(
        targetValue = if (isInteracting) 1.05f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "pillScaleY"
    )
    val pillScaleX by animateFloatAsState(
        targetValue = if (isInteracting) 1.02f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "pillScaleX"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 44.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .widthIn(max = 284.dp)
                .fillMaxWidth()
                .height(60.dp)
                .frostedGlassBarSurface(
                    backdrop = backdrop,
                    enabled = liquidEnabled,
                    blurStrength = blurStrength,
                    cornerRadius = 30.dp,
                    baseColor = Color(0xFF0B0E17),
                    accentColor = appColors.accent
                )
                .padding(horizontal = 5.dp, vertical = 5.dp)
        ) {
            val containerInnerWidthDp = maxWidth
            val tabWidthDp = containerInnerWidthDp / tabs.size
            val liveTabWidthPx by rememberUpdatedState(with(density) { tabWidthDp.toPx() }.coerceAtLeast(1f))
            val clampedFrac = animatedFraction.coerceIn(0f, (tabs.size - 1).toFloat())
            val pillOffsetDp = tabWidthDp * clampedFrac

            // Viên thuốc chọn Tab với viền sáng góc cố định (Corner Rim)
            Box(
                modifier = Modifier
                    .offset(x = pillOffsetDp)
                    .width(tabWidthDp)
                    .fillMaxHeight()
                    .graphicsLayer {
                        scaleX = pillScaleX
                        scaleY = pillScaleY
                    }
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (liquidEnabled) 0.16f else 0.10f),
                                appColors.accent.copy(alpha = 0.14f)
                            )
                        )
                    )
                    .border(
                        width = 1.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (liquidEnabled) 0.45f else 0.22f),
                                Color.White.copy(alpha = 0.08f),
                                appColors.accent.copy(alpha = 0.38f)
                            )
                        ),
                        shape = CircleShape
                    )
            )

            // 1 lớp chạm thống nhất trên Row (chạm ăn ngay 100% + kéo mượt)
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(tabs.size) {
                        val touchSlopPx = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val widthPerTab = (size.width.toFloat() / tabs.size).coerceAtLeast(liveTabWidthPx)
                            val initialIdx = (down.position.x / widthPerTab)
                                .toInt()
                                .coerceIn(0, tabs.size - 1)

                            isInteracting = true
                            pointerFraction = initialIdx.toFloat()

                            var totalDx = 0f
                            var isDragging = false
                            var lastSteppedIdx = initialIdx

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: event.changes.firstOrNull()
                                    ?: break

                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }

                                val deltaX = change.positionChange().x
                                totalDx += abs(deltaX)

                                if (!isDragging && totalDx > touchSlopPx) {
                                    isDragging = true
                                }

                                if (isDragging) {
                                    change.consume()
                                    val w = (size.width.toFloat() / tabs.size).coerceAtLeast(liveTabWidthPx)
                                    val rawFrac = ((change.position.x / w) - 0.5f)
                                        .coerceIn(0f, (tabs.size - 1).toFloat())
                                    pointerFraction = rawFrac
                                    val stepped = rawFrac.roundToInt().coerceIn(0, tabs.size - 1)
                                    if (stepped != lastSteppedIdx) {
                                        lastSteppedIdx = stepped
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            }

                            val finalIdx = if (isDragging) {
                                pointerFraction.roundToInt().coerceIn(0, tabs.size - 1)
                            } else {
                                initialIdx
                            }

                            isInteracting = false
                            val targetTab = tabs[finalIdx].tab
                            if (targetTab != currentActiveTab) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                currentOnSelectTab(targetTab)
                            }
                        }
                    }
            ) {
                tabs.forEachIndexed { idx, item ->
                    val isSelected = if (isInteracting) {
                        pointerFraction.roundToInt() == idx
                    } else {
                        item.tab == currentTab
                    }
                    val iconScale by animateFloatAsState(
                        targetValue = if (isSelected) 1.08f else 0.96f,
                        animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f),
                        label = "tabIconScale"
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (isSelected) Color.White else appColors.textSecondary.copy(alpha = 0.86f),
                        animationSpec = tween(150),
                        label = "tabTextCol"
                    )
                    val iconTint by animateColorAsState(
                        targetValue = if (isSelected) appColors.accentText else appColors.textSecondary.copy(alpha = 0.80f),
                        animationSpec = tween(150),
                        label = "tabIconTint"
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Box {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = item.label,
                                    tint = iconTint,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .graphicsLayer {
                                            scaleX = iconScale
                                            scaleY = iconScale
                                        }
                                )
                                if (item.showBadge) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 4.dp, y = (-2).dp)
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(appColors.warning)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = item.label,
                                color = contentColor,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                letterSpacing = (-0.1).sp
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Thẻ Card gọn nhẹ tốc độ cao 120Hz với kiểu Ánh Viền Góc cố định (Corner Specular Rim):
 * Chiếu sáng sắc nét ở góc trên-trái & góc dưới-phải cố định, không cảm biến nghiêng máy,
 * <0.02ms GPU đảm bảo cuộn mượt tuyệt đối trên mọi thiết bị!
 */
fun Modifier.studioGlassCard(
    glassHighlightEnabled: Boolean,
    shape: RoundedCornerShape,
    containerColor: Color,
    borderAccent: Color
): Modifier = if (glassHighlightEnabled) {
    this
        .clip(shape)
        .background(containerColor)
        .drawWithContent {
            drawContent()
            val w = size.width
            val h = size.height
            if (w > 2f && h > 2f) {
                val cornerPx = min(
                    shape.topStart.toPx(size, this),
                    min(w, h) * 0.5f
                )
                val strokePx = 1.1.dp.toPx()
                val halfStroke = strokePx * 0.5f
                drawRoundRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.38f),
                            Color.White.copy(alpha = 0.05f),
                            Color.White.copy(alpha = 0.04f),
                            borderAccent.copy(alpha = 0.28f)
                        ),
                        start = Offset(0f, 0f),
                        end = Offset(w, h)
                    ),
                    topLeft = Offset(halfStroke, halfStroke),
                    size = Size(w - strokePx, h - strokePx),
                    cornerRadius = CornerRadius(
                        (cornerPx - halfStroke).coerceAtLeast(0f),
                        (cornerPx - halfStroke).coerceAtLeast(0f)
                    ),
                    style = Stroke(width = strokePx)
                )
            }
        }
} else {
    this
        .clip(shape)
        .background(containerColor)
        .border(1.dp, borderAccent.copy(alpha = 0.10f), shape)
}
