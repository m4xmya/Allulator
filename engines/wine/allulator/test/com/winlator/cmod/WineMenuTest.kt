package com.winlator.cmod

import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.Spinner
import androidx.preference.PreferenceManager
import com.allulator.core.Setting
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskInput
import com.allulator.core.Progress
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.KeyValueSet
import com.winlator.cmod.inputcontrols.InputControlsManager
import com.winlator.cmod.renderer.GPUImage
import com.winlator.cmod.widget.InputControlsView
import com.winlator.cmod.widget.TouchpadView
import com.winlator.cmod.widget.VulkanRendererControls
import com.winlator.cmod.widget.WinlatorHUD
import com.winlator.cmod.widget.XServerRendererView
import com.winlator.cmod.winhandler.WinHandler
import com.winlator.cmod.xserver.Drawable
import com.winlator.cmod.xserver.ScreenInfo
import com.winlator.cmod.xserver.Window
import com.winlator.cmod.xserver.XServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowActivity
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter.from
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

/** Pictures of the X server, without their memory. */
@Implements(value = Drawable::class, isInAndroidSdk = false)
class ShadowDrawable {
    @Implementation fun allocate(width: Int, height: Int, format: Int): Long = 1
    @Implementation fun lockBuffer(ahb: Long): ByteBuffer = ByteBuffer.allocateDirect(4 shl 20)
    companion object {
        @Implementation @JvmStatic fun __staticInitializer__() = Unit
        @Implementation @JvmStatic fun fillRect(x: Short, y: Short, width: Short, height: Short, color: Int, stride: Short, ahb: Long) = Unit
    }
}

/** The window of a game, with a say in what draws it. */
@Implements(value = XServerDisplayActivity::class, isInAndroidSdk = false)
class ShadowGameWindow : ShadowActivity() {
    @Implementation fun isDisplayXEffectComposerActive() = direct
    companion object { var direct = false }
}

/** The menu over a running Windows game: every switch of the engine's own side menu has its row, and the row works it. */
@Config(shadows = [ShadowDrawable::class, ShadowGameWindow::class])
class WineMenuTest : WineTest() {
    /** What draws the game, as far as its settings go. */
    private class Picture(activity: XServerDisplayActivity, server: XServer) : XServerRendererView(activity, server), VulkanRendererControls {
        val now = HashMap<String, Any>()
        private var full = false
        private var stretch = 0
        private var maker = "lsfg"
        private var added = false
        private var changed: Runnable? = null
        override fun onPause() = Unit
        override fun onResume() = Unit
        override fun onDestroy() = Unit
        override fun toggleFullscreen() { full = !full }
        override fun isFullscreen() = full
        override fun isIntegerScaling() = stretch == 2
        override fun setCursorVisible(visible: Boolean) { now["cursor"] = visible }
        override fun setScreenOffsetYRelativeToCursor(relative: Boolean) = Unit
        override fun setMagnifierZoom(zoom: Float) = Unit
        override fun getMagnifierZoom() = 1f
        override fun setUnviewableWMClasses(vararg classes: String?) = Unit
        override fun addDirectContent(windowId: Int, drawable: Drawable?, gpuImage: GPUImage?) = Unit
        override fun nativeRemoveDirectContent(windowId: Int, pixmapId: Int) = Unit
        override fun nativeSetCompositeRedirected(windowId: Int, redirected: Boolean) = Unit
        override fun nativeCompositeRedirect(srcDrawableId: Int, dstDrawableId: Int, dstX: Short, dstY: Short) = Unit
        override fun onUpdateWindowContentDirect(window: Window?, drawable: Drawable?) = Unit
        override fun onUpdateWindowContentDirect(window: Window?, drawable: Drawable?, xOff: Short, yOff: Short) = Unit
        override fun onPointerMove(x: Short, y: Short) = Unit
        override fun requestRender() = Unit
        override fun queueEvent(action: Runnable?) = Unit
        override fun onSurfaceChanged(width: Int, height: Int) = Unit
        override fun forceCleanup() = Unit
        override fun setFpsWindowId(windowId: Int) = Unit
        override fun setPipMode(pipMode: Boolean) = Unit
        override fun setFrameRating(frameRating: Any?) = Unit
        override fun setFpsLimit(fps: Int) { now["limit"] = fps }
        override fun getFpsLimit() = now["limit"] as? Int ?: 0
        override fun setFilterMode(mode: Int) { now["filter"] = mode }
        override fun setPostFXMode(mode: Int) { now["effect"] = mode }
        override fun setStretchMode(mode: Int) { stretch = mode }
        override fun setSharpness(sharpness: Float) { now["sharpness"] = sharpness }
        override fun setFrameGenerationEngine(engine: String) { maker = engine }
        override fun getFrameGenerationEngine() = maker
        override fun setFrameGenerationConfig(enabled: Boolean, cachePath: String?, multiplier: Int, targetRate: Int, flowScalePercent: Int, refreshRate: Float) = Unit
        override fun setFrameGenerationEnabled(enabled: Boolean): Boolean { added = enabled; changed?.run(); return true }
        override fun setFrameGenerationSettings(multiplier: Int, targetRate: Int, flowScalePercent: Int) { now["frames"] = listOf(multiplier, targetRate, flowScalePercent) }
        override fun getFrameGenerationMultiplier() = (now["frames"] as? List<*>)?.get(0) as? Int ?: 2
        override fun getFrameGenerationTargetRate() = (now["frames"] as? List<*>)?.get(1) as? Int ?: 0
        override fun getFrameGenerationFlowScale() = (now["frames"] as? List<*>)?.get(2) as? Int ?: 70
        override fun isFrameGenerationEnabled() = added
        override fun isFrameGenerationRequested() = added
        override fun getGeneratedFrameCount() = 0L
        override fun setOnFrameGenerationStateChangedListener(listener: Runnable?) { changed = listener }
    }

