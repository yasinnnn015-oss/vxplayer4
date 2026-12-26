package com.example.glassplayer

import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------- App icon: video playlist ----------
internal val PlaylistIcon: ImageVector by lazy {
    ImageVector.Builder("Playlist", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString(
                "M6.2,3h11.6a0.75,0.75 0,0 1,0 1.5H6.2a0.75,0.75 0,0 1,0 -1.5z" +
                    "M4.7,5.5h14.6a0.75,0.75 0,0 1,0 1.5H4.7a0.75,0.75 0,0 1,0 -1.5z" +
                    "M6,8h12q3.5,0 3.5,3.5v6q0,3.5 -3.5,3.5H6q-3.5,0 -3.5,-3.5v-6Q2.5,8 6,8z" +
                    "M9.5,12.35v4.3c0,0.65 0.7,1.05 1.3,0.75l3.75,-2.15c0.6,-0.35 0.6,-1.15 0,-1.5l-3.75,-2.15c-0.6,-0.3 -1.3,0.1 -1.3,0.75z"
            ).toNodes(),
            pathFillType = PathFillType.EvenOdd,   // the play triangle is cut out of the box
            fill = SolidColor(Color.White)
        )
        .build()
}

// ---------- Player icons: rectangles as round as the playlist icon ----------
private fun roundIcon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

private fun ImageVector.Builder.solid(d: String) = addPath(
    PathParser().parsePathString(d).toNodes(), pathFillType = PathFillType.EvenOdd, fill = SolidColor(Color.White)
)

private fun ImageVector.Builder.line(d: String, width: Float) = addPath(
    PathParser().parsePathString(d).toNodes(), stroke = SolidColor(Color.White), strokeLineWidth = width,
    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round
)

internal val RoundPipIcon: ImageVector by lazy {
    roundIcon("RoundPipIcon") {
        solid("M6,4h12q3.5,0 3.5,3.5v9q0,3.5 -3.5,3.5h-12q-3.5,0 -3.5,-3.5v-9q0,-3.5 3.5,-3.5zM6.3,6h11.4q1.8,0 1.8,1.8v8.4q0,1.8 -1.8,1.8h-11.4q-1.8,0 -1.8,-1.8v-8.4q0,-1.8 1.8,-1.8zM13,11.5h3.5q1.5,0 1.5,1.5v2q0,1.5 -1.5,1.5h-3.5q-1.5,0 -1.5,-1.5v-2q0,-1.5 1.5,-1.5z")
    }
}

internal val RoundCcIcon: ImageVector by lazy {
    roundIcon("RoundCcIcon") {
        solid("M6,4h12q3.5,0 3.5,3.5v9q0,3.5 -3.5,3.5h-12q-3.5,0 -3.5,-3.5v-9q0,-3.5 3.5,-3.5zM11,11H9.5v-0.5h-2v3h2V13H11v1c0,0.55 -0.45,1 -1,1H7c-0.55,0 -1,-0.45 -1,-1v-4c0,-0.55 0.45,-1 1,-1h3c0.55,0 1,0.45 1,1zM18,11h-1.5v-0.5h-2v3h2V13H18v1c0,0.55 -0.45,1 -1,1h-3c-0.55,0 -1,-0.45 -1,-1v-4c0,-0.55 0.45,-1 1,-1h3c0.55,0 1,0.45 1,1z")
    }
}

internal val RoundCcOffIcon: ImageVector by lazy {
    roundIcon("RoundCcOffIcon") {
        solid("M6,4h12q3.5,0 3.5,3.5v9q0,3.5 -3.5,3.5h-12q-3.5,0 -3.5,-3.5v-9q0,-3.5 3.5,-3.5zM6.3,6h11.4q1.8,0 1.8,1.8v8.4q0,1.8 -1.8,1.8h-11.4q-1.8,0 -1.8,-1.8v-8.4q0,-1.8 1.8,-1.8zM11,11H9.5v-0.5h-2v3h2V13H11v1c0,0.55 -0.45,1 -1,1H7c-0.55,0 -1,-0.45 -1,-1v-4c0,-0.55 0.45,-1 1,-1h3c0.55,0 1,0.45 1,1zM18,11h-1.5v-0.5h-2v3h2V13H18v1c0,0.55 -0.45,1 -1,1h-3c-0.55,0 -1,-0.45 -1,-1v-4c0,-0.55 0.45,-1 1,-1h3c0.55,0 1,0.45 1,1z")
    }
}

