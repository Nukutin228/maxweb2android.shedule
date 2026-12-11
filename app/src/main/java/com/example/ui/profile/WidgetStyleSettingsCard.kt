package com.example.ui.profile

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.WidgetThemeStyle
import com.example.util.DateTimeUtils
import com.example.widget.WidgetNextLessonState
import com.example.widget.WidgetScheduleStore
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val LIQUID_GLASS_AGSL = """
uniform shader content;
uniform float2 resolution;
uniform float2 pillCenter;
uniform float2 pillHalfSize;
uniform float cornerRadius;
uniform float shimmerPhase;

float sdRoundRect(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r);
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

float2 calcNormal(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r);
    if (q.x > 0.0 || q.y > 0.0) {
        float2 o = max(q, float2(0.0));
        float len = length(o);
        float2 dir = len > 0.0001 ? o / len : float2(0.0, 1.0);
        return float2(p.x >= 0.0 ? dir.x : -dir.x, p.y >= 0.0 ? dir.y : -dir.y);
    }
    if (q.x > q.y) {
        return float2(p.x >= 0.0 ? 1.0 : -1.0, 0.0);
    }
    return float2(0.0, p.y >= 0.0 ? 1.0 : -1.0);
}

half3 sampleFrosted(float2 uv, float blurRadius) {
    float2 c0 = clamp(uv, float2(1.0), resolution - float2(1.0));
    half3 acc = content.eval(c0).rgb * half(0.24);
    float2 o1 = float2(blurRadius, 0.0);
    float2 o2 = float2(0.0, blurRadius);
    float2 o3 = float2(blurRadius * 0.72, blurRadius * 0.72);
    float2 o4 = float2(blurRadius * 0.72, -blurRadius * 0.72);
    acc += content.eval(clamp(uv + o1, float2(1.0), resolution - float2(1.0))).rgb * half(0.11);
    acc += content.eval(clamp(uv - o1, float2(1.0), resolution - float2(1.0))).rgb * half(0.11);
    acc += content.eval(clamp(uv + o2, float2(1.0), resolution - float2(1.0))).rgb * half(0.11);
    acc += content.eval(clamp(uv - o2, float2(1.0), resolution - float2(1.0))).rgb * half(0.11);
    acc += content.eval(clamp(uv + o3, float2(1.0), resolution - float2(1.0))).rgb * half(0.08);
    acc += content.eval(clamp(uv - o3, float2(1.0), resolution - float2(1.0))).rgb * half(0.08);
    acc += content.eval(clamp(uv + o4, float2(1.0), resolution - float2(1.0))).rgb * half(0.08);
    acc += content.eval(clamp(uv - o4, float2(1.0), resolution - float2(1.0))).rgb * half(0.08);
    return acc;
}

half4 main(float2 fragCoord) {
    half4 bg = content.eval(fragCoord);
    float2 p = fragCoord - pillCenter;
    float sdf = sdRoundRect(p, pillHalfSize, cornerRadius);

    // Subtle soft drop shadow outside the glass capsule
    if (sdf > 1.0) {
        float shadow = smoothstep(14.0, 0.0, sdf) * 0.24;
        return half4(bg.rgb * half(1.0 - shadow), bg.a);
    }

    float edgeMask = smoothstep(1.0, -1.0, sdf);
    float distIn = max(0.0, -sdf);
    float bevelWidth = max(14.0, min(pillHalfSize.x, pillHalfSize.y) * 0.44);
    float t = clamp(distIn / bevelWidth, 0.0, 1.0);
    float2 normal = calcNormal(p, pillHalfSize, cornerRadius);

    // Physical convex liquid-glass lens displacement (Snell meniscus refraction)
    // Strong outward bending along the rounded rim produces the exact liquid S-curve distortion
    float rimBend = pow(1.0 - t, 2.05) * (bevelWidth * 1.15);
    float domeMagnify = (1.0 - t) * 0.045;
    float2 refractedUv = fragCoord - normal * rimBend - p * domeMagnify;

    // Slight crystalline frost blur (softer in center, crisper right at the refractive edge)
    float blurPx = mix(2.2, 6.2, smoothstep(0.0, 0.55, t));
    half3 refracted = sampleFrosted(refractedUv, blurPx);

    // Neutral smoked crystal glass absorption (strictly achromatic, zero blue tint)
    half3 neutralGlass = mix(refracted, half3(0.075, 0.077, 0.082), half(0.46));

    // Flowing studio specular light sweeping across the glass bevel
    float2 lightDir1 = float2(cos(shimmerPhase), sin(shimmerPhase));
    float2 lightDir2 = float2(-0.72, -0.69);
    float specOrbit = pow(max(0.0, dot(normal, lightDir1)), 2.4);
    float specFixed = pow(max(0.0, dot(normal, lightDir2)), 1.9) * 0.65
                    + pow(max(0.0, dot(normal, -lightDir2)), 2.2) * 0.40;

    // Razor-sharp outer Fresnel rim + internal curved meniscus caustic highlight
    float outerRim = smoothstep(2.6, 0.0, distIn);
    float innerCaustic = smoothstep(0.06, 0.26, t) * smoothstep(0.68, 0.28, t);
    float innerShadow = smoothstep(0.42, 0.72, t) * smoothstep(1.0, 0.74, t);

    // Subtle diagonal specular sheen gliding across the flat crystal face
    float diagCoord = (p.x / max(1.0, pillHalfSize.x)) * 0.85 + (p.y / max(1.0, pillHalfSize.y)) * 0.45;
    float waveCenter = sin(shimmerPhase) * 1.15;
    float sheenBand = exp(-pow((diagCoord - waveCenter) * 2.4, 2.0)) * 0.11;

    float rimWhite = outerRim * (0.34 + 0.52 * specFixed + 0.36 * specOrbit);
    float causticWhite = innerCaustic * (0.10 + 0.20 * specOrbit + 0.12 * specFixed);
    float totalGlow = clamp(rimWhite + causticWhite + sheenBand, 0.0, 0.92);

    half3 glassColor = neutralGlass * half(1.0 - innerShadow * 0.16) + half3(totalGlow);
    half3 outRgb = mix(bg.rgb, clamp(glassColor, half3(0.0), half3(1.0)), half(edgeMask));
    return half4(outRgb, half(1.0));
}
"""