    private lateinit var game: XServerDisplayActivity
    private lateinit var picture: Picture
    private lateinit var menu: WineMenu
    private lateinit var shortcut: Shortcut
    private lateinit var key: String

    private fun idle(ms: Long = 1000) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    /** The window of a running game, without the game: made the way onCreate and setupUI do it. */
    @Before fun window() {
        ShadowGameWindow.direct = false
        val ref = add(exe(File(storage, "Games/Hollow/hollow.exe")), "Hollow").also { key = it.key }
        shortcut = WineLibrary.open(ctx, ref.key)!!
        game = Robolectric.buildActivity(XServerDisplayActivity::class.java).get()
        game.setTheme(R.style.AppThemeFullscreen)
        fun put(name: String, value: Any?) = ReflectionHelpers.setField(game, name, value)
        fun call(name: String, vararg p: ReflectionHelpers.ClassParameter<*>) = ReflectionHelpers.callInstanceMethod<Any?>(game, name, *p)
        val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
        put("preferences", prefs)
        put("container", shortcut.container)
        put("shortcut", shortcut)
        game.setContentView(R.layout.xserver_display_activity)
        put("drawerLayout", game.findViewById(R.id.DrawerLayout))
        val server = XServer(ScreenInfo("1280x720"), "egl", KeyValueSet())
        put("xServer", server)
        put("winHandler", WinHandler(game))
        picture = Picture(game, server)
        server.xServerView = picture
        put("xServerView", picture)
        val layouts = InputControlsManager(ctx).also { it.getProfiles(true) }
        put("inputControlsManager", layouts)
        val wait = Handler(Looper.getMainLooper())
        put("touchpadView", TouchpadView(game, server, wait, Runnable {}))
        put("inputControlsView", InputControlsView(game, wait, Runnable {}).also { it.setXServer(server) })
        layouts.createProfile("Mine")
        put("displayxConfig", KeyValueSet())
        put("graphicsDriverConfig", hashMapOf("version" to "", "presentMode" to "mailbox"))
        call("wireSidebarListeners", from(Boolean::class.javaPrimitiveType, true))
        menu = WineMenu.attach(game)
        put("modernSidebar", menu)
        call("setupSidebarHudControls")
        call("setupSidebarGraphicsControls")
        call("setupSidebarInputControls")
        TouchButtons.controller = { controller }
        start()
        menu.ready()
        game.windowManager.addView(game.window.decorView, game.window.attributes)   // some of the old menu's parts wait for the window
        idle()
    }

    private var controller = false
    private val realController = TouchButtons.controller
    @After fun realControllers() { TouchButtons.controller = realController }

