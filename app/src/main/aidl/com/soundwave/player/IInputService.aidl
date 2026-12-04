package com.soundwave.player;

interface IInputService {
    void destroy() = 16777114;
    void startTarget(int id, float x, float y, long intervalNs, long holdNs, long delayNs) = 1;
    void stopTarget(int id) = 2;
    void stopAll() = 3;
}
