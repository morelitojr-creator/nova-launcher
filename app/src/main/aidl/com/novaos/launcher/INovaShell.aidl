package com.novaos.launcher;

interface INovaShell {
    // Reserved transaction code used by Shizuku to tear the user service down.
    void destroy() = 16777114;
    String exec(String command) = 1;
}