    /** What the window does with the buttons on the screen when a game starts. */
    private fun start() { ReflectionHelpers.callInstanceMethod<Any?>(game, "readTouchButtons") }
    private fun connect(on: Boolean) { controller = on; game.padsChanged(); idle() }
    private val buttons get() = game.inputControlsView
    private fun seen() = buttons.visibility == View.VISIBLE && buttons.profile != null && buttons.isShowTouchscreenControls

    private fun rows(from: List<Setting> = menu.sections().flatMap { it.items }): Map<String, Setting> = from.associateBy { it.key }
    private fun page(key: String) = rows((rows()[key] as Setting.Page).sections.read(game).flatMap { it.items })
    private fun choose(key: String, value: String) { (rows()[key] as Setting.Choice).set.set(value); idle() }
    private fun turn(key: String, on: Boolean) { (rows()[key] as Setting.Toggle).set.set(on); idle() }
    private fun slide(key: String, value: Int) { (rows()[key] as Setting.Range).set.set(value); idle() }
    private fun value(key: String) = (rows()[key] as Setting.Choice).value

    /** The row for each control of the old side menu. A control that is not here fails the test below. */
    private val rowOf = mapOf(
        R.id.SPFrameGenEngine to "frameGen", R.id.SWEnableFrameGen to "frameGen", R.id.SPFrameGenMode to "frameGenTargetRate",
        R.id.SPFrameGenMultiplier to "frameGenMultiplier", R.id.SPFrameGenQuality to "frameGenFlowScale",
        R.id.SWEnableFSR to "rendererFilterMode", R.id.SPUpscalerMode to "rendererFilterMode", R.id.SBSharpness to "graphicsSharpness",
        R.id.SPPostFXMode to "graphicsPostFXMode", R.id.SPReshadeEffect to "reshade", R.id.SBReshadeStrength to "reshadeStrength",
        R.id.BTItemPipMode to "pip", R.id.BTItemToggleFullscreen to "fullscreenStretched", R.id.BTItemMagnifier to "magnifier", R.id.BTItemSoftStretch to "fullscreenStretched",
        R.id.SPInputControlsProfile to "controlsProfile", R.id.BTInputControlsSettings to "controlsEdit", R.id.SBControlsOpacity to "win_overlay_opacity",
        R.id.SWShowTouchscreenControls to "touchShown", R.id.SWEnableTouchscreenTimeout to "win_touchscreen_timeout_enabled", R.id.SWEnableTouchscreenHaptics to "win_touchscreen_haptics_enabled",
        R.id.SWRelativeMouse to "enableRelativeMouse", R.id.SWHideCursor to "hideCursor", R.id.SWDisableMouse to "disableMouse",
        R.id.BTSubKeyboard to "keyboard", R.id.BTSubVibration to "vibration", R.id.SWHudMaster to "hudMode", R.id.SPHudStyle to "hudMode",
        R.id.SBHudScale to "hudScale", R.id.SBHudAlpha to "hudAlpha", R.id.BTResetHud to "hudReset", R.id.BTItemLogs to "log", R.id.BTTaskNewTask to "programNew",
        R.id.SPNativeFPS to "nativeFpsLimit",
    )
    /** One row, or one page, for all of them; or never shown by the engine either. */
    private val elsewhere = setOf(R.id.CBHudFps, R.id.CBHudGpu, R.id.CBHudCpuRam, R.id.CBHudRam, R.id.CBHudBattTemp, R.id.CBHudRenderer, R.id.SPColorMode, R.id.BTSaveGraphicsPreset)

    /** Only for the engine's other way to draw, where they are rows of their own: theOtherWayToDrawHasItsOwnRows. */
    private val direct = mapOf(R.id.CBEffectHDR to "effect_hdr", R.id.CBEffectVivid to "effect_vivid", R.id.CBEffectFilmic to "effect_filmic",
        R.id.CBEffectGameClarity to "effect_gameclarity", R.id.CBEffectAnime to "effect_anime", R.id.CBEffectCRT to "effect_crt", R.id.SPTonemapCurve to "toneCurve",
        R.id.SBTonemapExposure to "toneExposure", R.id.SBTonemapContrast to "toneContrast", R.id.SBTonemapSaturation to "toneSaturation", R.id.SBTonemapGamma to "toneGamma")

