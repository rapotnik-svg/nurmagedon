package com.soundwave.player;

import com.soundwave.player.ITapCallback;

interface IInputService {
    void destroy() = 16777114;
    void startTarget(int id, float x, float y, long intervalNs, long holdNs, long delayNs) = 1;
    void stopTarget(int id) = 2;
    void stopAll() = 3;
    boolean startHold(int id, float x, float y, long intervalNs, long holdNs, long delayNs) = 4;
    void setCallback(ITapCallback cb) = 5;
    boolean holdSupported() = 6;
}
