/**
 * XyonMusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * Horizontal CoverFlow as a record crate: the sleeves stand packed together with their spines
 * showing and fan open around the record in the middle, whose vinyl slides out of its sleeve.
 * Tilting the phone moves the crate in 3D (gyroscope), every movement is a spring, and tapping
 * the middle record lifts it out of the crate before it opens.
 */

package com.xyonmusic.music.ui.screens.library.apple

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.view.Surface
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.palette.graphics.Palette
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.xyonmusic.music.db.entities.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.xyonmusic.music.R
import com.xyonmusic.music.db.entities.Playlist
import com.xyonmusic.music.ui.component.rememberNoArtworkPainter
import com.xyonmusic.music.ui.ios.foundation.IosTheme
import com.xyonmusic.music.ui.theme.SfProFontFamily
import com.xyonmusic.music.utils.Haptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign

/** One cover of the flow: an album or a playlist of the library. */
data class CoverFlowEntry(
    val key: String,
    val title: String,
    val subtitle: String,
    val art: String?,
    /** Spotify imports keep the original green subtitle. */
    val spotify: Boolean = false,
)

@Composable
fun ImportedAlbumsCoverFlow(
    playlists: List<Playlist>,
    onOpen: (Playlist) -> Unit,
    modifier: Modifier = Modifier,
) {
    val entries = playlists.map {
        CoverFlowEntry(it.id, it.title, "Spotify · " + pluralStringResource(R.plurals.n_song, it.songCount, it.songCount), it.thumbnails.firstOrNull(), spotify = true)
    }
    XyonCoverFlow(entries, onOpen = { onOpen(playlists[it]) }, modifier = modifier)
}

/** Lean of the sleeves on both sides of the open gap, in degrees. */
private const val CRATE_LEAN = 76f
/** How far the phone's tilt turns the whole crate, in degrees per unit of tilt. */
private const val TILT_YAW = 16f
private const val TILT_PITCH = 9f

/**
 * The XyonMusic crate CoverFlow. [fullScreen] fills the parent like the landscape library;
 * otherwise it is a 292 dp row. [onOpen] receives the index of the record lifted out.
 */