    @Test fun theOtherWayToDrawHasItsOwnRows() {
        assertFalse("colours" in rows())
        ShadowGameWindow.direct = true
        assertFalse("graphicsPostFXMode" in rows())
        assertFalse("graphicsSharpness" in rows())
        choose("rendererFilterMode", "3")
        assertEquals("3", value("rendererFilterMode"))
        slide("graphicsSharpness", 80)
        assertEquals(80, (rows()["graphicsSharpness"] as Setting.Range).value)
        assertEquals(3, Shortcut(shortcut.container, shortcut.file).rendererFilterMode)
        val effects = page("screenEffects")
        val colours = page("colours")
        assertEquals(15, effects.size)
        for ((id, row) in direct) assertTrue(game.resources.getResourceEntryName(id), row in effects || row in colours)
        (effects["effect_crt"] as Setting.Toggle).set.set(true)
        (page("screenEffects")["effect_hdr"] as Setting.Toggle).set.set(true)
        assertEquals("hdr;crt", Shortcut(shortcut.container, shortcut.file).getExtra("screenEffects"))
        assertEquals("2 on", (rows()["screenEffects"] as Setting.Page).value)
        (colours["toneContrast"] as Setting.Range).set.set(120)
        (page("colours")["toneSwap"] as Setting.Toggle).set.set(true)
        assertEquals(1.2f, game.tonemapContrast)
        assertTrue(game.tonemapInvertColors)
        (page("colours")["toneReset"] as Setting.Action).run.run(game)
        assertEquals(1f, game.tonemapContrast)
        assertFalse(game.tonemapInvertColors)
    }

    @Test fun everyOldControlHasItsRow() {
        ShadowLossless.status = com.winlator.cmod.lsfg.LosslessScaling.STATUS_OK
        choose("hudMode", "2")
        choose("frameGen", "lsfg")
        choose("frameGenTargetRate", "1")
        choose("rendererFilterMode", "3")
        choose("reshade", "2")
        choose("controlsProfile", "1")
        val rows = rows()
        val missing = ArrayList<String>()
        fun look(view: View) {
            val control = view is CompoundButton || view is Spinner || view is com.winlator.cmod.widget.SeekBar || view is android.widget.SeekBar || view.hasOnClickListeners()
            if (control && view.id != View.NO_ID && view.id !in elsewhere && view.id !in direct) {
                val row = rowOf[view.id]
                if (row == null || row !in rows) missing += game.resources.getResourceEntryName(view.id)
            } else if (view is ViewGroup) for (i in 0 until view.childCount) look(view.getChildAt(i))
        }
        for (panel in listOf(R.id.LLSubGraphics, R.id.LLSubScreen, R.id.LLSubInput, R.id.LLSubFPS, R.id.LLSubTaskManager)) look(game.findViewById(panel))
        assertEquals(emptyList<String>(), missing)
        for (key in listOf("nativeFpsLimit", "nativeFpsLimitOwn", "aspectFrameMode", "programs", "run")) assertTrue(key, key in rows)
        assertEquals(11, page("hudShow").size)
    }

    @Test fun theLimitIsUnderPerformance() {
        val at = menu.sections().filter { part -> part.items.any { it.key == "nativeFpsLimit" } }
        assertEquals(listOf(com.allulator.core.Topic.PERFORMANCE), at.map { it.topic })
    }

    @Test fun theOverlayFollowsTheAppUntilTheGameHasItsOwn() {
        // The old list says its choice by itself when it is drawn for the first time
        val style = game.findViewById<Spinner>(R.id.SPHudStyle)
        style.onItemSelectedListener!!.onItemSelected(style, null, style.selectedItemPosition, 0)
        assertEquals("", Shortcut(shortcut.container, shortcut.file).getExtra("hudMode"))
        choose("hudMode", "0")
        assertEquals("0", Shortcut(shortcut.container, shortcut.file).getExtra("hudMode"))
        choose("hudMode", "2")
        assertEquals("2", Shortcut(shortcut.container, shortcut.file).getExtra("hudMode"))
    }

