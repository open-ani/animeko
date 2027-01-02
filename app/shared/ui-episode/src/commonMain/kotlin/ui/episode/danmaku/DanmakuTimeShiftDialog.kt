/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.episode.danmaku

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import me.him188.ani.app.ui.foundation.dialogs.PlatformDialogProperties
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.settings_danmaku_cancel
import me.him188.ani.app.ui.lang.settings_danmaku_confirm
import me.him188.ani.app.ui.lang.subject_episode_danmaku_time_shift_current_offset
import me.him188.ani.app.ui.lang.subject_episode_danmaku_time_shift_description
import me.him188.ani.app.ui.lang.subject_episode_danmaku_time_shift_input_error
import me.him188.ani.app.ui.lang.subject_episode_danmaku_time_shift_input_label
import me.him188.ani.app.ui.lang.subject_episode_danmaku_time_shift_reset
import me.him188.ani.app.ui.lang.subject_episode_danmaku_time_shift_restore
import me.him188.ani.app.ui.lang.subject_episode_danmaku_time_shift_title
import org.jetbrains.compose.resources.stringResource

/**
 * 弹幕时间校准对话框。
 *
 * 草稿以毫秒 [Long] 为准，原文输入框保留用户可编辑的秒数文本。预览偏移只通过
 * [onPreviewShift] 临时作用于当前播放会话；取消、外部关闭或离开组合时以 `null` 回滚，
 * 只有确认时通过 [onConfirm] 提交。
 *
 * @param onPreviewShift 传入临时偏移毫秒数；传入 `null` 清除预览。
 * @param onPreviewingChange 拖动滑块期间为 `true`，用于让宿主淡出遮挡视频的控件。
 */
