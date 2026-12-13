package app.talk2ai.car

import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.coroutineScope
import androidx.lifecycle.repeatOnLifecycle
import app.talk2ai.talk.TalkEngine
import app.talk2ai.talk.TalkState
import kotlinx.coroutines.launch

/**
 * Draws the conversation onto the car surface. Redraws on every state emission and every
 * surface/area change; there is no continuous frame loop.
 *
 * Surface callbacks and state emissions can arrive in any order. All state lives behind
 * [lock] and every draw happens synchronously on one dedicated thread, so a destroyed
 * surface is never drawn to after [onSurfaceDestroyed] returns.
 */
class SurfaceRenderer(
    private val carContext: CarContext,
    private val lifecycle: Lifecycle,
    private val engine: TalkEngine,
) : SurfaceCallback, DefaultLifecycleObserver {

    private val renderer = TalkRenderer()
    private val lock = Any()
    private val renderThread = HandlerThread("talk-surface").apply { start() }
    private val renderHandler = Handler(renderThread.looper)
    private val drawRunnable = Runnable { synchronized(lock) { drawLocked() } }

    // Guarded by lock.
    private var surface: Surface? = null
    private var width = 0
    private var height = 0
    private var dpi = 0
    private var visibleArea: Rect? = null
    private var stableArea: Rect? = null
    private var state = TalkState()

    init {
        lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
        lifecycle.coroutineScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                engine.state.collect { newState ->
                    synchronized(lock) { state = newState }
                    requestDraw()
                }
            }
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)
        synchronized(lock) { surface = null }
        renderThread.quitSafely()
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        synchronized(lock) {
            surface = surfaceContainer.surface
            width = surfaceContainer.width
            height = surfaceContainer.height
            dpi = surfaceContainer.dpi
        }
        requestDraw()
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        synchronized(lock) {
            surface = null
            // A recreated surface may differ in size; wait for the host to resend its areas.
            visibleArea = null
            stableArea = null
        }
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        synchronized(lock) { this.visibleArea = Rect(visibleArea) }
        requestDraw()
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        synchronized(lock) { this.stableArea = Rect(stableArea) }
        requestDraw()
    }

    /** Coalesces bursts of changes into one draw on the render thread. */
    private fun requestDraw() {
        renderHandler.removeCallbacks(drawRunnable)
        renderHandler.post(drawRunnable)
    }

    private fun drawLocked() {
        val target = surface ?: return
        if (!target.isValid || width <= 0 || height <= 0) return
        val bounds = stableArea?.takeUnless { it.isEmpty }
            ?: visibleArea?.takeUnless { it.isEmpty }
            ?: Rect(0, 0, width, height)
        try {
            // Software canvas on purpose (see Car-a-oki): a hardware canvas renders after
            // unlockCanvasAndPost() returns, and aborts the process natively if the host has
            // replaced the surface meanwhile. lockCanvas() draws and posts under our lock.
            val canvas = target.lockCanvas(null)
            try {
                renderer.draw(canvas, bounds, state, dpi)
            } finally {
                target.unlockCanvasAndPost(canvas)
            }
        } catch (e: RuntimeException) {
            // A failed frame is skipped instead of crashing the app on the car screen.
            Log.w(TAG, "Surface draw failed", e)
        }
    }

    private companion object {
        const val TAG = "SurfaceRenderer"
    }
}
