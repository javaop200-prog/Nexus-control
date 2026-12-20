package com.example.input;

import com.example.input.IShizukuMouseCallback;

interface IShizukuInputService {
    void setMouseCallback(IShizukuMouseCallback callback);
    boolean injectKeyEvent(int keyCode, int action, int metaState);
    boolean setVirtualKeyboardEnabled(boolean enabled);
    void releaseAllInputs();
    String getInjectorStatus();
    String getLastError();
    boolean ping();
    void destroy();
}
