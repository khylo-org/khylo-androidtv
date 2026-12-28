package org.khylo.tv.livechannels

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.khylo.sdk.model.api.BaseItemDto
import org.khylo.sdk.model.api.ImageType
import org.khylo.tv.app.Route
import org.khylo.tv.app.navigator
import org.khylo.tv.data.KhyloRepository
import org.khylo.tv.design.KIcon
import org.khylo.tv.design.KIcons
import org.khylo.tv.design.KImage
import org.khylo.tv.design.KSpinner
import org.khylo.tv.design.KText
import org.khylo.tv.design.KhyloColors
import org.khylo.tv.design.KhyloSpacing
import org.khylo.tv.design.KhyloType
import org.khylo.tv.design.rememberFocusState
import org.khylo.tv.design.rememberedFocus
import org.koin.compose.koinInject
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private val clock = DateTimeFormatter.ofPattern("h:mm a").withZone(ZoneId.systemDefault())
private const val GUIDE_HOURS = 6
private const val VISIBLE_MINUTES = 150f
private val CHANNEL_COLUMN = 230.dp
private val ROW_HEIGHT = 64.dp

// The "On now" row: one 16:9 card per channel. Sizes are at the app's 1280 x 720 canvas.
private val CARD_WIDTH = 240.dp
private val CARD_GAP = 16.dp
private val CARD_GROW = 1.06f

/** How much of the neighbouring card stays showing past the focused one, so there's always a hint of more. */
private val CARD_PEEK = 112.dp

/** Height of the whole "On now" section: heading, room for the grow and the ring, the picture and its two lines. */
private val ON_NOW_HEIGHT = 226.dp

/** The guide never gets less than its time bar and four channels; the top section gives way first. */
private val GUIDE_MIN_HEIGHT = 34.dp + ROW_HEIGHT * 4
private val PREVIEW_MIN_HEIGHT = 204.dp
private val PREVIEW_MAX_HEIGHT = KhyloSpacing.NavHeight + 230.dp

private fun Instant.floorToHalfHour(): Instant {
	val local = atZone(ZoneId.systemDefault())
	return local.withMinute(if (local.minute < 30) 0 else 30).truncatedTo(ChronoUnit.MINUTES).toInstant()
}

/**
 * Khylo's always-on channels as a TV guide: the highlighted show up top, then every channel
 * against a timeline. The timeline scrolls sideways (all rows together) to see what's later.
 * OK on any channel tunes in mid-program, like real TV.
 */
