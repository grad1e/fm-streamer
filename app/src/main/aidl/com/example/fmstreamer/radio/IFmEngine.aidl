package com.example.fmstreamer.radio;

/** The FM engine, running as the adb shell user through Shizuku. */
interface IFmEngine {
    /** Called by Shizuku when unbinding; must be this transaction code. */
    void destroy() = 16777114;

    /** Powers the tuner on (if needed), tunes, enables the FM audio path and starts capturing. */
    boolean start(int khz) = 1;

    /** Stops capturing, disables the audio path and closes the tuner. */
    void stop() = 2;

    boolean tune(int khz) = 3;

    /** JSON: on, khz, ps, rt, bytes, rms, and signal (dBm) when the radio reports it. */
    String status() = 4;

    /** A pipe carrying live PCM (44.1 kHz, stereo, 16-bit little endian); replaces any earlier pipe. */
    ParcelFileDescriptor audio() = 5;

    /** Stations the radio knows about: JSON array of {khz, ps, signal}, signal in dBm or left out. The radio must be on. */
    String scan() = 7;

    /** Runs `am force-stop` (the shell user may; normal apps can't). */
    void forceStop(String pkg) = 6;
}
