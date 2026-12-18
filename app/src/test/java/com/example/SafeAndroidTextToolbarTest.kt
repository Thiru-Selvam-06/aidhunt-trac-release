package com.example

import android.content.Context
import android.view.ActionMode
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.widget.PopupMenu
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.test.core.app.ApplicationProvider
import com.example.ui.util.SafeAndroidTextToolbar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SafeAndroidTextToolbarTest {

    private class FakeActionMode(
        private val callback: ActionMode.Callback2,
        private val menu: Menu
    ) : ActionMode() {
        var finishCalls = 0
        var invalidateCalls = 0
        var invalidateRectCalls = 0

        override fun setTitle(title: CharSequence?) {}
        override fun setTitle(resId: Int) {}
        override fun setSubtitle(subtitle: CharSequence?) {}
        override fun setSubtitle(resId: Int) {}
        override fun setCustomView(view: View?) {}
        override fun invalidate() { invalidateCalls++ }
        override fun invalidateContentRect() { invalidateRectCalls++ }
        override fun finish() {
            finishCalls++
            callback.onDestroyActionMode(this)
        }
        override fun getMenu(): Menu = menu
        override fun getTitle(): CharSequence? = null
        override fun getSubtitle(): CharSequence? = null
        override fun getCustomView(): View? = null
        override fun getMenuInflater(): MenuInflater = throw UnsupportedOperationException()
    }

    @Test
    fun actionItemCallbackCallingHide_neverFinishesActionModeTwice() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = View(context)
        val menu = PopupMenu(context, view).menu
        var capturedCallback: ActionMode.Callback2? = null
        var fakeMode: FakeActionMode? = null

        val toolbar = SafeAndroidTextToolbar(
            view = view,
            startFloatingActionMode = { cb ->
                capturedCallback = cb
                FakeActionMode(cb, menu).also { mode ->
                    fakeMode = mode
                    cb.onCreateActionMode(mode, menu)
                }
            },
            isViewAttached = { true }
        )

        var copyInvoked = false
        toolbar.showMenu(
            rect = Rect(10f, 20f, 110f, 60f),
            onCopyRequested = {
                copyInvoked = true
                // Matches Compose TextFieldSelectionManager.copy() hiding the toolbar synchronously
                toolbar.hide()
            },
            onPasteRequested = null,
            onCutRequested = null,
            onSelectAllRequested = null
        )

        assertEquals(TextToolbarStatus.Shown, toolbar.status)
        val copyItem: MenuItem = menu.findItem(0)
        assertTrue(capturedCallback!!.onActionItemClicked(fakeMode, copyItem))
        assertTrue(copyInvoked)
        assertEquals(TextToolbarStatus.Hidden, toolbar.status)
        assertEquals("ActionMode.finish() must only be called once", 1, fakeMode!!.finishCalls)

        // Calling hide() again after destruction must be a strict no-op
        toolbar.hide()
        assertEquals(1, fakeMode!!.finishCalls)
    }

    @Test
    fun frameworkDestroyBeforeHide_doesNotCallFinishOnDeadActionMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = View(context)
        val menu = PopupMenu(context, view).menu
        var capturedCallback: ActionMode.Callback2? = null
        var fakeMode: FakeActionMode? = null

        val toolbar = SafeAndroidTextToolbar(
            view = view,
            startFloatingActionMode = { cb ->
                capturedCallback = cb
                FakeActionMode(cb, menu).also { mode ->
                    fakeMode = mode
                    cb.onCreateActionMode(mode, menu)
                }
            },
            isViewAttached = { true }
        )

        toolbar.showMenu(
            rect = Rect(0f, 0f, 50f, 50f),
            onCopyRequested = {},
            onPasteRequested = {},
            onCutRequested = null,
            onSelectAllRequested = null
        )
        assertEquals(TextToolbarStatus.Shown, toolbar.status)

        // Simulate DecorView destroying the floating ActionMode (e.g., focus loss / dialog open)
        capturedCallback!!.onDestroyActionMode(fakeMode)
        assertEquals(TextToolbarStatus.Hidden, toolbar.status)

        // Compose later calls hide() during disposal or selection clear
        toolbar.hide()
        assertEquals("Must not call finish() on an ActionMode already destroyed by DecorView", 0, fakeMode!!.finishCalls)
    }

    @Test
    fun detachedView_doesNotStartFloatingActionMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = View(context)
        var startCalls = 0
        val toolbar = SafeAndroidTextToolbar(
            view = view,
            startFloatingActionMode = {
                startCalls++
                null
            },
            isViewAttached = { false }
        )

        toolbar.showMenu(
            rect = Rect(0f, 0f, 40f, 40f),
            onCopyRequested = {},
            onPasteRequested = null,
            onCutRequested = null,
            onSelectAllRequested = null
        )

        assertEquals(0, startCalls)
        assertEquals(TextToolbarStatus.Hidden, toolbar.status)
    }
}
