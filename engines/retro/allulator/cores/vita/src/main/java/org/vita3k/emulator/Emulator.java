package org.vita3k.emulator;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.RelativeLayout;

import org.libsdl.app.NoControllers;
import org.libsdl.app.SDLActivity;
import org.libsdl.app.SDLDummyEdit;
import org.libsdl.app.SDLSurface;
import org.libsdl.app.VitaTextEdit;
import org.vita3k.emulator.data.NativeImeState;

import com.allulator.vita.VitaCore;

/**
 * The window that the PS Vita core draws in. The core calls it by this name and by its methods' names. This is the part of upstream's
 * Emulator.java that belongs to the core: SDL's window, the turns of the screen, and typing in a game. Upstream's menu, touch buttons,
 * file pickers and shortcuts are not here (Vita3K, GPL-2.0-or-later); what is over the picture is the subclass's, com.allulator.retro.VitaActivity.
 */
public abstract class Emulator extends SDLActivity {
    private static final long IME_RESTORE_DELAY_MS = 250L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private NativeImeState imeState;
    private boolean nativeKeyboardRequested;
    private boolean imeDismissedByUser;
    private boolean imeVisible;
    private boolean imeWasVisibleSinceRequest;
    private boolean suppressImeHiddenHandler;
    private boolean restoreImeAfterMenu;
    private long lastImeCompletionUptimeMs;
    private RelativeLayout.LayoutParams lastTextInputLayoutParams;
    private int lastTextInputType;
    private boolean hasLastTextInputState;

    // ---- what the subclass does ----

    /** On the game's thread, before anything of the core runs: its files and its settings. @return whether the game can be started */
    protected abstract boolean prepare();

    /** On the game's thread, when the game is over. The window closes when this returns. @param code 0 when it ended as it should */
    protected abstract void ended(int code);

    /** The game asked for its menu. */
    protected abstract void menuWanted();

    /** Whether something lies over the game, so that nobody can type into it now. */
    protected abstract boolean covered();

    /** What was typed so far, to be shown over the phone's keyboard, or null when the game wants no text. */
    protected abstract void typed(NativeImeState state);

    /** The phone's keyboard needs the place of the touch buttons. */
    protected abstract void keyboard(boolean there);

    // ---- SDL's window ----

    @Override protected String[] getLibraries() { return new String[] { "vitacore" }; }

    @Override protected SDLSurface createSDLSurface(Context context) { return new EmuSurface(context); }

