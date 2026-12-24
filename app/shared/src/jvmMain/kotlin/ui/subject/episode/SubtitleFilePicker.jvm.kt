/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode

import androidx.compose.runtime.Composable
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher

@Composable
internal actual fun rememberSubtitleFilePicker(
    extensions: List<String>,
    onPicked: (file: PlatformFile, release: () -> Unit) -> Unit,
): () -> Unit {
    val picker = rememberFilePickerLauncher(type = FileKitType.File(extensions)) { file ->
        if (file != null) onPicked(file) {}
    }
    return { picker.launch() }
}
