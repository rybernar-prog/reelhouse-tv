package com.reelhouse.tv.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.reelhouse.tv.data.ContinueEntry
import com.reelhouse.tv.data.Title

object Palette {
    val Bg = Color(0xFF0B0B10)
    val Surface = Color(0xFF1B1B24)
    val Surface2 = Color(0xFF262633)
    val Accent = Color(0xFFFF4D5A)
    val Text = Color(0xFFF2F2F5)
    val Muted = Color(0xFF9C9CAB)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Accent,
            background = Palette.Bg,
            surface = Palette.Surface,
            onBackground = Palette.Text,
            onSurface = Palette.Text,
        ),
        content = content,
    )
}

/** False while an overlay (the details page) is open, so cards underneath can't take focus. */
val LocalInteractive = compositionLocalOf { true }

/** True on a TV (remote control), false on phones and tablets (touch). */
val LocalIsTv = staticCompositionLocalOf { true }

/** Horizontal page margin: roomy on TV, tight on a phone. */
@Composable
fun sidePad(): Dp = if (LocalIsTv.current) 48.dp else 16.dp

/** Remembers the last browse card that had focus, so Back from a details page lands on it again. */
class FocusMemory {
    var last: FocusRequester? = null
}

val LocalFocusMemory = staticCompositionLocalOf { FocusMemory() }

/** A D-pad focusable box that grows and gets a white outline when focused. */
@Composable
fun FocusBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    focusedScale: Float = 1.08f,
    requester: FocusRequester? = null,
    rememberFocus: Boolean = false,
    outline: Boolean = true,
    onFocus: () -> Unit = {},
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val interactive = LocalInteractive.current
    val memory = LocalFocusMemory.current
    val req = requester ?: remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) focusedScale else 1f, label = "focusScale")
    val source = remember { MutableInteractionSource() }
    Box(
        modifier
            .zIndex(if (focused) 1f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .focusRequester(req)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) {
                    if (rememberFocus) memory.last = req
                    onFocus()
                }
            }
            .then(if (focused && outline) Modifier.border(3.dp, Color.White, shape) else Modifier)
            .clip(shape)
            .clickable(interactionSource = source, indication = null, enabled = interactive, onClick = onClick),
    ) {
        content(focused)
    }
}

@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .background(Color.White.copy(alpha = 0.25f))
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .background(Palette.Accent)
        )
    }
}

@Composable
fun PosterCard(
    t: Title,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp? = 112.dp,
    progress: Float? = null,
    requester: FocusRequester? = null,
    onFocus: () -> Unit = {},
) {
    FocusBox(
        onClick = onClick,
        modifier = modifier
            .then(if (width != null) Modifier.width(width) else Modifier.fillMaxWidth())
            .aspectRatio(2f / 3f),
        requester = requester,
        rememberFocus = true,
        onFocus = onFocus,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Palette.Surface2, Palette.Surface)))
        )
        Text(
            t.display,
            Modifier
                .align(Alignment.Center)
                .padding(8.dp),
            color = Palette.Muted,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        if (!t.poster.isNullOrBlank()) {
            AsyncImage(
                model = t.poster,
                contentDescription = t.display,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        if (progress != null && progress > 0f) ProgressBar(progress, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
fun ContinueCard(
    e: ContinueEntry,
    onClick: () -> Unit,
    requester: FocusRequester? = null,
    onFocus: () -> Unit = {},
    width: Dp = 232.dp,
) {
    Column(Modifier.width(width)) {
        FocusBox(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f),
            requester = requester,
            rememberFocus = true,
            onFocus = onFocus,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Palette.Surface)
            )
            if (!e.poster.isNullOrBlank()) {
                AsyncImage(
                    model = e.poster,
                    contentDescription = e.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.75f)))
            )
            Text(
                "▶",
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 10.dp, bottom = 10.dp),
                color = Color.White,
                fontSize = 18.sp,
            )
            ProgressBar(e.fraction, Modifier.align(Alignment.BottomCenter))
        }
        Text(
            e.title,
            Modifier.padding(top = 8.dp),
            color = Palette.Text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        e.subtitle?.let {
            Text(it, color = Palette.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ActionButton(
    label: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    requester: FocusRequester? = null,
    onFocus: () -> Unit = {},
    compact: Boolean = false,
) {
    FocusBox(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        focusedScale = 1.06f,
        requester = requester,
        outline = false,
        onFocus = onFocus,
    ) { focused ->
        Text(
            label,
            Modifier
                .background(
                    when {
                        focused -> Color.White
                        primary -> Palette.Accent
                        else -> Color.White.copy(alpha = 0.14f)
                    }
                )
                .padding(horizontal = if (compact) 14.dp else 22.dp, vertical = if (compact) 9.dp else 11.dp),
            color = if (focused) Color.Black else Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = if (compact) 14.sp else 16.sp,
            maxLines = 1,
        )
    }
}

@Composable
fun Chip(label: String, selected: Boolean, onClick: () -> Unit, onFocus: () -> Unit = {}) {
    FocusBox(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        focusedScale = 1.05f,
        outline = false,
        onFocus = onFocus,
    ) { focused ->
        Text(
            label,
            Modifier
                .background(
                    when {
                        focused -> Color.White
                        selected -> Color.White.copy(alpha = 0.22f)
                        else -> Color.Transparent
                    }
                )
                .padding(horizontal = 16.dp, vertical = 7.dp),
            color = when {
                focused -> Color.Black
                selected -> Color.White
                else -> Palette.Muted
            },
            fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
            fontSize = 15.sp,
        )
    }
}

/** Full-width button used on phones (Netflix mobile style). */
@Composable
fun WideButton(label: String, onClick: () -> Unit, primary: Boolean = false) {
    FocusBox(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        focusedScale = 1f,
    ) {
        Text(
            label,
            Modifier
                .fillMaxWidth()
                .background(if (primary) Color.White else Palette.Surface2)
                .padding(vertical = 12.dp),
            color = if (primary) Color.Black else Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
            textAlign = TextAlign.Center,
        )
    }
}