    @Test fun rowsComeAndGoLikeTheSwitches() {
        assertFalse("frameGenFlowScale" in rows())
        assertFalse("graphicsSharpness" in rows())
        choose("hudMode", "0")
        assertFalse("hudShow" in rows())
        choose("touchButtons", "off")
        assertFalse("controlsProfile" in rows())
        assertFalse("controlsEdit" in rows())
        choose("rendererFilterMode", "2")
        assertTrue("graphicsSharpness" in rows())
    }

    @Test fun pictureRowsApplyAndAreKept() {
        choose("rendererFilterMode", "3")
        assertEquals(3, picture.now["filter"])
        assertEquals("3", value("rendererFilterMode"))
        assertEquals(3, Shortcut(shortcut.container, shortcut.file).rendererFilterMode)
        slide("graphicsSharpness", 80)
        assertEquals(.8f, picture.now["sharpness"])
        choose("rendererFilterMode", "0")
        assertEquals(0, Shortcut(shortcut.container, shortcut.file).rendererFilterMode)
        choose("graphicsPostFXMode", "2")
        assertEquals(2, picture.now["effect"])
        choose("nativeFpsLimit", "45")
        assertEquals(45, picture.now["limit"])
        assertEquals("45", Shortcut(shortcut.container, shortcut.file).getExtra("nativeFpsLimit"))
        assertFalse((rows()["nativeFpsLimitOwn"] as Setting.Task).run.run(ctx, TaskInput("fast", null), Progress.None).ok)
        assertTrue((rows()["nativeFpsLimitOwn"] as Setting.Task).run.run(ctx, TaskInput(" 37 ", null), Progress.None).ok)
        idle()
        assertEquals(37, picture.now["limit"])
        assertEquals("37", value("nativeFpsLimit"))
    }

    @Test fun theShapeIsKeptForTheNextStart() {
        choose("fullscreenStretched", "3")
        assertTrue(picture.isIntegerScaling)
        assertEquals("3", WineBridge.gameSettings(ctx, game(key)).flatMap { it.items }.filterIsInstance<Setting.Choice>().first { it.key == "fullscreenStretched" }.value)
        choose("fullscreenStretched", "1")
        assertTrue(picture.isFullscreen)
        assertEquals("1", shortcut.getExtra("fullscreenStretched"))
        choose("aspectFrameMode", "1")   // side bars need room at the sides
        assertFalse(picture.isFullscreen)
        assertEquals("0", shortcut.getExtra("fullscreenStretched"))
        assertEquals("1", shortcut.getExtra("aspectFrameMode"))
        shortcut.putExtra(WineMenu.SHAPE, "3")
        menu.ready()
        assertEquals("3", value("fullscreenStretched"))
    }

    @Test fun addedFramesNeedTheirFile() {
        val refused = runCatching { choose("frameGen", "lsfg") }.exceptionOrNull()
        assertTrue(refused is IllegalArgumentException)
        assertFalse(picture.isFrameGenerationEnabled)
        assertEquals("0", value("frameGen"))
        for (maker in listOf("wfg", "zerofg")) {   // these need no file
            choose("frameGen", maker)
            assertEquals(maker, picture.frameGenerationEngine)
            assertTrue(picture.isFrameGenerationEnabled)
            assertEquals(maker, value("frameGen"))
            assertEquals(listOf("1", maker), listOf(shortcut.getExtra("frameGen"), shortcut.getExtra("frameGenEngine")))
        }
        choose("frameGenFlowScale", "3")
        assertEquals("100", shortcut.getExtra("frameGenFlowScale"))
    }

    @Test fun addedFramesCanBeTurnedOffAgain() {
        choose("frameGen", "zerofg")
        choose("frameGen", "0")
        assertFalse(picture.isFrameGenerationEnabled)
        assertEquals("0", shortcut.getExtra("frameGen"))
        assertFalse("frameGenFlowScale" in rows())
    }

    @Test fun everyEffectIsKept() {
        for (effect in (rows()["graphicsPostFXMode"] as Setting.Choice).options.map { it.value }) {
            choose("graphicsPostFXMode", effect)
            assertEquals(effect.toInt(), picture.now["effect"] ?: 0)
            assertEquals(effect, value("graphicsPostFXMode"))
            assertEquals(effect, "graphicsSharpness" in rows(), WineMenu.hasStrength(effect.toInt()))
            if ("graphicsSharpness" in rows()) slide("graphicsSharpness", 40)
            assertEquals(effect, shortcut.getExtra("graphicsPostFXMode").ifEmpty { "0" })
        }
    }

