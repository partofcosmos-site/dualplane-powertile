package com.dualplane.powertile.bridge;

interface IPowerBridge {
    int ping();
    boolean writeSystemInt(String key, int value);
    int readSystemInt(String key, int defaultValue);
    boolean writeGlobalInt(String key, int value);
    int readGlobalInt(String key, int defaultValue);
}