@Composable
fun DanmakuTimeShiftDialog(
    serviceName: String,
    currentShiftMillis: Long,
    onDismissRequest: () -> Unit,
    onConfirm: (Long) -> Unit,
    onPreviewShift: (Long?) -> Unit = {},
    onPreviewingChange: (Boolean) -> Unit = {},
) {
    val originalShiftMillis = rememberSaveable { currentShiftMillis }
    var draftMillis by rememberSaveable { mutableStateOf(originalShiftMillis) }
    var rawText by rememberSaveable { mutableStateOf(formatDanmakuShiftSeconds(originalShiftMillis)) }
    val parsedMillis = remember(rawText) { parseDanmakuShiftSeconds(rawText) }
    val isInputValid = parsedMillis != null
    val hasInputError = rawText.isNotEmpty() && !isInputValid
    val sliderValue = projectDanmakuShiftToSliderSeconds(draftMillis)
    val sliderRange = -DANMAKU_SHIFT_SLIDER_MAX_SECONDS.toFloat()..DANMAKU_SHIFT_SLIDER_MAX_SECONDS.toFloat()

    val closed = remember { mutableStateOf(false) }
    val batcher = remember { DanmakuShiftPreviewBatcher(originalShiftMillis) }
    val sliderInteractionSource = remember { MutableInteractionSource() }
    var isDragging by remember { mutableStateOf(false) }
    // 拖动时输入会被改写为合法秒数，错误提示随之消失会改变滑条位置；拖动期间冻结错误提示的显隐以保持布局不变。
    val latestHasInputError by rememberUpdatedState(hasInputError)
    var pressedInputError by remember { mutableStateOf(false) }
    var draggedInputError by remember { mutableStateOf(false) }
    val showInputError = if (isDragging) draggedInputError else hasInputError

    val latestOnPreviewShift by rememberUpdatedState(onPreviewShift)
    val latestOnPreviewingChange by rememberUpdatedState(onPreviewingChange)
    val latestOnDismissRequest by rememberUpdatedState(onDismissRequest)
    val latestOnConfirm by rememberUpdatedState(onConfirm)
    val latestDraftHolder = remember { mutableStateOf(originalShiftMillis) }

    fun dismissWithRollback() {
        if (closed.value) return
        closed.value = true
        latestOnPreviewShift(null)
        latestOnPreviewingChange(false)
        latestOnDismissRequest()
    }

    fun confirm() {
        val value = parseDanmakuShiftSeconds(rawText) ?: return
        if (closed.value) return
        closed.value = true
        latestOnPreviewingChange(false)
        latestOnConfirm(value)
    }

    fun updateDraft(newMillis: Long) {
        if (closed.value) return
        draftMillis = newMillis
        latestDraftHolder.value = newMillis
        rawText = formatDanmakuShiftSeconds(newMillis)
        batcher.onValueChange(newMillis, coalesce = isDragging)?.let(latestOnPreviewShift)
    }

    LaunchedEffect(sliderInteractionSource) {
        sliderInteractionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> pressedInputError = latestHasInputError
                is DragInteraction.Start -> {
                    draggedInputError = pressedInputError
                    isDragging = true
                }
                is DragInteraction.Stop, is DragInteraction.Cancel -> isDragging = false
            }
        }
    }

    // 拖动期间每约 150ms 发送一次最新值，松开时立即发送最终值。
    LaunchedEffect(isDragging, closed.value) {
        if (closed.value) return@LaunchedEffect
        latestOnPreviewingChange(isDragging)
        if (!isDragging) {
            batcher.flush(latestDraftHolder.value)?.let(latestOnPreviewShift)
            return@LaunchedEffect
        }
        while (true) {
            delay(DANMAKU_SHIFT_PREVIEW_INTERVAL_MILLIS)
            batcher.onTick()?.let(latestOnPreviewShift)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (!closed.value) {
                latestOnPreviewShift(null)
            }
            latestOnPreviewingChange(false)
        }
    }

    val confirmText = stringResource(Lang.settings_danmaku_confirm)
    val cancelText = stringResource(Lang.settings_danmaku_cancel)
    val titleText = stringResource(Lang.subject_episode_danmaku_time_shift_title, serviceName)
    val descriptionText = stringResource(Lang.subject_episode_danmaku_time_shift_description)
    val currentOffsetText = stringResource(
        Lang.subject_episode_danmaku_time_shift_current_offset,
        formatDanmakuShiftLabel(draftMillis),
    )
    val inputLabelText = stringResource(Lang.subject_episode_danmaku_time_shift_input_label)
    val inputErrorText = stringResource(Lang.subject_episode_danmaku_time_shift_input_error)
    val resetText = stringResource(Lang.subject_episode_danmaku_time_shift_reset)
    val restoreText = stringResource(Lang.subject_episode_danmaku_time_shift_restore)
    val inputSupportingText: (@Composable () -> Unit)? = if (showInputError) {
        { Text(inputErrorText) }
    } else {
        null
    }

    Dialog(
        onDismissRequest = ::dismissWithRollback,
        properties = PlatformDialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
            usePlatformInsets = false,
            scrimColor = Color.Transparent,
        ),
    ) {
        val panelAlpha by animateFloatAsState(
            targetValue = if (isDragging) 0f else 1f,
            animationSpec = tween(150),
            label = "danmakuShiftPanelAlpha",
        )
        val scrimAlpha by animateFloatAsState(
            targetValue = if (isDragging) 0f else 1f,
            animationSpec = tween(150),
            label = "danmakuShiftScrimAlpha",
        )

        Box(Modifier.fillMaxSize().imePadding()) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = ::dismissWithRollback,
                    ),
            ) {
                drawRect(color = Color.Black, alpha = 0.32f * scrimAlpha)
            }

            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
                    .widthIn(min = 280.dp, max = 560.dp)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent()
                            }
                        }
                    }
                    .testTag("danmaku-time-shift-dialog"),
                shape = AlertDialogDefaults.shape,
                color = AlertDialogDefaults.containerColor.copy(alpha = panelAlpha),
                contentColor = AlertDialogDefaults.textContentColor,
                tonalElevation = AlertDialogDefaults.TonalElevation,
            ) {
                val contentAlpha = panelAlpha
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        titleText,
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.graphicsLayer { alpha = contentAlpha },
                    )
                    Text(
                        descriptionText,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.graphicsLayer { alpha = contentAlpha },
                    )
                    Text(
                        currentOffsetText,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isDragging) Color.White else AlertDialogDefaults.textContentColor,
                        modifier = Modifier
                            .testTag("danmaku-shift-current")
                            .background(
                                if (isDragging) Color.Black.copy(alpha = 0.75f) else Color.Transparent,
                                MaterialTheme.shapes.small,
                            )
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )

                    OutlinedTextField(
                        value = rawText,
                        onValueChange = { text ->
                            rawText = text
                            val parsed = parseDanmakuShiftSeconds(text) ?: return@OutlinedTextField
                            draftMillis = parsed
                            latestDraftHolder.value = parsed
                            if (!closed.value) {
                                batcher.onValueChange(parsed, coalesce = isDragging)?.let(latestOnPreviewShift)
                            }
                        },
                        label = { Text(inputLabelText) },
                        isError = showInputError,
                        supportingText = inputSupportingText,
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer { alpha = contentAlpha }
                            .testTag("danmaku-shift-input"),
                    )

                    Slider(
                        value = sliderValue,
                        onValueChange = { value ->
                            val newMillis = sliderSecondsToDanmakuShiftMillis(value)
                            if (newMillis != draftMillis) {
                                draftMillis = newMillis
                                latestDraftHolder.value = newMillis
                                rawText = formatDanmakuShiftSeconds(newMillis)
                                if (!closed.value) {
                                    batcher.onValueChange(newMillis, coalesce = isDragging)?.let(latestOnPreviewShift)
                                }
                            }
                        },
                        valueRange = sliderRange,
                        interactionSource = sliderInteractionSource,
                        modifier = Modifier.fillMaxWidth().testTag("danmaku-shift-slider"),
                    )

                    FlowRow(
                        modifier = Modifier.graphicsLayer { alpha = contentAlpha },
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (delta in listOf(-1_000L, -500L, -100L, 100L, 500L, 1_000L)) {
                            TextButton(
                                onClick = { updateDraft(addDanmakuShiftMillis(draftMillis, delta)) },
                                modifier = when (delta) {
                                    -1_000L -> Modifier.testTag("danmaku-shift-decrease")
                                    1_000L -> Modifier.testTag("danmaku-shift-increase")
                                    else -> Modifier
                                },
                            ) { Text(formatDanmakuShiftLabel(delta)) }
                        }
                    }
                    FlowRow(
                        modifier = Modifier.graphicsLayer { alpha = contentAlpha },
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { updateDraft(0L) },
                            modifier = Modifier.testTag("danmaku-shift-reset"),
                        ) {
                            Text(resetText)
                        }
                        OutlinedButton(
                            onClick = { updateDraft(originalShiftMillis) },
                            modifier = Modifier.testTag("danmaku-shift-restore"),
                        ) {
                            Text(restoreText)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer { alpha = contentAlpha },
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = ::dismissWithRollback,
                            modifier = Modifier.testTag("danmaku-shift-cancel"),
                        ) {
                            Text(cancelText)
                        }
                        TextButton(
                            onClick = ::confirm,
                            enabled = isInputValid,
                            modifier = Modifier.testTag("danmaku-shift-confirm"),
                        ) {
                            Text(confirmText)
                        }
                    }
                }
            }
        }
    }
}