    /** The window's own direction stays, whatever size the core's picture has. */
    @Override public void setOrientationBis(int w, int h, boolean resizable, String hint) { }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        NoControllers.use();
        super.onCreate(savedInstanceState);
        if (mBrokenLibraries) return;
        nativeSetenv("SDL_JOYSTICK_HIDAPI", "0");
        VitaCore.bind();
        getWindow().getDecorView().setOnApplyWindowInsetsListener((view, insets) -> {
            handleImeVisibilityChanged(insets.isVisible(WindowInsets.Type.ime()));
            return view.onApplyWindowInsets(insets);
        });
    }

    /** SDL's thread. */
    @Override
    protected void main() {
        if (!prepare()) return;
        ended(nativeRunMain(getMainSharedObject(), getMainFunction(), getArguments()));
    }

    @Override protected void onResume() { super.onResume(); refreshNativeDisplayRotation(); }

    @Override
    public void onConfigurationChanged(Configuration newConfig) { super.onConfigurationChanged(newConfig); refreshNativeDisplayRotation(); }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && nativeKeyboardRequested && !covered()) {
            if (event.getAction() == KeyEvent.ACTION_UP && event.getRepeatCount() == 0) dismissImeFromKeyboard(mTextEdit);
            return true;
        }
        // SDL's surface has the focus and would keep it: its "back" never becomes onBackPressed
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) onBackPressed();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    // ---- called by the core ----

    /** On the game's thread, right after SDL's start: from then on there can be controllers. */
    public int getNativeDisplayRotation() {
        if (Thread.currentThread() == mSDLThread) VitaCore.plugIn();
        return getWindowManager().getDefaultDisplay().getRotation();
    }

    private void refreshNativeDisplayRotation() {
        try { setNativeDisplayRotation(getWindowManager().getDefaultDisplay().getRotation()); } catch (UnsatisfiedLinkError ignored) { }
    }

    private native void setNativeDisplayRotation(int rotation);

    public native void filedialogReturn(String resultPath);

    /** A game's own question for a file or a folder is answered with none. */
    public void showFileDialog() { main.post(() -> filedialogReturn("")); }
    public void showFolderDialog() { main.post(() -> filedialogReturn("")); }

    public void setCurrentGameId(String gameId) { }

    public void openPauseMenuFromController() { main.post(this::menuWanted); }

    public void setKeyboardActive(boolean active) {
        main.post(() -> {
            nativeKeyboardRequested = active;
            imeDismissedByUser = false;
            restoreImeAfterMenu = false;
            suppressImeHiddenHandler = false;
            imeWasVisibleSinceRequest = active && imeVisible;
            keyboard(active);
            if (active) scheduleVitaTextEditSwap();
        });
    }

    public void updateNativeImeState(boolean sceImeActive, boolean dialogActive, String text, int preeditStart, int preeditLength, int caretIndex, boolean multiline, String enterLabel) {
        final NativeImeState state = new NativeImeState(sceImeActive, dialogActive, text != null ? text : "", preeditStart, preeditLength, caretIndex, multiline, enterLabel != null ? enterLabel : "");
        main.post(() -> { imeState = state; typed(state); });
    }

    public void clearNativeImeState() { main.post(() -> { imeState = null; typed(null); }); }

    // ---- typing ----

    /** Before the menu covers the game: the keyboard's going is not the person's answer then. */
    protected void typingWaits() {
        if (nativeKeyboardRequested && !imeDismissedByUser) {
            restoreImeAfterMenu = true;
            suppressImeHiddenHandler = true;
        }
    }

    /** The menu is gone. */
    protected void typingGoesOn() {
        suppressImeHiddenHandler = false;
        if (!restoreImeAfterMenu) return;
        restoreImeAfterMenu = false;
        if (!nativeKeyboardRequested || imeDismissedByUser || imeVisible || isFinishing()) return;
        main.postDelayed(() -> { if (nativeKeyboardRequested && !imeDismissedByUser && !imeVisible && !covered()) restoreVitaTextInput(); }, 32L);
    }

    private boolean justCompleted() {
        final long now = SystemClock.uptimeMillis();
        if (now - lastImeCompletionUptimeMs < 150L) return true;
        lastImeCompletionUptimeMs = now;
        return false;
    }

    private View hideKeyboard(View source) {
        final View target = source != null ? source : mSurface != null ? mSurface : getWindow().getDecorView();
        final InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(target.getWindowToken(), 0);
        target.clearFocus();
        if (mTextEdit instanceof VitaTextEdit) ((VitaTextEdit) mTextEdit).clearConnectionState();
        if (mSurface != null) mSurface.requestFocus();
        return target;
    }

    /** What was typed is the answer. */
    public void completeImeFromKeyboard(View source) {
        runOnUiThread(() -> {
            if (!nativeKeyboardRequested || imeDismissedByUser || justCompleted()) return;
            imeDismissedByUser = true;
            restoreImeAfterMenu = false;
            suppressImeHiddenHandler = true;
            keyboard(false);
            hideKeyboard(source);
            NativeLib.INSTANCE.submitIme();
        });
    }

    /** The keyboard was put away. A game that still wants text gets it again. */
    public void dismissImeFromKeyboard(View source) {
        runOnUiThread(() -> {
            if (!nativeKeyboardRequested || isFinishing() || justCompleted()) return;
            hideKeyboard(source);
            final boolean dialogActive = imeState != null && imeState.getDialogActive();
            final boolean dismissedInNative = NativeLib.INSTANCE.dismissIme();
            restoreImeAfterMenu = false;
            suppressImeHiddenHandler = true;
            if (dismissedInNative && dialogActive) {
                imeDismissedByUser = true;
                keyboard(false);
                return;
            }
            imeDismissedByUser = false;
            if (covered()) { restoreImeAfterMenu = true; return; }
            main.postDelayed(() -> {
                final boolean stillActive = imeState != null && (imeState.getSceImeActive() || imeState.getDialogActive());
                if (nativeKeyboardRequested && stillActive && !imeVisible && !isFinishing() && !covered()) restoreVitaTextInput();
            }, IME_RESTORE_DELAY_MS);
        });
    }

    private void handleImeVisibilityChanged(boolean visible) {
        if (imeVisible == visible) return;
        imeVisible = visible;
        if (visible) { imeWasVisibleSinceRequest = true; return; }
        if (!nativeKeyboardRequested || imeDismissedByUser) return;
        if (suppressImeHiddenHandler) { suppressImeHiddenHandler = false; return; }
        if (covered()) { restoreImeAfterMenu = true; return; }
        if (imeWasVisibleSinceRequest) dismissImeFromKeyboard(mTextEdit);
    }

    /** SDL makes its text field a moment after the core has asked for the keyboard. */
    private void scheduleVitaTextEditSwap() {
        main.post(() -> {
            if (mTextEdit == null && nativeKeyboardRequested) main.post(this::ensureVitaTextEdit); else ensureVitaTextEdit();
        });
    }

    private void ensureVitaTextEdit() {
        if (!(mLayout instanceof RelativeLayout) || mTextEdit == null) return;
        captureTextInputState(mTextEdit);
        if (mTextEdit instanceof VitaTextEdit) return;
        final RelativeLayout.LayoutParams params = lastTextInputLayoutParams != null ? new RelativeLayout.LayoutParams(lastTextInputLayoutParams)
                : new RelativeLayout.LayoutParams(mTextEdit.getLayoutParams());
        final boolean visible = mTextEdit.getVisibility() == View.VISIBLE;
        final boolean focused = mTextEdit.hasFocus();
        mLayout.removeView(mTextEdit);
        final VitaTextEdit replacement = new VitaTextEdit(this);
        replacement.applyInputType(lastTextInputType);
        mTextEdit = replacement;
        mLayout.addView(mTextEdit, params);
        if (!visible) return;
        mTextEdit.setVisibility(View.VISIBLE);
        if (focused || nativeKeyboardRequested) { mTextEdit.requestFocus(); showSoftKeyboard(mTextEdit); }
    }

    private void captureTextInputState(SDLDummyEdit textEdit) {
        if (textEdit.getLayoutParams() instanceof RelativeLayout.LayoutParams) lastTextInputLayoutParams = new RelativeLayout.LayoutParams((RelativeLayout.LayoutParams) textEdit.getLayoutParams());
        lastTextInputType = VitaTextEdit.getInputTypeValue(textEdit);
        hasLastTextInputState = true;
    }

    private void restoreVitaTextInput() {
        if (!hasLastTextInputState || !(mLayout instanceof RelativeLayout) || lastTextInputLayoutParams == null) return;
        if (mTextEdit == null) {
            final VitaTextEdit replacement = new VitaTextEdit(this);
            replacement.applyInputType(lastTextInputType);
            mTextEdit = replacement;
            mLayout.addView(mTextEdit, new RelativeLayout.LayoutParams(lastTextInputLayoutParams));
        } else {
            ensureVitaTextEdit();
            mTextEdit.setLayoutParams(new RelativeLayout.LayoutParams(lastTextInputLayoutParams));
            if (mTextEdit instanceof VitaTextEdit) ((VitaTextEdit) mTextEdit).applyInputType(lastTextInputType);
        }
        mTextEdit.setVisibility(View.VISIBLE);
        mTextEdit.requestFocus();
        showSoftKeyboard(mTextEdit);
    }

    private void showSoftKeyboard(View view) {
        final InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(view, 0);
    }
}
