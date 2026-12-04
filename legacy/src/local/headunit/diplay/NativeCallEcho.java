package local.headunit.diplay;

/** Fixed-point SpeexDSP. A single capture worker owns each native handle. */
final class NativeCallEcho {
    private static final boolean AVAILABLE = load();

    private static boolean load() {
        try {
            System.loadLibrary("diplay_call_echo");
            return true;
        } catch (LinkageError unavailable) {
            return false;
        } catch (SecurityException unavailable) {
            return false;
        }
    }

    static boolean available() { return AVAILABLE; }
    static native long create(int rate, int frameSize, int tailSamples, int referenceChannels);
    static native boolean process(long handle, short[] capture, short[] reference, short[] output);
    static native void reset(long handle);
    static native void destroy(long handle);

    private NativeCallEcho() {}
}

