/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.danmaku

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.him188.ani.app.data.models.preference.VideoScaffoldConfig
import me.him188.ani.app.ui.foundation.effects.ComposeKey
import me.him188.ani.app.ui.foundation.effects.onKey
import me.him188.ani.app.ui.foundation.text.ProvideContentColor
import me.him188.ani.app.ui.lang.Lang
import me.him188.ani.app.ui.lang.episode_send_danmaku
import me.him188.ani.app.videoplayer.ui.PlayerControllerState
import me.him188.ani.app.videoplayer.ui.progress.PlayerControllerDefaults
import me.him188.ani.app.videoplayer.ui.rememberAlwaysOnRequester
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.MAX_DANMAKU_CODE_POINTS
import me.him188.ani.danmaku.api.canSendDanmaku
import me.him188.ani.danmaku.api.danmakuCodePointCount
import org.jetbrains.compose.resources.stringResource
import org.openani.mediamp.MediampPlayer


@Composable
fun PlayerDanmakuEditor(
    danmakuEditorState: DanmakuEditorState,
    danmakuTextPlaceholder: String,
    playerState: MediampPlayer,
    videoScaffoldConfig: VideoScaffoldConfig,
    playerControllerState: PlayerControllerState,
    modifier: Modifier = Modifier,
    onEscape: (() -> Unit)? = null,
) {
    val sending by danmakuEditorState.isSending.collectAsStateWithLifecycle()
    PlayerDanmakuEditor(
        text = danmakuEditorState.text,
        onTextChange = { danmakuEditorState.text = it },
        isSending = { sending },
        onSend = {
            danmakuEditorState.post(it)
        },
        danmakuTextPlaceholder, playerState, videoScaffoldConfig, playerControllerState, modifier, onEscape,
        style = danmakuEditorState.style,
        onStyleChange = { danmakuEditorState.updateStyle(it) },
    )
}


@Composable
fun PlayerDanmakuEditor(
    text: String,
    onTextChange: (String) -> Unit,
    isSending: () -> Boolean,
    onSend: suspend (DanmakuContent) -> Unit,
    danmakuTextPlaceholder: String,
    playerState: MediampPlayer,
    videoScaffoldConfig: VideoScaffoldConfig,
    playerControllerState: PlayerControllerState,
    modifier: Modifier = Modifier,
    onEscape: (() -> Unit)? = null,
    style: DanmakuSendStyle = DanmakuSendStyle.Default,
    onStyleChange: (DanmakuSendStyle) -> Unit = {},
) {
    val danmakuEditorRequester = rememberAlwaysOnRequester(playerControllerState, "danmakuEditor")
    val stylePickerRequester = rememberAlwaysOnRequester(playerControllerState, "danmakuStylePicker")

    /**
     * 是否设置了暂停
     */
    var didSetPaused by rememberSaveable { mutableStateOf(false) }
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        val scope = rememberCoroutineScope()
        PlayerDanmakuEditor(
            text = text,
            onTextChange = onTextChange,
            isSending = isSending,
            placeholderText = danmakuTextPlaceholder,
            onSend = { text ->
                scope.launch {
                    onSend(
                        DanmakuContent(
                            playerState.currentPositionMillis.value,
                            text = text,
                            color = style.color,
                            location = style.location,
                        ),
                    )
                }
            },
            modifier = Modifier.onFocusChanged {
                if (it.isFocused) {
                    if (videoScaffoldConfig.pauseVideoOnEditDanmaku && playerState.state.value.playWhenReady) {
                        didSetPaused = true
                        playerState.pause()
                    }
                    danmakuEditorRequester.request()
                } else {
                    if (didSetPaused) {
                        didSetPaused = false
                        playerState.play()
                    }
                    danmakuEditorRequester.cancelRequest()
                }
            }.weight(1f),
            onEscape = onEscape,
            // 样式按钮放在输入框内部的最前面, 表示"这条弹幕的样式"
            leadingIcon = {
                DanmakuStylePicker(
                    style = style,
                    onStyleChange = onStyleChange,
                    onExpandedChanged = { expanded ->
                        // 弹层打开期间保持控制器显示
                        if (expanded) stylePickerRequester.request() else stylePickerRequester.cancelRequest()
                    },
                )
            },
        )
    }
}

@Composable
fun PlayerDanmakuEditor(
    text: String,
    onTextChange: (String) -> Unit,
    isSending: () -> Boolean,
    placeholderText: String,
    onSend: (text: String) -> Unit,
    modifier: Modifier = Modifier,
    onEscape: (() -> Unit)? = null,
    colors: TextFieldColors = PlayerControllerDefaults.inVideoDanmakuTextFieldColors(),
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val focusManager = LocalFocusManager.current
    val count = danmakuCodePointCount(text)
    val sendEnabled = canSendDanmaku(text) && !isSending()
    PlayerControllerDefaults.DanmakuTextField(
        text,
        onValueChange = onTextChange,
        modifier = modifier.onKey(ComposeKey.Escape) {
            if (onEscape == null) focusManager.clearFocus() else onEscape()
        },
        leadingIcon = leadingIcon,
        onSend = {
            if (!canSendDanmaku(text) || isSending()) return@DanmakuTextField
            onSend(text)
        },
        isSending = isSending,
        sendEnabled = sendEnabled,
        isError = count > MAX_DANMAKU_CODE_POINTS,
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (count >= 80) {
                    Text(
                        "$count/$MAX_DANMAKU_CODE_POINTS",
                        color = if (count > MAX_DANMAKU_CODE_POINTS) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.testTag("danmaku-length"),
                    )
                }
                if (isSending()) {
                    CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp))
                } else {
                    PlayerControllerDefaults.DanmakuSendButton(
                        onClick = { if (sendEnabled) onSend(text) },
                        enabled = sendEnabled,
                        modifier = Modifier.testTag("danmaku-send"),
                    )
                }
            }
        },
        placeholder = {
            Text(
                placeholderText,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
                style = style,
            )
        },
        colors = colors,
        style = style,
    )
}

@Composable
fun DummyDanmakuEditor(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = MaterialTheme.shapes.medium
    val sendDanmakuText = stringResource(Lang.episode_send_danmaku)
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.height(36.dp)
                .clip(shape)
                .clickable(onClick = onClick)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProvideContentColor(MaterialTheme.colorScheme.onSurfaceVariant) {
                    Text(
                        sendDanmakuText,
                        style = MaterialTheme.typography.labelLarge,
                    )

                    Icon(Icons.AutoMirrored.Rounded.Send, null)
                }
            }
        }
    }
}
