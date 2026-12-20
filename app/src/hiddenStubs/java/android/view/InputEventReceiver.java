package android.view;

import android.os.Looper;

/**
 * Compile-only stub for hidden framework class android.view.InputEventReceiver.
 * Never packaged into the APK; resolved against framework.jar at runtime inside Shizuku UID 2000.
 */
public abstract class InputEventReceiver {
    public InputEventReceiver(InputChannel inputChannel, Looper looper) {
        throw new RuntimeException("Stub!");
    }

    public void dispose() {
        throw new RuntimeException("Stub!");
    }

    public void onInputEvent(InputEvent event) {
        throw new RuntimeException("Stub!");
    }

    public final void finishInputEvent(InputEvent event, boolean handled) {
        throw new RuntimeException("Stub!");
    }
}
