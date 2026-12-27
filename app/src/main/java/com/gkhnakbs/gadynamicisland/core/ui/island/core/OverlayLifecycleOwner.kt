package com.gkhnakbs.gadynamicisland.core.ui.island.core

import android.os.Bundle
import android.view.View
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
 * AccessibilityService içinde çalışan ComposeView'un çökmemesi ve ada gizliyken (Hidden)
 * veya ekran kapalıyken (ACTION_SCREEN_OFF) MonotonicFrameClock ile Recomposer'ı
 * tamamen uyutarak %0 CPU/GPU tüketmesi için gereken izole yaşam döngüsü sınıfı.
 */
class OverlayLifecycleOwner : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    private var requestedState: Lifecycle.State = Lifecycle.State.INITIALIZED
    private var isScreenInteractive: Boolean = true
    private var criticalWakeOverride: Boolean = false

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override val viewModelStore: ViewModelStore
        get() = store

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    fun onCreate() {
        savedStateRegistryController.performAttach()
        savedStateRegistryController.performRestore(Bundle())
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        requestedState = Lifecycle.State.CREATED
    }

    /**
     * Ada aktifleştiğinde RESUMED, gizlendiğinde CREATED durumuna çekilerek
     * Compose FrameClock tamamen durdurulur.
     * Ekran kapalıysa (isScreenInteractive == false), arka planda yeni bildirim gelse bile
     * yaşam döngüsü CREATED üzerinde kilitli tutulur; ekran açıldığında hedef duruma geçer.
     */
    fun moveToState(state: Lifecycle.State) {
        if (lifecycleRegistry.currentState == Lifecycle.State.DESTROYED) return
        requestedState = state
        syncEffectiveLifecycleState()
    }

    /**
     * Ekran açılıp kapandığında (ACTION_SCREEN_ON / ACTION_SCREEN_OFF) çağrılır.
     */
    fun setScreenInteractive(interactive: Boolean) {
        if (isScreenInteractive == interactive) return
        isScreenInteractive = interactive
        syncEffectiveLifecycleState()
    }

    /**
     * Gelen çalan arama gibi kritik olaylarda ekran açılma yayını (ACTION_SCREEN_ON)
     * gecikse dahi Compose yaşam döngüsünü anında RESUMED durumuna geçirir.
     */
    fun setCriticalWakeOverride(active: Boolean) {
        if (criticalWakeOverride == active) return
        criticalWakeOverride = active
        syncEffectiveLifecycleState()
    }

    private fun syncEffectiveLifecycleState() {
        if (lifecycleRegistry.currentState == Lifecycle.State.DESTROYED) return
        val targetState = resolveEffectiveState(
            requestedState = requestedState,
            isScreenInteractive = isScreenInteractive,
            criticalWakeOverride = criticalWakeOverride
        )
        if (lifecycleRegistry.currentState != targetState) {
            lifecycleRegistry.currentState = targetState
        }
    }

    fun onDestroy() {
        if (lifecycleRegistry.currentState == Lifecycle.State.DESTROYED) return
        requestedState = Lifecycle.State.DESTROYED
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
    }

    fun attachToView(view: View) {
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeViewModelStoreOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
    }

    companion object {
        internal fun resolveEffectiveState(
            requestedState: Lifecycle.State,
            isScreenInteractive: Boolean,
            criticalWakeOverride: Boolean
        ): Lifecycle.State {
            val effectivelyInteractive = isScreenInteractive || criticalWakeOverride
            return if (!effectivelyInteractive && requestedState.isAtLeast(Lifecycle.State.STARTED)) {
                Lifecycle.State.CREATED
            } else {
                requestedState
            }
        }
    }
}
