package dev.tempus.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import dev.tempus.app.AppPrefs
import dev.tempus.app.Frames
import dev.tempus.core.Library
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Official artwork for a show when the user turned it on and one was found; null otherwise. */
@Composable
fun rememberArt(show: String, season: Int = 1): Bitmap? {
    val ctx = LocalContext.current
    val v by dev.tempus.app.Art.version.collectAsState()
    return produceState<Bitmap?>(null, show, season, v) {
        value = withContext(Dispatchers.IO) {
            (if (season > 1) dev.tempus.app.Art.season(ctx, show, season) else null) ?: dev.tempus.app.Art.get(ctx, show)
        }
    }.value
}

/** The file's still frame once it's made; null meanwhile (the tile shows its tone). */
@Composable
fun rememberFrame(entry: Library.Entry?): Bitmap? {
    val ctx = LocalContext.current
    val v by Frames.version.collectAsState()
    return produceState<Bitmap?>(null, entry?.uri, v) {
        if (entry != null) value = withContext(Dispatchers.IO) { Frames.get(ctx, entry) }
    }.value
}

/** Stable tone per show name, so a show keeps its tile colour everywhere. */
@Composable
fun tileTone(name: String): Color {
    val tiles = LocalExtras.current.tiles
    var h = 0
    for (c in name.lowercase()) h = h * 31 + c.code
    return tiles[Math.floorMod(h, tiles.size)]
}

/**
 * The show's title card. A typographic tile until real frames arrive: tone from the
 * name, name bottom-left, 2 dp letterbox hairlines in Cinematic.
 */
@Composable
fun TitleTile(
    name: String,
    modifier: Modifier = Modifier,
    aspect: Float = 2.39f,
    showName: Boolean = true,
    frame: Bitmap? = null,
    /** Spoiler guard: blur it (Android 12+; older phones just keep the plain tile). */
    hidden: Boolean = false,
    /** All watched: the frame a little greyer. */
    dimmed: Boolean = false,
    topEnd: @Composable () -> Unit = {},
) {
    val cinematic = LocalExtras.current.look == AppPrefs.Look.CINEMATIC
    val shown = frame?.takeIf { !hidden || Build.VERSION.SDK_INT >= 31 }
    Box(modifier.aspectRatio(aspect).clip(RoundedCornerShape(2.dp)).background(tileTone(name))) {
        if (shown != null) {
            val saturation = when {
                !cinematic -> 0f
                dimmed -> 0.8f
                else -> 1f
            }
            Image(
                shown.asImageBitmap(), null,
                Modifier.matchParentSize().then(if (hidden) Modifier.blur(18.dp) else Modifier),
                contentScale = ContentScale.Crop,
                // Faces sit above the middle; across, the busiest part of a wide banner.
                alignment = BiasAlignment(androidx.compose.runtime.remember(shown, aspect) { ArtFocus.bias(shown, aspect) }, -0.2f),
                colorFilter = if (saturation < 1f) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(saturation) }) else null,
            )
            // Calm: a soft duotone instead of full colour.
            if (!cinematic) Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)))
            if (showName) {
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(0.4f to Color.Transparent, 0.85f to Color(0xB811100E), 1f to Color(0xE011100E))
                    )
                )
            }
        }
        if (cinematic) {
            Box(Modifier.fillMaxWidth().height(2.dp).background(Color.Black).align(Alignment.TopStart))
            Box(Modifier.fillMaxWidth().height(2.dp).background(Color.Black).align(Alignment.BottomStart))
        }
        if (showName) {
            Text(
                if (cinematic) name.uppercase() else name,
                Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 48.dp, bottom = 14.dp),
                style = if (cinematic) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineSmall.copy(fontSize = MaterialTheme.typography.headlineSmall.fontSize * 0.85f, letterSpacing = MaterialTheme.typography.bodyLarge.letterSpacing),
                // Over a frame the scrim is always dark, in light mode too.
                color = if (shown != null) Color(0xFFEEE7DA) else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(Modifier.align(Alignment.TopEnd).padding(12.dp)) { topEnd() }
    }
}

