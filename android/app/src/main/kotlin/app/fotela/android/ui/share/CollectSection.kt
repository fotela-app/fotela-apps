package app.fotela.android.ui.share

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fotela.android.R
import app.fotela.android.app
import app.fotela.android.data.Library
import app.fotela.android.ui.Confirm
import app.fotela.android.ui.Heading
import app.fotela.android.ui.Icons
import app.fotela.android.ui.SwitchRow
import app.fotela.android.ui.colours
import app.fotela.android.ui.failureText
import app.fotela.android.ui.family.EndRow
import app.fotela.android.ui.family.EndSaver
import app.fotela.android.ui.family.LinkButtons
import app.fotela.android.ui.family.LinkCode
import app.fotela.android.ui.family.LinkEnds
import app.fotela.android.ui.family.endDayText
import app.fotela.android.ui.rememberAsking
import app.fotela.library.Ends
import app.fotela.server.ServerException
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import java.io.IOException
import java.time.Instant
import uniffi.fotela_app_core.CollectAnswer
import uniffi.fotela_app_core.CollectChange
import uniffi.fotela_app_core.CollectLink
import uniffi.fotela_app_core.EndChoice
import uniffi.fotela_app_core.LinkState
import uniffi.fotela_app_core.collectAddress
import uniffi.fotela_app_core.linkState

/**
 * The link by which guests add photos to an album, in the sheet about sharing it: it draws its own
 * content and leaves the scrolling to the sheet. Writers only; nothing at all for anybody else.
 */
@Composable
fun CollectSection(
    library: Library,
    albumId: String,
    onWaiting: () -> Unit,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
) {
    if (!library.canWrite) return
    val key = "collect/${library.slug}/$albumId"
    val model = viewModel(key = key) { CollectModel() }
    val asking = rememberAsking(key)
    val context = LocalContext.current
    LaunchedEffect(library.client, library.round, albumId) { model.load(library.client, albumId) }
    if (model.hidden) return

    val answer = model.answer
    val now = remember { Instant.now() }
    val state = remember(answer?.link, now) { linkState(answer?.link, now.epochSecond) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    var large by rememberSaveable { mutableStateOf(false) }
    var newEnd by rememberSaveable(stateSaver = EndSaver) { mutableStateOf<EndChoice>(EndChoice.Days30) }
    var newReview by rememberSaveable { mutableStateOf(true) }
    val free = asking.working == null
    val address = remember(answer) { answer?.let { collectAddress(library.client.server.base.toString(), it) } }

    fun send(change: () -> CollectChange) = asking.ask("change") { model.change(library.client, albumId, change()) }
    fun settle(letIn: Boolean) = asking.ask("waiting") {
        model.settle(library.client, albumId, letIn) { work ->
            // Letting in changes the library's counts, so every screen reads them again, also after a refusal.
            library.toTheEnd {
                try {
                    work()
                } finally {
                    context.app.libraries.refresh()
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val problem = asking.problem ?: model.problem
        when {
            !model.loaded && problem == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(32.dp))
            }
            !model.loaded -> Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(failureText(problem!!), color = colours.danger, style = MaterialTheme.typography.bodyMedium)
                FilledTonalButton({ asking.ask("read") { model.load(library.client, albumId) } }, enabled = free) { Text(stringResource(R.string.try_again)) }
            }
            answer == null || state == LinkState.NO_LINK -> {
                Heading(stringResource(R.string.collect_title))
                if (problem != null) Problem(problem)
                Group {
                    EndRow(stringResource(R.string.collect_ends), LinkEnds, newEnd, { newEnd = it })
                    Line()
                    SwitchRow(stringResource(R.string.collect_review), newReview, { newReview = it }, stringResource(R.string.collect_review_detail))
                }
                Note(stringResource(R.string.collect_anyone))
                Button(
                    {
                        asking.ask("make") {
                            model.make(library.client, albumId, Ends.time(newEnd, Instant.now()), newReview)
                        }
                    },
                    Modifier.padding(horizontal = 16.dp).fillMaxWidth().heightIn(min = 48.dp), enabled = free,
                ) { Text(stringResource(R.string.collect_make)) }
            }
            else -> {
                val link = answer.link
                if (problem != null) Problem(problem)
                Group {
                    SwitchRow(
                        stringResource(R.string.collect_title), link.on && state == LinkState.ON,
                        { on -> send { CollectChange.On(on) } },
                        stringResource(if (state == LinkState.ON) R.string.collect_is_on else R.string.collect_is_off),
                        enabled = free && state != LinkState.ENDED,
                    )
                    if (state == LinkState.ON) {
                        if (address != null) {
                            Line()
                            FlowRow(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                                Arrangement.spacedBy(14.dp),
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                LinkCode(address, 104.dp)
                                LinkButtons(address, onLarge = { large = true })
                            }
                        }
                        Line()
                        SwitchRow(
                            stringResource(R.string.collect_review), link.review, { on -> send { CollectChange.Review(on) } },
                            stringResource(R.string.collect_review_detail), enabled = free,
                        )
                        Line()
                        SwitchRow(
                            stringResource(R.string.collect_guests_see), link.guestsSee, { on -> send { CollectChange.GuestsSee(on) } },
                            stringResource(R.string.collect_guests_see_detail), enabled = free,
                        )
                    }
                    Line()
                    EndRow(
                        stringResource(R.string.collect_ends), LinkEnds, Ends.choice(link.ends),
                        { choice -> send { CollectChange.Ends(Ends.time(choice, Instant.now())) } }, enabled = free,
                    )
                }
                when (state) {
                    LinkState.OFF -> Note(offNote(link, now))
                    LinkState.ENDED -> Note(stringResource(R.string.collect_ended, link.ends?.let { endDayText(it) }.orEmpty()))
                    else -> Unit
                }
                model.waiting?.takeIf { it.ids.isNotEmpty() }?.let { waiting ->
                    WaitingCard(library, waiting, free, imageLoader, onAddAll = { settle(letIn = true) }, onLook = onWaiting, onLeave = { leaving = true })
                    if (leaving) {
                        Confirm(
                            title = pluralStringResource(R.plurals.collect_leave_out_question, waiting.ids.size, waiting.ids.size),
                            text = pluralStringResource(R.plurals.collect_leave_out_detail, waiting.ids.size),
                            yes = stringResource(R.string.collect_leave_out),
                            onYes = {
                                leaving = false
                                settle(letIn = false)
                            },
                            onNo = { leaving = false },
                            dangerous = true,
                        )
                    }
                }
                TextButton(
                    { removing = true }, Modifier.padding(horizontal = 8.dp).fillMaxWidth().heightIn(min = 48.dp), enabled = free,
                ) { Text(stringResource(R.string.collect_remove), color = colours.danger) }
            }
        }
    }
    if (removing) {
        Confirm(
            title = stringResource(R.string.collect_remove_question),
            text = stringResource(R.string.collect_remove_detail),
            yes = stringResource(R.string.collect_remove),
            onYes = {
                removing = false
                asking.ask("remove") { model.remove(library.client, albumId) }
            },
            onNo = { removing = false },
            dangerous = true,
        )
    }
    if (large && address != null) LargeCode(address) { large = false }
}

/** Why a change of the link was refused; what this screen and the waiting screen both say. */
@Composable
internal fun collectFailure(problem: IOException): String = when ((problem as? ServerException)?.status) {
    400 -> stringResource(R.string.change_not_accepted)
    403 -> stringResource(R.string.collect_no_longer)
    404 -> stringResource(R.string.collect_gone)
    else -> failureText(problem)
}

@Composable
private fun Problem(problem: IOException) =
    Text(collectFailure(problem), Modifier.padding(horizontal = 16.dp), color = colours.danger, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(horizontal = 16.dp), color = colours.muted, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun Group(content: @Composable () -> Unit) = Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(16.dp)).background(colours.field)) { content() }