@Composable
fun XyonCoverFlow(
    entries: List<CoverFlowEntry>,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
    fullScreen: Boolean = false,
    /** Songs of a record, for its opened sleeve and the session. Null turns both off. */
    loadTracks: (suspend (Int) -> List<Song>)? = null,
    /** Plays [songs] from [start] as a queue called [title]. */
    onPlay: ((title: String, songs: List<Song>, start: Int) -> Unit)? = null,
) {
    if (entries.isEmpty()) return
    val sessionEnabled = loadTracks != null && onPlay != null
    // The middle record pulled down towards the session tray.
    val drop = remember { Animatable(0f) }
    val tray = remember(entries) { mutableStateListOf<Int>() }
    // The sleeve opened like a book: which record, how far open (0..1), and its songs.
    var bookIndex by remember(entries) { mutableStateOf<Int?>(null) }
    val book = remember { Animatable(0f) }
    var bookTracks by remember(entries) { mutableStateOf<List<Song>?>(null) }
    val sessionTitle = stringResource(R.string.xyon_coverflow_session)
    val colors = IosTheme.colors
    val density = LocalDensity.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pos = remember(entries.size) { Animatable(0f) }
    // 0 → 1 while the middle record is lifted out of the crate.
    val lift = remember { Animatable(0f) }
    val tilt by rememberDeviceTilt()
    val centered by remember(entries.size) {
        derivedStateOf { pos.value.roundToInt().coerceIn(0, entries.lastIndex) }
    }
    // The vinyl only slides out of its sleeve once the crate has come to rest.
    val settled by remember { derivedStateOf { !pos.isRunning && abs(pos.value - pos.value.roundToInt()) < 0.02f } }
    val vinylOut by animateFloatAsState(
        targetValue = if (settled) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 170f),
        label = "vinylOut",
    )
    LaunchedEffect(centered) {
        if (pos.isRunning || pos.value != 0f) Haptics.tick(context)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .then(if (fullScreen) Modifier.fillMaxHeight() else Modifier.height(292.dp)),
    ) {
        val labelSpace = if (sessionEnabled) 66.dp else 54.dp
        val cover = if (fullScreen) minOf(260.dp, (maxHeight - labelSpace) * 0.66f, maxWidth * 0.3f)
        else minOf(220.dp, maxWidth * 0.30f, (maxHeight - labelSpace) * 0.8f)
        val coverPx = with(density) { cover.toPx() }
        val spine = cover * 0.07f
        // Distance from the middle record's centre to the first sleeve, and between packed sleeves.
        val gapPx = coverPx * 0.6f
        val packPx = coverPx * 0.115f
        // Finger travel for one record: between the wide gap in the middle and the packed sleeves.
        val dragStepPx = coverPx * 0.4f
        val tracker = remember { VelocityTracker() }
        val placeholder = rememberNoArtworkPainter()

        fun settleTo(target: Float, velocity: Float = 0f) {
            scope.launch {
                pos.animateTo(
                    target.coerceIn(0f, entries.lastIndex.toFloat()),
                    spring(dampingRatio = 0.78f, stiffness = 140f),
                    velocity,
                )
            }
        }

        fun openBook(index: Int) {
            val load = loadTracks ?: return
            if (bookIndex != null || lift.isRunning) return
            Haptics.click(context)
            bookIndex = index
            bookTracks = null
            scope.launch {
                bookTracks = try {
                    load(index)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
            }
            scope.launch { book.animateTo(1f, spring(dampingRatio = 0.74f, stiffness = 150f)) }
        }

        fun closeBook() {
            if (bookIndex == null) return
            scope.launch {
                book.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 220f))
                bookIndex = null
                bookTracks = null
            }
        }

        fun addToSession(index: Int) {
            if (index in tray || tray.size >= 3) {
                Haptics.tick(context)
                return
            }
            Haptics.click(context)
            tray.add(index)
        }

        fun playSession() {
            val load = loadTracks ?: return
            val records = tray.toList()
            tray.clear()
            Haptics.click(context)
            scope.launch {
                val songs = records.flatMap { index ->
                    try {
                        load(index)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
                if (songs.isNotEmpty()) onPlay?.invoke(sessionTitle, songs, 0)
            }
        }

        fun liftOut(index: Int) {
            if (lift.isRunning || bookIndex != null) return
            Haptics.click(context)
            scope.launch {
                lift.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 260f))
                onOpen(index)
                delay(450)
                lift.snapTo(0f)
            }
        }

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(entries.size) {
                    detectHorizontalDragGestures(
                        onDragStart = { tracker.resetTracking() },
                        onDragEnd = end@{
                            if (bookIndex != null) return@end
                            // A flick travels through the crate like flipping records.
                            val v = tracker.calculateVelocity().x / dragStepPx
                            settleTo((pos.value - v * 0.35f).roundToInt().toFloat(), -v)
                        },
                        onDragCancel = { settleTo(pos.value.roundToInt().toFloat()) },
                    ) { change, dragAmount ->
                        // An open sleeve holds the crate still.
                        if (bookIndex != null) return@detectHorizontalDragGestures
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        scope.launch {
                            pos.snapTo((pos.value - dragAmount / dragStepPx).coerceIn(-0.4f, entries.lastIndex + 0.4f))
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val p = pos.value
            val first = floor(p - 14).toInt().coerceAtLeast(0)
            val last = (p + 14).toInt().coerceAtMost(entries.lastIndex)
            val cardsLift = with(density) { (labelSpace / 2).toPx() }
            for (i in first..last) {
                val entry = entries[i]
                val d = i - p
                val ad = abs(d)
                val s = if (d == 0f) 0f else sign(d)
                // 0 for the record in the gap, 1 for a sleeve leaning in the crate.
                val t = minOf(ad / 0.6f, 1f)
                // Screen x of the sleeve's edge that faces the gap.
                val pivotX = if (ad <= 1f) d * gapPx else s * gapPx + (d - s) * packPx
                // A record leaning on the left turns on its right edge, and the other way round.
                val originX = 0.5f - s * 0.5f * t
                val isCentre = i == centered
                val liftNow = if (isCentre) lift.value else 0f
                val vinylNow = if (isCentre) vinylOut * (1f - t) else 0f
                val isBook = bookIndex == i
                val bookNow = if (isBook) book.value else 0f
                // While a sleeve is open the rest of the crate steps back into the dark.
                val othersFade = if (bookIndex != null && !isBook) book.value * 0.85f else 0f
                val dropNow = if (isCentre) drop.value else 0f
                // The open book is centred: its spine (the cover's left edge) moves to the middle.
                val bookShiftPx = bookNow * coverPx * 0.5f
                key(entry.key) {
                    // The vinyl, behind its sleeve: it slides out to the right and spins with the crate.
                    if (vinylNow > 0.01f) {
                        Vinyl(
                            art = entry.art,
                            modifier = Modifier
                                .zIndex(-ad - 0.5f)
                                .size(cover * 0.94f)
                                .graphicsLayer {
                                    cameraDistance = 26f * density.density
                                    val tx = tilt.x
                                    translationX = pivotX + coverPx * (0.3f + 0.12f * liftNow) * vinylNow + tx * coverPx * 0.1f
                                    translationY = -cardsLift - liftNow * coverPx * 0.22f + dropNow
                                    rotationY = tx * TILT_YAW
                                    rotationX = -tilt.y * TILT_PITCH
                                    rotationZ = p * 140f + vinylNow * 40f
                                    alpha = vinylNow * (1f - minOf(bookNow * 2f, 1f))
                                },
                        )
                    }
                    // The sleeve's spine, folded back from the edge that faces the gap.
                    if (t > 0.05f) {
                        Spine(
                            entry = entry,
                            placeholder = placeholder,
                            modifier = Modifier
                                .zIndex(-ad + 0.01f)
                                .size(spine, cover)
                                .graphicsLayer {
                                    cameraDistance = 26f * density.density
                                    val lean = -s * CRATE_LEAN * t + tilt.x * TILT_YAW
                                    transformOrigin = TransformOrigin(if (s < 0) 0f else 1f, 0.5f)
                                    val spinePx = spine.toPx()
                                    translationX = pivotX + (if (s < 0) spinePx / 2f else -spinePx / 2f) +
                                        tilt.x * coverPx * 0.08f * (1f + ad * 0.12f)
                                    translationY = -cardsLift
                                    rotationY = lean + s * 90f
                                    rotationX = -tilt.y * TILT_PITCH
                                    val sc = 1f - t * 0.08f - minOf(ad, 10f) * 0.012f
                                    scaleX = sc
                                    scaleY = sc
                                    alpha = t * (1f - othersFade)
                                },
                        )
                    }
                    Box(
                        Modifier
                            .zIndex(if (isBook) 10f else -ad + if (isCentre) 0.3f else 0f)
                            .size(cover)
                            .graphicsLayer {
                                cameraDistance = 26f * density.density
                                val still = 1f - bookNow
                                // Opening, the cover turns on its left edge like a book's.
                                transformOrigin = TransformOrigin(if (bookNow > 0f) 0f else originX, 0.5f)
                                translationX = pivotX - (originX - 0.5f) * coverPx + bookShiftPx +
                                    tilt.x * coverPx * 0.08f * (1f + ad * 0.12f) * still
                                translationY = -cardsLift - liftNow * coverPx * 0.22f + dropNow
                                rotationY = -s * CRATE_LEAN * t + tilt.x * TILT_YAW * (1f - liftNow) * still - 180f * bookNow
                                rotationX = -tilt.y * TILT_PITCH * still + liftNow * 6f
                                val sc = 1f - t * 0.08f - minOf(ad, 10f) * 0.012f + liftNow * 0.1f - dropNow / coverPx * 0.12f
                                scaleX = sc
                                scaleY = sc
                                alpha = (1f - othersFade) * (if (bookNow > 0.5f) 0f else 1f)
                                shadowElevation = (6f + 18f * (1f - t) + 24f * liftNow) * density.density
                                shape = RoundedCornerShape(4.dp)
                                clip = true
                            }
                            .background(colors.secondarySystemFill)
                            .pointerInput(entry.key) {
                                detectTapGestures(
                                    onLongPress = { if (i == centered) openBook(i) },
                                    onTap = {
                                        when {
                                            bookIndex != null -> closeBook()
                                            i == centered -> liftOut(i)
                                            else -> settleTo(i.toFloat())
                                        }
                                    },
                                )
                            }
                            .then(
                                if (!sessionEnabled) Modifier else Modifier.pointerInput(entry.key) {
                                    // Pull the middle record down to drop it in the session tray.
                                    val threshold = coverPx * 0.3f
                                    detectVerticalDragGestures(
                                        onDragEnd = {
                                            if (i == centered && drop.value > threshold) addToSession(i)
                                            scope.launch { drop.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = 300f)) }
                                        },
                                        onDragCancel = {
                                            scope.launch { drop.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = 300f)) }
                                        },
                                    ) { change, dy ->
                                        if (i != centered || bookIndex != null || lift.isRunning) return@detectVerticalDragGestures
                                        change.consume()
                                        val before = drop.value
                                        val next = (before + dy).coerceIn(-coverPx * 0.08f, coverPx * 0.7f)
                                        if ((before < threshold) != (next < threshold)) Haptics.tick(context)
                                        scope.launch { drop.snapTo(next) }
                                    }
                                },
                            ),
                    ) {
                        AsyncImage(
                            model = entry.art,
                            contentDescription = entry.title,
                            contentScale = ContentScale.Crop,
                            placeholder = placeholder,
                            error = placeholder,
                            modifier = Modifier.fillMaxSize(),
                        )
                        // Leaning sleeves fall into the crate's shadow, deeper the further out they are.
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = (t * 0.28f + minOf(ad, 12f) * 0.025f).coerceAtMost(0.62f))),
                        )
                        // A glare on the sleeve's plastic that follows the tilt of the phone.
                        if (isCentre) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { alpha = (1f - t) * 0.9f }
                                    // Read in the draw phase, so tilting never recomposes the crate.
                                    .drawBehind {
                                        val shift = tilt.x * 0.6f
                                        drawRect(
                                            Brush.linearGradient(
                                                0f to Color.Transparent,
                                                0.45f to Color.White.copy(alpha = 0.16f),
                                                0.55f to Color.White.copy(alpha = 0.04f),
                                                1f to Color.Transparent,
                                                start = Offset(size.width * (0.1f - shift), 0f),
                                                end = Offset(size.width * (0.9f - shift), size.height),
                                            ),
                                        )
                                    },
                            )
                        }
                    }
                    if (isBook && bookNow > 0.01f) {
                        // Right page: the tracklist, uncovered as the cover turns away.
                        SleeveTracksPage(
                            tracks = bookTracks,
                            onPlay = { n -> bookTracks?.let { onPlay?.invoke(entry.title, it, n) } },
                            modifier = Modifier
                                .zIndex(9.5f)
                                .size(cover)
                                .graphicsLayer {
                                    translationX = pivotX + bookShiftPx
                                    translationY = -cardsLift
                                    alpha = minOf(bookNow * 3f, 1f)
                                    shadowElevation = 18f * bookNow * density.density
                                    shape = RoundedCornerShape(4.dp)
                                    clip = true
                                },
                        )
                        // Left page: the inside of the cover, turning in from the spine.
                        SleeveInfoPage(
                            entry = entry,
                            tracks = bookTracks,
                            onPlay = { bookTracks?.let { onPlay?.invoke(entry.title, it, 0) } },
                            modifier = Modifier
                                .zIndex(10.2f)
                                .size(cover)
                                .graphicsLayer {
                                    cameraDistance = 26f * density.density
                                    transformOrigin = TransformOrigin(1f, 0.5f)
                                    translationX = pivotX + bookShiftPx - coverPx
                                    translationY = -cardsLift
                                    rotationY = 180f * (1f - bookNow)
                                    alpha = if (bookNow > 0.5f) 1f else 0f
                                    shadowElevation = 18f * bookNow * density.density
                                    shape = RoundedCornerShape(4.dp)
                                    clip = true
                                },
                        )
                    }
                }
            }

            // Tapping anywhere around the open sleeve closes it.
            if (bookIndex != null) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .zIndex(9f)
                        .pointerInput(Unit) { detectTapGestures { closeBook() } },
                )
            }

            // The session tray: up to three records pulled out of the crate, played one after another.
            if (sessionEnabled && tray.isNotEmpty()) {
                Row(
                    Modifier
                        .align(Alignment.TopEnd)
                        .zIndex(20f)
                        .padding(top = 8.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    tray.forEach { index ->
                        key(index) { TrayRecord(entries[index].art) { tray.remove(index) } }
                    }
                    Text(
                        text = "▶  " + stringResource(R.string.xyon_coverflow_play_session, tray.size),
                        color = colors.systemBackground,
                        fontFamily = SfProFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .clip(CircleShape)
                            .background(colors.label)
                            .clickable { playSession() }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }

            // Title of the record in the gap, fading while the crate moves.
            val entry = entries[centered]
            val labelAlpha = (1f - abs(p - centered) * 2.2f).coerceIn(0f, 1f) * (1f - lift.value) * (1f - book.value)
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .width(cover * 1.6f)
                    .padding(bottom = 4.dp)
                    .graphicsLayer {
                        alpha = labelAlpha
                        translationY = (1f - labelAlpha) * 10f * density.density
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = entry.title,
                    color = colors.label,
                    fontFamily = SfProFontFamily,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.subtitle.isNotEmpty()) {
                    Text(
                        text = entry.subtitle,
                        color = if (entry.spotify) Color(0xFF1ED760) else colors.secondaryLabel,
                        fontFamily = SfProFontFamily,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (sessionEnabled && tray.isEmpty()) {
                    Text(
                        text = stringResource(R.string.xyon_coverflow_hint),
                        color = colors.tertiaryLabel,
                        fontFamily = SfProFontFamily,
                        fontSize = 10.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }
    }
}

private val spineColorCache = android.util.LruCache<String, Color>(256)

/** The cover's dominant colour, sampled once from a small copy and kept for the whole app. */
@Composable
private fun rememberSpineColor(art: String?): Color? {
    val context = LocalContext.current
    var color by remember(art) { mutableStateOf(art?.let { synchronized(spineColorCache) { spineColorCache.get(it) } }) }
    LaunchedEffect(art) {
        if (art == null || color != null) return@LaunchedEffect
        try {
            val bitmap = (context.imageLoader.execute(
                ImageRequest.Builder(context).data(art).size(64, 64).allowHardware(false).build(),
            ) as? SuccessResult)?.image?.toBitmap() ?: return@LaunchedEffect
            val sampled = withContext(Dispatchers.Default) {
                Palette.from(bitmap).maximumColorCount(12).generate().getDominantColor(0xFF2C2C2E.toInt())
            }
            color = Color(sampled).also { synchronized(spineColorCache) { spineColorCache.put(art, it) } }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
    }
    return color
}

/**
 * The spine of a sleeve, printed in the cover's dominant colour with the title and artist along
 * it like a real record. Until the colour is known it shows the cover itself, darkened.
 */
@Composable
private fun Spine(
    entry: CoverFlowEntry,
    placeholder: androidx.compose.ui.graphics.painter.Painter,
    modifier: Modifier,
) {
    val tint = rememberSpineColor(entry.art)
    val ink = if (tint != null && tint.luminance() > 0.5f) Color.Black else Color.White
    Box(modifier.background(tint ?: Color(0xFF1C1C1E))) {
        if (tint == null) {
            AsyncImage(
                model = entry.art,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                placeholder = placeholder,
                error = placeholder,
                modifier = Modifier.fillMaxSize(),
            )
        }
        // The cardboard curving round the spine: lit in the middle, shaded at both folds.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = if (tint == null) 0.5f else 0.28f),
                        0.45f to Color.White.copy(alpha = if (tint == null) 0f else 0.10f),
                        1f to Color.Black.copy(alpha = if (tint == null) 0.6f else 0.34f),
                    ),
                ),
        )
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(entry.title) }
                if (entry.subtitle.isNotEmpty()) {
                    withStyle(SpanStyle(color = ink.copy(alpha = 0.62f))) { append("  ·  " + entry.subtitle) }
                }
            },
            color = ink.copy(alpha = 0.9f),
            fontFamily = SfProFontFamily,
            fontSize = 7.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.Center)
                .verticalText(),
        )
    }
}

