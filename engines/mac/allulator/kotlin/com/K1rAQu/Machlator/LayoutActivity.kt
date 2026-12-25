package com.K1rAQu.Machlator

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * The touch buttons of a game, moved and changed without the game: the editor the game's own menu opens ([ControlsEditor]), over a plain
 * background. It reads and writes the same file as the game. Left with Back or "Done".
 */
class LayoutActivity : Activity() {
    private val id by lazy { intent.getStringExtra(EXTRA_GAME) ?: "" }
    internal lateinit var layouts: ControlProfiles
        private set
    private lateinit var view: ControlsView
    private lateinit var editor: ControlsEditor

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        L10n.english(this)
        val live = MacBridge.withGame(this, id) {
            layouts = ControlStore.load(this)
            LiveSettings.load(this)
        } ?: return finish()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        view = ControlsView(this).apply {
            padOutput = PadOutput { _, _, _, _, _, _, _ -> }  // no game is there to take it, and its library is not loaded here
            profile = layouts.selected
            baseAlpha = live.padOpacity / 100f
            scale = live.padScale / 100f
            controlsEnabled = true
            editing = true
        }
        editor = ControlsEditor(this) { finish() }
        // The whole screen, under the camera too, as the game's window: a button's place is counted from the edges of the window.
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        window.setDecorFitsSystemWindows(false)
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(BACKGROUND)
            addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(editor.root, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        })
        window.insetsController?.let {
            it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        editor.show(view, layouts)
    }

    /** The editor saves by itself in places, for the game that is selected then: work behind this screen may have chosen another one. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (GameLibrary.current?.id != id) MacBridge.withGame(this, id) { }
        return super.dispatchTouchEvent(ev)
    }

    /** Every way out comes through here, being closed from the background too. */
    override fun onPause() {
        super.onPause()
        if (::layouts.isInitialized) MacBridge.withGame(this, id) { ControlStore.save(this, layouts) }
    }

    override fun onDestroy() {
        if (::editor.isInitialized) editor.hide()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_GAME = "game"
        private const val BACKGROUND = 0xFF1B1E27.toInt()

        fun of(ctx: Context, id: String): Intent = Intent(ctx, LayoutActivity::class.java).putExtra(EXTRA_GAME, id)
    }
}