    @Test fun theFullNumbers() {
        choose("hudMode", "3")
        assertEquals("3", shortcut.getExtra("hudMode"))
        assertEquals("0", value("hudLayout"))
        assertEquals(18, page("hudShow").size)
        val graph = "hud_full_5"
        val was = (page("hudShow")[graph] as Setting.Toggle).value
        (page("hudShow")[graph] as Setting.Toggle).set.set(!was)
        assertEquals(!was, WinlatorHUD.isCompleteOptionEnabled(ctx, 0, 5))
        assertEquals(!was, (page("hudShow")[graph] as Setting.Toggle).value)
        choose("hudLayout", "2")
        assertEquals("2", value("hudLayout"))
        assertTrue(page("hudShow").isNotEmpty())
        choose("hudMode", "2")
        assertFalse("hudLayout" in rows())
        assertEquals(11, page("hudShow").size)
    }

    @Test fun numbersOverTheGame() {
        choose("hudMode", "1")
        assertEquals("1", shortcut.getExtra("hudMode"))
        assertFalse("hudShow" in rows())
        choose("hudMode", "2")
        assertEquals("2", shortcut.getExtra("hudMode"))
        val ram = "hud_${WinlatorHUD.SHOW_RAM}"
        val was = (page("hudShow")[ram] as Setting.Toggle).value
        (page("hudShow")[ram] as Setting.Toggle).set.set(!was)
        assertEquals(!was, WinlatorHUD.isOptionEnabled(ctx, WinlatorHUD.SHOW_RAM))
        slide("hudScale", 150)
        assertEquals(150, (rows()["hudScale"] as Setting.Range).value)
    }

    @Test fun mouseAndButtonsAreKept() {
        turn("enableRelativeMouse", true)
        assertEquals("1", shortcut.getExtra("enableRelativeMouse"))
        turn("enableRelativeMouse", false)
        assertEquals("", shortcut.getExtra("enableRelativeMouse"))
        choose("controlsProfile", "1")
        assertEquals("1", shortcut.getExtra("controlsProfile"))
        assertEquals("1", value("controlsProfile"))
        assertTrue("controlsEdit" in rows())
        choose("touchButtons", "on")
        assertEquals("on", shortcut.getExtra("touchButtons"))
        choose("touchButtons", "auto")
        assertEquals("", shortcut.getExtra("touchButtons"))
        (page("vibration")["vibration0"] as Setting.Toggle).set.set(false)
        assertFalse(game.winHandler.isVibrationEnabledForSlot(0))
    }

    @Test fun theButtonsGoAwayForAController() {
        assertEquals("auto", value("touchButtons"))
        assertTrue(seen())
        connect(true)
        assertFalse(seen())
        assertEquals(null, buttons.profile)
        connect(false)
        assertTrue(seen())
        choose("touchButtons", "on")
        connect(true)
        assertTrue(seen())
        choose("touchButtons", "auto")
        assertFalse(seen())
    }

    @Test fun aGameStartsWithoutThemWhenAControllerIsThere() {
        PreferenceManager.getDefaultSharedPreferences(ctx).edit().putInt("selected_profile_index", 1).commit()   // used in another game, with 0.8.0
        controller = true
        start()
        assertFalse(seen())
        controller = false
        start()
        assertTrue(seen())
        assertEquals(game.touchLayouts[1].id, buttons.profile.id)
    }

    @Test fun neverIsNeverWhateverAnotherGameUsed() {
        choose("controlsProfile", "1")
        choose("touchButtons", "off")
        assertFalse(seen())
        connect(true)
        connect(false)
        assertFalse(seen())
        start()
        assertFalse(seen())
        assertEquals("off", value("touchButtons"))
    }

    @Test fun windowsOwnDesktopHasNoButtonsUntilTheyAreWanted() {
        ReflectionHelpers.setField(game, "shortcut", null)
        start()
        assertFalse(seen())
        choose("touchButtons", "auto")
        assertTrue(seen())
        start()
        assertTrue(seen())
        assertEquals("auto", shortcut.container.getExtra("touchButtons"))
    }

