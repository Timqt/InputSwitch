package com.inputswitch.app;

interface IShizukuGrantService {
    /**
     * Runs inside the Shizuku server process (shell uid).
     * @return 0 on success, shell exit code otherwise, -1 on exception.
     */
    int grant(in String packageName, in String permission);

    /** Counterpart of grant(): removes the permission. */
    int revoke(in String packageName, in String permission);

    /**
     * Reads the enabled-IME list straight from the settings table
     * (`settings get secure enabled_input_methods`), bypassing IMMS binder
     * filtering that some ROMs apply to third-party callers.
     * @return colon-separated IME ids, or null on failure.
     */
    String readEnabledInputMethods();
}
