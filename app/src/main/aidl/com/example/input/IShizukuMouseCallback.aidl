package com.example.input;

oneway interface IShizukuMouseCallback {
    void onMouseMove(int dx, int dy);
    void onMouseButton(int button, boolean isDown);
    void onMouseStatus(String message);
}
