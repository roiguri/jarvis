package com.jarvis.app.ui.live

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.opengl.Matrix as GlMatrix
import android.os.Build
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import androidx.core.content.ContextCompat
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.ToneMapper
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.DisplayHelper
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import com.google.android.filament.utils.Utils
import com.jarvis.app.BuildConfig
import com.jarvis.app.data.live.PcmProsodyAnalyzer
import com.jarvis.app.data.live.ProsodySnapshot
import com.jarvis.app.ui.components.rememberReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import kotlin.math.sin

private const val TAG = "JarvisAvatar3D"
private const val GLB_ASSET_PATH = "avatar3d/jarvis_3d.glb"
private const val CROSS_FADE_SEC = 0.45f

/** Bringing a hand to the chin (or lowering it) is a longer reach than any other clip change. */
private const val THINKING_CROSS_FADE_SEC = 0.75f

/** Share of live head motion carried by the neck; the rest turns at the skull, as in a real cervical spine. */
private const val NECK_SHARE = 0.35f

/** Depth lost per metre of sideways gaze: the slope of the curved visor where the eyes sit. */
private const val VISOR_SLOPE_AT_EYE = 0.378f
private const val RAD_TO_DEG_3D = (180.0 / Math.PI).toFloat()

private fun isSoftwareEmulator(): Boolean =
    Build.FINGERPRINT.contains("generic", ignoreCase = true) ||
        Build.HARDWARE.contains("ranchu", ignoreCase = true) ||
        Build.HARDWARE.contains("goldfish", ignoreCase = true) ||
        Build.PRODUCT.contains("sdk_gphone", ignoreCase = true)

/**
 * Lazily checks whether Google Filament's native JNI libraries can load in this process.
 * Always called on [Dispatchers.IO] in [JarvisAvatar3D] to avoid StrictMode disk reads on main.
 */
internal object FilamentRuntime {
    @Volatile
    private var initialized: Boolean? = null

    @Volatile
    private var cachedGlbBuffer: ByteBuffer? = null

    fun ensureInitialized(): Boolean {
        initialized?.let { return it }
        synchronized(this) {
            initialized?.let { return it }
            val ok = runCatching {
                Utils.init()
                true
            }.onFailure { err ->
                Log.w(TAG, "Filament native runtime unavailable; falling back to 2D avatar: ${err.message}")
            }.getOrDefault(false)
            initialized = ok
            return ok
        }
    }

    /** Loads and caches the 4 MB GLB direct ByteBuffer once in memory so subsequent Live opens are instant. */
    fun loadGlbBuffer(context: Context): ByteBuffer? {
        cachedGlbBuffer?.let { return it.duplicate().apply { rewind() } }
        synchronized(this) {
            cachedGlbBuffer?.let { return it.duplicate().apply { rewind() } }
            val loaded = runCatching {
                val bytes = context.applicationContext.assets.open(GLB_ASSET_PATH).use { it.readBytes() }
                ByteBuffer.allocateDirect(bytes.size).apply {
                    put(bytes)
                    rewind()
                }
            }.onFailure { err ->
                Log.e(TAG, "Failed to read $GLB_ASSET_PATH", err)
            }.getOrNull() ?: return null
            cachedGlbBuffer = loaded
            return loaded.duplicate().apply { rewind() }
        }
    }
}

private data class Loaded3DAssets(
    val filamentReady: Boolean,
    val glbBuffer: ByteBuffer?,
)

/**
 * Hardware-accelerated 3D Google Filament renderer for `assets/avatar3d/jarvis_3d.glb`,
 * driven live at 60/120 Hz by [AvatarEngine] + [PcmProsodyAnalyzer].
 *
 * Uses a [TextureView] whose clearColor dynamically matches `MaterialTheme.colorScheme.background`,
 * with AgX tone mapping, Bloom for the emissive amber eyes, SSAO contact shadows (on hardware GPUs),
 * and a warm procedural studio IBL + 3-point light rig.
 */
@Composable
fun JarvisAvatar3D(
    mode: AvatarMode,
    prosodyAnalyzer: PcmProsodyAnalyzer,
    modifier: Modifier = Modifier,
    expression: AvatarExpression = AvatarExpression.NEUTRAL,
    crop: AvatarCrop = AvatarCrop.BUST_CHAT,
    userMicLevel: Float = 0f,
    gestureTrigger: Pair<Int, AvatarGesture>? = null,
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val appContext = context.applicationContext
    val backgroundColor = MaterialTheme.colorScheme.background
    val reducedMotion = rememberReducedMotion()
    var initFailed by remember { mutableStateOf(false) }

    // Load native Filament JNI + the 4 MB GLB off the main thread (cached in memory after first open).
    val loadedAssets by produceState<Loaded3DAssets?>(initialValue = null, key1 = appContext, key2 = isPreview) {
        if (isPreview) {
            value = Loaded3DAssets(filamentReady = false, glbBuffer = null)
        } else {
            value = withContext(Dispatchers.IO) {
                val ok = FilamentRuntime.ensureInitialized()
                if (!ok) {
                    Loaded3DAssets(filamentReady = false, glbBuffer = null)
                } else {
                    val buf = FilamentRuntime.loadGlbBuffer(appContext)
                    Loaded3DAssets(filamentReady = buf != null, glbBuffer = buf)
                }
            }
        }
    }

    val assets = loadedAssets
    if (isPreview || initFailed || (assets != null && !assets.filamentReady)) {
        JarvisAvatar(
            mode = mode,
            prosodyAnalyzer = prosodyAnalyzer,
            modifier = modifier,
            expression = expression,
            crop = crop,
            userMicLevel = userMicLevel,
            gestureTrigger = gestureTrigger,
        )
        return
    }
    val glbBuffer = assets?.glbBuffer
    if (glbBuffer == null) {
        Box(modifier = modifier.background(backgroundColor))
        return
    }

    val avatarEngine = remember { AvatarEngine() }
    val latestMode by rememberUpdatedState(mode)
    val latestExpression by rememberUpdatedState(expression)
    val latestCrop by rememberUpdatedState(crop)
    val latestUserMicLevel by rememberUpdatedState(userMicLevel)

    val lifecycleOwner = LocalLifecycleOwner.current
    var firstFrameReady by remember(lifecycleOwner) { mutableStateOf(false) }
    val coverAlpha by animateFloatAsState(
        targetValue = if (firstFrameReady) 0f else 1f,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 0 else 280,
            easing = LinearOutSlowInEasing,
        ),
        label = "avatar3dCoverAlpha",
    )
    val controller = remember(lifecycleOwner) {
        FilamentAvatarController(
            avatarEngine = avatarEngine,
            prosodyAnalyzer = prosodyAnalyzer,
            modeProvider = { latestMode },
            expressionProvider = { latestExpression },
            cropProvider = { latestCrop },
            micLevelProvider = { latestUserMicLevel },
            initialResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
            reducedMotion = reducedMotion,
            onFirstFrame = { firstFrameReady = true },
            onInitFailed = { initFailed = true },
        )
    }

    LaunchedEffect(gestureTrigger, controller) {
        if (gestureTrigger != null) {
            avatarEngine.triggerGesture(gestureTrigger.second)
            controller.triggerGesture(gestureTrigger.second)
        }
    }

    if (BuildConfig.DEBUG) {
        DisposableEffect(context, controller) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (intent == null) return
                    if (intent.getBooleanExtra("reset", false)) {
                        controller.clearDebugOverride()
                        return
                    }
                    val m = intent.getStringExtra("mode")?.let { runCatching { AvatarMode.valueOf(it) }.getOrNull() }
                    val e = intent.getStringExtra("expression")?.let { runCatching { AvatarExpression.valueOf(it) }.getOrNull() }
                    val c = intent.getStringExtra("crop")?.let { runCatching { AvatarCrop.valueOf(it) }.getOrNull() }
                    val g = intent.getStringExtra("gesture")?.let { runCatching { AvatarGesture.valueOf(it) }.getOrNull() }
                    val energy = if (intent.hasExtra("energy")) intent.getFloatExtra("energy", -1f) else null
                    controller.setDebugOverride(mode = m, expression = e, crop = c, gesture = g, energy = energy)
                }
            }
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter("com.jarvis.app.debug.AVATAR_TEST"),
                ContextCompat.RECEIVER_EXPORTED,
            )
            onDispose {
                runCatching { context.unregisterReceiver(receiver) }
            }
        }
    }

    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> controller.resume()
                Lifecycle.Event.ON_PAUSE -> controller.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.destroy()
        }
    }

    Box(modifier = modifier.background(backgroundColor)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                TextureView(ctx).apply {
                    controller.attach(ctx, this, backgroundColor, glbBuffer)
                }
            },
            update = {
                controller.updateCameraFraming(latestCrop)
                controller.updateBackgroundColor(backgroundColor)
            },
        )
        if (crop == AvatarCrop.BUST_CHAT) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(64.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, backgroundColor),
                        ),
                    ),
            )
        }
        if (coverAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = coverAlpha }
                    .background(backgroundColor),
            )
        }
    }
}