/** Inside of the opened sleeve, left page: the record's details and a play button. */
@Composable
private fun SleeveInfoPage(
    entry: CoverFlowEntry,
    tracks: List<Song>?,
    onPlay: () -> Unit,
    modifier: Modifier,
) {
    val tint = rememberSpineColor(entry.art) ?: Color(0xFF2C2C2E)
    Column(
        modifier
            .background(Brush.verticalGradient(listOf(tint.copy(alpha = 0.9f).compositeOverBlack(), Color(0xFF111113))))
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(14.dp),
    ) {
        Text(
            text = entry.title,
            color = Color.White,
            fontFamily = SfProFontFamily,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (entry.subtitle.isNotEmpty()) {
            Text(
                text = entry.subtitle,
                color = Color.White.copy(alpha = 0.7f),
                fontFamily = SfProFontFamily,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (tracks != null) {
            Text(
                text = pluralStringResource(R.plurals.n_song, tracks.size, tracks.size),
                color = Color.White.copy(alpha = 0.5f),
                fontFamily = SfProFontFamily,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        if (!tracks.isNullOrEmpty()) {
            Text(
                text = "▶  " + stringResource(R.string.play),
                color = Color.Black,
                fontFamily = SfProFontFamily,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable(onClick = onPlay)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }
    }
}

/** Inside of the opened sleeve, right page: the tracklist, each song playable. */
@Composable
private fun SleeveTracksPage(
    tracks: List<Song>?,
    onPlay: (Int) -> Unit,
    modifier: Modifier,
) {
    Box(modifier.background(Color(0xFF141416)), contentAlignment = Alignment.Center) {
        when {
            tracks == null -> Unit
            tracks.isEmpty() -> Text(
                text = stringResource(R.string.xyon_coverflow_no_tracks),
                color = Color.White.copy(alpha = 0.5f),
                fontFamily = SfProFontFamily,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(16.dp),
            )
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                itemsIndexed(tracks, key = { _, song -> song.id }) { n, song ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPlay(n) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${n + 1}",
                            color = Color.White.copy(alpha = 0.4f),
                            fontFamily = SfProFontFamily,
                            fontSize = 11.sp,
                            modifier = Modifier.width(22.dp),
                        )
                        Text(
                            text = song.song.title,
                            color = Color.White.copy(alpha = 0.92f),
                            fontFamily = SfProFontFamily,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** A record waiting in the session tray; it pops in with a spring and leaves when tapped. */
@Composable
private fun TrayRecord(art: String?, onRemove: () -> Unit) {
    val pop = remember { Animatable(0f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 420f)) }
    AsyncImage(
        model = art,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .size(38.dp)
            .graphicsLayer {
                scaleX = pop.value
                scaleY = pop.value
                translationY = (1f - pop.value) * 40f * density
                shadowElevation = 6f * density
                shape = RoundedCornerShape(4.dp)
                clip = true
            }
            .clickable(onClick = onRemove),
    )
}

private fun Color.compositeOverBlack(): Color = Color(red * alpha, green * alpha, blue * alpha)

/** Lays a single line of text along the height of its box, reading from top to bottom. */
private fun Modifier.verticalText(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(
        Constraints(maxWidth = if (constraints.hasBoundedHeight) (constraints.maxHeight * 0.9f).toInt() else Constraints.Infinity),
    )
    layout(placeable.height, placeable.width) {
        placeable.placeWithLayer(
            x = -(placeable.width - placeable.height) / 2,
            y = (placeable.width - placeable.height) / 2,
        ) { rotationZ = 90f }
    }
}

/** A black record with grooves and the cover as its centre label. */
@Composable
private fun Vinyl(art: String?, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f
            drawCircle(Color(0xFF0B0B0C), r)
            var groove = r * 0.95f
            while (groove > r * 0.38f) {
                drawCircle(Color.White.copy(alpha = 0.045f), groove, style = Stroke(width = 1.2f))
                groove -= r * 0.045f
            }
            // The light sweeping across the grooves.
            drawCircle(
                Brush.sweepGradient(
                    0f to Color.Transparent,
                    0.12f to Color.White.copy(alpha = 0.10f),
                    0.25f to Color.Transparent,
                    0.62f to Color.Transparent,
                    0.75f to Color.White.copy(alpha = 0.08f),
                    0.88f to Color.Transparent,
                ),
                r,
            )
        }
        AsyncImage(
            model = art,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize(0.34f)
                .clip(CircleShape),
        )
        Box(
            Modifier
                .fillMaxSize(0.04f)
                .clip(CircleShape)
                .background(Color(0xFF0B0B0C)),
        )
    }
}

/**
 * How far the phone is tilted from the way it is being held, as x (left/right) and y (towards /
 * away), each about -1..1. The resting posture is learnt slowly, so holding the phone a new way
 * re-centres the crate after a moment; the value follows the hand through a soft spring.
 * Phones without a gyroscope (and the emulator) simply stay at zero.
 */
@Composable
private fun rememberDeviceTilt(): State<Offset> {
    val context = LocalContext.current
    val raw = remember { mutableStateOf(Offset.Zero) }
    val smooth = remember { Animatable(Offset.Zero, Offset.VectorConverter) }

    DisposableEffect(context) {
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (sensors == null || sensor == null) return@DisposableEffect onDispose { }
        val matrix = FloatArray(9)
        val remapped = FloatArray(9)
        val angles = FloatArray(3)
        var baseRoll = Float.NaN
        var basePitch = Float.NaN
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                val (axisX, axisY) = when (displayRotation(context)) {
                    Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                    Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                    else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                SensorManager.remapCoordinateSystem(matrix, axisX, axisY, remapped)
                SensorManager.getOrientation(remapped, angles)
                val pitch = angles[1]
                val roll = angles[2]
                if (baseRoll.isNaN()) {
                    baseRoll = roll
                    basePitch = pitch
                }
                // Drift the resting posture towards the current one (~3 s).
                baseRoll += (roll - baseRoll) * 0.006f
                basePitch += (pitch - basePitch) * 0.006f
                val range = 0.35f // ~20°
                raw.value = Offset(
                    ((roll - baseRoll) / range).coerceIn(-1f, 1f),
                    ((pitch - basePitch) / range).coerceIn(-1f, 1f),
                )
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose { sensors.unregisterListener(listener) }
    }

    LaunchedEffect(Unit) {
        snapshotFlow { raw.value }.collectLatest { target ->
            smooth.animateTo(target, spring(dampingRatio = 0.55f, stiffness = 120f))
        }
    }
    return smooth.asState()
}

private fun displayRotation(context: Context): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching { context.display?.rotation }.getOrNull() ?: Surface.ROTATION_0
    } else {
        @Suppress("DEPRECATION")
        (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
    }