@Composable
fun WidgetStyleSettingsCard(
    selectedStyle: WidgetThemeStyle,
    nextLessonState: WidgetNextLessonState?,
    onSelectStyle: (WidgetThemeStyle) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Widgets,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Виджеты рабочего стола",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Text(
                text = if (selectedStyle == WidgetThemeStyle.LIQUID_GLASS) {
                    "Прозрачное бесцветное стекло с оптическим переливанием по краям, таймером 00:00:00 и перерывами 00:00."
                } else {
                    "Динамическая палитра Material You в цветах системы, таймер 00:00:00 и «Перерыв 00:00» между парами."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("widget_style_segmented_row")
            ) {
                WidgetThemeStyle.entries.forEachIndexed { idx, style ->
                    val tag = if (style == WidgetThemeStyle.MATERIAL_YOU) {
                        "widget_style_material_you"
                    } else {
                        "widget_style_liquid_glass"
                    }
                    SegmentedButton(
                        selected = selectedStyle == style,
                        onClick = { onSelectStyle(style) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = idx,
                            count = WidgetThemeStyle.entries.size
                        ),
                        modifier = Modifier.testTag(tag)
                    ) {
                        Text(style.labelRu, maxLines = 1)
                    }
                }
            }

            WidgetStylePreviewBox(
                style = selectedStyle,
                nextLessonState = nextLessonState
            )
        }
    }
}