@Composable
fun LiveChannelsScreen() {
	val channelsApi = koinInject<LiveChannelsApi>()
	val repository = koinInject<KhyloRepository>()
	val navigator = navigator()
	val scope = rememberCoroutineScope()
	var tuning by remember { mutableStateOf<String?>(null) }
	var error by remember { mutableStateOf<String?>(null) }

	var now by remember { mutableStateOf(Instant.now()) }
	LaunchedEffect(Unit) {
		while (true) {
			delay(30_000)
			now = Instant.now()
		}
	}
	val channels by produceState(GuideCache.channels) {
		// A failed load keeps the guide that was already shown rather than emptying it
		value = runCatching { channelsApi.guide(GUIDE_HOURS + 1) }.getOrNull()?.also { GuideCache.channels = it } ?: GuideCache.channels ?: emptyList()
	}

	var focused by remember { mutableStateOf<Pair<LiveChannel, LiveChannelProgram?>?>(null) }

	fun tuneIn(channel: LiveChannel) {
		if (tuning != null) return
		tuning = channel.id
		error = null
		scope.launch {
			runCatching {
				val tune = channelsApi.tune(channel.id)
				val current = requireNotNull(tune.current)
				val item = repository.item(current.itemId.toItemId())
				navigator.go(Route.Player(item, tune.startPositionTicks / 10_000, liveChannelId = channel.id))
			}.onFailure { error = "${channel.name} couldn't start. Try again." }
			tuning = null
		}
	}

	val list = channels
	when {
		list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { KSpinner() }
		list.isEmpty() -> Box(Modifier.fillMaxSize().padding(KhyloSpacing.Gutter), contentAlignment = Alignment.Center) {
			KText("No Khylo TV channels yet. They appear once your libraries have enough to program them.", style = KhyloType.Body)
		}
		else -> {
			val highlighted = focused ?: list.first().let { it to it.programs.airingAt(now) }
			val focusManager = LocalFocusManager.current
			val guideState = rememberLazyListState()
			val rowState = rememberLazyListState()
			// Where focus is sent on purpose: each channel's show on now in the guide, and each channel's card
			val guideCells = remember { mutableMapOf<String, FocusRequester>() }
			val cards = remember { mutableMapOf<String, FocusRequester>() }

			// The channel whose card has focus: the guide below follows to show it, once focus has settled
			var onCard by remember { mutableStateOf<Int?>(null) }
			// The last card pointed at: Up from that channel's place in the guide goes back to it
			var lastCard by remember { mutableStateOf(0) }
			LaunchedEffect(onCard) {
				val index = onCard ?: return@LaunchedEffect
				delay(300)
				guideState.animateScrollToItem(index)
			}

			// Down from a card: that channel in the guide, on the show that's on now (not whatever lies below)
			fun toGuide(channel: LiveChannel, index: Int) {
				scope.launch {
					guideState.scrollToItem(index)
					val cell = guideCells.getOrPut(channel.id) { FocusRequester() }
					repeat(8) {
						withFrameNanos { }
						if (runCatching { cell.requestFocus() }.getOrDefault(false)) return@launch
					}
					focusManager.moveFocus(FocusDirection.Down)
				}
			}

			// Up from the top row of the guide: that channel's card
			fun toCard(channel: LiveChannel, index: Int): Boolean {
				scope.launch {
					if (rowState.layoutInfo.visibleItemsInfo.none { it.index == index }) rowState.scrollToItem(index)
					val card = cards.getOrPut(channel.id) { FocusRequester() }
					repeat(8) {
						withFrameNanos { }
						if (runCatching { card.requestFocus() }.getOrDefault(false)) return@launch
					}
					focusManager.moveFocus(FocusDirection.Up)
				}
				return true
			}

			BoxWithConstraints(Modifier.fillMaxSize()) {
				// Room for the guide's four channels and the row come first; the preview takes what's left
				val previewHeight = (maxHeight - ON_NOW_HEIGHT - GUIDE_MIN_HEIGHT).coerceIn(PREVIEW_MIN_HEIGHT, PREVIEW_MAX_HEIGHT)
				Column(Modifier.fillMaxSize()) {
					Preview(highlighted.first, highlighted.second, now, repository, error, previewHeight)
					OnNowRow(
						channels = list,
						now = now,
						repository = repository,
						logoUrl = channelsApi::logoUrl,
						tuning = tuning,
						state = rowState,
						requesters = cards,
						onFocus = { channel, program, index ->
							focused = channel to program
							onCard = index
							lastCard = index
						},
						onBlur = { index -> if (onCard == index) onCard = null },
						onTune = ::tuneIn,
						onDown = ::toGuide,
					)
					Guide(
						channels = list,
						now = now,
						logoUrl = channelsApi::logoUrl,
						tuning = tuning,
						state = guideState,
						nowCells = guideCells,
						onFocus = { channel, program -> focused = channel to program },
						onTune = ::tuneIn,
						returnTo = { lastCard },
						onUpToCard = ::toCard,
						modifier = Modifier.weight(1f),
					)
				}
			}
		}
	}
}

/** The guide from last time, shown straight away (back from watching) while it refreshes. */
internal object GuideCache {
	var channels: List<LiveChannel>? = null

	fun clear() {
		channels = null
	}
}

