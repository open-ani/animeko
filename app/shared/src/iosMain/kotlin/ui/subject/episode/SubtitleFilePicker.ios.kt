/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.ui.subject.episode

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.uikit.LocalUIViewController
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIViewController
import platform.UniformTypeIdentifiers.UTTypeItem
import platform.darwin.NSObject

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun rememberSubtitleFilePicker(
    extensions: List<String>,
    onPicked: (file: PlatformFile, release: () -> Unit) -> Unit,
): () -> Unit {
    val presenter = LocalUIViewController.current
    val currentOnPicked = rememberUpdatedState(onPicked)
    val launcher = remember(presenter) {
        SubtitleFilePicker(presenter) { url ->
            currentOnPicked.value(PlatformFile(url)) {
                NSFileManager.defaultManager.removeItemAtURL(url, error = null)
            }
        }
    }
    DisposableEffect(launcher) {
        onDispose { launcher.cancel() }
    }
    return launcher::launch
}

@OptIn(ExperimentalForeignApi::class)
private class SubtitleFilePicker(
    private val presenter: UIViewController,
    private val onPicked: (NSURL) -> Unit,
) : NSObject(), UIDocumentPickerDelegateProtocol {
    private var picker: UIDocumentPickerViewController? = null

    fun launch() {
        if (picker != null) return
        var host = presenter
        while (true) {
            host = host.presentedViewController ?: break
        }
        // ASS and SSA can be reported as generic files. Import a temporary copy for parsing.
        val documentPicker = UIDocumentPickerViewController(
            forOpeningContentTypes = listOf(UTTypeItem),
            asCopy = true,
        )
        documentPicker.delegate = this
        picker = documentPicker
        host.presentViewController(documentPicker, animated = true, completion = null)
    }

    override fun documentPicker(
        controller: UIDocumentPickerViewController,
        didPickDocumentsAtURLs: List<*>,
    ) {
        if (controller != picker) return
        picker = null
        (didPickDocumentsAtURLs.firstOrNull() as? NSURL)?.let(onPicked)
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        if (controller == picker) picker = null
    }

    fun cancel() {
        val documentPicker = picker ?: return
        picker = null
        documentPicker.delegate = null
        documentPicker.dismissViewControllerAnimated(false, completion = null)
    }
}