internal val RoundAspectIcon: ImageVector by lazy {
    roundIcon("RoundAspectIcon") {
        solid("M6,4h12q3.5,0 3.5,3.5v9q0,3.5 -3.5,3.5h-12q-3.5,0 -3.5,-3.5v-9q0,-3.5 3.5,-3.5zM6.3,6h11.4q1.8,0 1.8,1.8v8.4q0,1.8 -1.8,1.8h-11.4q-1.8,0 -1.8,-1.8v-8.4q0,-1.8 1.8,-1.8zM6.5,8.5h4v1.6H8.1v2.4H6.5zM17.5,15.5h-4v-1.6h2.4v-2.4h1.6z")
    }
}

internal val RoundRotateIcon: ImageVector by lazy {
    roundIcon("RoundRotateIcon") {
        addGroup(rotate = -45f, pivotX = 12f, pivotY = 12f)
        line("M10.6,5h2.8q2.6,0 2.6,2.6v8.8q0,2.6 -2.6,2.6h-2.8q-2.6,0 -2.6,-2.6v-8.8q0,-2.6 2.6,-2.6z", 1.9f)
        clearGroup()
        line("M15,2.4C18.6,3.4 20.7,5.6 21.6,9M9,21.6C5.4,20.6 3.3,18.4 2.4,15", 1.8f)
    }
}

internal val RoundLockIcon: ImageVector by lazy {
    roundIcon("RoundLockIcon") {
        solid("M8,9.5h8q3.5,0 3.5,3.5v5q0,3.5 -3.5,3.5h-8q-3.5,0 -3.5,-3.5v-5q0,-3.5 3.5,-3.5zM12,13.6a1.9,1.9 0,1 0,0.01 0z")
        line("M8,10V7.2a4,4 0,0 1,8 0V10", 2f)
    }
}

internal val RoundLockOpenIcon: ImageVector by lazy {
    roundIcon("RoundLockOpenIcon") {
        solid("M8,9.5h8q3.5,0 3.5,3.5v5q0,3.5 -3.5,3.5h-8q-3.5,0 -3.5,-3.5v-5q0,-3.5 3.5,-3.5zM12,13.6a1.9,1.9 0,1 0,0.01 0z")
        line("M8,10V6.2a4,4 0,0 1,7.8 -1.2", 2f)
    }
}

// ---------- Palette ----------
val Purple = Color(0xFF8255DC)    // the one accent colour (buttons, progress bars, selected tab ...)
val PanelBg = Color(0xFF0F1B27)   // background of the home / link pages and of every popup

// Every text style gets an LTR paragraph direction, so Persian / Arabic text is
// left-aligned too instead of being pushed to the right edge.
private fun Typography.leftAligned(): Typography {
    val ltr = TextStyle(textDirection = TextDirection.Ltr)
    return copy(
        displayLarge = displayLarge.merge(ltr), displayMedium = displayMedium.merge(ltr),
        displaySmall = displaySmall.merge(ltr), headlineLarge = headlineLarge.merge(ltr),
        headlineMedium = headlineMedium.merge(ltr), headlineSmall = headlineSmall.merge(ltr),
        titleLarge = titleLarge.merge(ltr), titleMedium = titleMedium.merge(ltr),
        titleSmall = titleSmall.merge(ltr), bodyLarge = bodyLarge.merge(ltr),
        bodyMedium = bodyMedium.merge(ltr), bodySmall = bodySmall.merge(ltr),
        labelLarge = labelLarge.merge(ltr), labelMedium = labelMedium.merge(ltr),
        labelSmall = labelSmall.merge(ltr)
    )
}

@Composable
fun GlassTheme(content: @Composable () -> Unit) {
    // Whole app is left-to-right, whatever the phone language is.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        MaterialTheme(
            colorScheme = darkColorScheme(primary = Purple, secondary = Purple, background = PanelBg, surface = PanelBg),
            typography = Typography().leftAligned(),
            content = content
        )
    }
}

// Colour of text / icons on glass controls, and whether glass sits on a light background (home screen).
val LocalInk = compositionLocalOf { Color.White }
val LocalLightGlass = compositionLocalOf { false }