private fun List<LiveChannelProgram>.airingAt(now: Instant) = firstOrNull { !now.isBefore(it.start) && now.isBefore(it.end) }

/** The highlighted show: its artwork fills the right side, details on the left. */
@Composable
private fun Preview(channel: LiveChannel, program: LiveChannelProgram?, now: Instant, repository: KhyloRepository, error: String?, height: Dp) {
	// Load the full item briefly after focus settles, for its artwork
	val item by produceState<BaseItemDto?>(null, program?.itemId) {
		value = null
		val id = program?.itemId ?: return@produceState
		delay(250)
		value = runCatching { repository.item(id.toItemId()) }.getOrNull()
	}

	// Full-width artwork under the top bar, fading into the guide, like Movies and TV
	Box(Modifier.fillMaxWidth().height(height)) {
		androidx.compose.animation.AnimatedContent(targetState = item?.id, transitionSpec = { androidx.compose.animation.fadeIn() togetherWith androidx.compose.animation.fadeOut() }, label = "channelArt") { _ ->
			Box(Modifier.fillMaxSize()) {
				repository.backdropUrl(item, 1920)?.let { KImage(it, Modifier.fillMaxSize(), ContentScale.Crop, Alignment.TopCenter) }
				Box(Modifier.fillMaxSize().background(org.khylo.tv.design.HeroScrim))
				Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to KhyloColors.Background)))
			}
		}
		// With the "On now" row in the way the preview is short: its words sit tighter, and the overview gets one line
		val short = height < PREVIEW_MAX_HEIGHT - 40.dp
		Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(0.55f).padding(start = KhyloSpacing.Gutter, bottom = if (short) 10.dp else 14.dp)) {
			val airing = program != null && !now.isBefore(program.start) && now.isBefore(program.end)
			KText(
				(if (airing) "ON NOW · " else "") + listOfNotNull(channel.number.takeIf { it > 0 }, channel.name).joinToString("  ").uppercase(),
				style = KhyloType.Eyebrow,
				color = if (airing) KhyloColors.Accent else KhyloColors.TextSecondary,
				maxLines = 1,
			)
			Spacer(Modifier.height(if (short) 4.dp else 10.dp))
			KText(program?.title ?: channel.name, style = KhyloType.Title, maxLines = 1)
			Spacer(Modifier.height(if (short) 2.dp else 4.dp))
			val meta = listOfNotNull(program?.detail, program?.let { "${clock.format(it.start)} – ${clock.format(it.end)}" }).joinToString("  ·  ")
			if (meta.isNotEmpty()) KText(meta, style = KhyloType.Label, color = KhyloColors.TextSecondary, maxLines = 1)
			(program?.overview ?: channel.description.takeIf { it.isNotBlank() })?.let {
				Spacer(Modifier.height(if (short) 4.dp else 8.dp))
				KText(it, style = KhyloType.Body, maxLines = if (short) 1 else 2)
			}
			if (airing && program != null) {
				val total = Duration.between(program.start, program.end).seconds.coerceAtLeast(1)
				val done = Duration.between(program.start, now).seconds.coerceIn(0, total)
				Spacer(Modifier.height(if (short) 8.dp else 12.dp))
				Box(Modifier.width(320.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
					Box(Modifier.fillMaxWidth(done.toFloat() / total).height(3.dp).background(KhyloColors.Accent))
				}
			}
			error?.let {
				Spacer(Modifier.height(8.dp))
				KText(it, style = KhyloType.Meta, color = Color(0xFFEF8F8F))
			}
		}
	}
}