    @Test fun aLayoutsOwnButtonsForAControllerStay() {
        val file = com.winlator.cmod.inputcontrols.ControlsProfile.getProfileFile(ctx, 1)
        val pad = org.json.JSONObject("""{"id":"pad","name":"Pad","controllerBindings":[{"keyCode":96,"binding":"KEY_A"}]}""")
        file.writeText(org.json.JSONObject(file.readText()).put("controllers", org.json.JSONArray().put(pad)).toString())
        choose("controlsProfile", "1")
        connect(true)
        assertFalse(seen())
        assertEquals(View.GONE, buttons.visibility)
        assertEquals(1, buttons.profile.id)
        choose("touchButtons", "off")
        assertEquals(null, buttons.profile)
    }

    @Test fun aTouchedButtonIsLetGoOfWhenAControllerComes() {
        choose("controlsProfile", "1")
        buttons.touchpadView = ReflectionHelpers.getField(game, "touchpadView")
        buttons.layout(0, 0, 1280, 720)
        buttons.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(1280, 720, android.graphics.Bitmap.Config.ARGB_8888)))
        val key = buttons.profile.elements.first { it.type == com.winlator.cmod.inputcontrols.ControlElement.Type.BUTTON && it.getBindingAt(0).isKeyboard }
        val at = key.boundingBox
        buttons.onTouchEvent(android.view.MotionEvent.obtain(1, 1, android.view.MotionEvent.ACTION_DOWN, at.exactCenterX(), at.exactCenterY(), 0))
        assertTrue(pressed().isNotEmpty())
        connect(true)
        assertTrue(pressed().isEmpty())
    }

    @Test fun aHeldButtonIsLetGoOfWhenTheMenuOpens() {
        val e = KeyEvent(1, 1, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W, 0)
        game.dispatchKeyEvent(e)
        assertTrue(pressed().isNotEmpty())
        menu.open()
        assertTrue(menu.isOpen)
        assertTrue(pressed().isEmpty())
        game.dispatchKeyEvent(e)   // the menu's now
        assertTrue(pressed().isEmpty())
        menu.back()
        assertFalse(menu.isOpen)
        game.dispatchKeyEvent(e)
        assertTrue(pressed().isNotEmpty())
    }

    private fun pressed(): Set<*> = ReflectionHelpers.getField(game.xServer.keyboard, "pressedKeys")

    @Test fun theLogoButtonOpensItOnlyWhenItMay() {
        fun logo() { for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) game.dispatchKeyEvent(KeyEvent(1, 1, action, KeyEvent.KEYCODE_BUTTON_MODE, 0)) }
        logo()
        assertTrue(menu.isOpen)
        logo()
        assertFalse(menu.isOpen)
        SharedDefaults.prefs(ctx).edit().putInt(SharedDefaults.MENU_BUTTON, SharedDefaults.MENU_HELD).commit()
        logo()
        assertFalse(menu.isOpen)
    }

    @Test fun whatRunsInWindows() {
        menu.open()
        assertNotNull(rows()["programs"])
        var page = (rows()["programs"] as Setting.Page).sections.read(game)
        assertEquals("Windows is being asked.", page.last().note)
        val listener = ReflectionHelpers.getField<com.winlator.cmod.winhandler.OnGetProcessInfoListener>(game.winHandler, "onGetProcessInfoListener")
        val program = com.winlator.cmod.winhandler.ProcessInfo(52, "hollow.exe", 800L shl 20, 0xff, false)
        listener.onGetProcessInfo(0, 2, com.winlator.cmod.winhandler.ProcessInfo(8, "explorer.exe", 20L shl 20, 0xff, false))
        listener.onGetProcessInfo(1, 2, program)
        idle(10)
        page = (rows()["programs"] as Setting.Page).sections.read(game)
        assertEquals(listOf("explorer.exe", "hollow.exe"), page.last().items.map { it.title })
        val rows = rows((page.last().items[1] as Setting.Page).sections.read(game).flatMap { it.items })
        assertEquals(setOf("programFront", "programCores", "programEnd"), rows.keys)
        menu.back()
        assertNull(ReflectionHelpers.getField<Any?>(game.winHandler, "onGetProcessInfoListener"))
    }
}