// ---------- Glass surface ----------
// Brushes without a fixed size are created once and shared by every glass surface
// (the old version allocated three brushes per surface on every recomposition).
private val GlassFill = Brush.linearGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.06f)))
internal val GlassBorder = Brush.linearGradient(listOf(Color.White.copy(0.55f), Color.White.copy(0.06f), Color.White.copy(0.22f)))
/** A solid edge in the theme colour, like a selected option: marks the last watched video. */
internal val AccentBorder: Brush = androidx.compose.ui.graphics.SolidColor(Purple)
private val GlassDim = Color.Black.copy(alpha = 0.28f)

@Composable
fun Glass(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    tint: Color = Color.White,
    animateSize: Boolean = false,
    border: Brush = GlassBorder,
    content: @Composable BoxScope.() -> Unit
) {
    val fill = if (tint == Color.White) GlassFill
    else remember(tint) { Brush.linearGradient(listOf(tint.copy(alpha = 0.22f), tint.copy(alpha = 0.06f))) }
    Box(
        // size animation is opt-in: on every surface it made lists and the player controls heavy
        modifier.then(if (animateSize) Modifier.animateContentSize(glideSpec(300)) else Modifier)
            .clip(shape)
            .background(if (LocalLightGlass.current) Color.White.copy(alpha = 0.32f) else GlassDim)
            .background(fill)
            .border(if (border === AccentBorder) 1.5.dp else 1.dp, border, shape),
        content = content
    )
}

// Popup surface: one flat colour (no glass tint on top), thin light border.
@Composable
fun PopupPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier.clip(shape).background(PanelBg).border(1.dp, GlassBorder, shape),
        content = content
    )
}

@Composable
fun GlassButton(
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    iconSize: Dp = 24.dp,
    tint: Color = Color.Unspecified
) {
    val iconTint = if (tint == Color.Unspecified) LocalInk.current else tint
    val src = remember { MutableInteractionSource() }
    Glass(
        modifier.size(size)
            .pressScale(src, 0.86f)
            .clickable(interactionSource = src, indication = null, onClick = onClick),
        CircleShape
    ) {
        Icon(icon, null, tint = iconTint, modifier = Modifier.align(Alignment.Center).size(iconSize))
    }
}

