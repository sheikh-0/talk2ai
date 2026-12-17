package app.talk2ai.car

import app.talk2ai.diagnostics.Event as Trace
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.coroutineScope
import androidx.lifecycle.repeatOnLifecycle
import app.talk2ai.assistant.Provider
import app.talk2ai.talk.TalkEngine
import app.talk2ai.talk.TalkState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Draws the conversation onto the car surface. Redraws on every state emission and every
 * surface/area change, and runs a frame loop only while the circle moves (not while idle).
 *
 * Surface callbacks and state emissions can arrive in any order. All state lives behind
 * [lock] and every draw happens synchronously on one dedicated thread, so a destroyed
 * surface is never drawn to after [onSurfaceDestroyed] returns.
 */
class SurfaceRenderer(
    private val carContext: CarContext,
    private val lifecycle: Lifecycle,
    private val engine: TalkEngine,
    /** Who answers, shown in the circle. */
    private val provider: StateFlow<Provider>,
    /** A tap on the status circle; called on the main thread. */
    private val onOrbTap: () -> Unit,
) : SurfaceCallback, DefaultLifecycleObserver {

    private val renderer = TalkRenderer()
    private val lock = Any()
    private val renderThread = HandlerThread("talk-surface").apply { start() }
    private val renderHandler = Handler(renderThread.looper)
    private val drawRunnable = Runnable {
        val animating = synchronized(lock) { drawLocked() }
        if (animating) renderHandler.postDelayed(frameRunnable, FRAME_MS)
    }
    private val frameRunnable = Runnable { requestDraw() }

    // Guarded by lock.
    private var visible = false
    private var surface: Surface? = null
    private var width = 0
    private var height = 0
    private var dpi = 0
    private var visibleArea: Rect? = null
    private var stableArea: Rect? = null
    private var state = TalkState()
    private var shown = Provider.DEFAULT
    private var status = CarStatus.current()

    init {
        lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
        lifecycle.coroutineScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    engine.state.collect { newState ->
                        synchronized(lock) { state = newState }
                        requestDraw()
                    }
                }
                launch {
                    CarStatus.observe().collect { updated ->
                        synchronized(lock) { status = updated }
                        requestDraw()
                    }
                }
                provider.collect { newProvider ->
                    synchronized(lock) { shown = newProvider }
                    requestDraw()
                }
            }
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        synchronized(lock) { visible = true }
        requestDraw()
    }

    override fun onStop(owner: LifecycleOwner) {
        synchronized(lock) { visible = false }
        renderHandler.removeCallbacks(frameRunnable)
    }

    override fun onDestroy(owner: LifecycleOwner) {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)
        synchronized(lock) { surface = null }
        renderHandler.removeCallbacksAndMessages(null)
        renderThread.quitSafely()
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        synchronized(lock) {
            Trace.SURFACE_AVAILABLE("width" to surfaceContainer.width, "height" to surfaceContainer.height,
                "dpi" to surfaceContainer.dpi)
            surface = surfaceContainer.surface
            width = surfaceContainer.width
            height = surfaceContainer.height
            dpi = surfaceContainer.dpi
        }
        requestDraw()
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        Trace.SURFACE_LOST()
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

    /** Host API 5+: a tap on the surface. The status circle is the talk button. */
    override fun onClick(x: Float, y: Float) {
        val hit = synchronized(lock) { visible && renderer.orbArea?.contains(x, y) == true }
        if (hit) ContextCompat.getMainExecutor(carContext).execute(onOrbTap)
    }

    /** Coalesces bursts of changes into one draw on the render thread. */
    private fun requestDraw() {
        renderHandler.removeCallbacks(frameRunnable)
        renderHandler.removeCallbacks(drawRunnable)
        renderHandler.post(drawRunnable)
    }

    /** Draws a frame; true if the circle is moving, so another frame should follow. */
    private fun drawLocked(): Boolean {
        val target = surface ?: return false
        if (!visible || !target.isValid || width <= 0 || height <= 0) return false
        val bounds = stableArea?.takeUnless { it.isEmpty }
            ?: visibleArea?.takeUnless { it.isEmpty }
            ?: Rect(0, 0, width, height)
        try {
            // Software canvas on purpose (see Car-a-oki): a hardware canvas renders after
            // unlockCanvasAndPost() returns, and aborts the process natively if the host has
            // replaced the surface meanwhile. lockCanvas() draws and posts under our lock.
            val canvas = target.lockCanvas(null)
            try {
                renderer.draw(canvas, bounds, state, dpi, shown, SystemClock.uptimeMillis(), status)
            } finally {
                target.unlockCanvasAndPost(canvas)
            }
        } catch (e: RuntimeException) {
            // A failed frame is skipped instead of crashing the app on the car screen.
            Trace.SURFACE_ERROR("error" to e)
            Log.w(TAG, "Surface draw failed", e)
        }
        return OrbMotion.animates(state.phase)
    }

    private companion object {
        const val TAG = "SurfaceRenderer"

        /** About 25 frames a second while the circle moves. */
        const val FRAME_MS = 40L
    }
}
