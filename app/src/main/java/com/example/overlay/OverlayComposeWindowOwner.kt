package com.example.overlay

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * Isolated LifecycleOwner + SavedStateRegistryOwner + ViewModelStoreOwner for a single
 * WindowManager ComposeView window.
 *
 * Sharing one LifecycleOwner across multiple dynamically added/removed WindowManager ComposeViews
 * causes Compose's WindowRecomposer / PausableMonotonicFrameClock to stall when a view is removed
 * inside its own click handler. Giving every Compose overlay window its own lifecycle completely
 * eliminates Edit Mode recomposer freezes.
 */
class OverlayComposeWindowOwner :
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    override val viewModelStore: ViewModelStore = ViewModelStore()

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private var started = false
    private var destroyed = false

    init {
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    fun attachToView(view: View) {
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeViewModelStoreOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
    }

    fun moveToResumed() {
        if (destroyed || started) return
        started = true
        runCatching {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        runCatching {
            if (started) {
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            }
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        viewModelStore.clear()
    }

    companion object {
        fun createComposeView(
            context: Context,
            content: @Composable () -> Unit
        ): Pair<ComposeView, OverlayComposeWindowOwner> {
            val owner = OverlayComposeWindowOwner()
            val themeRes = context.applicationInfo.theme.takeIf { it != 0 }
                ?: android.R.style.Theme_DeviceDefault_NoActionBar
            val themedContext = ContextThemeWrapper(context, themeRes)
            val composeView = ComposeView(themedContext).apply {
                owner.attachToView(this)
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent(content)
            }
            return composeView to owner
        }
    }
}
