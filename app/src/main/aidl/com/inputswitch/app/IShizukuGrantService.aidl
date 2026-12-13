package com.inputswitch.app;

interface IShizukuGrantService {
    /**
     * Runs inside the Shizuku server process (shell uid).
     * @return 0 on success, shell exit code otherwise, -1 on exception.
     */
    int grant(in String packageName, in String permission);
}
