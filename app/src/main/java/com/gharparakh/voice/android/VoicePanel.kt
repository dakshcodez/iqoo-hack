package com.gharparakh.voice.android

import androidx.annotation.StringRes
import android.speech.SpeechRecognizer
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gharparakh.R
import com.gharparakh.data.FindingType
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.SectionHeader
import com.gharparakh.ui.labelRes
import com.gharparakh.voice.NoIntentReason
import com.gharparakh.voice.ParseResult
import com.gharparakh.voice.ParserKind
import com.gharparakh.voice.SummaryDraft
import com.gharparakh.voice.VoiceIntent
import java.util.Locale

/** VoiceGuide UI (ARCHITECTURE.md 5.5): push-to-talk, transcript, intent card, LLM status, summary. */
@Composable
fun VoicePanel(vm: VoiceViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    var micGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micGranted = it }

    // SpeechRecognizer must live on the main thread and is released with the screen.
    val stt = remember { AndroidSpeechToText(context) }
    DisposableEffect(stt) {
        vm.setSttMode(stt.mode)
        onDispose { stt.release() }
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = PagePadding, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.currentRoom?.let {
            Text(stringResource(R.string.voice_current_room, it.name), style = MaterialTheme.typography.titleMedium)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(state.languageTag == "en-IN", { vm.setLanguage("en-IN") }, { Text(stringResource(R.string.voice_lang_en)) })
            FilterChip(state.languageTag == "hi-IN", { vm.setLanguage("hi-IN") }, { Text(stringResource(R.string.voice_lang_hi)) })
        }

        when {
            stt.mode == AndroidSpeechToText.MODE_NONE -> Text(stringResource(R.string.voice_no_stt), color = MaterialTheme.colorScheme.error)
            !micGranted -> {
                Text(stringResource(R.string.voice_mic_permission))
                BigButton(stringResource(R.string.voice_grant), { launcher.launch(Manifest.permission.RECORD_AUDIO) })
            }
            else -> {
                PushToTalk(
                    listening = state.listening,
                    onPress = { stt.start(state.languageTag, vm::onSpeech) },
                    onRelease = { stt.stop() },
                )
                Text(stringResource(R.string.voice_stt_on_device), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (state.partial.isNotBlank()) Text(state.partial, style = MaterialTheme.typography.bodyLarge)
        state.sttError?.let { code ->
            Text(stringResource(R.string.voice_stt_error, stringResource(sttErrorRes(code))), color = MaterialTheme.colorScheme.error)
            if (code == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || code == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) {
                Text(stringResource(R.string.voice_stt_pack_hint), style = MaterialTheme.typography.bodySmall)
            }
        }
        state.sttLatencyMs?.let { Text(stringResource(R.string.voice_stt_latency, it), style = MaterialTheme.typography.bodySmall) }

        OutlinedTextField(
            value = state.transcript,
            onValueChange = vm::setTranscript,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(stringResource(R.string.voice_type_hint)) },
            textStyle = MaterialTheme.typography.bodyLarge,
        )
        BigButton(stringResource(R.string.voice_understand), { vm.parse() }, enabled = state.transcript.isNotBlank() && !state.parsing, primary = false)

        if (state.parsing) {
            val loading = (state.llm as? LlmStatus.Ready)?.loading == true
            Text(stringResource(if (loading) R.string.voice_llm_loading else R.string.voice_parsing))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        state.pending?.let { IntentCard(it, state, vm) }
        state.notice?.let { NoticeText(it) }

        HorizontalDivider()
        LlmSection(state, vm)
        HorizontalDivider()
        SummarySection(state, vm)
        Text(stringResource(R.string.voice_limits), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PushToTalk(listening: Boolean, onPress: () -> Unit, onRelease: () -> Unit) {
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    val bg = if (listening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val fg = if (listening) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary
    Box(
        Modifier
            .fillMaxWidth()
            .height(140.dp)
            .clip(MaterialTheme.shapes.large)
            .background(bg)
            .semantics { role = Role.Button }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    press()
                    tryAwaitRelease()
                    release()
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.Mic, contentDescription = null, tint = fg, modifier = Modifier.size(48.dp))
            Text(
                stringResource(if (listening) R.string.voice_listening else R.string.voice_hold_to_talk),
                color = fg, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IntentCard(result: ParseResult, state: VoiceUiState, vm: VoiceViewModel) {
    var editing by remember(result) { mutableStateOf(false) }
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val intent = result.intent
            if (intent == null) {
                Text(noIntentText(result, state), style = MaterialTheme.typography.titleMedium)
            } else {
                IntentSummary(intent, state)
                if (result.alsoHeard.isNotEmpty()) {
                    Text(
                        stringResource(R.string.voice_also_heard, result.alsoHeard.map { stringResource(it.labelRes()) }.joinToString(", ")),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (editing && intent is VoiceIntent.AddFinding) FindingEditor(intent, state, vm)
            }
            ParserLine(result, state)
            if (intent != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigButton(stringResource(R.string.voice_confirm), vm::confirmPending, Modifier.weight(1f))
                    if (intent is VoiceIntent.AddFinding) {
                        BigButton(stringResource(R.string.voice_edit), { editing = !editing }, Modifier.weight(1f), primary = false)
                    }
                }
            }
            BigButton(stringResource(R.string.voice_cancel), vm::cancelPending, primary = false)
        }
    }
}

@Composable
private fun IntentSummary(intent: VoiceIntent, state: VoiceUiState) {
    val title = MaterialTheme.typography.titleLarge
    when (intent) {
        is VoiceIntent.AddFinding -> {
            Text(stringResource(R.string.voice_intent_add, stringResource(intent.type.labelRes())), style = title)
            val roomName = state.rooms.firstOrNull { it.code.equals(intent.roomCode, true) }?.name ?: state.currentRoom?.name.orEmpty()
            Text(stringResource(R.string.voice_intent_room, roomName))
            intent.surface?.let { Text(stringResource(R.string.voice_intent_surface, it)) }
            Text(stringResource(R.string.voice_intent_note, intent.note), style = MaterialTheme.typography.bodyMedium)
        }
        is VoiceIntent.SetRoom -> {
            val name = state.rooms.firstOrNull { it.code.equals(intent.roomCode, true) }?.name ?: intent.roomCode
            Text(stringResource(R.string.voice_intent_set_room, name), style = title)
        }
        VoiceIntent.StartTapMode -> Text(stringResource(R.string.voice_intent_tap), style = title)
        VoiceIntent.CapturePhoto -> Text(stringResource(R.string.voice_intent_photo), style = title)
        VoiceIntent.FinishInspection -> Text(stringResource(R.string.voice_intent_finish), style = title)
        VoiceIntent.ReadSummary -> Text(stringResource(R.string.voice_intent_summary), style = title)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FindingEditor(intent: VoiceIntent.AddFinding, state: VoiceUiState, vm: VoiceViewModel) {
    Text(stringResource(R.string.voice_edit_type), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FindingType.entries.forEach { t ->
            FilterChip(intent.type == t, { vm.editPending(intent.copy(type = t)) }, { Text(stringResource(t.labelRes())) })
        }
    }
    Text(stringResource(R.string.voice_edit_room), style = MaterialTheme.typography.labelLarge)
    val selected = intent.roomCode ?: state.currentRoom?.code
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        state.rooms.forEach { r ->
            FilterChip(r.code == selected, { vm.editPending(intent.copy(roomCode = r.code)) }, { Text(r.name) })
        }
    }
    OutlinedTextField(
        value = intent.note,
        onValueChange = { vm.editPending(intent.copy(note = it)) },
        label = { Text(stringResource(R.string.voice_edit_note)) },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ParserLine(result: ParseResult, state: VoiceUiState) {
    val ms = String.format(Locale.ROOT, if (result.latencyMs < 10) "%.1f" else "%.0f", result.latencyMs)
    val text = when (result.parser) {
        ParserKind.KEYWORD -> stringResource(R.string.voice_parser_keyword, ms)
        ParserKind.LLM -> stringResource(R.string.voice_parser_llm, state.llmLabel.orEmpty(), ms)
    }
    Text(text, style = MaterialTheme.typography.labelMedium)
    result.llmFailure?.let { Text(stringResource(R.string.voice_llm_fell_back, it), style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun noIntentText(result: ParseResult, state: VoiceUiState): String = when (result.reason) {
    NoIntentReason.EMPTY -> stringResource(R.string.voice_none_empty)
    NoIntentReason.NEGATED -> stringResource(R.string.voice_none_negated)
    NoIntentReason.AMBIGUOUS_ROOM -> stringResource(
        R.string.voice_none_ambiguous,
        result.roomCandidates.joinToString(" / ") { c -> state.rooms.firstOrNull { it.code == c }?.name ?: c },
    )
    NoIntentReason.UNKNOWN_ROOM -> stringResource(R.string.voice_none_unknown_room)
    NoIntentReason.UNDO -> stringResource(R.string.voice_none_undo)
    NoIntentReason.NOT_UNDERSTOOD, null -> stringResource(R.string.voice_none_not_understood)
}

@Composable
private fun NoticeText(n: VoiceNotice) {
    val error = MaterialTheme.colorScheme.error
    when (n) {
        is VoiceNotice.Saved -> Text(stringResource(R.string.voice_saved, stringResource(n.type.labelRes()), n.roomName), style = MaterialTheme.typography.titleMedium)
        VoiceNotice.Signed -> Text(stringResource(R.string.voice_signed), color = error)
        VoiceNotice.SaveFailed -> Text(stringResource(R.string.voice_save_failed), color = error)
        VoiceNotice.NoRoom -> Text(stringResource(R.string.voice_no_room), color = error)
        is VoiceNotice.RoomChanged -> Text(stringResource(R.string.voice_room_changed, n.roomName), style = MaterialTheme.typography.titleMedium)
        VoiceNotice.GoTap -> Text(stringResource(R.string.voice_go_tap))
        VoiceNotice.GoPhoto -> Text(stringResource(R.string.voice_go_photo))
        VoiceNotice.GoFinish -> Text(stringResource(R.string.voice_go_finish))
    }
}

@Composable
private fun importProblemText(f: LlmStatus.ImportFailed): String = when (f.problem) {
    ImportProblem.NO_STORAGE -> stringResource(R.string.voice_llm_import_no_storage)
    ImportProblem.NO_SPACE -> stringResource(R.string.voice_llm_import_no_space)
    ImportProblem.WRONG_FILE -> stringResource(R.string.voice_llm_import_wrong_file)
    ImportProblem.COPY -> stringResource(R.string.voice_llm_import_copy_failed, f.detail ?: "?")
}

@Composable
private fun LlmSection(state: VoiceUiState, vm: VoiceViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text(stringResource(R.string.voice_llm_switch), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Switch(checked = state.useLlm, onCheckedChange = vm::setUseLlm, enabled = state.llm is LlmStatus.Ready)
    }
    val small = MaterialTheme.typography.bodySmall
    val pickPack = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importPack) }
    when (val l = state.llm) {
        LlmStatus.Checking -> Text(stringResource(R.string.voice_llm_checking), style = small)
        is LlmStatus.Missing -> Text(stringResource(R.string.voice_llm_missing, l.path), style = small)
        is LlmStatus.HashMismatch -> Text(stringResource(R.string.voice_llm_mismatch), style = small, color = MaterialTheme.colorScheme.error)
        is LlmStatus.Failed -> Text(stringResource(R.string.voice_llm_failed, l.message), style = small, color = MaterialTheme.colorScheme.error)
        is LlmStatus.Importing -> Text(stringResource(R.string.voice_llm_importing, l.percent), style = small)
        is LlmStatus.ImportFailed -> Text(importProblemText(l), style = small, color = MaterialTheme.colorScheme.error)
        is LlmStatus.Ready -> {
            val loaded = l.loadMs?.let { " · " + stringResource(R.string.voice_llm_loaded, it) }.orEmpty()
            Text(stringResource(R.string.voice_llm_ready, state.llmLabel.orEmpty()) + loaded, style = small)
        }
    }
    val l = state.llm
    if (l is LlmStatus.Missing || l is LlmStatus.HashMismatch || l is LlmStatus.Failed || l is LlmStatus.ImportFailed) {
        Text(stringResource(R.string.voice_llm_import_hint, VoiceLlmModel.FILE_NAME), style = small)
        BigButton(stringResource(R.string.voice_llm_import), { pickPack.launch(arrayOf("*/*")) }, primary = false)
    }
}

@Composable
private fun SummarySection(state: VoiceUiState, vm: VoiceViewModel) {
    SectionHeader(stringResource(R.string.voice_summary_heading))
    Text(stringResource(R.string.voice_summary_hint), style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(state.summaryLanguage == "en", { vm.setSummaryLanguage("en") }, { Text(stringResource(R.string.voice_lang_en)) })
        FilterChip(state.summaryLanguage == "hi", { vm.setSummaryLanguage("hi") }, { Text(stringResource(R.string.voice_lang_hi)) })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BigButton(stringResource(R.string.voice_summary_template), { vm.draftSummary(withLlm = false) }, Modifier.weight(1f), primary = false, enabled = !state.summaryBusy)
        BigButton(
            stringResource(R.string.voice_summary_llm), { vm.draftSummary(withLlm = true) }, Modifier.weight(1f), primary = false,
            enabled = !state.summaryBusy && state.llm is LlmStatus.Ready,
        )
    }
    if (state.summaryBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
    state.summaryLlmFailure?.let { Text(stringResource(R.string.voice_summary_llm_failed, it), style = MaterialTheme.typography.bodySmall) }
    val draft = state.summary ?: return
    Text(
        if (draft.draftedBy == SummaryDraft.BY_LLM) {
            stringResource(R.string.voice_summary_by_llm, String.format(Locale.ROOT, "%.0f", state.summaryLatencyMs ?: 0.0))
        } else {
            stringResource(R.string.voice_summary_by_template)
        },
        style = MaterialTheme.typography.labelMedium,
    )
    OutlinedTextField(value = draft.text, onValueChange = vm::editSummary, modifier = Modifier.fillMaxWidth(), minLines = 6)
    if (draft.confirmedByUser) {
        Text(stringResource(R.string.voice_summary_confirmed), style = MaterialTheme.typography.bodyMedium)
    } else {
        BigButton(stringResource(R.string.voice_summary_confirm), vm::confirmSummary)
    }
}

/** The recogniser's error, in the app's language. */
@StringRes
private fun sttErrorRes(code: Int): Int = when (code) {
    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> R.string.voice_err_network
    SpeechRecognizer.ERROR_AUDIO -> R.string.voice_err_audio
    SpeechRecognizer.ERROR_NO_MATCH -> R.string.voice_err_no_match
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> R.string.voice_err_no_speech
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> R.string.voice_err_permission
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> R.string.voice_err_busy
    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> R.string.voice_err_language
    else -> R.string.voice_err_other
}