@Composable
private fun Guide(
	channels: List<LiveChannel>,
	now: Instant,
	logoUrl: (String) -> String,
	tuning: String?,
	state: LazyListState,
	nowCells: MutableMap<String, FocusRequester>,
	onFocus: (LiveChannel, LiveChannelProgram?) -> Unit,
	onTune: (LiveChannel) -> Unit,
	returnTo: () -> Int,
	onUpToCard: (LiveChannel, Int) -> Boolean,
	modifier: Modifier = Modifier,
) {
	// The guide starts at this minute, so what's on now lines up down the left edge on every channel
	val windowStart = remember(now) { now.truncatedTo(ChronoUnit.MINUTES) }
	val windowEnd = windowStart.plus(Duration.ofHours(GUIDE_HOURS.toLong()))
	// Every row and the time header share one scroll, so the whole guide moves together
	val timeline = rememberScrollState()

	BoxWithConstraints(modifier.fillMaxSize().padding(start = KhyloSpacing.Gutter)) {
		val dpPerMinute = (maxWidth - CHANNEL_COLUMN) / VISIBLE_MINUTES
		val totalWidth = dpPerMinute * (GUIDE_HOURS * 60f)

		Column(Modifier.fillMaxSize()) {
			TimeHeader(windowStart, dpPerMinute, totalWidth, timeline)
			Box(Modifier.fillMaxSize()) {
				LazyColumn(state = state, contentPadding = PaddingValues(bottom = 40.dp)) {
					itemsIndexed(channels, key = { _, channel -> channel.id }) { index, channel ->
						GuideRow(
							channel, now, windowStart, windowEnd, dpPerMinute, totalWidth, timeline, logoUrl(channel.id), tuning == channel.id,
							nowCell = nowCells.getOrPut(channel.id) { FocusRequester() },
							onFocus = onFocus,
							onTune = onTune,
							// Up from the channel the cards led to (or any above it) goes back to its card
							onUp = { index <= returnTo() && onUpToCard(channel, index) },
						)
					}
				}
			}
		}
	}
}

@Composable
private fun TimeHeader(windowStart: Instant, dpPerMinute: Dp, totalWidth: Dp, timeline: ScrollState) {
	Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
		KText("Today", style = KhyloType.Caption.copy(fontWeight = FontWeight.SemiBold), color = KhyloColors.TextSecondary, modifier = Modifier.width(CHANNEL_COLUMN))
		Box(Modifier.weight(1f).horizontalScroll(timeline, enabled = false)) {
			Box(Modifier.width(totalWidth)) {
				KText("Now", style = KhyloType.Caption.copy(fontWeight = FontWeight.SemiBold), color = KhyloColors.Accent, modifier = Modifier.padding(start = 10.dp))
				val firstHalfHour = windowStart.floorToHalfHour().plus(Duration.ofMinutes(30))
				for (slot in 0 until GUIDE_HOURS * 2) {
					val time = firstHalfHour.plus(Duration.ofMinutes(30L * slot))
					val minutes = Duration.between(windowStart, time).toMinutes()
					// Skip a label that would crowd "Now"
					if (minutes < 12) continue
					KText(
						clock.format(time),
						style = KhyloType.Caption,
						modifier = Modifier.offset(x = dpPerMinute * minutes.toFloat()).padding(start = 10.dp),
					)
				}
			}
		}
	}
}