@Composable
fun GlassChip(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    label: String? = null,
    onLongClick: (() -> Unit)? = null
) {
    val src = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    val curClick by rememberUpdatedState(onClick)
    val curLong by rememberUpdatedState(onLongClick)
    // a chip without a long-press action keeps the plain clickable; with one, a tap and a hold are told apart
    val input = if (onLongClick == null) Modifier.clickable(interactionSource = src, indication = null, onClick = onClick)
    else Modifier.pointerInput(Unit) {
        detectTapGestures(
            onPress = { pos ->
                val press = PressInteraction.Press(pos)
                src.emit(press)
                src.emit(if (tryAwaitRelease()) PressInteraction.Release(press) else PressInteraction.Cancel(press))
            },
            onTap = { curClick() },
            onLongPress = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                curLong?.invoke()
            }
        )
    }
    // icon-only chips are round and the same size as the round buttons of the top bar
    val round = icon != null && label == null
    Glass(
        (if (round) modifier.size(46.dp) else modifier.height(40.dp))
            .pressScale(src, 0.92f)
            .then(input),
        if (round) CircleShape else RoundedCornerShape(50)
    ) {
        Row(
            Modifier.align(Alignment.Center).then(if (round) Modifier else Modifier.padding(horizontal = 14.dp)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (icon != null) Icon(icon, null, tint = LocalInk.current, modifier = Modifier.size(if (round) 24.dp else 20.dp))
            if (label != null) Text(label, color = LocalInk.current, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun GradientButton(text: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val src = remember { MutableInteractionSource() }
    Box(
        modifier.height(52.dp)
            .pressScale(src, 0.95f)
            .clip(RoundedCornerShape(50))
            .background(Purple)
            .clickable(interactionSource = src, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) Icon(icon, null, tint = Color.White)
            Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
    }
}

// ---------- Seek bar ----------
// NOTE: the old version captured stale callbacks inside pointerInput(Unit), so every seek
// jumped to the start. Now callbacks go through rememberUpdatedState and one gesture
// detector handles both tap and drag.
@Composable
fun GlassSeekBar(
    progress: Float,
    buffered: Float,
    onScrub: (Float) -> Unit,
    onScrubEnd: () -> Unit,
    modifier: Modifier = Modifier,
    bubbleText: String = ""
) {
    val curScrub by rememberUpdatedState(onScrub)
    val curEnd by rememberUpdatedState(onScrubEnd)
    var width by remember { mutableFloatStateOf(1f) }
    var bubbleW by remember { mutableFloatStateOf(0f) }
    var pressed by remember { mutableStateOf(false) }
    val thumb by animateDpAsState(if (pressed) 24.dp else 14.dp, pressSpec(), label = "thumb")
    val trackH by animateDpAsState(if (pressed) 9.dp else 5.dp, glideSpec(220), label = "track")
    val bubbleA by animateFloatAsState(if (pressed) 1f else 0f, if (pressed) enterSpec(180) else exitSpec(160), label = "bubble")
    // no gliding: the thumb sits exactly at the current position
    val shown = progress

    // the bubble follows the finger only; after release it stays where it was and just fades out
    val held = remember { floatArrayOf(progress) }
    if (pressed) held[0] = progress

    Column(modifier) {
        Box(Modifier.fillMaxWidth().height(34.dp)) {
            Box(
                Modifier
                    .offset {
                        val bp = if (pressed) progress else held[0]
                        val x = (bp * width - bubbleW / 2f).coerceIn(0f, (width - bubbleW).coerceAtLeast(0f))
                        IntOffset(x.roundToInt(), 0)
                    }
                    .graphicsLayer {
                        alpha = bubbleA
                        translationY = (1f - bubbleA) * 10.dp.toPx()
                        scaleX = 0.85f + 0.15f * bubbleA; scaleY = scaleX
                    }
                    .onSizeChanged { bubbleW = it.width.toFloat() }
            ) {
                Glass(shape = RoundedCornerShape(50), tint = Purple) {
                    Text(
                        bubbleText, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
        }

        Box(
            Modifier
                .fillMaxWidth()
                .height(38.dp)
                .onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        pressed = true
                        curScrub((down.position.x / width).coerceIn(0f, 1f))
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            curScrub((change.position.x / width).coerceIn(0f, 1f))
                        }
                        pressed = false
                        curEnd()
                    }
                }
                .drawBehind {
                    val cy = size.height / 2
                    val th = trackH.toPx()
                    val r = CornerRadius(th / 2)
                    drawRoundRect(Color.White.copy(0.18f), Offset(0f, cy - th / 2), Size(size.width, th), r)
                    val px = size.width * shown.coerceIn(0f, 1f)
                    drawRoundRect(Purple, Offset(0f, cy - th / 2), Size(px, th), r)
                    drawCircle(Purple.copy(0.35f), thumb.toPx() * 0.95f, Offset(px, cy))
                    drawCircle(Color.White, thumb.toPx() / 2, Offset(px, cy))
                }
        )
    }
}

// One look for everything that can be picked: a soft box, solid accent colour when selected.
@Composable
fun GlassOptionRow(
    label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    val bg by animateColorAsState(Color.White.copy(0.04f), glideSpec(240), label = "optBg")
    val edge by animateColorAsState(if (selected) Purple else Color.White.copy(0.06f), glideSpec(240), label = "optEdge")
    val src = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier.fillMaxWidth().padding(vertical = 4.dp)
            .height(56.dp)
            .pressScale(src, 0.97f)
            .clip(shape)
            .background(bg)
            .border(1.5.dp, edge, shape)
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.padding(end = 12.dp).size(22.dp))
        }
        Text(
            label, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

// A menu action (Rename, Delete): a plain row, not a choice that can be selected.
@Composable
fun GlassActionRow(label: String, icon: ImageVector? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp)
            .pressScale(src, 0.97f)
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.padding(end = 12.dp).size(22.dp))
        }
        Text(label, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------- Aurora background ----------
@Composable
fun AuroraBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    // static colour blobs: no continuous animation, so nothing is redrawn while idle
    Box(
        modifier.background(PanelBg).drawBehind {
            blob(Purple, Offset(size.width * 0.45f, size.height * 0.30f), size.minDimension * 0.8f)
            blob(Purple, Offset(size.width * 0.55f, size.height * 0.65f), size.minDimension * 0.7f)
            blob(Purple, Offset(size.width * 0.50f, size.height * 0.75f), size.minDimension * 0.65f)
        },
        content = content
    )
}

private fun DrawScope.blob(color: Color, center: Offset, radius: Float) {
    drawCircle(Brush.radialGradient(listOf(color.copy(0.45f), Color.Transparent), center, radius), radius, center)
}