@Composable
private fun WidgetStylePreviewBox(
    style: WidgetThemeStyle,
    nextLessonState: WidgetNextLessonState?
) {
    val isGlass = style == WidgetThemeStyle.LIQUID_GLASS
    val density = LocalDensity.current

    val infiniteTransition = rememberInfiniteTransition(label = "liquid_glass_flow")
    val flowPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "flow_phase"
    )

    var previewSize by remember { mutableStateOf(IntSize.Zero) }
    var manualShiftFraction by remember { mutableFloatStateOf(0f) }

    val runtimeShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(LIQUID_GLASS_AGSL) }.getOrNull()
        } else {
            null
        }
    }

    val badgeLabel = nextLessonState?.lesson?.resolvedTypeLabel() ?: "Практика"
    val countdownLabel = nextLessonState?.countdownText ?: "00:00:25"
    val isOngoing = nextLessonState?.isOngoing == true
    val titleLabel = nextLessonState?.lesson?.title ?: "Элективные курсы по физкультуре"
    val timeLabel = nextLessonState?.lesson?.let { "${it.startTime} — ${it.endTime}" } ?: "13:50 — 15:20"
    val roomLabel = nextLessonState?.lesson?.let { WidgetScheduleStore.formatLocationForWidget(it) } ?: "3 • ауд. 3 (УДЦ)"
    val nowMillis = remember { System.currentTimeMillis() }
    val previewDateLine = remember(nowMillis) {
        val dow = DateTimeUtils.isoDayOfWeek(nowMillis)
        "${DateTimeUtils.fullDayName(dow)},\n${DateTimeUtils.formatShortDateRu(nowMillis)}"
    }
    val previewClock = remember(nowMillis) { DateTimeUtils.formatCurrentClock(nowMillis) }

    val m3CardBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val m3CardBorder = MaterialTheme.colorScheme.outlineVariant
    val m3Primary = MaterialTheme.colorScheme.primary
    val m3OnPrimary = MaterialTheme.colorScheme.onPrimary
    val m3PrimaryContainer = MaterialTheme.colorScheme.primaryContainer
    val m3Secondary = MaterialTheme.colorScheme.secondary
    val m3OnSecondary = MaterialTheme.colorScheme.onSecondary
    val m3SecondaryContainer = MaterialTheme.colorScheme.secondaryContainer
    val m3TextPrimary = MaterialTheme.colorScheme.onSurface
    val m3TextSecondary = MaterialTheme.colorScheme.onSurfaceVariant

    val padHorizontalPx = with(density) { 14.dp.toPx() }
    val padVerticalPx = with(density) { 14.dp.toPx() }
    val cornerPx = with(density) { 20.dp.toPx() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .onSizeChanged { previewSize = it }
            .pointerInput(isGlass) {
                if (isGlass) {
                    detectHorizontalDragGestures(
                        onDragEnd = { manualShiftFraction = 0f },
                        onDragCancel = { manualShiftFraction = 0f }
                    ) { _, dragAmount ->
                        val width = size.width.coerceAtLeast(1).toFloat()
                        manualShiftFraction = (manualShiftFraction + dragAmount / width).coerceIn(-0.45f, 0.45f)
                    }
                }
            }
            .testTag("widget_style_preview_card"),
        contentAlignment = Alignment.Center
    ) {
        // Layer 1: Background scene with real GPU AGSL optical liquid-glass refraction on API 33+
        val useAgsl = isGlass &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            runtimeShader != null &&
            previewSize.width > 0 &&
            previewSize.height > 0

        Canvas(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    if (useAgsl && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && runtimeShader != null) {
                        val w = previewSize.width.toFloat()
                        val h = previewSize.height.toFloat()
                        val halfW = ((w - padHorizontalPx * 2f) * 0.5f).coerceAtLeast(24f)
                        val halfH = ((h - padVerticalPx * 2f) * 0.5f).coerceAtLeast(20f)
                        runtimeShader.setFloatUniform("resolution", w, h)
                        runtimeShader.setFloatUniform("pillCenter", w * 0.5f, h * 0.5f)
                        runtimeShader.setFloatUniform("pillHalfSize", halfW, halfH)
                        runtimeShader.setFloatUniform("cornerRadius", cornerPx.coerceAtMost(minOf(halfW, halfH)))
                        runtimeShader.setFloatUniform("shimmerPhase", flowPhase)
                        renderEffect = RenderEffect
                            .createRuntimeShaderEffect(runtimeShader, "content")
                            .asComposeRenderEffect()
                    } else {
                        renderEffect = null
                    }
                }
        ) {
            if (isGlass) {
                // Pure monochrome architectural light/shadow wallpaper (zero blue tint)
                // Gliding smoothly behind the glass lens just like sliding across a sharp edge in the video
                drawRect(Color(0xFF060608))
                val sweep = (sin(flowPhase) * 0.24f + manualShiftFraction) * size.width
                val beamLeftTop = size.width * 0.46f + sweep
                val beamLeftBottom = size.width * 0.68f + sweep
                val lightPlane = Path().apply {
                    moveTo(beamLeftTop, 0f)
                    lineTo(size.width, 0f)
                    lineTo(size.width, size.height)
                    lineTo(beamLeftBottom, size.height)
                    close()
                }
                drawPath(
                    path = lightPlane,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color(0xFFE5E7EC),
                            Color(0xFF9EA4AE),
                            Color(0xFF2B2E35)
                        ),
                        start = Offset(beamLeftTop, 0f),
                        end = Offset(size.width, size.height)
                    )
                )
            } else {
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(m3SecondaryContainer.copy(alpha = 0.55f), m3PrimaryContainer)
                    )
                )
                drawCircle(
                    color = m3Primary.copy(alpha = 0.16f),
                    radius = size.maxDimension * 0.42f,
                    center = Offset(size.width * 0.85f, size.height * 0.25f)
                )
                drawCircle(
                    color = m3PrimaryContainer.copy(alpha = 0.45f),
                    radius = size.maxDimension * 0.36f,
                    center = Offset(size.width * 0.15f, size.height * 0.9f)
                )
            }
        }

        // Layer 2: Preview widget card (fallback optical glass Canvas on API < 33, Material You card otherwise)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp)
                .clip(RoundedCornerShape(20.dp))
        ) {
            if (isGlass && !useAgsl) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    val corner = CornerRadius(20.dp.toPx(), 20.dp.toPx())
                    val driftX = cos(flowPhase) * size.width * 0.18f

                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color(0x78141416),
                                Color(0x6618191C),
                                Color(0x781E2024)
                            ),
                            start = Offset.Zero,
                            end = Offset(size.width, size.height)
                        ),
                        cornerRadius = corner
                    )
                    drawRoundRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0x48FFFFFF),
                                Color(0x14FFFFFF),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.5f + driftX, size.height * 0.15f),
                            radius = size.width * 0.52f
                        ),
                        cornerRadius = corner
                    )
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color(0xA6FFFFFF),
                                Color(0x36FFFFFF),
                                Color(0x8CFFFFFF)
                            ),
                            start = Offset.Zero,
                            end = Offset(size.width, size.height)
                        ),
                        topLeft = Offset(1.dp.toPx(), 1.dp.toPx()),
                        size = Size(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()),
                        cornerRadius = CornerRadius(19.dp.toPx(), 19.dp.toPx()),
                        style = Stroke(width = 1.4.dp.toPx())
                    )
                }
            } else if (!isGlass) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(m3CardBg, RoundedCornerShape(20.dp))
                        .border(1.dp, m3CardBorder, RoundedCornerShape(20.dp))
                )
            }

            val accentTint = if (isGlass) Color(0xFFF2F4F7) else m3Primary
            val mutedTint = if (isGlass) Color(0xFFAEB3BA) else m3TextSecondary

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 13.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                // Header: Calendar + 2-line date | Segmented Сегодня / Завтра › | Refresh orb
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CalendarToday,
                        contentDescription = null,
                        tint = accentTint,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = previewDateLine,
                        color = accentTint,
                        fontSize = 10.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    // Segmented capsule toggle
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (isGlass) Color(0x18FFFFFF) else m3CardBg)
                            .border(
                                width = 0.9.dp,
                                color = if (isGlass) Color(0x52FFFFFF) else m3CardBorder,
                                shape = RoundedCornerShape(999.dp)
                            )
                            .padding(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (isGlass) Color(0x3DFFFFFF) else m3Primary)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "Сегодня",
                                color = if (isGlass) Color.White else m3OnPrimary,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                        Text(
                            text = "Завтра ›",
                            color = if (isGlass) Color(0xFFDFE2E6) else m3TextSecondary,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }

                    // Circular refresh orb
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(if (isGlass) Color(0x22FFFFFF) else m3SecondaryContainer)
                            .then(
                                if (isGlass) {
                                    Modifier.border(0.8.dp, Color(0x5AFFFFFF), CircleShape)
                                } else {
                                    Modifier
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = null,
                            tint = accentTint,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }

                // Timeline lesson row matching widget_large_schedule.xml
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                ) {
                    // Left timeline rail: dot + vertical line
                    Column(
                        modifier = Modifier
                            .width(12.dp)
                            .fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 3.dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        isGlass -> Color.White
                                        isOngoing -> m3Secondary
                                        else -> m3Primary
                                    }
                                )
                        )
                        Box(
                            modifier = Modifier
                                .padding(top = 3.dp, bottom = 2.dp)
                                .width(2.dp)
                                .weight(1f)
                                .clip(RoundedCornerShape(2.dp))
                                .background(
                                    when {
                                        isGlass -> Color(0x70FFFFFF)
                                        isOngoing -> m3Secondary.copy(alpha = 0.6f)
                                        else -> m3Primary.copy(alpha = 0.55f)
                                    }
                                )
                        )
                    }

                    Spacer(Modifier.width(8.dp))

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Time + inline countdown pill
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = timeLabel,
                                color = accentTint,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFeatureSettings = "tnum"
                                ),
                                maxLines = 1,
                                modifier = Modifier.weight(1f)
                            )

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        when {
                                            isGlass && isOngoing -> Color(0x3DFFFFFF)
                                            isGlass -> Color(0x26FFFFFF)
                                            isOngoing -> m3Secondary
                                            else -> m3Primary
                                        }
                                    )
                                    .then(
                                        if (isGlass) {
                                            Modifier.border(
                                                width = 0.9.dp,
                                                color = if (isOngoing) Color(0xB8FFFFFF) else Color(0x7AFFFFFF),
                                                shape = RoundedCornerShape(999.dp)
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = countdownLabel,
                                    color = when {
                                        isGlass -> Color.White
                                        isOngoing -> m3OnSecondary
                                        else -> m3OnPrimary
                                    },
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFeatureSettings = "tnum"
                                    ),
                                    maxLines = 1
                                )
                            }
                        }

                        // Discipline title with smooth horizontal marquee if overflowing
                        Text(
                            text = titleLabel,
                            color = if (isGlass) Color.White else m3TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier
                                .fillMaxWidth()
                                .basicMarquee()
                        )

                        // Bottom metadata: location pin + auditorium + FULL lesson type pill
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.LocationOn,
                                contentDescription = null,
                                tint = mutedTint,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = roomLabel,
                                color = mutedTint,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (isGlass) Color(0x2BFFFFFF) else m3Primary)
                                    .then(
                                        if (isGlass) {
                                            Modifier.border(0.8.dp, Color(0x75FFFFFF), RoundedCornerShape(7.dp))
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = badgeLabel,
                                    color = if (isGlass) Color.White else m3OnPrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Footer line
                Text(
                    text = "Обновлено: $previewClock • 2 пары",
                    color = mutedTint.copy(alpha = 0.85f),
                    fontSize = 9.5.sp,
                    maxLines = 1
                )
            }
        }
    }
}