@Composable
private fun GuideRow(
	channel: LiveChannel,
	now: Instant,
	windowStart: Instant,
	windowEnd: Instant,
	dpPerMinute: Dp,
	totalWidth: Dp,
	timeline: ScrollState,
	logoUrl: String,
	busy: Boolean,
	nowCell: FocusRequester,
	onFocus: (LiveChannel, LiveChannelProgram?) -> Unit,
	onTune: (LiveChannel) -> Unit,
	onUp: () -> Boolean,
) {
	Row(
		Modifier
			.fillMaxWidth()
			.height(ROW_HEIGHT)
			.padding(vertical = 3.dp)
			.onPreviewKeyEvent { event -> event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp && onUp() },
	) {
		// Channel: number, logo, name
		val (source, focused) = rememberFocusState()
		if (focused) LaunchedEffect(Unit) { onFocus(channel, channel.programs.airingAt(now)) }
		Row(
			Modifier
				.width(CHANNEL_COLUMN - 8.dp)
				.fillMaxHeight()
				.clip(RoundedCornerShape(8.dp))
				.background(if (focused) KhyloColors.Focus else Color.Transparent)
				// Back from watching lands on this same channel
				.rememberedFocus("channel|${channel.id}")
				.clickable(interactionSource = source, indication = null) { onTune(channel) }
				.padding(horizontal = 10.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			val text = if (focused) KhyloColors.OnFocus else KhyloColors.Text
			KText(channel.number.takeIf { it > 0 }?.toString().orEmpty(), style = KhyloType.Caption.copy(fontWeight = FontWeight.SemiBold), color = if (focused) KhyloColors.OnFocus else KhyloColors.TextMuted, modifier = Modifier.width(30.dp), maxLines = 1)
			Box(Modifier.size(width = 56.dp, height = 36.dp), contentAlignment = Alignment.Center) {
				// Network channels have a real logo; the rest get an icon for their kind
				var hasLogo by remember { mutableStateOf(false) }
				if (!hasLogo) {
					val icon = when (channel.category) {
						"Movies" -> KIcons.Movie
						"Collections" -> KIcons.Collection
						else -> KIcons.Tv
					}
					KIcon(icon, if (focused) KhyloColors.OnFocus else Color(0x80FFFFFF), Modifier.size(24.dp))
				}
				KImage(logoUrl, Modifier.fillMaxSize(), ContentScale.Fit, onLoaded = { hasLogo = true })
			}
			KText(if (busy) "Tuning…" else channel.name, style = KhyloType.Label, color = text, maxLines = 1)
		}
		Spacer(Modifier.width(8.dp))

		// Programs on the shared timeline
		Box(Modifier.weight(1f).fillMaxHeight().horizontalScroll(timeline)) {
			Box(Modifier.width(totalWidth).fillMaxHeight()) {
				channel.programs.forEach { program ->
					val start = if (program.start.isBefore(windowStart)) windowStart else program.start
					val end = if (program.end.isAfter(windowEnd)) windowEnd else program.end
					val minutes = Duration.between(start, end).toMinutes()
					if (minutes <= 0) return@forEach
					ProgramCell(
						program = program,
						airing = !now.isBefore(program.start) && now.isBefore(program.end),
						width = dpPerMinute * minutes.toFloat(),
						offset = dpPerMinute * Duration.between(windowStart, start).toMinutes().toFloat(),
						onFocus = { onFocus(channel, program) },
						onClick = { onTune(channel) },
						// The show on now keeps one key per channel, so it still matches after that show ends
						focusKey = if (!now.isBefore(program.start) && now.isBefore(program.end)) "channel|${channel.id}|now" else "channel|${channel.id}|${program.start}",
						requester = if (!now.isBefore(program.start) && now.isBefore(program.end)) nowCell else null,
					)
				}
			}
		}
	}
}

@Composable
private fun ProgramCell(program: LiveChannelProgram, airing: Boolean, width: Dp, offset: Dp, onFocus: () -> Unit, onClick: () -> Unit, focusKey: String, requester: FocusRequester?) {
	val (source, focused) = rememberFocusState()
	if (focused) LaunchedEffect(Unit) { onFocus() }
	Column(
		Modifier
			.offset(x = offset)
			.width(width - 4.dp)
			.fillMaxHeight()
			.clip(RoundedCornerShape(8.dp))
			.background(
				when {
					focused -> KhyloColors.Focus
					airing -> Color(0x1FFFFFFF)
					else -> Color(0x0DFFFFFF)
				}
			)
			.border(1.dp, if (focused || airing) Color.Transparent else Color(0x14FFFFFF), RoundedCornerShape(8.dp))
			.then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
			.rememberedFocus(focusKey)
			.clickable(interactionSource = source, indication = null, onClick = onClick)
			.padding(horizontal = 12.dp),
		verticalArrangement = Arrangement.Center,
	) {
		KText(program.title, style = KhyloType.Label.copy(fontWeight = FontWeight.SemiBold), color = if (focused) KhyloColors.OnFocus else KhyloColors.Text, maxLines = 1)
		if (width > 110.dp) {
			KText(
				program.detail ?: "${clock.format(program.start)} – ${clock.format(program.end)}",
				style = KhyloType.Caption,
				color = if (focused) Color(0xFF444444) else KhyloColors.TextMuted,
				maxLines = 1,
			)
		}
	}
}

// ---------------------------------------------------------------------------------------------
// The "On now" row: every channel, and what's on it right now
// ---------------------------------------------------------------------------------------------

/**
 * One card per channel, in the guide's order, between the preview and the guide. OK on a card joins
 * that channel where it is (the same as OK on its place in the guide); pointing at one puts its show
 * in the preview, and the guide below follows to that channel.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OnNowRow(
	channels: List<LiveChannel>,
	now: Instant,
	repository: KhyloRepository,
	logoUrl: (String) -> String,
	tuning: String?,
	state: LazyListState,
	requesters: MutableMap<String, FocusRequester>,
	onFocus: (LiveChannel, LiveChannelProgram?, Int) -> Unit,
	onBlur: (Int) -> Unit,
	onTune: (LiveChannel) -> Unit,
	onDown: (LiveChannel, Int) -> Unit,
) {
	Column(Modifier.fillMaxWidth()) {
		Row(Modifier.padding(start = KhyloSpacing.Gutter), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			KText("On now", style = KhyloType.Heading)
			KText("Press OK to join it where it is", style = KhyloType.Caption, modifier = Modifier.padding(bottom = 3.dp))
		}
		// The row scrolls itself: keeps the focused card whole, with a slice of the next (or the last) one showing
		val density = LocalDensity.current
		val peek = remember(density) { PeekSpec(with(density) { CARD_PEEK.toPx() }) }
		CompositionLocalProvider(LocalBringIntoViewSpec provides peek) {
			LazyRow(
				state = state,
				modifier = Modifier.focusRestorer().focusGroup(),
				// Room above and below for the grow and the ring, so a focused card is never clipped
				contentPadding = PaddingValues(start = KhyloSpacing.Gutter, end = KhyloSpacing.Gutter, top = 10.dp, bottom = 6.dp),
				horizontalArrangement = Arrangement.spacedBy(CARD_GAP),
			) {
				itemsIndexed(channels, key = { _, channel -> channel.id }) { index, channel ->
					val program = channel.programs.airingAt(now)
					OnNowCard(
						channel = channel,
						isFirst = index == 0,
						isLast = index == channels.lastIndex,
						program = program,
						now = now,
						repository = repository,
						logoUrl = logoUrl(channel.id),
						busy = tuning == channel.id,
						requester = requesters.getOrPut(channel.id) { FocusRequester() },
						onFocus = { onFocus(channel, program, index) },
						onBlur = { onBlur(index) },
						onClick = { onTune(channel) },
						onDown = { onDown(channel, index) },
					)
				}
			}
		}
	}
}

/** Scrolls the row so the focused card sits whole between two margins, leaving a slice of its neighbours showing. */
@OptIn(ExperimentalFoundationApi::class)
private class PeekSpec(private val marginPx: Float) : BringIntoViewSpec {
	override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
		val farEdge = containerSize - marginPx
		return when {
			offset < marginPx -> offset - marginPx
			offset + size > farEdge -> offset + size - farEdge
			else -> 0f
		}
	}
}