@Composable
private fun Line() = HorizontalDivider(color = colours.line)

/** "Off since 2 hours ago", or only that it is off where the server's time cannot be read. */
@Composable
private fun offNote(link: CollectLink, now: Instant): String {
    val since = remember(link.changed, now) {
        runCatching { Instant.parse(link.changed) }.getOrNull()
            ?.let { DateUtils.getRelativeTimeSpanString(it.toEpochMilli(), now.toEpochMilli(), DateUtils.MINUTE_IN_MILLIS).toString() }
    }
    return if (since != null) stringResource(R.string.collect_off_since, since) else stringResource(R.string.collect_off)
}

/** [marked] with what stands between [OPEN] and [CLOSE] in bold. */
private fun bolded(marked: String): AnnotatedString {
    return buildAnnotatedString {
        var bold = false
        var from = 0
        for ((at, c) in marked.withIndex()) {
            if (c != OPEN && c != CLOSE) continue
            withStyle(SpanStyle(fontWeight = if (bold) FontWeight.SemiBold else null)) { append(marked.substring(from, at)) }
            bold = c == OPEN
            from = at + 1
        }
        append(marked.substring(from))
    }
}

private const val OPEN = '\uE000'
private const val CLOSE = '\uE001'

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WaitingCard(
    library: Library,
    waiting: Waiting,
    enabled: Boolean,
    imageLoader: ImageLoader,
    onAddAll: () -> Unit,
    onLook: () -> Unit,
    onLeave: () -> Unit,
) = Column(
    Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colours.warn).padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    val count = waiting.summary.count.toInt()
    val photos = pluralStringResource(R.plurals.collect_photos, count, count)
    val who = waiting.summary.guests.joinToString(", ")
    val sentence = pluralStringResource(R.plurals.collect_waiting, count, "$OPEN$photos$CLOSE", "$OPEN$who$CLOSE")
    Text(bolded(sentence), color = colours.warnInk, style = MaterialTheme.typography.bodyLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (item in waiting.first) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(colours.tile)) {
                val picture = remember(item.id, item.version) { library.picture(item, 256u) }
                if (picture != null) AsyncImage(picture, contentDescription = null, imageLoader = imageLoader, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
    }
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        WaitingButton(stringResource(R.string.collect_add_all), enabled, onAddAll)
        WaitingButton(stringResource(R.string.collect_look), true, onLook)
        WaitingButton(stringResource(R.string.collect_leave_out), enabled, onLeave)
    }
}

@Composable
private fun WaitingButton(text: String, enabled: Boolean, onClick: () -> Unit) = Button(
    onClick, Modifier.heightIn(min = 48.dp), enabled = enabled,
    colors = ButtonDefaults.buttonColors(
        containerColor = colours.warnInk.copy(alpha = 0.12f), contentColor = colours.warnInk,
        disabledContainerColor = colours.warnInk.copy(alpha = 0.06f), disabledContentColor = colours.warnInk.copy(alpha = 0.5f),
    ),
) { Text(text, maxLines = 1) }

/** The code as large as the screen allows, with the address under it to be selected. */
@Composable
private fun LargeCode(address: String, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
    Surface(Modifier.fillMaxSize(), color = colours.surface) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                IconButton(onClose, Modifier.size(48.dp)) { Icon(Icons.Close, stringResource(R.string.close), tint = colours.ink) }
            }
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                LinkCode(address, minOf(maxWidth, 320.dp))
            }
            SelectionContainer(Modifier.padding(top = 18.dp)) {
                Text(
                    address, color = colours.muted, textAlign = TextAlign.Center,
                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
