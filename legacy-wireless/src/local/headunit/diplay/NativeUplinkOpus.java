package local.headunit.diplay;

import java.io.Closeable;
import java.util.Arrays;

/** Fixed-point Opus JNI backed by the existing API 17 codec library. */
final class NativeUplinkOpus implements Closeable {
    private static final int FRAME_BYTES = 1920;
    private static final int MAX_PACKET_BYTES = 1275;
    private static final boolean AVAILABLE = load();

    private final byte[] packet = new byte[MAX_PACKET_BYTES];
    private long handle;

    private NativeUplinkOpus(long handle) {
        this.handle = handle;
    }

    private static boolean load() {
        try {
            System.loadLibrary("diplay_mic_opus");
            return true;
        } catch (LinkageError | SecurityException unavailable) {
            return false;
        }
    }

    static NativeUplinkOpus open(int bitrate, int complexity) {
        if (!AVAILABLE) return null;
        try {
            long encoder = nativeCreate(bitrate, complexity);
            return encoder == 0 ? null : new NativeUplinkOpus(encoder);
        } catch (LinkageError unavailable) {
            return null;
        }
    }

    synchronized byte[] encode(byte[] pcm) {
        if (handle == 0 || pcm == null || pcm.length != FRAME_BYTES) return null;
        int length = nativeEncode(handle, pcm, packet);
        return length > 0 && length <= packet.length ? Arrays.copyOf(packet, length) : null;
    }

    synchronized boolean setComplexity(int complexity) {
        return handle != 0 && nativeSetComplexity(handle, complexity) == 0;
    }

    @Override public synchronized void close() {
        if (handle == 0) return;
        long encoder = handle;
        handle = 0;
        nativeDestroy(encoder);
    }

    static Decoder openDecoder(int sampleRate, int channels, int maximumSamples) {
        if (!AVAILABLE) return null;
        try {
            Decoder decoder = new Decoder(sampleRate, channels, maximumSamples);
            return decoder.handle == 0 ? null : decoder;
        } catch (LinkageError unavailable) {
            return null;
        }
    }

    /** Owned by one WirelessOpus.Decoder, which serializes decode, reset and close. */
    static final class Decoder implements Closeable {
        private final int channels;
        private final byte[] scratch;
        private byte[] pcm = new byte[0];
        private long handle;

        private Decoder(int sampleRate, int channels, int maximumSamples) {
            this.channels = channels;
            scratch = new byte[maximumSamples * channels * 2];
            handle = nativeCreateDecoder(sampleRate, channels);
        }

        byte[] decode(byte[] packet, int offset, int length, int missingSamples) {
            if (handle == 0) return null;
            int samples = nativeDecode(handle, packet, offset, length, missingSamples, scratch);
            if (samples <= 0 || samples > scratch.length / (channels * 2)
                    || (missingSamples > 0 && samples != missingSamples)) return null;
            int bytes = samples * channels * 2;
            if (pcm.length != bytes) pcm = new byte[bytes];
            System.arraycopy(scratch, 0, pcm, 0, bytes);
            return pcm;
        }

        boolean reset() {
            return handle != 0 && nativeResetDecoder(handle) == 0;
        }

        @Override public void close() {
            if (handle == 0) return;
            long decoder = handle;
            handle = 0;
            nativeDestroyDecoder(decoder);
        }
    }

    private static native long nativeCreate(int bitrate, int complexity);
    private static native int nativeEncode(long handle, byte[] pcm, byte[] packet);
    private static native int nativeSetComplexity(long handle, int complexity);
    private static native void nativeDestroy(long handle);
    private static native long nativeCreateDecoder(int sampleRate, int channels);
    private static native int nativeDecode(long handle, byte[] packet, int offset, int length,
            int missingSamples, byte[] pcm);
    private static native int nativeResetDecoder(long handle);
    private static native void nativeDestroyDecoder(long handle);
}