/** What the server has already said it doesn't have (asked for once, not every time a card comes back), and what has already been shown. */
private object MissingPictures {
	val urls: MutableSet<String> = ConcurrentHashMap.newKeySet()
	val shown: MutableSet<String> = ConcurrentHashMap.newKeySet()
}

private fun Throwable.isNotFound() = (this as? coil3.network.HttpException)?.response?.code == 404

/**
 * Landscape pictures to try for a programme, best first. A programme comes with no picture tags, so each is
 * asked for by id and a 404 means try the next: the show's (or the film's own) cover, then its backdrop, then,
 * for an episode only, the episode's own still. Never a poster: those are tall and don't belong in a 16:9 card.
 */
private fun pictureCandidates(program: LiveChannelProgram, repository: KhyloRepository): List<String> {
	val artId = runCatching { (program.seriesId ?: program.itemId).toItemId() }.getOrNull() ?: return emptyList()
	return buildList {
		add(repository.imageUrlFor(artId, null, 480, ImageType.THUMB))
		add(repository.imageUrlFor(artId, null, 480, ImageType.BACKDROP))
		if (program.seriesId != null) runCatching { program.itemId.toItemId() }.getOrNull()?.let { add(repository.imageUrlFor(it, null, 480, ImageType.PRIMARY)) }
	}
}