/** The film changeover cue: on shows with an episode in progress. */
@Composable
fun CueMark(modifier: Modifier = Modifier) {
    val gold = MaterialTheme.colorScheme.primary
    Canvas(modifier.size(10.dp).clearAndSetSemantics { }) {
        drawCircle(gold, radius = size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
    }
}

@Composable
fun TimecodeChip(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.background(Color(0xB311100E), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        style = TempusType.timecode.copy(fontSize = TempusType.timecode.fontSize * 0.86f),
        color = Color(0xFFEEE7DA),
    )
}

/**
 * Edge-code progress: one tick per episode. Filled = watched, half height = in progress,
 * outline = not started. Over 40 episodes, a bar with a gold head instead.
 */
@Composable
fun EdgeTicks(show: Library.Show, modifier: Modifier = Modifier) {
    val gold = MaterialTheme.colorScheme.primary
    val calm = LocalExtras.current.look == AppPrefs.Look.CALM
    val done = if (calm) MaterialTheme.colorScheme.onSurfaceVariant else gold
    val outline = MaterialTheme.colorScheme.outline
    val track = MaterialTheme.colorScheme.outlineVariant
    val eps = show.episodes
    if (eps.size > 40) {
        val frac = show.watchedCount.toFloat() / eps.size
        Canvas(modifier.fillMaxWidth().height(4.dp).clearAndSetSemantics { }) {
            drawRect(track)
            drawRect(done, size = Size(size.width * frac, size.height))
            drawRect(gold, topLeft = Offset((size.width * frac - 3.dp.toPx()).coerceAtLeast(0f), 0f), size = Size(3.dp.toPx(), size.height))
        }
        return
    }
    Canvas(modifier.height(10.dp).width((eps.size * 6).dp).clearAndSetSemantics { }) {
        val w = 3.dp.toPx()
        val step = 6.dp.toPx()
        val h = size.height
        eps.forEachIndexed { i, e ->
            val x = i * step
            when {
                e.watched -> drawRoundRect(done, Offset(x, 0f), Size(w, h), CornerRadius(1f))
                e.inProgress -> drawRoundRect(gold, Offset(x, h / 2), Size(w, h / 2), CornerRadius(1f))
                else -> drawRoundRect(outline, Offset(x + 0.5f, 0.5f), Size(w - 1f, h - 1f), CornerRadius(1f), style = Stroke(1.dp.toPx()))
            }
        }
    }
}

/** CONNECTED / OFFLINE are for paired devices: green when there, red when not. */
enum class Dot { WATCHING, WAITING, NOT_SET_UP, PROBLEM, CONNECTED, OFFLINE }

/** The one green in the palette, only for "this device is connected". */
@Composable
fun connectedGreen(): Color = if (LocalExtras.current.dark) Color(0xFF7CC47F) else Color(0xFF2F7D32)

@Composable
fun StatusDot(kind: Dot, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val m = modifier.size(8.dp).clearAndSetSemantics { }
    when (kind) {
        Dot.WATCHING -> Box(m.background(c.secondary, CircleShape))
        Dot.PROBLEM -> Box(m.background(c.error, CircleShape))
        Dot.WAITING -> Box(m.border(1.5.dp, c.outline, CircleShape))
        Dot.NOT_SET_UP -> Box(m.border(1.5.dp, c.primary, CircleShape))
        Dot.CONNECTED -> Box(m.background(connectedGreen(), CircleShape))
        Dot.OFFLINE -> Box(m.background(c.error, CircleShape))
    }
}

/** A teal tick and a line saying what just worked. */
@Composable
fun Proof(text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
    }
}

@Composable
fun DoneMark(done: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (done) {
            Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
            Text("Done", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
        } else {
            Box(Modifier.size(12.dp).border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape))
            Text("Not done", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Setup step card: number in mono, title, done mark. [step] null for plain cards
 * (options, about); [done] null when there's no state to show.
 */
@Composable
fun StepCard(
    title: String,
    modifier: Modifier = Modifier,
    step: Int? = null,
    done: Boolean? = null,
    container: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable () -> Unit,
) {
    Card(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = container),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (step != null) {
                    Text("%02d".format(step), style = TempusType.timecode, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                }
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (done != null) DoneMark(done)
            }
            content()
        }
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier, inset: Dp = 0.dp) {
    Box(modifier.padding(start = inset).fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
}
