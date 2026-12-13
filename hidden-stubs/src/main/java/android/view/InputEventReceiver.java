package android.view;

import android.os.Looper;

/** 编译期桩：framework 隐藏类，运行时由 bootclasspath 提供。 */
public abstract class InputEventReceiver {
    public InputEventReceiver(InputChannel channel, Looper looper) {}

    protected abstract void onInputEvent(InputEvent event);

    public final void finishInputEvent(InputEvent event, boolean handled) {}

    public void dispose() {}
}