private fun minutesLeft(program: LiveChannelProgram, now: Instant): Int = Math.round(Duration.between(now, program.end).seconds / 60.0).toInt().coerceAtLeast(1)

private fun progressThrough(program: LiveChannelProgram, now: Instant): Float {
	val total = Duration.between(program.start, program.end).toMillis().coerceAtLeast(1)
	return (Duration.between(program.start, now).toMillis().toFloat() / total).coerceIn(0f, 1f)
}

/** A channel's first letters for its logo tile: the first word's and the last word's. */
private fun initials(name: String): String {
	val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
	return when {
		words.isEmpty() -> ""
		words.size == 1 -> words.first().take(2).uppercase()
		else -> "${words.first().first()}${words.last().first()}".uppercase()
	}
}

@Composable
private fun OnNowCard(
	channel: LiveChannel,
	isFirst: Boolean,
	isLast: Boolean,
	program: LiveChannelProgram?,
	now: Instant,
	repository: KhyloRepository,
	logoUrl: String,
	busy: Boolean,
	requester: FocusRequester,
	onFocus: () -> Unit,
	onBlur: () -> Unit,
	onClick: () -> Unit,
	onDown: () -> Unit,
) {
	val (source, focused) = rememberFocusState()
	// Pointing at the card puts its show in the preview; it follows if the show changes while it's pointed at
	LaunchedEffect(focused, program?.itemId) { if (focused) onFocus() else onBlur() }
	val grow by animateFloatAsState(if (focused) CARD_GROW else 1f, label = "nowCardGrow")
	val shape = RoundedCornerShape(8.dp)

	// Pictures: the first the server has, asked for only while this card is on (or next to) the screen
	val candidates = remember(program?.itemId, program?.seriesId) { program?.let { pictureCandidates(it, repository) }.orEmpty() }
	var unavailable by remember(candidates) { mutableStateOf(emptySet<String>()) }
	val picture = candidates.firstOrNull { it !in MissingPictures.urls && it !in unavailable }
	// Held back for a moment: holding Right sweeps past many cards, and they shouldn't all ask the server for a picture
	var settled by remember { mutableStateOf(false) }
	LaunchedEffect(Unit) {
		delay(200)
		settled = true
	}
	val load = settled || (picture != null && picture in MissingPictures.shown)

	Column(Modifier.width(CARD_WIDTH)) {
		Box(
			Modifier
				.fillMaxWidth()
				.aspectRatio(16f / 9f)
				.scale(grow)
				.shadow(if (focused) 24.dp else 6.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
				.clip(shape)
				.background(KhyloColors.SurfaceRaised)
				// A faint edge keeps dark artwork from melting into the page; focus makes it a white ring
				.border(if (focused) 3.dp else 1.dp, if (focused) KhyloColors.Focus else Color(0x1AFFFFFF), shape)
				.onPreviewKeyEvent { event ->
					when {
						event.type != KeyEventType.KeyDown -> false
						event.key == Key.DirectionDown -> {
							onDown()
							true
						}
						// The ends of the row stay put: with a few channels, Left or Right would otherwise jump into the guide
						event.key == Key.DirectionRight -> isLast
						event.key == Key.DirectionLeft -> isFirst
						else -> false
					}
				}
				.focusRequester(requester)
				.rememberedFocus("now|${channel.id}")
				.clickable(interactionSource = source, indication = null, onClick = onClick),
		) {
			if (picture != null) {
				// Shown whole, never cropped to fill
				if (load) KImage(
					picture,
					Modifier.fillMaxSize(),
					ContentScale.Fit,
					onLoaded = { MissingPictures.shown += picture },
					onError = { why ->
						if (why.isNotFound()) MissingPictures.urls += picture
						unavailable = unavailable + picture
					},
				)
			} else {
				// No picture for it: the name, on the plain tile
				KText(
					program?.title ?: "Nothing scheduled",
					style = KhyloType.Label.copy(fontWeight = FontWeight.SemiBold),
					color = KhyloColors.TextSecondary,
					modifier = Modifier.align(Alignment.Center).padding(horizontal = 18.dp),
					maxLines = 3,
					textAlign = androidx.compose.ui.text.style.TextAlign.Center,
				)
			}
			// A soft shade along the bottom so the bar reads over any picture
			if (program != null) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(40.dp).background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color(0x9E000000))))
			ChannelLogoTile(logoUrl, channel.name, load, Modifier.align(Alignment.TopStart).padding(8.dp))
			// On focus, a soft light catches the top of the card, like glass
			if (focused) Box(Modifier.matchParentSize().background(Brush.linearGradient(0f to Color(0x30FFFFFF), 0.4f to Color(0x08FFFFFF), 0.6f to Color.Transparent)))
			if (program != null) {
				Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x4DFFFFFF))) {
					Box(Modifier.fillMaxWidth(progressThrough(program, now)).height(3.dp).background(KhyloColors.Accent))
				}
			}
		}
		Spacer(Modifier.height(8.dp))
		KText(program?.title ?: "Nothing scheduled", style = KhyloType.Label.copy(fontWeight = FontWeight.Bold), color = KhyloColors.Text, maxLines = 1)
		val line = buildString {
			if (channel.number > 0) append(channel.number).append("  ")
			append(channel.name)
			if (busy) append("  ·  Tuning…") else if (program != null) append("  ·  ${minutesLeft(program, now)} min left")
		}
		KText(line, style = KhyloType.Caption, color = KhyloColors.TextMuted, maxLines = 1)
	}
}

/** A channel's logo on a light tile (many logos are dark and would vanish on the page); its first letters if it has none. */
@Composable
private fun ChannelLogoTile(url: String, name: String, load: Boolean, modifier: Modifier = Modifier) {
	var loaded by remember(url) { mutableStateOf(false) }
	val shape = RoundedCornerShape(6.dp)
	Box(
		modifier
			.size(width = 54.dp, height = 32.dp)
			.clip(shape)
			.background(Color(0xFFECEEF1))
			.border(1.dp, Color(0x1F000000), shape),
		contentAlignment = Alignment.Center,
	) {
		if (!loaded) KText(initials(name), style = KhyloType.Caption.copy(fontWeight = FontWeight.Bold), color = Color(0xFF3A3D45), maxLines = 1)
		if (load && url !in MissingPictures.urls) {
			KImage(
				url,
				Modifier.fillMaxSize().padding(horizontal = 5.dp, vertical = 4.dp),
				ContentScale.Fit,
				onLoaded = { loaded = true },
				onError = { why -> if (why.isNotFound()) MissingPictures.urls += url },
			)
		}
	}
}
