package com.nymrec.recorder;

// Binder interface of the privileged recorder (Shizuku UserService).
interface IRecorderService {
    // Shizuku reserved transaction code for destroy.
    void destroy() = 16777114;
    String probe() = 1;
    String start(String config, in ParcelFileDescriptor output) = 2;
    String pause() = 3;
    String resume() = 4;
    String stop() = 5;
    String status() = 6;
}
