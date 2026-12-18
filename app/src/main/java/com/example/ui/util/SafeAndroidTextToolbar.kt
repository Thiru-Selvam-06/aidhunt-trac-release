package com.example.ui.util

import android.graphics.Rect as AndroidRect
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import kotlin.math.roundToInt

/**
 * Drop-in [TextToolbar] wrapper around [ActionMode.TYPE_FLOATING] that prevents
 * re-entrant or duplicate [ActionMode.finish] calls.
 *
 * In Compose 1.7's default AndroidTextToolbar, clicking Copy/Cut/Paste invokes the
 * selection callback (which calls `textToolbar.hide()` -> `actionMode.finish()`),
 * and then `onActionItemClicked` calls `mode.finish()` a second time. That second
 * call triggers `DecorView`'s `Destroying unexpected ActionMode instance of TYPE_FLOATING;
 * ... Expected null` error log.
 */
internal class SafeAndroidTextToolbar(
    private val view: View,
    private val startFloatingActionMode: (ActionMode.Callback2) -> ActionMode? = { callback ->
        view.startActionMode(callback, ActionMode.TYPE_FLOATING)
    },
    private val isViewAttached: () -> Boolean = { view.isAttachedToWindow }
) : TextToolbar {

    private var actionMode: ActionMode? = null
    private var isFinishingActionMode: Boolean = false
    private var contentRect: Rect = Rect.Zero
    private var onCopyRequested: (() -> Unit)? = null
    private var onPasteRequested: (() -> Unit)? = null
    private var onCutRequested: (() -> Unit)? = null
    private var onSelectAllRequested: (() -> Unit)? = null
    private var lastMenuMask: Int = -1

    override var status: TextToolbarStatus = TextToolbarStatus.Hidden
        private set

    private val callback = object : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean {
            if (mode == null || menu == null) return false
            populateMenu(menu)
            return menu.size() > 0
        }

        override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean {
            if (mode == null || menu == null) return false
            val newMask = currentMenuMask()
            if (newMask == lastMenuMask) return false
            populateMenu(menu)
            return true
        }

        override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean {
            val action = when (item?.itemId) {
                MENU_ITEM_COPY -> onCopyRequested
                MENU_ITEM_PASTE -> onPasteRequested
                MENU_ITEM_CUT -> onCutRequested
                MENU_ITEM_SELECT_ALL -> onSelectAllRequested
                else -> return false
            }
            action?.invoke()
            // Only finish if the invoked action did not already hide/finish this ActionMode.
            finishActionModeSafely(mode)
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode?) {
            if (mode == null || actionMode === mode) {
                actionMode = null
            }
            isFinishingActionMode = false
            status = TextToolbarStatus.Hidden
            lastMenuMask = -1
            clearCallbacks()
        }

        override fun onGetContentRect(mode: ActionMode?, view: View?, outRect: AndroidRect?) {
            outRect?.set(
                contentRect.left.roundToInt(),
                contentRect.top.roundToInt(),
                contentRect.right.roundToInt(),
                contentRect.bottom.roundToInt()
            )
        }
    }

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?
    ) {
        this.contentRect = rect
        this.onCopyRequested = onCopyRequested
        this.onPasteRequested = onPasteRequested
        this.onCutRequested = onCutRequested
        this.onSelectAllRequested = onSelectAllRequested

        if (currentMenuMask() == 0) {
            hide()
            return
        }

        val currentMode = actionMode
        if (currentMode == null) {
            if (!isViewAttached()) {
                status = TextToolbarStatus.Hidden
                return
            }
            val started = startFloatingActionMode(callback)
            actionMode = started
            status = if (started != null) TextToolbarStatus.Shown else TextToolbarStatus.Hidden
        } else {
            status = TextToolbarStatus.Shown
            currentMode.invalidateContentRect()
            currentMode.invalidate()
        }
    }

    override fun hide() {
        status = TextToolbarStatus.Hidden
        finishActionModeSafely(actionMode)
    }

    private fun finishActionModeSafely(mode: ActionMode?) {
        if (mode == null || actionMode !== mode || isFinishingActionMode) return
        isFinishingActionMode = true
        actionMode = null
        try {
            mode.finish()
        } finally {
            isFinishingActionMode = false
        }
    }

    private fun currentMenuMask(): Int {
        var mask = 0
        if (onCopyRequested != null) mask = mask or 1
        if (onPasteRequested != null) mask = mask or 2
        if (onCutRequested != null) mask = mask or 4
        if (onSelectAllRequested != null) mask = mask or 8
        return mask
    }

    private fun populateMenu(menu: Menu) {
        menu.clear()
        onCopyRequested?.let {
            menu.add(0, MENU_ITEM_COPY, 0, android.R.string.copy)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        onPasteRequested?.let {
            menu.add(0, MENU_ITEM_PASTE, 1, android.R.string.paste)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        onCutRequested?.let {
            menu.add(0, MENU_ITEM_CUT, 2, android.R.string.cut)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        onSelectAllRequested?.let {
            menu.add(0, MENU_ITEM_SELECT_ALL, 3, android.R.string.selectAll)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        lastMenuMask = currentMenuMask()
    }

    private fun clearCallbacks() {
        onCopyRequested = null
        onPasteRequested = null
        onCutRequested = null
        onSelectAllRequested = null
    }

    private companion object {
        const val MENU_ITEM_COPY = 0
        const val MENU_ITEM_PASTE = 1
        const val MENU_ITEM_CUT = 2
        const val MENU_ITEM_SELECT_ALL = 3
    }
}

@Composable
internal fun ProvideSafeTextToolbar(content: @Composable () -> Unit) {
    val view = LocalView.current
    val safeToolbar = remember(view) { SafeAndroidTextToolbar(view) }
    DisposableEffect(safeToolbar) {
        onDispose { safeToolbar.hide() }
    }
    CompositionLocalProvider(LocalTextToolbar provides safeToolbar, content = content)
}