/**
 * Owns the Filament Engine, Scene, Camera, Lighting, glTF [FilamentAsset], and Choreographer loop.
 * All Filament calls stay strictly on the Android main thread.
 */
private class FilamentAvatarController(
    private val avatarEngine: AvatarEngine,
    private val prosodyAnalyzer: PcmProsodyAnalyzer,
    private val modeProvider: () -> AvatarMode,
    private val expressionProvider: () -> AvatarExpression,
    private val cropProvider: () -> AvatarCrop,
    private val micLevelProvider: () -> Float,
    initialResumed: Boolean,
    reducedMotion: Boolean,
    private val onFirstFrame: () -> Unit,
    private val onInitFailed: () -> Unit,
) : Choreographer.FrameCallback {

    private var engine: Engine? = null
    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var view: View? = null
    private var colorGrading: ColorGrading? = null
    private var camera: Camera? = null
    private var cameraEntity: Int = 0
    private var swapChain: SwapChain? = null
    private var uiHelper: UiHelper? = null
    private var displayHelper: DisplayHelper? = null

    private var assetLoader: AssetLoader? = null
    private var resourceLoader: ResourceLoader? = null
    private var materialProvider: UbershaderProvider? = null
    private var asset: FilamentAsset? = null
    private var indirectLight: IndirectLight? = null
    private val lightEntities = mutableListOf<Int>()

    // Face & head/torso entities + rest-pose local 4x4 matrices for live 120 Hz head-first prosody + face overlay.
    private var torsoEntity: Int = 0
    private var neckEntity: Int = 0
    private var headEntity: Int = 0
    private var orbitBadgeEntity: Int = 0
    private var badgeCoreEntity: Int = 0
    private var earRedLEntity: Int = 0
    private var earRedREntity: Int = 0
    private val faces = java.util.EnumMap<Face, FaceNodes>(Face::class.java)

    // Independent MaterialInstances for chest-atom rings/core (Thinking) and ear disks (Listening).
    private val badgeRingMaterials = mutableListOf<com.google.android.filament.MaterialInstance>()
    private val badgeCoreMaterials = mutableListOf<com.google.android.filament.MaterialInstance>()
    private val earMaterials = mutableListOf<com.google.android.filament.MaterialInstance>()

    // Localized ruby-red point lights casting real crimson halo spill onto the matte-cream shell.
    private var badgeLightEntity: Int = 0
    private var earLightLEntity: Int = 0
    private var earLightREntity: Int = 0

    // Native Filament glTF Animator state (calm base + smooth hold for Thinking + one-shot Wave/Point).
    private var animator: com.google.android.filament.gltfio.Animator? = null
    private val clipIndices = mutableMapOf<String, Int>()
    private val clipDurations = mutableMapOf<String, Float>()
    private var currClipName: String = "Idle_Loop"
    private var currClipIdx: Int = -1
    private var currClipTime: Float = 0f
    private var currIsOneShot: Boolean = false
    private var prevClipIdx: Int = -1
    private var prevClipTime: Float = 0f
    private var prevIsOneShot: Boolean = false
    private var crossFadeElapsed: Float = 1f
    private var crossFadeSec: Float = CROSS_FADE_SEC
    private var oneShotClipName: String? = null

    // Smoothed live head-first prosody & posture weights (no repetitive 3s arm loops!).
    private var smLiveMask: Float = 1f
    private var smListenW: Float = 0f
    private var smSpeakW: Float = 0f
    private var smHeadPitch: Float = 0f
    private var smHeadYaw: Float = 0f
    private var smHeadRoll: Float = 0f
    private var smTorsoPitch: Float = 0f
    private var smBadgeGlow: Float = 0f
    private var smEarGlow: Float = 0f
    private var smThinkW: Float = 0f
    private var smThinkAway: Float = 0f
    private var smCardGaze: Float = 0f
    // Two-beat Listening state: smoothed user voice envelope + organic backchannel nod timer.
    private var smUserVoice: Float = 0f
    private var listenNodElapsed: Float = -1f
    private var listenNodAmpDeg: Float = 5.0f
    private var listenNodCooldown: Float = 1.4f
    // Hysteresis timer preventing brief LISTENING/SPEAKING blips between tool calls from popping out of Thinking.
    private var thinkingHoldRemainingSec: Float = 0f

    private val restMatrices = mutableMapOf<Int, FloatArray>()
    private val scratchCurr = FloatArray(16)
    private val scratchDelta = FloatArray(16)
    private val scratchOut = FloatArray(16)

    private fun damp(cur: Float, tgt: Float, rate: Float, dt: Float): Float =
        cur + (tgt - cur) * (1f - kotlin.math.exp(-dt * rate))

    private var currentBgColor: Color = Color.Unspecified
    private var currentCrop: AvatarCrop = AvatarCrop.BUST_CHAT
    // Gentle 3D camera glide-in on enter (+0.16m -> 0m) once the first frame is presented.
    private var cameraDollyOffsetZ: Float = if (reducedMotion) 0f else 0.16f
    private var viewportWidth: Int = 1
    private var viewportHeight: Int = 1
    private var isResumed: Boolean = initialResumed
    private var isDestroyed: Boolean = false
    private var lastFrameNanos: Long = 0L
    private var renderedFrames: Int = 0
    private var debugMode: AvatarMode? = null
    private var debugExpression: AvatarExpression? = null
    private var debugCrop: AvatarCrop? = null
    private var debugEnergy: Float? = null

    fun triggerGesture(gesture: AvatarGesture) {
        when (gesture) {
            AvatarGesture.WAVE -> {
                oneShotClipName = "Wave_Hello"
                switchClip("Wave_Hello", isOneShot = true, forceRestart = true)
            }
            AvatarGesture.POINT -> {
                oneShotClipName = "Point_Card"
                switchClip("Point_Card", isOneShot = true, forceRestart = true)
            }
            AvatarGesture.NONE_CANCEL -> {
                oneShotClipName = null
            }
            AvatarGesture.EXPLAIN -> Unit
        }
    }

    private fun switchClip(targetName: String, isOneShot: Boolean = false, forceRestart: Boolean = false) {
        val targetIdx = clipIndices[targetName] ?: return
        if (!forceRestart && targetName == currClipName && targetIdx == currClipIdx) return

        // If reversing back to prevClipIdx mid-cross-fade, mirror crossFadeElapsed so the blend
        // reverses smoothly from the EXACT current interpolated pose with zero visual teleport!
        if (!forceRestart && targetIdx == prevClipIdx && crossFadeElapsed < crossFadeSec) {
            val oldCurrIdx = currClipIdx
            val oldCurrTime = currClipTime
            val oldCurrOneShot = currIsOneShot
            currClipName = targetName
            currClipIdx = targetIdx
            currClipTime = prevClipTime
            currIsOneShot = isOneShot
            prevClipIdx = oldCurrIdx
            prevClipTime = oldCurrTime
            prevIsOneShot = oldCurrOneShot
            crossFadeElapsed = (crossFadeSec - crossFadeElapsed).coerceIn(0f, crossFadeSec)
            return
        }

        if (currClipIdx >= 0) {
            prevClipIdx = currClipIdx
            prevClipTime = currClipTime
            prevIsOneShot = currIsOneShot
            crossFadeElapsed = 0f
            val touchesThinking = targetName == "Thinking_Loop" || currClipName == "Thinking_Loop"
            crossFadeSec = if (touchesThinking) THINKING_CROSS_FADE_SEC else CROSS_FADE_SEC
        }
        currClipName = targetName
        currClipIdx = targetIdx
        currIsOneShot = isOneShot
        currClipTime = 0f
    }

    fun setDebugOverride(
        mode: AvatarMode?,
        expression: AvatarExpression?,
        crop: AvatarCrop?,
        gesture: AvatarGesture?,
        energy: Float?,
    ) {
        if (mode != null) debugMode = mode
        if (expression != null) debugExpression = expression
        if (crop != null) {
            debugCrop = crop
            updateCameraFraming(crop)
        }
        if (energy != null) debugEnergy = energy
        if (gesture != null) {
            avatarEngine.triggerGesture(gesture)
            triggerGesture(gesture)
        }
        Log.i(TAG, "Debug override: mode=$debugMode expr=$debugExpression crop=$debugCrop gesture=$gesture energy=$debugEnergy")
    }

    fun clearDebugOverride() {
        debugMode = null
        debugExpression = null
        debugCrop = null
        debugEnergy = null
        updateCameraFraming(cropProvider())
    }

    fun attach(context: Context, textureView: TextureView, backgroundColor: Color, glbBuffer: ByteBuffer) {
        if (engine != null || isDestroyed) return

        val ok = runCatching {
            val eng = Engine.create()
            engine = eng
            currentBgColor = backgroundColor
            val softEmu = isSoftwareEmulator()
            renderer = eng.createRenderer().apply {
                clearOptions = Renderer.ClearOptions().apply {
                    clear = true
                    clearColor = doubleArrayOf(
                        backgroundColor.red.toDouble(),
                        backgroundColor.green.toDouble(),
                        backgroundColor.blue.toDouble(),
                        1.0,
                    )
                }
            }
            scene = eng.createScene()
            cameraEntity = EntityManager.get().create()
            camera = eng.createCamera(cameraEntity)

            val cg = ColorGrading.Builder()
                .toneMapper(ToneMapper.Agx())
                .build(eng)
            colorGrading = cg

            view = eng.createView().apply {
                this.scene = this@FilamentAvatarController.scene
                this.camera = this@FilamentAvatarController.camera
                // TRANSLUCENT composites the AgX-tonemapped 3D robot over the exact un-tonemapped sRGB
                // swapchain clearColor, giving a pixel-exact match to MaterialTheme.colorScheme.background.
                blendMode = View.BlendMode.TRANSLUCENT
                antiAliasing = View.AntiAliasing.FXAA
                dithering = View.Dithering.TEMPORAL
                isShadowingEnabled = !softEmu
                isPostProcessingEnabled = true
                colorGrading = cg
                bloomOptions = View.BloomOptions().apply {
                    enabled = !softEmu
                    strength = 0.34f
                    threshold = true
                    highlight = 1000f
                }
                ambientOcclusionOptions = View.AmbientOcclusionOptions().apply {
                    enabled = !softEmu
                    radius = 0.14f
                    intensity = 0.85f
                    quality = View.QualityLevel.MEDIUM
                }
            }

            setupStudioLighting(eng, scene!!, castShadows = !softEmu)
            if (!loadJarvisGlb(glbBuffer, eng, scene!!)) {
                error("Failed to parse $GLB_ASSET_PATH")
            }

            displayHelper = DisplayHelper(context)
            val helper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
            helper.isOpaque = true
            helper.renderCallback = object : UiHelper.RendererCallback {
                override fun onNativeWindowChanged(surface: Surface) {
                    if (isDestroyed || renderer == null) return
                    swapChain?.let { eng.destroySwapChain(it) }
                    swapChain = eng.createSwapChain(surface, helper.swapChainFlags)
                    textureView.display?.let { displayHelper?.attach(renderer!!, it) }
                }

                override fun onDetachedFromSurface() {
                    displayHelper?.detach()
                    swapChain?.let {
                        eng.destroySwapChain(it)
                        eng.flushAndWait()
                    }
                    swapChain = null
                }

                override fun onResized(width: Int, height: Int) {
                    viewportWidth = width.coerceAtLeast(1)
                    viewportHeight = height.coerceAtLeast(1)
                    view?.viewport = Viewport(0, 0, viewportWidth, viewportHeight)
                    applyCameraFraming(debugCrop ?: cropProvider())
                }
            }
            helper.attachTo(textureView)
            uiHelper = helper

            currentCrop = cropProvider()
            applyCameraFraming(currentCrop)
            if (isResumed) {
                Choreographer.getInstance().removeFrameCallback(this)
                Choreographer.getInstance().postFrameCallback(this)
            }
            true
        }.onFailure { err ->
            Log.e(TAG, "Filament 3D init failed; falling back to 2D avatar", err)
            destroy()
            onInitFailed()
        }.getOrDefault(false)
        if (!ok) return
    }

    private fun setupStudioLighting(eng: Engine, sc: Scene, castShadows: Boolean) {
        // Warm studio 3-band Spherical Harmonics IBL (no external .ktx needed, soft porcelain wrap).
        val shBands = floatArrayOf(
            // L00 (ambient warm cream)
            0.90f, 0.86f, 0.80f,
            // L1-1 (up/down soft gradient)
            0.24f, 0.22f, 0.20f,
            // L10 (front/back)
            0.18f, 0.17f, 0.15f,
            // L11 (left/right warm key bias)
            -0.20f, -0.17f, -0.14f,
            // L2 bands (subtle specular studio richness)
            0.05f, 0.05f, 0.04f,
            0.04f, 0.04f, 0.04f,
            0.06f, 0.06f, 0.05f,
            -0.04f, -0.04f, -0.03f,
            0.03f, 0.03f, 0.03f,
        )
        indirectLight = IndirectLight.Builder()
            .irradiance(3, shBands)
            .intensity(46_000f)
            .build(eng)
        sc.indirectLight = indirectLight

        // 1. Warm Key Light (upper front-left, casting soft contact shadows on hardware GPU).
        val key = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1.0f, 0.95f, 0.88f)
            .intensity(118_000f)
            .direction(0.46f, -0.54f, -0.70f)
            .castShadows(castShadows)
            .build(eng, key)
        sc.addEntity(key)
        lightEntities += key

        // 2. Soft Fill Light (front-right, keeping right flank warm and readable).
        val fill = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(0.98f, 0.95f, 0.91f)
            .intensity(42_000f)
            .direction(-0.62f, -0.18f, -0.76f)
            .castShadows(false)
            .build(eng, fill)
        sc.addEntity(fill)
        lightEntities += fill

        // 3. Cool Rim Light (back-right edge separation).
        val rim = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(0.88f, 0.94f, 1.0f)
            .intensity(48_000f)
            .direction(-0.42f, -0.35f, 0.84f)
            .castShadows(false)
            .build(eng, rim)
        sc.addEntity(rim)
        lightEntities += rim

        // 4. Localized deep-ruby POINT lights for chest atom (Thinking) & ear disks (Listening).
        //    Short falloff casts a saturated crimson halo onto the matte-cream shell without AgX washout.
        fun createAccentPointLight(falloffMeters: Float): Int {
            val e = EntityManager.get().create()
            LightManager.Builder(LightManager.Type.POINT)
                .color(1.0f, 0.015f, 0.01f)
                .intensity(0f)
                .position(0f, 0.7f, 0.25f)
                .falloff(falloffMeters)
                .castShadows(false)
                .build(eng, e)
            sc.addEntity(e)
            lightEntities += e
            return e
        }
        badgeLightEntity = createAccentPointLight(0.15f)
        earLightLEntity = createAccentPointLight(0.12f)
        earLightREntity = createAccentPointLight(0.12f)
    }

    private fun loadJarvisGlb(buffer: ByteBuffer, eng: Engine, sc: Scene): Boolean {
        buffer.rewind()
        val provider = UbershaderProvider(eng)
        materialProvider = provider
        val loader = AssetLoader(eng, provider, EntityManager.get())
        assetLoader = loader
        val loaded = loader.createAsset(buffer) ?: run {
            Log.e(TAG, "Failed to parse $GLB_ASSET_PATH")
            return false
        }
        asset = loaded

        val resLoader = ResourceLoader(eng)
        resourceLoader = resLoader
        resLoader.loadResources(loaded)
        loaded.releaseSourceData()
        sc.addEntities(loaded.entities)

        // Cache face node entities & rest local transforms for live 120 Hz eyes + mouth overlay.
        val tm = eng.transformManager
        fun findNode(name: String, forceUnitScale: Boolean = false): Int {
            val e = loaded.getFirstEntityByName(name)
            if (e != 0 && tm.hasComponent(e)) {
                val m = FloatArray(16)
                tm.getTransform(tm.getInstance(e), m)
                if (forceUnitScale) {
                    // Hidden faces are exported with scale=(0,0,0); restore unit basis while keeping rest translation.
                    val tx = m[12]
                    val ty = m[13]
                    val tz = m[14]
                    GlMatrix.setIdentityM(m, 0)
                    m[12] = tx
                    m[13] = ty
                    m[14] = tz
                }
                restMatrices[e] = m
            }
            return e
        }

        torsoEntity = findNode("Torso")
        neckEntity = findNode("Neck")
        headEntity = findNode("Head")
        orbitBadgeEntity = findNode("Orbit_Badge")
        badgeCoreEntity = findNode("Badge_Core")
        earRedLEntity = findNode("Ear_Red_L")
        earRedREntity = findNode("Ear_Red_R")
        faces.clear()
        for (face in Face.entries) {
            faces[face] = FaceNodes(
                eyeL = findNode("Eye_${face.node}_L", forceUnitScale = true),
                eyeR = findNode("Eye_${face.node}_R", forceUnitScale = true),
                mouth = findNode("Mouth_${face.node}", forceUnitScale = true),
            )
        }

        // Collect independent MaterialInstances: chest rings (Mat_BadgeRing), chest core (Mat_BadgeCore), ears (Mat_EarAccent).
        val rm = eng.renderableManager
        fun collectMaterials(names: List<String>, out: MutableList<com.google.android.filament.MaterialInstance>) {
            out.clear()
            for (name in names) {
                val e = loaded.getFirstEntityByName(name)
                if (e != 0 && rm.hasComponent(e)) {
                    val ri = rm.getInstance(e)
                    val count = rm.getPrimitiveCount(ri)
                    for (p in 0 until count) {
                        val mi = rm.getMaterialInstanceAt(ri, p)
                        if (mi.material.hasParameter("emissiveFactor") && mi !in out) out.add(mi)
                    }
                }
            }
        }
        collectMaterials(listOf("Badge_Arc_0", "Badge_Arc_1"), badgeRingMaterials)
        collectMaterials(listOf("Badge_Core", "Badge_Dot_0", "Badge_Dot_1"), badgeCoreMaterials)
        collectMaterials(listOf("Ear_Red_L", "Ear_Red_R"), earMaterials)

        // Index all baked glTF animations from Filament's native Animator.
        val anim = loaded.instance.animator
        animator = anim
        clipIndices.clear()
        clipDurations.clear()
        for (i in 0 until anim.animationCount) {
            val name = anim.getAnimationName(i)
            val dur = anim.getAnimationDuration(i).coerceAtLeast(0.1f)
            clipIndices[name] = i
            clipDurations[name] = dur
        }
        currClipName = "Idle_Loop"
        currClipIdx = clipIndices["Idle_Loop"] ?: if (anim.animationCount > 0) 0 else -1
        currClipTime = 0f
        prevClipIdx = -1
        crossFadeElapsed = 1f

        // Only the neutral eyes show until the first frame.
        for ((face, nodes) in faces) {
            if (face != Face.NEUTRAL) {
                setNodeScaleZero(nodes.eyeL)
                setNodeScaleZero(nodes.eyeR)
            }
            setNodeScaleZero(nodes.mouth)
        }

        Log.i(
            TAG,
            "Rig loaded: clips=${clipIndices.keys} faces=$faces",
        )
        return true
    }

    fun updateBackgroundColor(color: Color) {
        if (color == currentBgColor) return
        currentBgColor = color
        renderer?.let { r ->
            r.clearOptions = Renderer.ClearOptions().apply {
                clear = true
                clearColor = doubleArrayOf(
                    color.red.toDouble(),
                    color.green.toDouble(),
                    color.blue.toDouble(),
                    1.0,
                )
            }
        }
    }

    fun updateCameraFraming(crop: AvatarCrop) {
        if (crop != currentCrop) {
            currentCrop = crop
            if (debugCrop == null) {
                applyCameraFraming(crop)
            }
        }
    }

    private fun applyCameraFraming(crop: AvatarCrop) {
        val cam = camera ?: return
        val aspect = viewportWidth.toDouble() / viewportHeight.toDouble().coerceAtLeast(1.0)
        cam.setProjection(30.0, aspect, 0.1, 20.0, Camera.Fov.VERTICAL)
        val dz = cameraDollyOffsetZ.toDouble()
        when (crop) {
            AvatarCrop.FULL_BODY -> {
                // Feet at Y=0, crown at Y=1.21 -> centered full-body portrait with clean studio headroom.
                cam.lookAt(
                    0.0, 0.64, 2.48 + dz,
                    0.0, 0.60, 0.0,
                    0.0, 1.0, 0.0,
                )
            }
            AvatarCrop.BUST_CHAT -> {
                // Warm, fuller hip-up portrait anchored cleanly above the subtitle tray (balanced headroom).
                cam.lookAt(
                    0.0, 0.79, 1.94 + dz,
                    0.0, 0.76, 0.0,
                    0.0, 1.0, 0.0,
                )
            }
        }
    }

    fun resume() {
        isResumed = true
        lastFrameNanos = 0L
        if (!isDestroyed && engine != null) {
            Choreographer.getInstance().removeFrameCallback(this)
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun pause() {
        isResumed = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (isDestroyed || !isResumed) return
        Choreographer.getInstance().postFrameCallback(this)

        val rend = renderer ?: return
        val sc = swapChain ?: return
        val v = view ?: return
        if (uiHelper?.isReadyToRender != true) return

        val dtSec = if (lastFrameNanos == 0L) {
            1f / 60f
        } else {
            ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
        }
        lastFrameNanos = frameTimeNanos

        // Gentle 3D camera glide-in on enter once the first frame has been presented.
        if (renderedFrames >= 2 && cameraDollyOffsetZ > 0.0004f) {
            cameraDollyOffsetZ = damp(cameraDollyOffsetZ, 0f, 8.5f, dtSec)
            if (cameraDollyOffsetZ <= 0.0004f) cameraDollyOffsetZ = 0f
            applyCameraFraming(debugCrop ?: currentCrop)
        }

        val activeMode = debugMode ?: modeProvider()
        val activeExpr = debugExpression ?: expressionProvider()
        val activeProsody = debugEnergy?.let { e ->
            ProsodySnapshot(energy = e, pitchNorm = 0.28f * sin(lastFrameNanos / 2.2e8f), widthBias = 0.6f)
        } ?: prosodyAnalyzer.sample(dtSec = dtSec, nowNanos = frameTimeNanos)

        val frame = avatarEngine.step(
            dtSec = dtSec,
            mode = activeMode,
            expression = activeExpr,
            prosody = activeProsody,
            userMicLevel = micLevelProvider(),
        )
        applyRigPose(frame, dtSec)

        if (rend.beginFrame(sc, frameTimeNanos)) {
            rend.render(v)
            rend.endFrame()
            renderedFrames += 1
            if (renderedFrames == 2) {
                onFirstFrame()
            }
            if (renderedFrames == 1 || renderedFrames == 60) {
                Log.i(
                    TAG,
                    "Rendered frame #$renderedFrames mode=${frame.mode} t=${"%.2f".format(frame.timeSec)} " +
                        "armLU=${"%.2f".format(frame.armLU)} mouth=${"%.2f".format(frame.mouthOpen)}",
                )
            }
        }
    }

    private fun applyRigPose(frame: AvatarFrame, dtSec: Float) {
        val eng = engine ?: return
        val tm = eng.transformManager
        val anim = animator ?: return
        val dt = dtSec.coerceIn(1f / 240f, 0.05f)

        // 1. Select desired glTF clip with Thinking-exit hysteresis so brief blips between tool calls
        //    (or before the spoken answer begins) never cause a Thinking -> Idle -> Thinking glitch.
        if (frame.mode == AvatarMode.THINKING) {
            thinkingHoldRemainingSec = 0.55f
        } else if (thinkingHoldRemainingSec > 0f) {
            // Exit Thinking faster once real audible speech starts, otherwise hold through brief blips.
            val drainRate = if (frame.mode == AvatarMode.SPEAKING && frame.mouthOpen > 0.06f) 4.0f else 1.0f
            thinkingHoldRemainingSec = (thinkingHoldRemainingSec - dt * drainRate).coerceAtLeast(0f)
        }
        val effectiveThinking = frame.mode == AvatarMode.THINKING || thinkingHoldRemainingSec > 0f

        val oneShot = oneShotClipName
        val desiredClip = when {
            oneShot != null -> oneShot
            effectiveThinking -> "Thinking_Loop"
            else -> "Idle_Loop"
        }
        if (desiredClip != currClipName) {
            switchClip(desiredClip, isOneShot = (oneShot != null))
        }

        // 2. Advance clip playback & apply native Filament Animator + smoothstep cross-fade.
        //    Clips are authored at natural human speed, so all of them play at 1x.
        val dur = clipDurations[currClipName] ?: 2.4f
        if (currIsOneShot) {
            currClipTime += dt
            if (currClipTime >= dur) {
                currClipTime = dur
                oneShotClipName = null
            }
        } else {
            currClipTime = (currClipTime + dt) % dur
        }

        if (currClipIdx >= 0) {
            anim.applyAnimation(currClipIdx, currClipTime)
            if (prevClipIdx >= 0 && crossFadeElapsed < crossFadeSec) {
                crossFadeElapsed += dt
                val u = (crossFadeElapsed / crossFadeSec).coerceIn(0f, 1f)
                val smoothU = u * u * (3f - 2f * u)
                // Filament Animator.applyCrossFade(prevIdx, prevTime, alpha):
                // alpha=0.0 -> 100% previous clip, alpha=1.0 -> 100% current clip!
                val alpha = smoothU
                val prevDur = anim.getAnimationDuration(prevClipIdx).coerceAtLeast(0.1f)
                // Clamp one-shot end time (never wrap back to t=0 mid-crossfade -> zero scenario jump!).
                prevClipTime = if (prevIsOneShot) {
                    (prevClipTime + dt).coerceAtMost(prevDur)
                } else {
                    (prevClipTime + dt) % prevDur
                }
                anim.applyCrossFade(prevClipIdx, prevClipTime, alpha)
                if (crossFadeElapsed >= crossFadeSec) {
                    prevClipIdx = -1
                }
            }
            anim.updateBoneMatrices()
        }

        // 2b. Layer live 120 Hz head-first conversational motion:
        //     - Listening splits into two clear beats:
        //         1) Waiting (silent): calm upright posture, gentle ear-turn (+5.5° yaw, +2.8° roll), soft ear glow.
        //         2) Actively Hearing You (mic voice detected): leans in, turns glowing ear toward camera
        //            (+13.5° yaw, +7.5° roll), locks warm eye contact, and gives organic acknowledgment nods.
        //     - Speaking: prosody-driven head nods & tilts on top of the calm breathing base.
        val isOneShotActive = oneShot != null || (prevIsOneShot && crossFadeElapsed < crossFadeSec)
        val tgtLiveMask = if (isOneShotActive || effectiveThinking) 0f else 1f
        smLiveMask = damp(smLiveMask, tgtLiveMask, 5.0f, dt)
        val isListeningNow = !effectiveThinking && frame.mode == AvatarMode.LISTENING
        val tgtListenW = if (isListeningNow) smLiveMask else 0f
        val tgtSpeakW = if (!effectiveThinking && (frame.mode == AvatarMode.SPEAKING || frame.mouthOpen > 0.04f)) smLiveMask else 0f
        smListenW = damp(smListenW, tgtListenW, 5.5f, dt)
        smSpeakW = damp(smSpeakW, tgtSpeakW, 6.5f, dt)

        val mic = micLevelProvider().coerceIn(0f, 1f)
        val voiceRaw = if (isListeningNow) ((mic - 0.07f) / 0.26f).coerceIn(0f, 1f) else 0f
        val voiceRate = if (voiceRaw > smUserVoice) 10.0f else 1.6f
        smUserVoice = damp(smUserVoice, voiceRaw, voiceRate, dt)

        // Organic acknowledgment nods only while actively hearing the user speak.
        if (isListeningNow && smUserVoice > 0.25f) {
            listenNodCooldown = (listenNodCooldown - dt).coerceAtLeast(0f)
            if (listenNodElapsed < 0f && listenNodCooldown <= 0f) {
                listenNodElapsed = 0f
                listenNodAmpDeg = 4.5f + 2.0f * (0.5f + 0.5f * sin(frame.timeSec * 3.7f))
                listenNodCooldown = 2.4f + 1.0f * (0.5f + 0.5f * sin(frame.timeSec * 1.9f))
            }
        } else if (!isListeningNow) {
            listenNodCooldown = 1.2f
        }
        val listenNodDeg = if (listenNodElapsed >= 0f) {
            listenNodElapsed += dt
            val nodDur = 0.55f
            if (listenNodElapsed >= nodDur) {
                listenNodElapsed = -1f
                0f
            } else {
                listenNodAmpDeg * sin((listenNodElapsed / nodDur) * Math.PI.toFloat())
            }
        } else {
            0f
        }

        val mouth = frame.mouthOpen
        val listenTorsoPitch = 1.5f + 3.3f * smUserVoice
        val listenHeadPitch = 1.0f + 1.8f * smUserVoice + listenNodDeg
        val listenHeadYaw = 5.5f + 8.0f * smUserVoice
        val listenHeadRoll = 2.8f + 4.7f * smUserVoice

        val tgtTorsoPitch = (smListenW * listenTorsoPitch + smSpeakW * (1.8f + mouth * 2.2f)).coerceIn(-3f, 8f)
        val moodPitch = 4.5f * frame.empatheticW - 3.0f * frame.surprisedW - 1.5f * frame.happyW
        val tgtHeadPitch = (
            smListenW * listenHeadPitch +
                smSpeakW * (mouth * 5.0f + sin(frame.timeSec * 3.6f) * mouth * 3.5f + moodPitch)
            ).coerceIn(-10f, 14f)
        val saccadeYawWeight = 1f - smListenW * (0.45f + 0.50f * smUserVoice)
        val tgtHeadYaw = (
            smListenW * listenHeadYaw +
                smLiveMask * saccadeYawWeight * frame.eyeOx * 0.85f
            ).coerceIn(-10f, 16f)
        val tgtHeadRoll = (
            smListenW * listenHeadRoll +
                smSpeakW * (-frame.headTiltRad * RAD_TO_DEG_3D * 1.1f)
            ).coerceIn(-10f, 11f)

        smTorsoPitch = damp(smTorsoPitch, tgtTorsoPitch, 6.0f, dt)
        smHeadPitch = damp(smHeadPitch, tgtHeadPitch, 7.5f, dt)
        smHeadYaw = damp(smHeadYaw, tgtHeadYaw, 5.5f, dt)
        smHeadRoll = damp(smHeadRoll, tgtHeadRoll, 5.8f, dt)

        if (kotlin.math.abs(smTorsoPitch) > 0.05f) {
            composeAdditiveLocalRot(tm, torsoEntity, rxDeg = smTorsoPitch, ryDeg = 0f, rzDeg = 0f)
        }
        if (kotlin.math.abs(smHeadPitch) > 0.05f || kotlin.math.abs(smHeadYaw) > 0.05f || kotlin.math.abs(smHeadRoll) > 0.05f) {
            composeAdditiveLocalRot(
                tm,
                neckEntity,
                rxDeg = smHeadPitch * NECK_SHARE,
                ryDeg = smHeadYaw * NECK_SHARE,
                rzDeg = smHeadRoll * NECK_SHARE,
            )
            val skull = 1f - NECK_SHARE
            composeAdditiveLocalRot(tm, headEntity, rxDeg = smHeadPitch * skull, ryDeg = smHeadYaw * skull, rzDeg = smHeadRoll * skull)
        }

        // 3. Layer live 120 Hz AvatarEngine eye saccades, gaze aversion, blinks, & Happy ^ ^ swaps on top!
        //    - Listening (active voice): locks warm eye contact back on the user while turning an ear in.
        //    - Thinking: slightly narrowed eyes + a glance up and away, synced to Thinking_Loop.
        smThinkW = damp(smThinkW, if (effectiveThinking) 1f else 0f, 5.5f, dt)
        val isWaveHappy = currClipName == "Wave_Hello" && currClipTime in 0.25f..(dur - 0.60f)
        val face = when {
            effectiveThinking -> Face.NEUTRAL
            isWaveHappy -> Face.HAPPY
            else -> Face.of(frame.face)
        }
        val isSpeaking = frame.mode == AvatarMode.SPEAKING || frame.mouthOpen > 0.03f
        val listenEyeLock = smListenW * smUserVoice
        // Both eyes narrow together in Thinking: LED eyes of different heights read as a broken display.
        val thinkFocusScaleY = 1f - 0.10f * smThinkW
        val speechEyePulse = 1f + (if (isSpeaking) frame.mouthOpen * 0.12f else 0f) + listenEyeLock * 0.07f
        val blinkScaleY = (frame.eyeSy * speechEyePulse * thinkFocusScaleY).coerceIn(0.06f, 1.24f)
        val eyeScaleX = (frame.eyeSx * (1f + (if (isSpeaking) frame.mouthOpen * 0.05f else 0f) + listenEyeLock * 0.04f))
            .coerceIn(0.85f, 1.24f)

        val eyeWanderMask = 1f - 0.85f * listenEyeLock
        val earTurnCounterGaze = -0.0045f * smListenW * (0.35f + 0.65f * smUserVoice)
        val baseEyeShiftX = frame.eyeOx * 0.0014f * eyeWanderMask + earTurnCounterGaze
        val baseEyeShiftY = -frame.eyeOy * 0.0011f * eyeWanderMask

        // Thinking glances up and away, holds, then comes back to the user, twice per loop. The eyes stay
        // well inside the visor.
        val thinkPhase = if (dur > 0.1f) (currClipTime / dur) * (2f * Math.PI.toFloat()) else 0f
        smThinkAway = damp(smThinkAway, if (sin(thinkPhase * 2f) > -0.45f) 1f else 0f, 7.0f, dt)
        val thinkGazeX = 0.0045f * smThinkAway
        val thinkGazeY = 0.0010f + 0.0040f * smThinkAway
        // Point_Card opens with a glance at the cards below: the eyes get there before the head does,
        // then return to the user while the hand still points.
        val looksAtCard = currClipName == "Point_Card" && currClipTime < 1.4f
        smCardGaze = damp(smCardGaze, if (looksAtCard) 1f else 0f, 9.0f, dt)
        // Unsure looks aside and up a little; concerned looks down.
        val moodGazeX = 0.0060f * frame.unsureW
        val moodGazeY = 0.0035f * frame.unsureW - 0.0020f * frame.empatheticW
        val restGazeX = (baseEyeShiftX + moodGazeX) * (1f - smCardGaze) - 0.0060f * smCardGaze
        val restGazeY = (baseEyeShiftY + moodGazeY) * (1f - smCardGaze) - 0.0075f * smCardGaze
        val eyeShiftX = (restGazeX * (1f - smThinkW) + thinkGazeX * smThinkW).coerceIn(-0.013f, 0.013f)
        val eyeShiftY = (restGazeY * (1f - smThinkW) + thinkGazeY * smThinkW).coerceIn(-0.010f, 0.010f)

        // Slide along the curved visor instead of a flat plane, so neither eye sinks in or pokes through the glass.
        val eyeDepth = eyeShiftX * VISOR_SLOPE_AT_EYE

        for ((candidate, nodes) in faces) {
            if (candidate == face) {
                composeLocalDelta(tm, nodes.eyeL, eyeShiftX, eyeShiftY, eyeDepth, eyeScaleX, blinkScaleY, 1f)
                composeLocalDelta(tm, nodes.eyeR, eyeShiftX, eyeShiftY, -eyeDepth, eyeScaleX, blinkScaleY, 1f)
            } else {
                setNodeScaleZero(nodes.eyeL)
                setNodeScaleZero(nodes.eyeR)
            }
        }

        // 4. Layer the face's live 120 Hz mouth driven by PcmProsodyAnalyzer (hidden when silent or Thinking).
        val liveOpen = when {
            effectiveThinking -> 0f
            frame.mouthOpen > 0.025f -> frame.mouthOpen
            frame.mode == AvatarMode.SPEAKING -> 0.16f + 0.32f * (sin(frame.timeSec * 10.5f) * 0.5f + 0.5f)
            else -> 0f
        }
        for ((candidate, nodes) in faces) {
            if (candidate == face && liveOpen > 0.02f) {
                val sx = (0.68f + 0.46f * frame.mouthWide).coerceIn(0.55f, 1.25f)
                // A closed frown or wavy line squashed flat would read as the neutral mouth.
                val sy = (face.restingMouth + (1.15f - face.restingMouth) * liveOpen).coerceIn(0.18f, 1.20f)
                composeLocalDelta(tm, nodes.mouth, eyeShiftX * 0.7f, eyeShiftY * 0.4f, 0f, sx, sy, 1f)
            } else {
                setNodeScaleZero(nodes.mouth)
            }
        }

        // 5. Independent Deep-Ruby Highlights + Localized Point-Light Halo:
        //    - Thinking: Mat_BadgeCore & badge point-light pulse in deep ruby red (chest icon stays stationary).
        //    - Listening: Mat_EarAccent & ear point-lights pulse calmly when waiting and surge bright when hearing you.
        //    - Idle / Speaking: both stay calm in their natural crimson material.
        val isThinking = effectiveThinking
        val isListening = !effectiveThinking && frame.mode == AvatarMode.LISTENING

        val tgtBadgeGlow = if (isThinking) {
            val pulse = 0.5f + 0.5f * sin(frame.timeSec * 4.8f)
            0.55f + 0.45f * pulse
        } else {
            0f
        }
        val tgtEarGlow = if (isListening) {
            val calmPulse = 0.28f + 0.14f * (0.5f + 0.5f * sin(frame.timeSec * 2.2f))
            val activeBoost = 0.58f * smUserVoice + 0.28f * mic
            (calmPulse + activeBoost).coerceIn(0f, 1.20f)
        } else {
            0f
        }
        smBadgeGlow = damp(smBadgeGlow, tgtBadgeGlow, 8.0f, dt)
        smEarGlow = damp(smEarGlow, tgtEarGlow, 9.0f, dt)

        // High-saturation deep-ruby emissive (near-zero G/B preserves rich red under AgX while driving bloom).
        val coreR = 4.5f * smBadgeGlow
        val coreG = 0.02f * smBadgeGlow
        val coreB = 0.01f * smBadgeGlow
        for (mi in badgeCoreMaterials) {
            mi.setParameter("emissiveFactor", coreR, coreG, coreB)
        }
        val ringR = 2.4f * smBadgeGlow
        val ringG = 0.02f * smBadgeGlow
        val ringB = 0.01f * smBadgeGlow
        for (mi in badgeRingMaterials) {
            mi.setParameter("emissiveFactor", ringR, ringG, ringB)
        }
        val earR = 4.5f * smEarGlow
        val earG = 0.02f * smEarGlow
        val earB = 0.01f * smEarGlow
        for (mi in earMaterials) {
            mi.setParameter("emissiveFactor", earR, earG, earB)
        }

        // Update localized ruby-red point lights (scaled to compete with the 164k lux studio key+IBL).
        val lm = eng.lightManager
        if (badgeLightEntity != 0 && lm.hasComponent(badgeLightEntity)) {
            val li = lm.getInstance(badgeLightEntity)
            lm.setIntensity(li, 14_000f * smBadgeGlow)
            if (smBadgeGlow > 0.005f && badgeCoreEntity != 0 && torsoEntity != 0 &&
                tm.hasComponent(badgeCoreEntity) && tm.hasComponent(torsoEntity)
            ) {
                tm.getWorldTransform(tm.getInstance(badgeCoreEntity), scratchCurr)
                val bx = scratchCurr[12]
                val by = scratchCurr[13]
                val bz = scratchCurr[14]
                tm.getWorldTransform(tm.getInstance(torsoEntity), scratchDelta)
                var fx = scratchDelta[8]
                var fy = scratchDelta[9]
                var fz = scratchDelta[10]
                val fLen = kotlin.math.sqrt(fx * fx + fy * fy + fz * fz).coerceAtLeast(1e-4f)
                fx /= fLen; fy /= fLen; fz /= fLen
                lm.setPosition(li, bx + fx * 0.038f, by + fy * 0.038f, bz + fz * 0.038f)
            }
        }
        fun updateEarLight(lightEntity: Int, earEntity: Int) {
            if (lightEntity == 0 || !lm.hasComponent(lightEntity)) return
            val li = lm.getInstance(lightEntity)
            lm.setIntensity(li, 11_000f * smEarGlow)
            if (smEarGlow > 0.005f && earEntity != 0 && headEntity != 0 &&
                tm.hasComponent(earEntity) && tm.hasComponent(headEntity)
            ) {
                tm.getWorldTransform(tm.getInstance(earEntity), scratchCurr)
                val ex = scratchCurr[12]
                val ey = scratchCurr[13]
                val ez = scratchCurr[14]
                tm.getWorldTransform(tm.getInstance(headEntity), scratchDelta)
                var dx = ex - scratchDelta[12]
                var dy = ey - scratchDelta[13]
                var dz = ez - scratchDelta[14]
                val dLen = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-4f)
                dx /= dLen; dy /= dLen; dz /= dLen
                lm.setPosition(li, ex + dx * 0.035f, ey + dy * 0.035f, ez + dz * 0.035f)
            }
        }
        updateEarLight(earLightLEntity, earRedLEntity)
        updateEarLight(earLightREntity, earRedREntity)
    }

    /** Multiplies a small additive local rotation on top of the Animator's current transform for [entity]. */
    private fun composeAdditiveLocalRot(
        tm: com.google.android.filament.TransformManager,
        entity: Int,
        rxDeg: Float,
        ryDeg: Float,
        rzDeg: Float,
    ) {
        if (entity == 0 || !tm.hasComponent(entity)) return
        val inst = tm.getInstance(entity)
        tm.getTransform(inst, scratchCurr)
        GlMatrix.setIdentityM(scratchDelta, 0)
        if (ryDeg != 0f) GlMatrix.rotateM(scratchDelta, 0, ryDeg, 0f, 1f, 0f)
        if (rxDeg != 0f) GlMatrix.rotateM(scratchDelta, 0, rxDeg, 1f, 0f, 0f)
        if (rzDeg != 0f) GlMatrix.rotateM(scratchDelta, 0, rzDeg, 0f, 0f, 1f)
        GlMatrix.multiplyMM(scratchOut, 0, scratchCurr, 0, scratchDelta, 0)
        tm.setTransform(inst, scratchOut)
    }

    private fun setNodeScaleZero(entity: Int) {
        if (entity == 0) return
        val eng = engine ?: return
        val rest = restMatrices[entity] ?: return
        val tm = eng.transformManager
        if (!tm.hasComponent(entity)) return
        GlMatrix.setIdentityM(scratchDelta, 0)
        GlMatrix.scaleM(scratchDelta, 0, 0f, 0f, 0f)
        GlMatrix.multiplyMM(scratchOut, 0, rest, 0, scratchDelta, 0)
        tm.setTransform(tm.getInstance(entity), scratchOut)
    }

    private fun composeLocalDelta(
        tm: com.google.android.filament.TransformManager,
        entity: Int,
        tx: Float,
        ty: Float,
        tz: Float,
        sx: Float,
        sy: Float,
        sz: Float,
    ) {
        if (entity == 0) return
        val rest = restMatrices[entity] ?: return
        if (!tm.hasComponent(entity)) return

        GlMatrix.setIdentityM(scratchDelta, 0)
        if (tx != 0f || ty != 0f || tz != 0f) {
            GlMatrix.translateM(scratchDelta, 0, tx, ty, tz)
        }
        if (sx != 1f || sy != 1f || sz != 1f) {
            GlMatrix.scaleM(scratchDelta, 0, sx, sy, sz)
        }
        GlMatrix.multiplyMM(scratchOut, 0, rest, 0, scratchDelta, 0)
        tm.setTransform(tm.getInstance(entity), scratchOut)
    }

    fun destroy() {
        if (isDestroyed) return
        isDestroyed = true
        Choreographer.getInstance().removeFrameCallback(this)

        uiHelper?.renderCallback = null
        uiHelper?.detach()
        uiHelper = null
        displayHelper?.detach()
        displayHelper = null

        val eng = engine ?: return
        val sc = scene
        asset?.let { loaded ->
            sc?.removeEntities(loaded.entities)
            assetLoader?.destroyAsset(loaded)
        }
        asset = null
        resourceLoader?.destroy()
        resourceLoader = null
        assetLoader?.destroy()
        assetLoader = null
        materialProvider?.destroyMaterials()
        materialProvider?.destroy()
        materialProvider = null

        indirectLight?.let {
            sc?.indirectLight = null
            eng.destroyIndirectLight(it)
        }
        indirectLight = null

        lightEntities.forEach { entity ->
            sc?.remove(entity)
            eng.destroyEntity(entity)
            EntityManager.get().destroy(entity)
        }
        lightEntities.clear()

        swapChain?.let { eng.destroySwapChain(it) }
        swapChain = null
        colorGrading?.let {
            view?.colorGrading = null
            eng.destroyColorGrading(it)
        }
        colorGrading = null
        view?.let { eng.destroyView(it) }
        view = null
        sc?.let { eng.destroyScene(it) }
        scene = null
        renderer?.let { eng.destroyRenderer(it) }
        renderer = null
        if (cameraEntity != 0) {
            eng.destroyCameraComponent(cameraEntity)
            EntityManager.get().destroy(cameraEntity)
            cameraEntity = 0
        }
        camera = null
        eng.destroy()
        engine = null
        restMatrices.clear()
        badgeRingMaterials.clear()
        badgeCoreMaterials.clear()
        earMaterials.clear()
    }
}

/** One set of eyes and mouth in `jarvis_3d.glb`: `Eye_<node>_L`, `Eye_<node>_R` and `Mouth_<node>`.
 * [restingMouth] is the mouth's height while barely open, as a share of its full height. */
private enum class Face(val node: String, val restingMouth: Float) {
    NEUTRAL("Neutral", 0.20f),
    HAPPY("Happy", 0.30f),
    CONCERNED("Concerned", 0.65f),
    SURPRISED("Surprised", 0.45f),
    UNSURE("Unsure", 0.75f),
    ;

    companion object {
        fun of(expression: AvatarExpression): Face = when (expression) {
            AvatarExpression.HAPPY -> HAPPY
            AvatarExpression.EMPATHETIC -> CONCERNED
            AvatarExpression.SURPRISED -> SURPRISED
            AvatarExpression.UNSURE -> UNSURE
            AvatarExpression.NEUTRAL, AvatarExpression.CURIOUS, AvatarExpression.FOCUSED -> NEUTRAL
        }
    }
}

private data class FaceNodes(val eyeL: Int, val eyeR: Int, val mouth: Int)
