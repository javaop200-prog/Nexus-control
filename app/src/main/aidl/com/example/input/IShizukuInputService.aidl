package com.example.input;

import com.example.input.IShizukuMouseCallback;

interface IShizukuInputService {
    void setMouseCallback(IShizukuMouseCallback callback);
    boolean injectKeyEvent(int keyCode, int action, int metaState);
    boolean injectMouseButton(int button, int action, float x, float y);
    boolean injectMouseMove(float x, float y, float dx, float dy, int buttonState, boolean sendRelative);
    boolean setCameraPointerActive(boolean active, float x, float y);
    boolean setCameraTouchDragActive(boolean active, float anchorX, float anchorY);
    boolean injectCameraTouchDragDelta(
        float dx,
        float dy,
        float anchorX,
        float anchorY,
        float minX,
        float maxX,
        float minY,
        float maxY
    );
    boolean injectMouseScroll(float x, float y, float vScroll);
    boolean injectTouchEvent(int action, float x, float y);
    boolean injectVirtualTouchDown(int pointerId, float x, float y);
    boolean injectVirtualTouchMove(int pointerId, float x, float y);
    boolean injectVirtualTouchUp(int pointerId, float x, float y);
    void releaseAllVirtualTouches();
    boolean mcMouseMove(float x, float y, float dx, float dy);
    boolean mcMouseButton(int button, boolean pressed, float x, float y);
    boolean mcMouseScroll(float x, float y, float vScroll);
    void mcMouseReset();
    boolean setVirtualKeyboardEnabled(boolean enabled);
    void releaseAllInputs();
    String getInjectorStatus();
    String getLastError();
    boolean ping();
    void destroy();
}
